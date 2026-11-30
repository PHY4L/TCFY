package com.phy4l.tcfy.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.phy4l.tcfy.TcfyApplication
import com.phy4l.tcfy.ai.ConfirmedBucketAction
import com.phy4l.tcfy.ai.GlossaryPackClassifier
import com.phy4l.tcfy.ai.GlossaryPackSummary
import com.phy4l.tcfy.ai.GlossarySplitPlan
import com.phy4l.tcfy.ai.RefinementProgress
import com.phy4l.tcfy.asr.AsrLanguageMode
import com.phy4l.tcfy.asr.MirrorProbeResult
import com.phy4l.tcfy.asr.ModelDescriptor
import com.phy4l.tcfy.asr.ModelInstallState
import com.phy4l.tcfy.audio.AcousticPreset
import com.phy4l.tcfy.audio.FarFieldDspConfig
import com.phy4l.tcfy.data.db.GlossaryEntryEntity
import com.phy4l.tcfy.data.db.GlossaryPackEntity
import com.phy4l.tcfy.data.db.LectureSessionEntity
import com.phy4l.tcfy.data.db.SegmentSyncStatus
import com.phy4l.tcfy.data.db.TranscriptSegmentEntity
import com.phy4l.tcfy.data.db.TranslationDirection
import com.phy4l.tcfy.data.export.SessionExporter
import com.phy4l.tcfy.data.prefs.AppSettings
import com.phy4l.tcfy.data.prefs.LlmApiConfig
import com.phy4l.tcfy.glossary.GlossaryImporter
import com.phy4l.tcfy.glossary.GlossaryPackExport
import com.phy4l.tcfy.glossary.GlossaryTerm
import com.phy4l.tcfy.service.RecordingForegroundService
import com.phy4l.tcfy.service.RecordingUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class DetailTaskState(
    val isBusy: Boolean = false,
    val progress: Float = 0f,
    val statusText: String = "",
    val errorText: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class TcfyViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as TcfyApplication
    private val db = app.database
    private val settingsRepo = app.settingsRepository
    private val modelManager = app.modelManager
    private val coordinator = app.recordingCoordinator
    private val refiner = app.refinerAndSummarizer
    private val glossaryPackClassifier = app.glossaryPackClassifier
    private val llmClient = app.llmClient

    val recordingState: StateFlow<RecordingUiState> = coordinator.state

    val settings: StateFlow<AppSettings> = settingsRepo.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettings())

    val modelStates: StateFlow<Map<String, ModelInstallState>> = modelManager.states

    val glossaryPacks: StateFlow<List<GlossaryPackEntity>> = db.glossaryDao().observeAllPacks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeGlossaryEntries: StateFlow<List<GlossaryEntryEntity>> = db.glossaryDao().observeActiveEntries()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val liveSegments: StateFlow<List<TranscriptSegmentEntity>> = recordingState
        .flatMapLatest { st ->
            val sid = st.activeSessionId
            if (sid != null) db.lectureDao().observeSegments(sid) else flowOf(emptyList())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    val sessions: StateFlow<List<LectureSessionEntity>> = _searchQuery
        .flatMapLatest { q ->
            if (q.isBlank()) db.lectureDao().observeAllSessions()
            else db.lectureDao().searchSessions(q.trim())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _detailTaskStates = MutableStateFlow<Map<Long, DetailTaskState>>(emptyMap())
    val detailTaskStates: StateFlow<Map<Long, DetailTaskState>> = _detailTaskStates.asStateFlow()

    private val _mirrorProbeResults = MutableStateFlow<List<MirrorProbeResult>>(emptyList())
    val mirrorProbeResults: StateFlow<List<MirrorProbeResult>> = _mirrorProbeResults.asStateFlow()

    private val _isProbingMirrors = MutableStateFlow(false)
    val isProbingMirrors: StateFlow<Boolean> = _isProbingMirrors.asStateFlow()

    private val _toastChannel = Channel<String>(Channel.BUFFERED)
    val toastMessages: Flow<String> = _toastChannel.receiveAsFlow()

    private var lastStartClickMs: Long = 0L

    private fun postToast(msg: String) {
        _toastChannel.trySend(msg)
    }

    private fun updateTaskState(sessionId: Long, state: DetailTaskState) {
        _detailTaskStates.update { it + (sessionId to state) }
    }

    fun isCoreAsrReady(): Boolean = modelManager.isCoreAsrReady()

    // --- Recording Controls ---

    fun startRecording(customTitle: String? = null) {
        val now = System.currentTimeMillis()
        val cur = recordingState.value
        if (cur.isRecording || cur.isInitializing || now - lastStartClickMs < 800L) {
            return
        }
        lastStartClickMs = now
        RecordingForegroundService.start(app, customTitle)
    }

    fun togglePauseRecording() {
        RecordingForegroundService.togglePause(app)
    }

    fun stopRecording() {
        RecordingForegroundService.stop(app)
    }

    fun bookmarkCurrent() {
        coordinator.requestBookmarkCurrentOrNext()
        postToast("已标记课堂重点")
    }

    fun triggerLiveAutoTune() {
        viewModelScope.launch {
            val res = coordinator.triggerManualAutoTune()
            res.fold(
                onSuccess = { decision ->
                    postToast("智能调参完成：${decision.summaryReason}")
                },
                onFailure = { err ->
                    postToast(err.message ?: "暂时无法调参")
                }
            )
        }
    }

    fun triggerLiveGlossaryBuild() {
        viewModelScope.launch {
            val res = coordinator.buildOrUpdateLiveGlossary(isAutoTrigger = false)
            res.fold(
                onSuccess = { built ->
                    postToast("已现场创建并启用「${built.packName}」（${built.terms.size} 词）")
                },
                onFailure = { err ->
                    postToast(err.message ?: "现场建词库失败")
                }
            )
        }
    }

    fun clearRecordingError() {
        coordinator.clearError()
    }

    fun notifyMovedToBackground() {
        postToast("录音已转入后台继续运行")
    }

    // --- Sessions & Detail ---

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun observeSession(sessionId: Long): Flow<LectureSessionEntity?> =
        db.lectureDao().observeSession(sessionId)

    fun observeSessionSegments(sessionId: Long): Flow<List<TranscriptSegmentEntity>> =
        db.lectureDao().observeSegments(sessionId)

    fun renameSession(sessionId: Long, newTitle: String) {
        if (newTitle.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            db.lectureDao().updateTitle(sessionId, newTitle.trim())
        }
    }

    fun deleteSession(session: LectureSessionEntity) {
        if (session.isRecording || session.id == recordingState.value.activeSessionId) {
            postToast("该课程正在录制中，请先停止录音后再删除")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            db.lectureDao().deleteSession(session)
            runCatching { File(session.audioFilePath).delete() }
            postToast("已删除课堂记录与音频")
        }
    }

    fun toggleSegmentBookmark(segment: TranscriptSegmentEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            db.lectureDao().setBookmarked(segment.id, !segment.isBookmarked)
        }
    }

    fun updateSegmentManualText(segmentId: Long, newText: String) {
        viewModelScope.launch(Dispatchers.IO) {
            db.lectureDao().updateSegmentManualText(segmentId, newText.trim())
        }
    }

    fun refineSessionWithAi(sessionId: Long) {
        if (_detailTaskStates.value[sessionId]?.isBusy == true) return
        viewModelScope.launch {
            updateTaskState(sessionId, DetailTaskState(isBusy = true, progress = 0.05f, statusText = "准备连接大模型进行术语精修..."))
            val session = withContext(Dispatchers.IO) { db.lectureDao().getSession(sessionId) }
            val segs = withContext(Dispatchers.IO) { db.lectureDao().getSegments(sessionId) }
            val terms = withContext(Dispatchers.IO) { db.glossaryDao().getActiveEntries().map { it.toDomain() } }
            val curSettings = settings.value

            if (session == null || segs.isEmpty()) {
                updateTaskState(sessionId, DetailTaskState(errorText = "没有可精修的转写段落"))
                return@launch
            }

            val dir = runCatching { TranslationDirection.valueOf(session.translationDirection) }
                .getOrDefault(curSettings.translationDirection)

            val res = refiner.refinePendingSegments(
                allSegments = segs,
                terms = terms,
                direction = dir,
                llmConfig = curSettings.llmConfig,
                onBatchSaved = { refinedItems ->
                    withContext(Dispatchers.IO) {
                        for (item in refinedItems) {
                            db.lectureDao().updateSegmentRefinement(
                                segmentId = item.id,
                                refinedText = item.refinedText,
                                refinedTranslation = item.refinedTranslation,
                                syncStatus = SegmentSyncStatus.REFINED
                            )
                        }
                    }
                },
                onProgress = { prog: RefinementProgress ->
                    val frac = if (prog.totalCount > 0) prog.completedCount.toFloat() / prog.totalCount else 0f
                    updateTaskState(
                        sessionId,
                        DetailTaskState(
                            isBusy = true,
                            progress = frac,
                            statusText = prog.statusMessage
                        )
                    )
                }
            )

            res.fold(
                onSuccess = { count ->
                    updateTaskState(sessionId, DetailTaskState())
                    postToast(if (count > 0) "AI 术语精修完成（更新 $count 段）" else "全部段落已精修完成")
                },
                onFailure = { err ->
                    updateTaskState(sessionId, DetailTaskState(errorText = err.message))
                }
            )
        }
    }

    fun generateAiSummary(sessionId: Long) {
        if (_detailTaskStates.value[sessionId]?.isBusy == true) return
        viewModelScope.launch {
            updateTaskState(sessionId, DetailTaskState(isBusy = true, progress = 0.2f, statusText = "正在生成 AI 课堂总结..."))
            val session = withContext(Dispatchers.IO) { db.lectureDao().getSession(sessionId) }
            val segs = withContext(Dispatchers.IO) { db.lectureDao().getSegments(sessionId) }
            val terms = withContext(Dispatchers.IO) { db.glossaryDao().getActiveEntries().map { it.toDomain() } }

            if (session == null) {
                updateTaskState(sessionId, DetailTaskState(errorText = "找不到课堂会话"))
                return@launch
            }

            val res = refiner.generateSummary(
                lectureTitle = session.title,
                segments = segs,
                terms = terms,
                llmConfig = settings.value.llmConfig,
                onStatus = { status ->
                    updateTaskState(sessionId, DetailTaskState(isBusy = true, progress = 0.6f, statusText = status))
                }
            )

            res.fold(
                onSuccess = { md ->
                    withContext(Dispatchers.IO) { db.lectureDao().updateSummary(sessionId, md) }
                    updateTaskState(sessionId, DetailTaskState())
                    postToast("AI 课堂总结已生成并保存")
                },
                onFailure = { err ->
                    updateTaskState(sessionId, DetailTaskState(errorText = err.message))
                }
            )
        }
    }

    fun getInstalledAsrModels(): List<ModelDescriptor> =
        com.phy4l.tcfy.asr.ModelCatalog.ASR_MODELS.filter { modelManager.isInstalled(it) }

    fun retranscribeOffline(
        sessionId: Long,
        modelId: String? = null,
        languageMode: AsrLanguageMode? = null
    ) {
        if (_detailTaskStates.value[sessionId]?.isBusy == true) return
        viewModelScope.launch {
            updateTaskState(sessionId, DetailTaskState(isBusy = true, progress = 0.05f, statusText = "启动离线重转写..."))
            val res = coordinator.retranscribeSessionOffline(
                sessionId = sessionId,
                overrideModelId = modelId,
                overrideLanguageMode = languageMode
            ) { pct, msg ->
                updateTaskState(sessionId, DetailTaskState(isBusy = true, progress = pct, statusText = msg))
            }
            res.fold(
                onSuccess = { count ->
                    updateTaskState(sessionId, DetailTaskState())
                    postToast("离线重转写完成，共 $count 段")
                },
                onFailure = { err ->
                    updateTaskState(sessionId, DetailTaskState(errorText = err.message))
                }
            )
        }
    }

    fun clearDetailTaskError(sessionId: Long) {
        val cur = _detailTaskStates.value[sessionId] ?: return
        updateTaskState(sessionId, cur.copy(errorText = null))
    }

    fun exportAndShareSession(sessionId: Long, format: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val session = db.lectureDao().getSession(sessionId) ?: return@launch
            if (format == "wav") {
                val wavFile = File(session.audioFilePath)
                if (!wavFile.exists()) {
                    postToast("找不到原始录音文件")
                    return@launch
                }
                shareFile(wavFile, "audio/wav", "分享原始课堂录音 (WAV)")
                return@launch
            }
            val segs = db.lectureDao().getSegments(sessionId)
            val exportsDir = File(app.filesDir, "exports").apply { mkdirs() }
            val safeName = session.title.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").take(40)
            val curSettings = settings.value
            val (ext, mime, content) = when (format) {
                "srt" -> Triple("srt", "text/plain", SessionExporter.toSrt(segs))
                "txt" -> Triple("txt", "text/plain", SessionExporter.toPlainText(session, segs))
                "diag" -> Triple(
                    "txt",
                    "text/plain",
                    SessionExporter.toDiagnosticReport(
                        session = session,
                        segments = segs,
                        settings = curSettings,
                        recordedModelId = curSettings.sessionAsrModels[sessionId].orEmpty()
                    )
                )
                else -> Triple("md", "text/markdown", SessionExporter.toMarkdown(session, segs))
            }
            val suffix = if (format == "diag") "_diag" else ""
            val file = File(exportsDir, "${safeName}_${session.id}${suffix}.$ext")
            file.writeText(content, Charsets.UTF_8)
            shareFile(file, mime, if (format == "diag") "分享声学与识别诊断报告" else "分享课堂记录 (${ext.uppercase()})")
        }
    }

    // --- Glossary Management ---

    fun observeEntriesForPack(packId: Long): Flow<List<GlossaryEntryEntity>> =
        db.glossaryDao().observeEntriesByPack(packId)

    fun createGlossaryPack(name: String, description: String = "") {
        if (name.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            db.glossaryDao().insertPack(
                GlossaryPackEntity(name = name.trim(), description = description.trim(), isActive = true)
            )
            postToast("已创建课程术语库：$name")
        }
    }

    fun togglePackActive(pack: GlossaryPackEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            db.glossaryDao().setPackActive(pack.id, !pack.isActive)
        }
    }

    fun updateGlossaryPackInfo(pack: GlossaryPackEntity, newName: String, newDescription: String) {
        val cleanName = newName.trim()
        if (cleanName.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            db.glossaryDao().updatePack(
                pack.copy(name = cleanName, description = newDescription.trim())
            )
            postToast("已更新词库：$cleanName")
        }
    }

    fun deleteGlossaryPack(pack: GlossaryPackEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            db.glossaryDao().deletePack(pack)
            postToast("已删除术语库：${pack.name}")
        }
    }

    fun suggestGlossarySplitClassification(
        pack: GlossaryPackEntity,
        onResult: (GlossarySplitPlan) -> Unit
    ) {
        viewModelScope.launch {
            val plan = withContext(Dispatchers.IO) {
                val sourceTerms = db.glossaryDao().getEntriesByPack(pack.id).map { it.toDomain() }
                val allPacks = db.glossaryDao().getAllPacksOnce().filter { it.id != pack.id }
                val summaries = allPacks.map { other ->
                    val samples = db.glossaryDao().getEntriesByPack(other.id)
                        .take(20)
                        .map { it.canonicalTerm }
                    GlossaryPackSummary(
                        id = other.id,
                        name = other.name,
                        description = other.description,
                        sampleTerms = samples
                    )
                }
                glossaryPackClassifier.suggestSplitClassification(
                    sourcePackName = pack.name,
                    sourceDescription = pack.description,
                    sourceTerms = sourceTerms,
                    existingTargetPacks = summaries,
                    llmConfig = settings.value.llmConfig
                )
            }
            onResult(plan)
        }
    }

    fun applyGlossarySplitPlan(
        sourcePack: GlossaryPackEntity,
        actions: List<ConfirmedBucketAction>,
        deleteSourceIfEmpty: Boolean,
        onDone: (sourceDeleted: Boolean) -> Unit = {}
    ) {
        if (actions.isEmpty()) return
        viewModelScope.launch {
            data class SplitOutcome(
                val createdPacksCount: Int,
                val existingPacksTouched: Int,
                val insertedTermsCount: Int,
                val mergedDuplicatesCount: Int,
                val sourceDeleted: Boolean
            )

            val outcome = withContext(Dispatchers.IO) {
                val dao = db.glossaryDao()
                val existingOtherPacks = dao.getAllPacksOnce().filter { it.id != sourcePack.id }
                val existingById = existingOtherPacks.associateBy { it.id }
                val createdPackByName = mutableMapOf<String, Long>()
                val touchedExistingIds = mutableSetOf<Long>()
                val movedEntryIds = mutableSetOf<Long>()

                var totalInserted = 0
                var totalMergedDuplicates = 0

                for (action in actions) {
                    if (action.terms.isEmpty()) continue
                    val targetPackId: Long? = if (action.targetExistingPackId != null) {
                        val target = existingById[action.targetExistingPackId]
                        if (target != null) {
                            touchedExistingIds.add(target.id)
                            target.id
                        } else {
                            null
                        }
                    } else {
                        val cleanName = action.newPackName.trim()
                        if (cleanName.isBlank()) {
                            null
                        } else {
                            val key = cleanName.lowercase()
                            val existingSameName = existingOtherPacks.firstOrNull {
                                it.name.trim().equals(cleanName, ignoreCase = true)
                            }
                            when {
                                createdPackByName.containsKey(key) -> createdPackByName[key]
                                existingSameName != null -> {
                                    touchedExistingIds.add(existingSameName.id)
                                    existingSameName.id
                                }
                                else -> {
                                    val newId = dao.insertPack(
                                        GlossaryPackEntity(
                                            name = cleanName,
                                            description = action.newPackDescription.trim(),
                                            isActive = true
                                        )
                                    )
                                    createdPackByName[key] = newId
                                    newId
                                }
                            }
                        }
                    }

                    if (targetPackId == null || targetPackId == sourcePack.id) continue

                    val targetExistingTerms = dao.getEntriesByPack(targetPackId).map { it.toDomain() }
                    val mergePlan = GlossaryPackClassifier.planDeduplicatedMerge(targetExistingTerms, action.terms)

                    mergePlan.updatedExistingTerms.forEach { term ->
                        dao.insertEntry(GlossaryEntryEntity.fromDomain(targetPackId, term))
                    }
                    if (mergePlan.newTermsToInsert.isNotEmpty()) {
                        dao.insertEntries(
                            mergePlan.newTermsToInsert.map { GlossaryEntryEntity.fromDomain(targetPackId, it) }
                        )
                    }

                    totalInserted += mergePlan.newTermsToInsert.size
                    totalMergedDuplicates += mergePlan.mergedDuplicateCount
                    action.terms.forEach { t -> if (t.id > 0L) movedEntryIds.add(t.id) }
                }

                if (movedEntryIds.isNotEmpty()) {
                    movedEntryIds.chunked(500).forEach { chunk ->
                        dao.deleteEntriesByIds(chunk)
                    }
                }

                var sourceDeleted = false
                if (deleteSourceIfEmpty && dao.getEntriesByPack(sourcePack.id).isEmpty()) {
                    dao.deletePack(sourcePack)
                    sourceDeleted = true
                }

                SplitOutcome(
                    createdPacksCount = createdPackByName.size,
                    existingPacksTouched = touchedExistingIds.size,
                    insertedTermsCount = totalInserted,
                    mergedDuplicatesCount = totalMergedDuplicates,
                    sourceDeleted = sourceDeleted
                )
            }

            val summary = buildString {
                append("智能归类完成：")
                if (outcome.createdPacksCount > 0) append("新建 ${outcome.createdPacksCount} 个词库，")
                if (outcome.existingPacksTouched > 0) append("并入 ${outcome.existingPacksTouched} 个已有词库，")
                append("新增 ${outcome.insertedTermsCount} 词")
                if (outcome.mergedDuplicatesCount > 0) append("，合并重复 ${outcome.mergedDuplicatesCount} 词")
            }
            postToast(summary)
            onDone(outcome.sourceDeleted)
        }
    }

    fun moveGlossaryEntries(
        sourcePack: GlossaryPackEntity,
        entryIds: Set<Long>,
        targetExistingPackId: Long?,
        newPackName: String = "",
        newPackDescription: String = "",
        onDone: () -> Unit = {}
    ) {
        if (entryIds.isEmpty()) return
        viewModelScope.launch {
            data class MoveOutcome(
                val targetName: String,
                val insertedCount: Int,
                val mergedDuplicatesCount: Int
            )

            val outcome = withContext(Dispatchers.IO) {
                val dao = db.glossaryDao()
                val sourceEntries = dao.getEntriesByPack(sourcePack.id).filter { it.id in entryIds }
                if (sourceEntries.isEmpty()) return@withContext null

                val otherPacks = dao.getAllPacksOnce().filter { it.id != sourcePack.id }
                val (targetPackId, targetPackName) = if (targetExistingPackId != null) {
                    val found = otherPacks.firstOrNull { it.id == targetExistingPackId }
                        ?: return@withContext null
                    found.id to found.name
                } else {
                    val cleanName = newPackName.trim()
                    if (cleanName.isBlank()) return@withContext null
                    val existingSame = otherPacks.firstOrNull { it.name.trim().equals(cleanName, ignoreCase = true) }
                    if (existingSame != null) {
                        existingSame.id to existingSame.name
                    } else {
                        val newId = dao.insertPack(
                            GlossaryPackEntity(
                                name = cleanName,
                                description = newPackDescription.trim(),
                                isActive = true
                            )
                        )
                        newId to cleanName
                    }
                }

                val existingTargetTerms = dao.getEntriesByPack(targetPackId).map { it.toDomain() }
                val movingTerms = sourceEntries.map { it.toDomain() }
                val mergePlan = GlossaryPackClassifier.planDeduplicatedMerge(existingTargetTerms, movingTerms)

                mergePlan.updatedExistingTerms.forEach { term ->
                    dao.insertEntry(GlossaryEntryEntity.fromDomain(targetPackId, term))
                }
                if (mergePlan.newTermsToInsert.isNotEmpty()) {
                    dao.insertEntries(
                        mergePlan.newTermsToInsert.map { GlossaryEntryEntity.fromDomain(targetPackId, it) }
                    )
                }

                sourceEntries.map { it.id }.chunked(500).forEach { chunk ->
                    dao.deleteEntriesByIds(chunk)
                }

                MoveOutcome(
                    targetName = targetPackName,
                    insertedCount = mergePlan.newTermsToInsert.size,
                    mergedDuplicatesCount = mergePlan.mergedDuplicateCount
                )
            }

            if (outcome != null) {
                val msg = buildString {
                    append("已移动至「${outcome.targetName}」：新增 ${outcome.insertedCount} 词")
                    if (outcome.mergedDuplicatesCount > 0) {
                        append("，合并重复 ${outcome.mergedDuplicatesCount} 词")
                    }
                }
                postToast(msg)
                onDone()
            } else {
                postToast("未找到可移动的词条或目标词库")
            }
        }
    }

    fun deleteGlossaryEntries(entryIds: Set<Long>, onDone: () -> Unit = {}) {
        if (entryIds.isEmpty()) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                entryIds.toList().chunked(500).forEach { chunk ->
                    db.glossaryDao().deleteEntriesByIds(chunk)
                }
            }
            postToast("已删除 ${entryIds.size} 条术语")
            onDone()
        }
    }

    fun addOrUpdateGlossaryTerm(
        packId: Long,
        existingId: Long = 0L,
        canonicalTerm: String,
        translation: String,
        aliasesText: String,
        notes: String
    ) {
        if (canonicalTerm.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val aliases = aliasesText.split(',', '，', ';', '；', '、')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinct()
            val entry = GlossaryEntryEntity.fromDomain(
                packId = packId,
                term = GlossaryTerm(
                    id = existingId,
                    canonicalTerm = canonicalTerm,
                    translation = translation,
                    aliases = aliases,
                    notes = notes
                )
            )
            db.glossaryDao().insertEntry(entry)
            postToast("已保存术语：${canonicalTerm.trim()}")
        }
    }

    /**
     * Quick 1-tap add from transcript screen into the first active glossary pack.
     */
    fun quickAddTermToActiveGlossary(canonicalTerm: String, translation: String, misrecognizedAlias: String) {
        if (canonicalTerm.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            val activePacks = db.glossaryDao().getActivePacks()
            val targetPackId = activePacks.firstOrNull()?.id ?: db.glossaryDao().insertPack(
                GlossaryPackEntity(name = "默认课堂术语库", isActive = true)
            )
            val aliases = listOf(misrecognizedAlias.trim()).filter { it.isNotEmpty() && it != canonicalTerm.trim() }
            db.glossaryDao().insertEntry(
                GlossaryEntryEntity.fromDomain(
                    targetPackId,
                    GlossaryTerm(canonicalTerm = canonicalTerm.trim(), translation = translation.trim(), aliases = aliases)
                )
            )
            postToast("已加入术语库：${canonicalTerm.trim()}")
        }
    }

    fun deleteGlossaryEntry(entry: GlossaryEntryEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            db.glossaryDao().deleteEntry(entry)
        }
    }

    fun importGlossaryFromUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val fileName = resolveFileName(uri) ?: "imported_glossary.txt"
                val bytes = app.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    ?: throw IllegalStateException("无法读取文件")
                val text = GlossaryImporter.decodeBytesSmart(bytes)
                val baseName = fileName.substringBeforeLast('.')
                val imported = GlossaryImporter.parseByFileName(fileName, text, baseName)
                require(imported.terms.isNotEmpty()) { "文件中未解析到有效术语" }

                val packId = db.glossaryDao().insertPack(
                    GlossaryPackEntity(
                        name = imported.name.ifBlank { baseName },
                        description = imported.description,
                        isActive = true
                    )
                )
                db.glossaryDao().insertEntries(
                    imported.terms.map { GlossaryEntryEntity.fromDomain(packId, it) }
                )
                postToast("成功导入「${imported.name}」，共 ${imported.terms.size} 条术语")
            }.onFailure { err ->
                postToast("导入失败：${err.message}")
            }
        }
    }

    fun exportGlossaryPack(pack: GlossaryPackEntity, format: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val terms = db.glossaryDao().getEntriesByPack(pack.id).map { it.toDomain() }
            val exportsDir = File(app.filesDir, "exports").apply { mkdirs() }
            val safeName = pack.name.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").take(32)
            val (ext, mime, content) = if (format == "csv") {
                Triple("csv", "text/csv", GlossaryImporter.exportCsv(terms))
            } else {
                Triple(
                    "json",
                    "application/json",
                    GlossaryImporter.exportJson(GlossaryPackExport(pack.name, pack.description, terms))
                )
            }
            val file = File(exportsDir, "glossary_${safeName}.$ext")
            file.writeText(content, Charsets.UTF_8)
            shareFile(file, mime, "分享术语库 (${pack.name})")
        }
    }

    // --- Settings & Model Manager ---

    fun applyAcousticPreset(preset: AcousticPreset) {
        viewModelScope.launch {
            settingsRepo.applyAcousticPreset(preset)
            coordinator.updateLiveDspConfig(preset.config)
            postToast("已切换声学模式：${preset.displayName}")
        }
    }

    fun updateDspConfig(dsp: FarFieldDspConfig) {
        viewModelScope.launch {
            settingsRepo.updateDspConfig(dsp)
            coordinator.updateLiveDspConfig(dsp)
        }
    }

    fun updateAsrLanguage(mode: AsrLanguageMode) {
        viewModelScope.launch { settingsRepo.updateAsrLanguage(mode) }
    }

    fun updateAsrThreads(threads: Int) {
        viewModelScope.launch { settingsRepo.updateAsrThreads(threads) }
    }

    fun updateTranslationDirection(direction: TranslationDirection) {
        viewModelScope.launch { settingsRepo.updateTranslationDirection(direction) }
    }

    fun updatePinyinFix(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updatePinyinFix(enabled) }
    }

    fun updateFluencyCleanup(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateFluencyCleanup(enabled) }
    }

    fun updateLargeFont(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateLargeFont(enabled) }
    }

    fun updatePinAcousticBar(pinned: Boolean) {
        viewModelScope.launch { settingsRepo.updatePinAcousticBar(pinned) }
    }

    fun updateAutoLiveGlossary(enabled: Boolean) {
        viewModelScope.launch { settingsRepo.updateAutoLiveGlossary(enabled) }
    }

    fun updateMirrorSettings(useDomestic: Boolean, customBase: String) {
        viewModelScope.launch { settingsRepo.updateMirrorSettings(useDomestic, customBase) }
    }

    fun updateLlmConfig(config: LlmApiConfig) {
        viewModelScope.launch {
            settingsRepo.updateLlmConfig(config)
            postToast("API 配置已保存")
        }
    }

    fun updateLiveOnlineTranslation(enabled: Boolean) {
        viewModelScope.launch {
            val current = settings.value.llmConfig
            settingsRepo.updateLlmConfig(current.copy(enableLiveOnlineTranslation = enabled))
        }
    }

    fun testLlmConnection(config: LlmApiConfig, onResult: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            val res = llmClient.testConnection(config)
            res.fold(
                onSuccess = { reply -> onResult(true, "连接成功！模型返回: $reply") },
                onFailure = { err -> onResult(false, err.message ?: "连接失败") }
            )
        }
    }

    fun selectActiveAsrModel(descriptor: ModelDescriptor) {
        if (!descriptor.type.isAsrModel || !modelManager.isInstalled(descriptor)) return
        viewModelScope.launch {
            settingsRepo.updateActiveAsrModelId(descriptor.id)
            postToast("已切换当前离线识别模型：${descriptor.displayName}")
        }
    }

    fun probeMirrorLatencies() {
        if (_isProbingMirrors.value) return
        viewModelScope.launch {
            _isProbingMirrors.value = true
            try {
                val s = settings.value
                val results = modelManager.probeMirrorLatencies(
                    useDomesticMirror = s.useDomesticMirror,
                    customMirrorBase = s.customMirrorBase
                )
                _mirrorProbeResults.value = results
                val fastest = results.firstOrNull { it.reachable }
                if (fastest != null) {
                    postToast("测速完成：最快镜像 ${fastest.candidate.mirror.label} (${fastest.latencyMs}ms)")
                } else {
                    postToast("当前网络暂不可达各镜像源，请检查网络或使用「本地导入」")
                }
            } finally {
                _isProbingMirrors.value = false
            }
        }
    }

    fun downloadModel(descriptor: ModelDescriptor) {
        viewModelScope.launch {
            val s = settings.value
            val hadActiveAsr = modelManager.resolveActiveAsrModel(s.activeAsrModelId) != null
            val res = modelManager.downloadModel(
                descriptor = descriptor,
                useDomesticMirror = s.useDomesticMirror,
                customMirrorBase = s.customMirrorBase
            )
            if (res.isSuccess) {
                if (descriptor.type.isAsrModel && !hadActiveAsr) {
                    settingsRepo.updateActiveAsrModelId(descriptor.id)
                }
                postToast("${descriptor.displayName} 下载完成")
            }
        }
    }

    fun importLocalModel(descriptor: ModelDescriptor, uri: Uri) {
        viewModelScope.launch {
            val s = settings.value
            val hadActiveAsr = modelManager.resolveActiveAsrModel(s.activeAsrModelId) != null
            val name = resolveFileName(uri) ?: "model.onnx"
            val res = modelManager.importLocalModel(descriptor, uri, name)
            if (res.isSuccess) {
                if (descriptor.type.isAsrModel && !hadActiveAsr) {
                    settingsRepo.updateActiveAsrModelId(descriptor.id)
                }
                postToast("已导入 ${descriptor.displayName}")
            }
        }
    }

    fun deleteModel(descriptor: ModelDescriptor) {
        modelManager.deleteModel(descriptor)
        if (descriptor.id == settings.value.activeAsrModelId) {
            val fallback = modelManager.resolveActiveAsrModel("")
            if (fallback != null) {
                viewModelScope.launch { settingsRepo.updateActiveAsrModelId(fallback.id) }
            }
        }
        postToast(if (descriptor.bundledAssetPath != null) "已恢复内置模型：${descriptor.displayName}" else "已移除 ${descriptor.displayName}")
    }

    private fun resolveFileName(uri: Uri): String? {
        return app.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
        } ?: uri.lastPathSegment
    }

    private suspend fun shareFile(file: File, mime: String, chooserTitle: String) {
        withContext(Dispatchers.Main) {
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, chooserTitle).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            app.startActivity(chooser)
        }
    }
}
