package com.phy4l.tcfy.ui.glossary

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.DriveFileMove
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.phy4l.tcfy.ai.ConfirmedBucketAction
import com.phy4l.tcfy.ai.GlossarySplitPlan
import com.phy4l.tcfy.data.db.GlossaryEntryEntity
import com.phy4l.tcfy.data.db.GlossaryPackEntity
import com.phy4l.tcfy.ui.TcfyViewModel

@Composable
fun GlossaryScreen(viewModel: TcfyViewModel) {
    val packs by viewModel.glossaryPacks.collectAsState()
    var selectedPackId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showCreatePackDialog by remember { mutableStateOf(false) }

    val importPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importGlossaryFromUri(uri)
        }
    }

    val currentPack = selectedPackId?.let { id -> packs.firstOrNull { it.id == id } }
    if (currentPack != null) {
        BackHandler {
            selectedPackId = null
        }
        PackTermsDetailView(
            pack = currentPack,
            viewModel = viewModel,
            onBack = { selectedPackId = null }
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Text(
            text = "专业术语词库",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "开启对应课程的术语库后，离线转写与课后 AI 精修均会自动纠正易错词并保持统一译名。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(10.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { showCreatePackDialog = true },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("新建词库", maxLines = 1, softWrap = false)
            }
            OutlinedButton(
                onClick = { importPicker.launch(arrayOf("*/*")) },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("导入词库", maxLines = 1, softWrap = false)
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        LazyColumn(
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(packs, key = { it.id }) { pack ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { selectedPackId = pack.id },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = pack.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (pack.description.isNotBlank()) {
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = pack.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = if (pack.name.startsWith("AI现场")) {
                                    "AI 自动建库 · 点进可按领域拆分归类或移动词条"
                                } else {
                                    "点击查看 / 编辑 / 长按多选移动词条"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        IconButton(onClick = { viewModel.exportGlossaryPack(pack, "json") }) {
                            Icon(Icons.Default.Share, contentDescription = "分享词库")
                        }
                        Switch(
                            checked = pack.isActive,
                            onCheckedChange = { viewModel.togglePackActive(pack) }
                        )
                    }
                }
            }
        }
    }

    if (showCreatePackDialog) {
        var name by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreatePackDialog = false },
            title = { Text("新建课程术语库") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("课程名称（如 分子生物学 / 量子物理）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = desc,
                        onValueChange = { desc = it },
                        label = { Text("简介（可选）") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.createGlossaryPack(name, desc)
                        showCreatePackDialog = false
                    },
                    enabled = name.isNotBlank()
                ) { Text("创建") }
            },
            dismissButton = {
                TextButton(onClick = { showCreatePackDialog = false }) { Text("取消") }
            }
        )
    }
}

private data class BucketDraftState(
    val included: Boolean,
    val useExisting: Boolean,
    val selectedExistingPackId: Long?,
    val newPackName: String,
    val newPackDescription: String
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PackTermsDetailView(
    pack: GlossaryPackEntity,
    viewModel: TcfyViewModel,
    onBack: () -> Unit
) {
    val entries by viewModel.observeEntriesForPack(pack.id).collectAsState(initial = emptyList())
    val allPacks by viewModel.glossaryPacks.collectAsState()
    val otherPacks = remember(allPacks, pack.id) { allPacks.filter { it.id != pack.id } }

    var editingEntry by remember { mutableStateOf<GlossaryEntryEntity?>(null) }
    var showAddDialog by remember { mutableStateOf(false) }
    var showRenamePackDialog by remember { mutableStateOf(false) }
    var showDeletePackDialog by remember { mutableStateOf(false) }
    var isClassifying by remember { mutableStateOf(false) }
    var splitPlan by remember { mutableStateOf<GlossarySplitPlan?>(null) }

    // Multi-select state for moving / deleting entries
    var selectionModeActive by remember { mutableStateOf(false) }
    var selectedEntryIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var pendingMoveEntryIds by remember { mutableStateOf<Set<Long>?>(null) }
    var showBatchDeleteConfirm by remember { mutableStateOf(false) }

    // Prune stale IDs if entries change underneath
    LaunchedEffect(entries) {
        val validIds = entries.map { it.id }.toSet()
        val pruned = selectedEntryIds.intersect(validIds)
        if (pruned != selectedEntryIds) {
            selectedEntryIds = pruned
        }
        if (entries.isEmpty()) {
            selectionModeActive = false
        }
    }

    // Back key exits multi-select mode first before leaving the pack detail screen
    BackHandler(enabled = selectionModeActive) {
        selectionModeActive = false
        selectedEntryIds = emptySet()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        if (selectionModeActive) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.primaryContainer
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = {
                        selectionModeActive = false
                        selectedEntryIds = emptySet()
                    }) {
                        Icon(Icons.Default.Close, contentDescription = "退出多选")
                    }
                    Text(
                        text = "已选 ${selectedEntryIds.size}/${entries.size}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f)
                    )
                    val allSelected = entries.isNotEmpty() && selectedEntryIds.size == entries.size
                    TextButton(
                        onClick = {
                            selectedEntryIds = if (allSelected) emptySet() else entries.map { it.id }.toSet()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(if (allSelected) "全不选" else "全选", maxLines = 1, softWrap = false)
                    }
                    Button(
                        onClick = { pendingMoveEntryIds = selectedEntryIds },
                        enabled = selectedEntryIds.isNotEmpty(),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.DriveFileMove,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("移动", maxLines = 1, softWrap = false)
                    }
                    IconButton(
                        onClick = { showBatchDeleteConfirm = true },
                        enabled = selectedEntryIds.isNotEmpty()
                    ) {
                        Icon(Icons.Default.DeleteOutline, contentDescription = "批量删除")
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        pack.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        "共 ${entries.size} 条术语 · 长按词条可多选移动",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(onClick = { showRenamePackDialog = true }) {
                    Icon(Icons.Default.Edit, contentDescription = "重命名词库")
                }
                IconButton(onClick = { viewModel.exportGlossaryPack(pack, "csv") }) {
                    Icon(Icons.Default.Share, contentDescription = "导出 CSV")
                }
                IconButton(onClick = { showDeletePackDialog = true }) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = "删除词库")
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Button(
                    onClick = { showAddDialog = true },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("添加术语", maxLines = 1, softWrap = false)
                }
                OutlinedButton(
                    onClick = {
                        isClassifying = true
                        viewModel.suggestGlossarySplitClassification(pack) { plan ->
                            isClassifying = false
                            splitPlan = plan
                        }
                    },
                    enabled = !isClassifying && entries.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (isClassifying) "分析中..." else "智能归类", maxLines = 1, softWrap = false)
                }
                OutlinedButton(
                    onClick = { selectionModeActive = true },
                    enabled = entries.isNotEmpty(),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp)
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.DriveFileMove,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("移动", maxLines = 1, softWrap = false)
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))

        LazyColumn(
            contentPadding = PaddingValues(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(entries, key = { it.id }) { entry ->
                val domain = entry.toDomain()
                val isSelected = entry.id in selectedEntryIds
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .combinedClickable(
                            onClick = {
                                if (selectionModeActive) {
                                    selectedEntryIds = if (isSelected) {
                                        selectedEntryIds - entry.id
                                    } else {
                                        selectedEntryIds + entry.id
                                    }
                                } else {
                                    editingEntry = entry
                                }
                            },
                            onLongClick = {
                                selectionModeActive = true
                                selectedEntryIds = selectedEntryIds + entry.id
                            }
                        ),
                    colors = CardDefaults.cardColors(
                        containerColor = if (selectionModeActive && isSelected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
                        } else {
                            MaterialTheme.colorScheme.surface
                        }
                    )
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (selectionModeActive) {
                            Checkbox(
                                checked = isSelected,
                                onCheckedChange = { checked ->
                                    selectedEntryIds = if (checked) {
                                        selectedEntryIds + entry.id
                                    } else {
                                        selectedEntryIds - entry.id
                                    }
                                }
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = buildString {
                                    append(domain.canonicalTerm)
                                    if (domain.translation.isNotBlank()) append("  →  ${domain.translation}")
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (domain.aliases.isNotEmpty()) {
                                Text(
                                    text = "易错/同音映射：${domain.aliases.joinToString("、")}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (domain.notes.isNotBlank()) {
                                Text(
                                    text = domain.notes,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (!selectionModeActive) {
                            IconButton(onClick = { viewModel.deleteGlossaryEntry(entry) }) {
                                Icon(Icons.Default.DeleteOutline, contentDescription = "删除词条")
                            }
                        }
                    }
                }
            }
        }
    }

    if (showRenamePackDialog) {
        var newName by remember(pack) { mutableStateOf(pack.name) }
        var newDesc by remember(pack) { mutableStateOf(pack.description) }
        AlertDialog(
            onDismissRequest = { showRenamePackDialog = false },
            title = { Text("修改词库名称与说明") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("词库名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newDesc,
                        onValueChange = { newDesc = it },
                        label = { Text("词库说明（可选）") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.updateGlossaryPackInfo(pack, newName, newDesc)
                        showRenamePackDialog = false
                    },
                    enabled = newName.isNotBlank()
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showRenamePackDialog = false }) { Text("取消") }
            }
        )
    }

    if (showAddDialog || editingEntry != null) {
        val initDomain = editingEntry?.toDomain()
        var term by remember(editingEntry) { mutableStateOf(initDomain?.canonicalTerm.orEmpty()) }
        var trans by remember(editingEntry) { mutableStateOf(initDomain?.translation.orEmpty()) }
        var aliases by remember(editingEntry) { mutableStateOf(initDomain?.aliases?.joinToString(", ").orEmpty()) }
        var notes by remember(editingEntry) { mutableStateOf(initDomain?.notes.orEmpty()) }

        AlertDialog(
            onDismissRequest = {
                showAddDialog = false
                editingEntry = null
            },
            title = { Text(if (editingEntry == null) "添加专业术语" else "编辑术语") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = term,
                        onValueChange = { term = it },
                        label = { Text("标准术语（英文或中文）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = trans,
                        onValueChange = { trans = it },
                        label = { Text("首选译名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = aliases,
                        onValueChange = { aliases = it },
                        label = { Text("易错词/同音词（逗号分隔）") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text("简短说明（供 AI 理解上下文）") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth()
                    )
                    val currentEditing = editingEntry
                    if (currentEditing != null) {
                        OutlinedButton(
                            onClick = {
                                editingEntry = null
                                pendingMoveEntryIds = setOf(currentEditing.id)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.DriveFileMove,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("移动该词条到其他术语库")
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.addOrUpdateGlossaryTerm(
                            packId = pack.id,
                            existingId = editingEntry?.id ?: 0L,
                            canonicalTerm = term,
                            translation = trans,
                            aliasesText = aliases,
                            notes = notes
                        )
                        showAddDialog = false
                        editingEntry = null
                    },
                    enabled = term.isNotBlank()
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showAddDialog = false
                    editingEntry = null
                }) { Text("取消") }
            }
        )
    }

    pendingMoveEntryIds?.let { moveIds ->
        MoveEntriesDialog(
            entryCount = moveIds.size,
            otherPacks = otherPacks,
            onDismiss = { pendingMoveEntryIds = null },
            onConfirm = { targetPackId, newPackName, newPackDesc ->
                pendingMoveEntryIds = null
                viewModel.moveGlossaryEntries(
                    sourcePack = pack,
                    entryIds = moveIds,
                    targetExistingPackId = targetPackId,
                    newPackName = newPackName,
                    newPackDescription = newPackDesc,
                    onDone = {
                        selectionModeActive = false
                        selectedEntryIds = emptySet()
                    }
                )
            }
        )
    }

    if (showBatchDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showBatchDeleteConfirm = false },
            title = { Text("删除选中的 ${selectedEntryIds.size} 条术语？") },
            text = { Text("删除后无法撤销。") },
            confirmButton = {
                TextButton(onClick = {
                    val toDelete = selectedEntryIds
                    showBatchDeleteConfirm = false
                    viewModel.deleteGlossaryEntries(toDelete) {
                        selectionModeActive = false
                        selectedEntryIds = emptySet()
                    }
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showBatchDeleteConfirm = false }) { Text("取消") }
            }
        )
    }

    splitPlan?.let { plan ->
        SplitClassificationDialog(
            sourcePack = pack,
            plan = plan,
            otherPacks = otherPacks,
            onDismiss = { splitPlan = null },
            onConfirm = { actions, deleteSourceIfEmpty ->
                splitPlan = null
                viewModel.applyGlossarySplitPlan(
                    sourcePack = pack,
                    actions = actions,
                    deleteSourceIfEmpty = deleteSourceIfEmpty,
                    onDone = { sourceDeleted ->
                        if (sourceDeleted) onBack()
                    }
                )
            }
        )
    }

    if (showDeletePackDialog) {
        AlertDialog(
            onDismissRequest = { showDeletePackDialog = false },
            title = { Text("删除术语库「${pack.name}」？") },
            text = { Text("词库下的所有术语条目将被一并删除。") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteGlossaryPack(pack)
                    showDeletePackDialog = false
                    onBack()
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeletePackDialog = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun MoveEntriesDialog(
    entryCount: Int,
    otherPacks: List<GlossaryPackEntity>,
    onDismiss: () -> Unit,
    onConfirm: (targetExistingPackId: Long?, newPackName: String, newPackDesc: String) -> Unit
) {
    val hasOtherPacks = otherPacks.isNotEmpty()
    var moveToExisting by remember(hasOtherPacks) { mutableStateOf(hasOtherPacks) }
    var selectedTargetId by remember(otherPacks) { mutableStateOf(otherPacks.firstOrNull()?.id) }
    var newPackName by remember { mutableStateOf("") }
    var newPackDesc by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("移动 $entryCount 条术语") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "目标词库中若已存在相同术语，将自动合并译名与易错别名。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (hasOtherPacks) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { moveToExisting = true },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = moveToExisting, onClick = { moveToExisting = true })
                        Text("移动到已有术语库", style = MaterialTheme.typography.bodyMedium)
                    }
                    if (moveToExisting) {
                        otherPacks.forEach { target ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 20.dp)
                                    .clickable { selectedTargetId = target.id },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selectedTargetId == target.id,
                                    onClick = { selectedTargetId = target.id }
                                )
                                Text(
                                    text = target.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { moveToExisting = false },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = !moveToExisting, onClick = { moveToExisting = false })
                    Text("新建术语库并移入", style = MaterialTheme.typography.bodyMedium)
                }

                if (!moveToExisting) {
                    OutlinedTextField(
                        value = newPackName,
                        onValueChange = { newPackName = it },
                        label = { Text("新词库名称（建后可随时修改）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = newPackDesc,
                        onValueChange = { newPackDesc = it },
                        label = { Text("词库说明（可选）") },
                        maxLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (moveToExisting && selectedTargetId != null) {
                        onConfirm(selectedTargetId, "", "")
                    } else {
                        onConfirm(null, newPackName, newPackDesc)
                    }
                },
                enabled = if (moveToExisting) selectedTargetId != null else newPackName.isNotBlank()
            ) { Text("确认移动") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun SplitClassificationDialog(
    sourcePack: GlossaryPackEntity,
    plan: GlossarySplitPlan,
    otherPacks: List<GlossaryPackEntity>,
    onDismiss: () -> Unit,
    onConfirm: (actions: List<ConfirmedBucketAction>, deleteSourceIfEmpty: Boolean) -> Unit
) {
    val hasOtherPacks = otherPacks.isNotEmpty()
    val drafts = remember(plan, otherPacks) {
        mutableStateMapOf<String, BucketDraftState>().apply {
            plan.buckets.forEach { b ->
                val defaultUseExisting = hasOtherPacks && b.recommendedExistingPackId != null
                put(
                    b.bucketKey,
                    BucketDraftState(
                        included = true,
                        useExisting = defaultUseExisting,
                        selectedExistingPackId = b.recommendedExistingPackId ?: otherPacks.firstOrNull()?.id,
                        newPackName = b.suggestedNewPackName,
                        newPackDescription = b.suggestedNewDescription
                    )
                )
            }
        }
    }
    var deleteSourceIfEmpty by remember(sourcePack.name) {
        mutableStateOf(sourcePack.name.startsWith("AI现场"))
    }

    val activeDraftPairs = plan.buckets.mapNotNull { b ->
        val d = drafts[b.bucketKey] ?: return@mapNotNull null
        if (d.included) b to d else null
    }
    val canConfirm = activeDraftPairs.isNotEmpty() && activeDraftPairs.all { (_, d) ->
        if (d.useExisting) d.selectedExistingPackId != null else d.newPackName.isNotBlank()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("智能分领域归类确认") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = plan.summaryReason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "将拆分为 ${plan.buckets.size} 个领域分组：匹配已有词库的条目会自动移入并合并重复词条，新领域会新建词库（名称可在此修改，建后也可随时重命名）。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                plan.buckets.forEach { bucket ->
                    val draft = drafts[bucket.bucketKey] ?: return@forEach
                    var dropdownExpanded by remember(bucket.bucketKey) { mutableStateOf(false) }

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        )
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = draft.included,
                                    onCheckedChange = { checked ->
                                        drafts[bucket.bucketKey] = draft.copy(included = checked)
                                    }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (draft.useExisting) {
                                            val targetName = otherPacks.firstOrNull { it.id == draft.selectedExistingPackId }?.name
                                                ?: bucket.recommendedExistingPackName ?: "已有词库"
                                            "并入：$targetName"
                                        } else {
                                            "新建：${draft.newPackName.ifBlank { "未命名词库" }}"
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${bucket.terms.size} 条术语 · ${bucket.reason}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            val previewTerms = bucket.terms.take(10).joinToString("、") { it.canonicalTerm }
                            val suffix = if (bucket.terms.size > 10) " 等共 ${bucket.terms.size} 词" else ""
                            Text(
                                text = "词条：$previewTerms$suffix",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )

                            if (draft.included) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    if (hasOtherPacks) {
                                        FilterChip(
                                            selected = draft.useExisting,
                                            onClick = {
                                                drafts[bucket.bucketKey] = draft.copy(
                                                    useExisting = true,
                                                    selectedExistingPackId = draft.selectedExistingPackId
                                                        ?: otherPacks.firstOrNull()?.id
                                                )
                                            },
                                            label = { Text("并入已有词库", maxLines = 1) }
                                        )
                                    }
                                    FilterChip(
                                        selected = !draft.useExisting,
                                        onClick = {
                                            drafts[bucket.bucketKey] = draft.copy(useExisting = false)
                                        },
                                        label = { Text("新建词库", maxLines = 1) }
                                    )
                                }

                                if (draft.useExisting && hasOtherPacks) {
                                    val selectedPack = otherPacks.firstOrNull { it.id == draft.selectedExistingPackId }
                                    Box(modifier = Modifier.fillMaxWidth()) {
                                        OutlinedButton(
                                            onClick = { dropdownExpanded = true },
                                            modifier = Modifier.fillMaxWidth(),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                                        ) {
                                            Text(
                                                text = selectedPack?.let { p ->
                                                    if (p.id == bucket.recommendedExistingPackId) "${p.name}（推荐）" else p.name
                                                } ?: "选择目标已有词库",
                                                modifier = Modifier.weight(1f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Icon(Icons.Default.ArrowDropDown, contentDescription = null)
                                        }
                                        DropdownMenu(
                                            expanded = dropdownExpanded,
                                            onDismissRequest = { dropdownExpanded = false }
                                        ) {
                                            otherPacks.forEach { target ->
                                                val isRecommended = target.id == bucket.recommendedExistingPackId
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(
                                                            text = if (isRecommended) "${target.name}（推荐）" else target.name,
                                                            fontWeight = if (isRecommended) FontWeight.SemiBold else FontWeight.Normal
                                                        )
                                                    },
                                                    onClick = {
                                                        drafts[bucket.bucketKey] = draft.copy(selectedExistingPackId = target.id)
                                                        dropdownExpanded = false
                                                    }
                                                )
                                            }
                                        }
                                    }
                                } else {
                                    OutlinedTextField(
                                        value = draft.newPackName,
                                        onValueChange = { next ->
                                            drafts[bucket.bucketKey] = draft.copy(newPackName = next)
                                        },
                                        label = { Text("新词库名称（建后可再修改）") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { deleteSourceIfEmpty = !deleteSourceIfEmpty },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = deleteSourceIfEmpty,
                        onCheckedChange = { deleteSourceIfEmpty = it }
                    )
                    Text(
                        text = "词条全部移出后删除空的原词库「${sourcePack.name}」",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val actions = activeDraftPairs.map { (bucket, draft) ->
                        ConfirmedBucketAction(
                            terms = bucket.terms,
                            targetExistingPackId = if (draft.useExisting) draft.selectedExistingPackId else null,
                            newPackName = draft.newPackName.trim(),
                            newPackDescription = draft.newPackDescription.trim()
                        )
                    }
                    onConfirm(actions, deleteSourceIfEmpty)
                },
                enabled = canConfirm
            ) {
                Text("确认执行归类")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
