package com.phy4l.tcfy.ai

import com.phy4l.tcfy.data.prefs.LlmApiConfig
import com.phy4l.tcfy.glossary.GlossaryTerm
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

data class GlossaryPackSummary(
    val id: Long,
    val name: String,
    val description: String = "",
    val sampleTerms: List<String> = emptyList()
)

/**
 * One discipline/domain group produced by splitting a glossary pack's terms.
 * A bucket either targets an existing pack ([recommendedExistingPackId] != null)
 * or proposes creating a new pack ([suggestedNewPackName]).
 */
data class GlossaryCategoryBucket(
    val bucketKey: String,
    val recommendedExistingPackId: Long?,
    val recommendedExistingPackName: String?,
    val suggestedNewPackName: String,
    val suggestedNewDescription: String,
    val terms: List<GlossaryTerm>,
    val reason: String
)

/**
 * Multi-domain split classification plan for a glossary pack.
 */
data class GlossarySplitPlan(
    val buckets: List<GlossaryCategoryBucket>,
    val summaryReason: String,
    val usedLlm: Boolean
)

/**
 * User-confirmed execution action for a single bucket in [GlossarySplitPlan].
 */
data class ConfirmedBucketAction(
    val terms: List<GlossaryTerm>,
    val targetExistingPackId: Long?,
    val newPackName: String = "",
    val newPackDescription: String = ""
)

data class GlossaryMergePlan(
    val updatedExistingTerms: List<GlossaryTerm>,
    val newTermsToInsert: List<GlossaryTerm>,
    val mergedDuplicateCount: Int,
    val skippedExactDuplicates: Int
)

@Serializable
private data class SplitClassifyGroupDto(
    @SerialName("existing_pack_id") val existingPackId: Long? = null,
    @SerialName("category_name") val categoryName: String = "",
    val description: String = "",
    val reason: String = "",
    @SerialName("term_indices") val termIndices: List<Int> = emptyList()
)

@Serializable
private data class SplitClassifyLlmResponse(
    val summary: String = "",
    val groups: List<SplitClassifyGroupDto> = emptyList()
)

private data class OfflineDomainProfile(
    val packName: String,
    val description: String,
    val existingPackHints: List<String>,
    val keywords: List<String>
)

/**
 * Pure JVM multi-domain classifier & deduplicating merger for glossary packs.
 *
 * Splits a mixed-discipline pack (e.g. an AI live glossary containing quantum physics,
 * computational biology, chemistry, and AI terms) into one or more domain buckets, mapping
 * each bucket to an existing subject pack or a brand-new pack while always merging duplicate
 * terms cleanly.
 */
class GlossaryPackClassifier(
    private val llmClient: OpenAiCompatibleClient
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun suggestSplitClassification(
        sourcePackName: String,
        sourceDescription: String,
        sourceTerms: List<GlossaryTerm>,
        existingTargetPacks: List<GlossaryPackSummary>,
        llmConfig: LlmApiConfig,
        timeoutSeconds: Long = 25L
    ): GlossarySplitPlan {
        if (sourceTerms.isEmpty()) {
            return GlossarySplitPlan(
                buckets = emptyList(),
                summaryReason = "当前词库为空，无需归类",
                usedLlm = false
            )
        }
        val fallback = classifySplitOffline(sourcePackName, sourceDescription, sourceTerms, existingTargetPacks)
        if (!llmConfig.isConfigured) {
            return fallback
        }

        val existingBlock = if (existingTargetPacks.isEmpty()) {
            "（当前尚无其他已有词库）"
        } else {
            existingTargetPacks.joinToString("\n") { p ->
                val sample = p.sampleTerms.take(12).joinToString("、")
                "- id=${p.id} | 名称=${p.name} | 说明=${p.description.take(40)} | 示例词=$sample"
            }
        }

        val maxPromptTerms = 120
        val indexedTerms = sourceTerms.take(maxPromptTerms)
        val sourceTermBlock = indexedTerms.mapIndexed { idx, t ->
            val transPart = if (t.translation.isNotBlank()) "（${t.translation}）" else ""
            "$idx: ${t.canonicalTerm}$transPart"
        }.joinToString("\n")

        val systemPrompt = """
你是高校跨学科术语库智能分领域归类助手。
请分析【待分类词条】中的每一条术语，按学科领域将它们拆分归类为 1 个或多个分组：
规则：
1. 若词库涵盖多个领域（例如同时包含量子物理、生物学、化学、计算机与人工智能等），必须按核心学科拆分成多个分组（groups）；若所有词条均属于同一学科，则只返回 1 个分组；
2. 每个分组需判断是否与【已有词库列表】中某个词库的学科高度一致：
   - 若高度一致，填入对应的数字 existing_pack_id；
   - 若属于新领域/暂无匹配已有词库，existing_pack_id 填 null，并给出简洁规范的 category_name（不超过 12 字，如「量子物理」「生物学」「计算机与人工智能」）；
3. term_indices 必须使用【待分类词条】中的整数序号，确保 0..${indexedTerms.lastIndex} 每个序号恰好出现一次，不遗漏、不重复；
4. 严格只输出 JSON 对象：
{
  "summary": "简短总体归类说明",
  "groups": [
    {
      "existing_pack_id": 数字或null,
      "category_name": "学科/领域名称",
      "description": "该分组术语简介（25字以内）",
      "reason": "归类理由",
      "term_indices": [0, 3]
    }
  ]
}
""".trimIndent()

        val userPrompt = buildString {
            appendLine("【原词库信息】")
            appendLine("名称：$sourcePackName")
            if (sourceDescription.isNotBlank()) appendLine("说明：$sourceDescription")
            appendLine()
            appendLine("【待分类词条】")
            appendLine(sourceTermBlock)
            appendLine()
            appendLine("【已有词库列表】")
            appendLine(existingBlock)
        }

        val reply = llmClient.chatCompletion(
            config = llmConfig,
            messages = listOf(
                ChatMessage("system", systemPrompt),
                ChatMessage("user", userPrompt)
            ),
            temperature = 0.15,
            timeoutSeconds = timeoutSeconds
        ).getOrNull() ?: return fallback

        val parsed = parseResponse(reply) ?: return fallback
        return buildPlanFromLlmResponse(
            parsed = parsed,
            sourcePackName = sourcePackName,
            sourceTerms = sourceTerms,
            existingTargetPacks = existingTargetPacks
        ) ?: fallback
    }

    private fun buildPlanFromLlmResponse(
        parsed: SplitClassifyLlmResponse,
        sourcePackName: String,
        sourceTerms: List<GlossaryTerm>,
        existingTargetPacks: List<GlossaryPackSummary>
    ): GlossarySplitPlan? {
        if (parsed.groups.isEmpty()) return null
        val packById = existingTargetPacks.associateBy { it.id }
        val assignedIndices = mutableSetOf<Int>()

        data class MutableBucket(
            val key: String,
            val existingPack: GlossaryPackSummary?,
            val categoryName: String,
            val description: String,
            val reason: String,
            val terms: MutableList<GlossaryTerm>
        )

        val bucketsByKey = LinkedHashMap<String, MutableBucket>()

        for (group in parsed.groups) {
            val validIndices = group.termIndices
                .filter { it in sourceTerms.indices && assignedIndices.add(it) }
            if (validIndices.isEmpty()) continue

            val matchedPack = group.existingPackId?.let { packById[it] }
            val cleanCategory = stripTemporaryPrefix(group.categoryName).ifBlank {
                matchedPack?.name ?: stripTemporaryPrefix(sourcePackName).ifBlank { "综合术语" }
            }.take(24)

            val bucketKey = if (matchedPack != null) {
                "existing:${matchedPack.id}"
            } else {
                "new:${cleanCategory.lowercase()}"
            }

            val existingBucket = bucketsByKey[bucketKey]
            val groupTerms = validIndices.map { sourceTerms[it] }
            if (existingBucket != null) {
                existingBucket.terms.addAll(groupTerms)
            } else {
                val defaultReason = if (matchedPack != null) {
                    "大模型判定属于已有词库「${matchedPack.name}」领域"
                } else {
                    "大模型建议新建「$cleanCategory」学科词库"
                }
                bucketsByKey[bucketKey] = MutableBucket(
                    key = bucketKey,
                    existingPack = matchedPack,
                    categoryName = cleanCategory,
                    description = group.description.trim().ifBlank {
                        "由「$sourcePackName」智能归类整理"
                    }.take(80),
                    reason = group.reason.trim().ifBlank { defaultReason },
                    terms = groupTerms.toMutableList()
                )
            }
        }

        if (bucketsByKey.isEmpty()) return null

        // Route any terms missed by LLM (or beyond prompt cap) via offline heuristic so zero terms are lost
        val unassignedTerms = sourceTerms.indices
            .filter { it !in assignedIndices }
            .map { sourceTerms[it] }
        if (unassignedTerms.isNotEmpty()) {
            val offlinePlan = classifySplitOffline(
                sourcePackName = sourcePackName,
                sourceDescription = "",
                sourceTerms = unassignedTerms,
                existingTargetPacks = existingTargetPacks
            )
            for (ob in offlinePlan.buckets) {
                val existingBucket = bucketsByKey[ob.bucketKey]
                if (existingBucket != null) {
                    existingBucket.terms.addAll(ob.terms)
                } else {
                    val matchedPack = ob.recommendedExistingPackId?.let { packById[it] }
                    bucketsByKey[ob.bucketKey] = MutableBucket(
                        key = ob.bucketKey,
                        existingPack = matchedPack,
                        categoryName = ob.suggestedNewPackName,
                        description = ob.suggestedNewDescription,
                        reason = ob.reason,
                        terms = ob.terms.toMutableList()
                    )
                }
            }
        }

        val finalBuckets = bucketsByKey.values.map { mb ->
            GlossaryCategoryBucket(
                bucketKey = mb.key,
                recommendedExistingPackId = mb.existingPack?.id,
                recommendedExistingPackName = mb.existingPack?.name,
                suggestedNewPackName = mb.categoryName,
                suggestedNewDescription = mb.description,
                terms = mb.terms.toList(),
                reason = mb.reason
            )
        }

        val summary = parsed.summary.trim().ifBlank {
            if (finalBuckets.size > 1) {
                "大模型已将 ${sourceTerms.size} 条术语按领域拆分为 ${finalBuckets.size} 个分类"
            } else {
                finalBuckets.first().reason
            }
        }

        return GlossarySplitPlan(
            buckets = finalBuckets,
            summaryReason = summary,
            usedLlm = true
        )
    }

    internal fun classifySplitOffline(
        sourcePackName: String,
        sourceDescription: String,
        sourceTerms: List<GlossaryTerm>,
        existingTargetPacks: List<GlossaryPackSummary>
    ): GlossarySplitPlan {
        if (sourceTerms.isEmpty()) {
            return GlossarySplitPlan(emptyList(), "当前词库为空", usedLlm = false)
        }
        val cleanDefaultName = stripTemporaryPrefix(sourcePackName).ifBlank { "自定义学科词库" }

        data class BucketAcc(
            val key: String,
            val existingPack: GlossaryPackSummary?,
            val categoryName: String,
            val description: String,
            val reason: String,
            val terms: MutableList<GlossaryTerm> = mutableListOf()
        )

        val buckets = LinkedHashMap<String, BucketAcc>()

        for (term in sourceTerms) {
            val termCorpus = buildString {
                append(term.canonicalTerm).append(' ')
                append(term.translation).append(' ')
                append(term.notes).append(' ')
                term.aliases.forEach { append(it).append(' ') }
            }.lowercase()

            // 1. Direct strong match against an existing pack's sample terms or name
            val directPack = findBestExistingPackForTerm(term, termCorpus, existingTargetPacks)

            // 2. Match built-in academic discipline profile
            val matchedProfile = findBestOfflineDomainProfile(termCorpus)

            val resolvedPack: GlossaryPackSummary?
            val categoryName: String
            val description: String
            val reason: String

            if (directPack != null) {
                resolvedPack = directPack
                categoryName = directPack.name
                description = directPack.description.ifBlank { "并入已有词库「${directPack.name}」" }
                reason = "与已有词库「${directPack.name}」中的术语高度匹配"
            } else if (matchedProfile != null) {
                val linkedExisting = findExistingPackForProfile(matchedProfile, existingTargetPacks)
                resolvedPack = linkedExisting
                categoryName = linkedExisting?.name ?: matchedProfile.packName
                description = linkedExisting?.description?.ifBlank { matchedProfile.description } ?: matchedProfile.description
                reason = if (linkedExisting != null) {
                    "离线领域识别为「${matchedProfile.packName}」，匹配到已有词库「${linkedExisting.name}」"
                } else {
                    "离线领域识别为「${matchedProfile.packName}」，建议新建独立词库"
                }
            } else {
                // Fallback: try matching source pack metadata against existing packs
                val packLevelExisting = findExistingPackBySourceName(cleanDefaultName, sourceDescription, existingTargetPacks)
                resolvedPack = packLevelExisting
                categoryName = packLevelExisting?.name ?: cleanDefaultName
                description = sourceDescription.ifBlank { "整理自「$sourcePackName」" }
                reason = if (packLevelExisting != null) {
                    "根据原词库主题匹配到已有词库「${packLevelExisting.name}」"
                } else {
                    "未识别到其他细分领域，保留归类至「$cleanDefaultName」"
                }
            }

            val key = if (resolvedPack != null) {
                "existing:${resolvedPack.id}"
            } else {
                "new:${categoryName.lowercase()}"
            }

            val acc = buckets.getOrPut(key) {
                BucketAcc(
                    key = key,
                    existingPack = resolvedPack,
                    categoryName = categoryName,
                    description = description,
                    reason = reason
                )
            }
            acc.terms.add(term)
        }

        val finalBuckets = buckets.values.map { acc ->
            GlossaryCategoryBucket(
                bucketKey = acc.key,
                recommendedExistingPackId = acc.existingPack?.id,
                recommendedExistingPackName = acc.existingPack?.name,
                suggestedNewPackName = acc.categoryName,
                suggestedNewDescription = acc.description,
                terms = acc.terms.toList(),
                reason = acc.reason
            )
        }

        val summary = if (finalBuckets.size > 1) {
            "离线关键词分析已将 ${sourceTerms.size} 条术语拆分为 ${finalBuckets.size} 个领域（配置大模型后可获得更精准语义拆分）"
        } else {
            finalBuckets.first().reason
        }

        return GlossarySplitPlan(
            buckets = finalBuckets,
            summaryReason = summary,
            usedLlm = false
        )
    }

    private fun findBestExistingPackForTerm(
        term: GlossaryTerm,
        termCorpus: String,
        existingTargetPacks: List<GlossaryPackSummary>
    ): GlossaryPackSummary? {
        val termCanon = term.canonicalTerm.trim().lowercase()
        val termTrans = term.translation.trim().lowercase()
        var bestPack: GlossaryPackSummary? = null
        var bestScore = 0

        for (target in existingTargetPacks) {
            var score = 0
            for (sample in target.sampleTerms) {
                val s = sample.trim().lowercase()
                if (s.length < 2) continue
                if (s == termCanon || (termTrans.isNotEmpty() && s == termTrans)) {
                    score += 8
                } else if (termCorpus.contains(s)) {
                    score += 4
                }
            }
            for (tok in extractMatchTokens(target.name)) {
                if (tok.length >= 2 && termCorpus.contains(tok)) {
                    score += 3
                }
            }
            if (score > bestScore) {
                bestScore = score
                bestPack = target
            }
        }
        return if (bestScore >= 4) bestPack else null
    }

    private fun findBestOfflineDomainProfile(termCorpus: String): OfflineDomainProfile? {
        var bestProfile: OfflineDomainProfile? = null
        var bestScore = 0
        for (profile in OFFLINE_DOMAIN_PROFILES) {
            var score = 0
            for (kw in profile.keywords) {
                if (termCorpus.contains(kw)) {
                    // Longer exact phrases (e.g. "自由基对", "分子动力学", "对映异构体") outweigh short stems
                    score += if (kw.length >= 4) 5 else if (kw.length == 3) 3 else 2
                }
            }
            if (score > bestScore) {
                bestScore = score
                bestProfile = profile
            }
        }
        return if (bestScore > 0) bestProfile else null
    }

    private fun findExistingPackForProfile(
        profile: OfflineDomainProfile,
        existingTargetPacks: List<GlossaryPackSummary>
    ): GlossaryPackSummary? {
        var bestPack: GlossaryPackSummary? = null
        var bestScore = 0
        for (pack in existingTargetPacks) {
            val packText = "${pack.name} ${pack.description}".lowercase()
            var score = 0
            for (hint in profile.existingPackHints) {
                if (packText.contains(hint)) {
                    score += if (pack.name.lowercase().contains(hint)) 5 else 2
                }
            }
            if (score > bestScore) {
                bestScore = score
                bestPack = pack
            }
        }
        return if (bestScore >= 4) bestPack else null
    }

    private fun findExistingPackBySourceName(
        cleanSourceName: String,
        sourceDescription: String,
        existingTargetPacks: List<GlossaryPackSummary>
    ): GlossaryPackSummary? {
        val corpus = "$cleanSourceName $sourceDescription".lowercase()
        var bestPack: GlossaryPackSummary? = null
        var bestScore = 0
        for (target in existingTargetPacks) {
            var score = 0
            for (tok in extractMatchTokens(target.name)) {
                if (tok.length >= 2 && corpus.contains(tok)) score += 4
            }
            if (score > bestScore) {
                bestScore = score
                bestPack = target
            }
        }
        return if (bestScore >= 4) bestPack else null
    }

    private fun parseResponse(raw: String): SplitClassifyLlmResponse? {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val s = cleaned.indexOf('{')
        val e = cleaned.lastIndexOf('}')
        if (s < 0 || e <= s) return null
        return runCatching { json.decodeFromString<SplitClassifyLlmResponse>(cleaned.substring(s, e + 1)) }.getOrNull()
    }

    companion object {
        private val OFFLINE_DOMAIN_PROFILES = listOf(
            OfflineDomainProfile(
                packName = "量子物理",
                description = "量子计算、量子态、量子力学与自旋物理术语",
                existingPackHints = listOf("量子", "理论物理", "物理"),
                keywords = listOf(
                    "量子计算机", "量子计算", "量子态", "量子力学", "量子纠缠", "自由基对",
                    "量子", "自旋", "波函数", "哈密顿", "薛定谔", "拉格朗日", "叠加态",
                    "光子", "费米子", "玻色子", "超导", "能级", "磁矩", "塞曼",
                    "quantum", "qubit", "radical pair", "spin", "hamiltonian", "lagrangian",
                    "wavefunction", "entanglement", "superposition", "photon", "eigenstate"
                )
            ),
            OfflineDomainProfile(
                packName = "生物学",
                description = "分子生物学、蛋白质结构、生态与计算生物学术语",
                existingPackHints = listOf("生物", "分子生物", "细胞", "遗传", "生命科学"),
                keywords = listOf(
                    "蛋白质折叠", "分子动力学", "鸟类迁徙", "鸟类", "迁徙", "转录因子",
                    "蛋白", "氨基酸", "半胱氨酸", "核酸", "基因", "转录", "翻译", "启动子",
                    "增强子", "操纵子", "端粒", "染色质", "核小体", "组蛋白", "细胞", "受体",
                    "代谢", "进化", "酶", "抗体", "多肽", "构象", "生物", "视隐花色素",
                    "protein", "folding", "molecular dynamics", "migration", "dna", "rna",
                    "gene", "promoter", "transcription", "enzyme", "cell", "peptide", "cysteine",
                    "telomerase", "chromatin", "biology", "cryptochrome"
                )
            ),
            OfflineDomainProfile(
                packName = "化学",
                description = "有机化学、立体化学、反应机理与分子结构术语",
                existingPackHints = listOf("化学", "有机化学", "物理化学", "生物化学"),
                keywords = listOf(
                    "对映异构体", "异构体", "立体化学", "手性", "配体", "催化", "共价键",
                    "氢键", "二硫键", "自由基", "氧化还原", "滴定", "分子轨道", "反应机理",
                    "络合物", "亲核", "亲电", "电负性", "酸碱", "化学",
                    "enantiomer", "chiral", "isomer", "catalyst", "ligand", "covalent",
                    "disulfide", "redox", "orbital", "chemistry", "stereochemistry"
                )
            ),
            OfflineDomainProfile(
                packName = "计算机与人工智能",
                description = "神经网络、深度学习、机器学习与计算机科学术语",
                existingPackHints = listOf("计算机", "人工智能", "机器学习", "深度学习", "算法"),
                keywords = listOf(
                    "神经网络", "深度学习", "机器学习", "强化学习", "注意力机制", "梯度下降",
                    "反向传播", "图神经网络", "大模型", "卷积", "算法", "数据结构", "编译器",
                    "分布式", "操作系统", "聚类", "分类器", "损失函数", "过拟合", "正则化",
                    "neural", "deep learning", "machine learning", "reinforcement", "transformer",
                    "attention", "backprop", "gradient", "algorithm", "compiler", "llm", "cnn", "rnn", "gnn"
                )
            ),
            OfflineDomainProfile(
                packName = "数学与统计",
                description = "线性代数、概率统计、微积分与优化方法术语",
                existingPackHints = listOf("数学", "统计", "概率", "微积分"),
                keywords = listOf(
                    "微积分", "线性代数", "特征值", "矩阵", "贝叶斯", "马尔可夫", "微分方程",
                    "拓扑", "傅里叶", "拉普拉斯", "方差", "协方差", "回归", "假设检验", "凸优化",
                    "matrix", "eigenvalue", "bayesian", "markov", "fourier", "laplace", "topology",
                    "integral", "regression", "variance", "convex"
                )
            ),
            OfflineDomainProfile(
                packName = "经济与金融",
                description = "宏观微观经济学、博弈论与金融市场术语",
                existingPackHints = listOf("经济", "金融", "管理", "商科"),
                keywords = listOf(
                    "宏观经济", "微观经济", "通胀", "货币政策", "菲利普斯曲线", "博弈论",
                    "纳什均衡", "期权", "套利", "弹性", "边际效用", "资产定价",
                    "phillips curve", "inflation", "nash equilibrium", "arbitrage", "economics", "gdp"
                )
            )
        )

        fun stripTemporaryPrefix(name: String): String {
            return name.trim()
                .removePrefix("AI现场 · ")
                .removePrefix("AI现场·")
                .removePrefix("AI现场 ")
                .trim()
        }

        /**
         * Plans a deduplicated merge from [incomingTerms] into [existingTerms]:
         * - Detects duplicates by case-insensitive `canonicalTerm` match AND cross-language
         *   `canonicalTerm` <-> `translation` equivalence (e.g. "Protein folding"/"蛋白质折叠" vs "蛋白质折叠").
         * - Existing matching terms receive merged translation, aliases, and notes.
         * - Duplicates within [incomingTerms] itself are also merged before insertion.
         */
        fun planDeduplicatedMerge(
            existingTerms: List<GlossaryTerm>,
            incomingTerms: List<GlossaryTerm>
        ): GlossaryMergePlan {
            val existingList = existingTerms.toMutableList()
            val updatedIndices = mutableSetOf<Int>()
            val newTerms = mutableListOf<GlossaryTerm>()

            // Lookup maps: normalized key -> index into existingList or newTerms
            val existingKeyIndex = mutableMapOf<String, Int>()
            val newKeyIndex = mutableMapOf<String, Int>()

            fun registerKeys(term: GlossaryTerm, idx: Int, map: MutableMap<String, Int>) {
                val c = normalizeKey(term.canonicalTerm)
                if (c.isNotEmpty()) map.putIfAbsent(c, idx)
                val t = normalizeKey(term.translation)
                if (t.isNotEmpty()) map.putIfAbsent(t, idx)
            }

            existingList.forEachIndexed { idx, term -> registerKeys(term, idx, existingKeyIndex) }

            var mergedDuplicateCount = 0
            var skippedExactDuplicates = 0

            for (inc in incomingTerms) {
                val incCanon = normalizeKey(inc.canonicalTerm)
                if (incCanon.isEmpty()) continue
                val incTrans = normalizeKey(inc.translation)

                val existingIdx = existingKeyIndex[incCanon]
                    ?: incTrans.takeIf { it.isNotEmpty() }?.let { existingKeyIndex[it] }

                if (existingIdx != null) {
                    val base = existingList[existingIdx]
                    val merged = mergeTwoTerms(base, inc)
                    if (merged != base) {
                        existingList[existingIdx] = merged
                        updatedIndices.add(existingIdx)
                        registerKeys(merged, existingIdx, existingKeyIndex)
                        mergedDuplicateCount++
                    } else {
                        skippedExactDuplicates++
                        mergedDuplicateCount++
                    }
                    continue
                }

                val newIdx = newKeyIndex[incCanon]
                    ?: incTrans.takeIf { it.isNotEmpty() }?.let { newKeyIndex[it] }

                if (newIdx != null) {
                    val base = newTerms[newIdx]
                    val merged = mergeTwoTerms(base, inc)
                    newTerms[newIdx] = merged
                    registerKeys(merged, newIdx, newKeyIndex)
                    mergedDuplicateCount++
                } else {
                    val clean = inc.copy(
                        id = 0L,
                        canonicalTerm = inc.canonicalTerm.trim(),
                        translation = inc.translation.trim(),
                        aliases = inc.aliases.map { it.trim() }
                            .filter { it.isNotEmpty() && !it.equals(inc.canonicalTerm.trim(), ignoreCase = true) }
                            .distinct(),
                        notes = inc.notes.trim()
                    )
                    val idx = newTerms.size
                    newTerms.add(clean)
                    registerKeys(clean, idx, newKeyIndex)
                }
            }

            return GlossaryMergePlan(
                updatedExistingTerms = updatedIndices.sorted().map { existingList[it] },
                newTermsToInsert = newTerms,
                mergedDuplicateCount = mergedDuplicateCount,
                skippedExactDuplicates = skippedExactDuplicates
            )
        }

        private fun mergeTwoTerms(base: GlossaryTerm, inc: GlossaryTerm): GlossaryTerm {
            val baseCanon = base.canonicalTerm.trim()
            val baseTrans = base.translation.trim()
            val incCanon = inc.canonicalTerm.trim()
            val incTrans = inc.translation.trim()

            val nextTrans = when {
                baseTrans.isNotEmpty() -> baseTrans
                incTrans.isNotEmpty() && !incTrans.equals(baseCanon, ignoreCase = true) -> incTrans
                incCanon.isNotEmpty() && !incCanon.equals(baseCanon, ignoreCase = true) -> incCanon
                else -> ""
            }

            val extraAliases = buildList {
                addAll(base.aliases)
                addAll(inc.aliases)
                if (incCanon.isNotEmpty() &&
                    !incCanon.equals(baseCanon, ignoreCase = true) &&
                    !incCanon.equals(nextTrans, ignoreCase = true)
                ) {
                    add(incCanon)
                }
                if (incTrans.isNotEmpty() &&
                    !incTrans.equals(baseCanon, ignoreCase = true) &&
                    !incTrans.equals(nextTrans, ignoreCase = true)
                ) {
                    add(incTrans)
                }
            }.map { it.trim() }
                .filter {
                    it.isNotEmpty() &&
                        !it.equals(baseCanon, ignoreCase = true) &&
                        !it.equals(nextTrans, ignoreCase = true)
                }
                .distinct()

            val nextNotes = base.notes.trim().ifBlank { inc.notes.trim() }

            return base.copy(
                translation = nextTrans,
                aliases = extraAliases,
                notes = nextNotes
            )
        }

        private fun normalizeKey(text: String): String =
            text.trim().lowercase().replace(Regex("\\s+"), " ")

        private fun extractMatchTokens(text: String): List<String> {
            val lower = text.lowercase()
            val rawParts = lower.split(Regex("[\\s,，、·/()（）\\-_：:]+")).filter { it.length >= 2 }
            val out = mutableListOf<String>()
            for (part in rawParts) {
                out.add(part)
                if (part.length >= 4 && part.all { it.code in 0x4E00..0x9FFF }) {
                    out.add(part.take(4))
                    out.add(part.take(2))
                }
            }
            return out.distinct()
        }
    }
}
