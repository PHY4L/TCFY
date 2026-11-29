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

data class GlossaryClassificationSuggestion(
    val recommendedExistingPackId: Long?,
    val recommendedExistingPackName: String?,
    val suggestedNewPackName: String,
    val suggestedNewDescription: String,
    val reason: String,
    val usedLlm: Boolean
)

data class GlossaryMergePlan(
    val updatedExistingTerms: List<GlossaryTerm>,
    val newTermsToInsert: List<GlossaryTerm>,
    val skippedExactDuplicates: Int
)

@Serializable
private data class PackClassifyLlmResponse(
    @SerialName("existing_pack_id") val existingPackId: Long? = null,
    @SerialName("suggested_new_name") val suggestedNewName: String = "",
    @SerialName("suggested_new_description") val suggestedNewDescription: String = "",
    val reason: String = ""
)

/**
 * Pure JVM classifier & deduplicating merger for AI-generated (or user) glossary packs.
 *
 * Suggests whether a pack should be merged into an existing subject pack or saved as a new
 * user-named pack, always leaving the final confirmation decision to the user in the UI.
 */
class GlossaryPackClassifier(
    private val llmClient: OpenAiCompatibleClient
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    suspend fun suggestClassification(
        sourcePackName: String,
        sourceDescription: String,
        sourceTerms: List<GlossaryTerm>,
        existingTargetPacks: List<GlossaryPackSummary>,
        llmConfig: LlmApiConfig,
        timeoutSeconds: Long = 20L
    ): GlossaryClassificationSuggestion {
        val fallback = classifyOffline(sourcePackName, sourceDescription, sourceTerms, existingTargetPacks)
        if (!llmConfig.isConfigured || sourceTerms.isEmpty()) {
            return fallback
        }

        val existingBlock = if (existingTargetPacks.isEmpty()) {
            "（当前尚无其他已有词库）"
        } else {
            existingTargetPacks.joinToString("\n") { p ->
                val sample = p.sampleTerms.take(10).joinToString("、")
                "- id=${p.id} | 名称=${p.name} | 说明=${p.description.take(40)} | 示例词=$sample"
            }
        }
        val sourceTermBlock = sourceTerms.take(30).joinToString("、") { t ->
            if (t.translation.isNotBlank()) "${t.canonicalTerm}(${t.translation})" else t.canonicalTerm
        }

        val systemPrompt = """
你是高校学科术语库分类助手。
请分析【待分类词库】中的专业术语，判断是否应归类合并到【已有词库列表】中的某一个，还是更适合作为新学科/课程另存为新词库。
规则：
1. 只有当学科领域高度一致时才填入 existing_pack_id（必须精确匹配列表中给出的数字 id）；若属于新学科或细分专题，existing_pack_id 填 null；
2. 无论是否匹配已有词库，都给出简洁规范的 suggested_new_name（去除「AI现场」等临时前缀，控制在 12 字以内）和 suggested_new_description；
3. 严格只输出 JSON 对象：
{"existing_pack_id": 数字或null, "suggested_new_name": "...", "suggested_new_description": "...", "reason": "简短归类理由"}
""".trimIndent()

        val userPrompt = buildString {
            appendLine("【待分类词库】")
            appendLine("名称：$sourcePackName")
            if (sourceDescription.isNotBlank()) appendLine("说明：$sourceDescription")
            appendLine("词条：$sourceTermBlock")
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
        val matched = parsed.existingPackId?.let { id -> existingTargetPacks.firstOrNull { it.id == id } }
        val cleanNewName = parsed.suggestedNewName.trim().ifBlank { fallback.suggestedNewPackName }.take(24)
        val cleanNewDesc = parsed.suggestedNewDescription.trim().ifBlank { fallback.suggestedNewDescription }.take(80)
        val reason = parsed.reason.trim().ifBlank {
            if (matched != null) "大模型判定学科高度匹配「${matched.name}」" else "大模型建议另存为独立专题词库「$cleanNewName」"
        }

        return GlossaryClassificationSuggestion(
            recommendedExistingPackId = matched?.id,
            recommendedExistingPackName = matched?.name,
            suggestedNewPackName = cleanNewName,
            suggestedNewDescription = cleanNewDesc,
            reason = reason,
            usedLlm = true
        )
    }

    internal fun classifyOffline(
        sourcePackName: String,
        sourceDescription: String,
        sourceTerms: List<GlossaryTerm>,
        existingTargetPacks: List<GlossaryPackSummary>
    ): GlossaryClassificationSuggestion {
        val cleanName = stripTemporaryPrefix(sourcePackName).ifBlank { "自定义学科词库" }
        val sourceCorpus = buildString {
            append(cleanName).append(' ')
            append(sourceDescription).append(' ')
            sourceTerms.forEach { t ->
                append(t.canonicalTerm).append(' ').append(t.translation).append(' ')
            }
        }.lowercase()

        var bestPack: GlossaryPackSummary? = null
        var bestScore = 0

        for (target in existingTargetPacks) {
            var score = 0
            val targetNameTokens = extractMatchTokens(target.name)
            for (tok in targetNameTokens) {
                if (tok.length >= 2 && sourceCorpus.contains(tok)) {
                    score += 4
                }
            }
            for (sample in target.sampleTerms) {
                val s = sample.trim().lowercase()
                if (s.length >= 2 && sourceCorpus.contains(s)) {
                    score += 3
                }
            }
            val descTokens = extractMatchTokens(target.description)
            for (tok in descTokens) {
                if (tok.length >= 2 && sourceCorpus.contains(tok)) {
                    score += 1
                }
            }
            if (score > bestScore) {
                bestScore = score
                bestPack = target
            }
        }

        val matched = if (bestScore >= 4) bestPack else null
        val reason = if (matched != null) {
            "根据术语与学科关键词匹配，建议归类到已有词库「${matched.name}」"
        } else {
            "未找到高度重合的已有词库，建议另存为新词库「$cleanName」"
        }

        return GlossaryClassificationSuggestion(
            recommendedExistingPackId = matched?.id,
            recommendedExistingPackName = matched?.name,
            suggestedNewPackName = cleanName,
            suggestedNewDescription = sourceDescription.ifBlank { "整理自「$sourcePackName」，共 ${sourceTerms.size} 条术语" },
            reason = reason,
            usedLlm = false
        )
    }

    private fun parseResponse(raw: String): PackClassifyLlmResponse? {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val s = cleaned.indexOf('{')
        val e = cleaned.lastIndexOf('}')
        if (s < 0 || e <= s) return null
        return runCatching { json.decodeFromString<PackClassifyLlmResponse>(cleaned.substring(s, e + 1)) }.getOrNull()
    }

    companion object {
        fun stripTemporaryPrefix(name: String): String {
            return name.trim()
                .removePrefix("AI现场 · ")
                .removePrefix("AI现场·")
                .removePrefix("AI现场 ")
                .trim()
        }

        /**
         * Plans a deduplicated merge from [incomingTerms] into [existingTerms]:
         * - Existing terms with matching canonicalTerm receive merged aliases/translation/notes
         * - Brand-new terms are queued for insertion
         */
        fun planDeduplicatedMerge(
            existingTerms: List<GlossaryTerm>,
            incomingTerms: List<GlossaryTerm>
        ): GlossaryMergePlan {
            val byCanonical = existingTerms.associateBy { it.canonicalTerm.trim().lowercase() }.toMutableMap()
            val updated = mutableListOf<GlossaryTerm>()
            val toInsert = mutableListOf<GlossaryTerm>()
            var skipped = 0

            for (inc in incomingTerms) {
                val key = inc.canonicalTerm.trim().lowercase()
                if (key.isEmpty()) continue
                val existing = byCanonical[key]
                if (existing != null) {
                    val mergedAliases = (existing.aliases + inc.aliases)
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && !it.equals(existing.canonicalTerm, ignoreCase = true) }
                        .distinct()
                    val nextTrans = existing.translation.ifBlank { inc.translation.trim() }
                    val nextNotes = existing.notes.ifBlank { inc.notes.trim() }
                    if (mergedAliases != existing.aliases || nextTrans != existing.translation || nextNotes != existing.notes) {
                        val merged = existing.copy(
                            translation = nextTrans,
                            aliases = mergedAliases,
                            notes = nextNotes
                        )
                        byCanonical[key] = merged
                        updated.add(merged)
                    } else {
                        skipped++
                    }
                } else {
                    val clean = inc.copy(id = 0L)
                    byCanonical[key] = clean
                    toInsert.add(clean)
                }
            }
            return GlossaryMergePlan(
                updatedExistingTerms = updated,
                newTermsToInsert = toInsert,
                skippedExactDuplicates = skipped
            )
        }

        private fun extractMatchTokens(text: String): List<String> {
            val lower = text.lowercase()
            val rawParts = lower.split(Regex("[\\s,，、·/()（）\\-_：:]+")).filter { it.length >= 2 }
            val out = mutableListOf<String>()
            for (part in rawParts) {
                out.add(part)
                // Also extract 2-3 char Chinese subject stems (e.g. "分子生物学核心术语" -> "分子生物", "生物")
                if (part.length >= 4 && part.all { it.code in 0x4E00..0x9FFF }) {
                    out.add(part.take(4))
                    out.add(part.take(2))
                }
            }
            return out.distinct()
        }
    }
}
