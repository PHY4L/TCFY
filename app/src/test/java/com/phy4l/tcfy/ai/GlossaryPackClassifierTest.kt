package com.phy4l.tcfy.ai

import com.phy4l.tcfy.data.prefs.LlmApiConfig
import com.phy4l.tcfy.glossary.GlossaryTerm
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GlossaryPackClassifierTest {

    private val existingPacks = listOf(
        GlossaryPackSummary(
            id = 1L,
            name = "分子生物学核心术语",
            description = "DNA复制、转录翻译、蛋白质结构、基因调控",
            sampleTerms = listOf("Promoter", "Transcription factor", "Telomerase", "蛋白质")
        ),
        GlossaryPackSummary(
            id = 2L,
            name = "理论物理核心术语",
            description = "量子力学、哈密顿量、拉格朗日量",
            sampleTerms = listOf("Hamiltonian", "Eigenvalue", "薛定谔方程")
        )
    )

    private val mixedComputationalBioTerms = listOf(
        GlossaryTerm(id = 1L, canonicalTerm = "量子计算机", translation = "Quantum computer"),
        GlossaryTerm(id = 2L, canonicalTerm = "分子动力学", translation = "Molecular dynamics"),
        GlossaryTerm(id = 3L, canonicalTerm = "对映异构体", translation = "Enantiomer"),
        GlossaryTerm(id = 4L, canonicalTerm = "神经网络", translation = "Neural network"),
        GlossaryTerm(id = 5L, canonicalTerm = "深度学习", translation = "Deep learning"),
        GlossaryTerm(id = 6L, canonicalTerm = "自由基对", translation = "Radical pair"),
        GlossaryTerm(id = 7L, canonicalTerm = "蛋白质折叠", translation = "Protein folding"),
        GlossaryTerm(id = 8L, canonicalTerm = "量子态", translation = "Quantum state"),
        GlossaryTerm(id = 9L, canonicalTerm = "鸟类迁徙", translation = "Bird migration")
    )

    @Test
    fun llmSplitClassificationSplitsMixedPackIntoExistingAndNewDomainBuckets() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val contentJson = """
                {
                  "summary": "已将计算生物学交叉词库拆分为量子物理、生物学、化学与人工智能 4 个领域",
                  "groups": [
                    {
                      "existing_pack_id": 2,
                      "category_name": "量子物理",
                      "description": "量子计算与自旋态",
                      "reason": "与理论物理核心术语高度一致",
                      "term_indices": [0, 5, 7]
                    },
                    {
                      "existing_pack_id": 1,
                      "category_name": "生物学",
                      "description": "蛋白质折叠与分子动力学",
                      "reason": "属于分子生物学与生命科学范畴",
                      "term_indices": [1, 6, 8]
                    },
                    {
                      "existing_pack_id": null,
                      "category_name": "立体化学",
                      "description": "手性与异构体术语",
                      "reason": "建议新建化学类词库",
                      "term_indices": [2]
                    },
                    {
                      "existing_pack_id": null,
                      "category_name": "计算机与人工智能",
                      "description": "神经网络与深度学习",
                      "reason": "暂无已有 AI 词库，建议新建",
                      "term_indices": [3, 4]
                    }
                  ]
                }
            """.trimIndent()
            val escaped = contentJson.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
            val body = """{"choices":[{"message":{"role":"assistant","content":"$escaped"}}]}"""
            server.enqueue(MockResponse().setResponseCode(200).setBody(body))

            val classifier = GlossaryPackClassifier(OpenAiCompatibleClient())
            val plan = classifier.suggestSplitClassification(
                sourcePackName = "AI现场 · 计算生物学",
                sourceDescription = "跨学科课堂自动建库",
                sourceTerms = mixedComputationalBioTerms,
                existingTargetPacks = existingPacks,
                llmConfig = LlmApiConfig(
                    providerName = "Mock",
                    baseUrl = server.url("/v1").toString(),
                    apiKey = "sk-test",
                    modelName = "mock"
                )
            )

            assertTrue(plan.usedLlm)
            assertEquals(4, plan.buckets.size)
            assertEquals(9, plan.buckets.sumOf { it.terms.size })

            val physics = plan.buckets.first { it.recommendedExistingPackId == 2L }
            assertEquals(listOf("量子计算机", "自由基对", "量子态"), physics.terms.map { it.canonicalTerm })

            val bio = plan.buckets.first { it.recommendedExistingPackId == 1L }
            assertEquals(listOf("分子动力学", "蛋白质折叠", "鸟类迁徙"), bio.terms.map { it.canonicalTerm })

            val ai = plan.buckets.first { it.suggestedNewPackName == "计算机与人工智能" }
            assertNull(ai.recommendedExistingPackId)
            assertEquals(listOf("神经网络", "深度学习"), ai.terms.map { it.canonicalTerm })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun offlineSplitClassificationSplitsMixedComputationalBioTermsAcrossDomains() = runTest {
        val classifier = GlossaryPackClassifier(OpenAiCompatibleClient())
        val plan = classifier.suggestSplitClassification(
            sourcePackName = "AI现场 · 计算生物学",
            sourceDescription = "跨学科自动词库",
            sourceTerms = mixedComputationalBioTerms,
            existingTargetPacks = existingPacks,
            llmConfig = LlmApiConfig(apiKey = "")
        )

        assertFalse(plan.usedLlm)
        assertEquals(9, plan.buckets.sumOf { it.terms.size })
        assertTrue("Expected at least 3 split buckets, got ${plan.buckets.size}", plan.buckets.size >= 3)

        val physicsBucket = plan.buckets.firstOrNull { it.recommendedExistingPackId == 2L }
        assertTrue("Quantum terms should map to existing physics pack", physicsBucket != null)
        assertTrue(physicsBucket!!.terms.any { it.canonicalTerm == "量子计算机" })
        assertTrue(physicsBucket.terms.any { it.canonicalTerm == "量子态" })
        assertTrue(physicsBucket.terms.any { it.canonicalTerm == "自由基对" })

        val bioBucket = plan.buckets.firstOrNull { it.recommendedExistingPackId == 1L }
        assertTrue("Biology terms should map to existing bio pack", bioBucket != null)
        assertTrue(bioBucket!!.terms.any { it.canonicalTerm == "蛋白质折叠" })
        assertTrue(bioBucket.terms.any { it.canonicalTerm == "分子动力学" })
        assertTrue(bioBucket.terms.any { it.canonicalTerm == "鸟类迁徙" })

        val aiBucket = plan.buckets.firstOrNull { it.suggestedNewPackName == "计算机与人工智能" }
        assertTrue("AI terms should form a new CS/AI bucket", aiBucket != null)
        assertNull(aiBucket!!.recommendedExistingPackId)
        assertEquals(setOf("神经网络", "深度学习"), aiBucket.terms.map { it.canonicalTerm }.toSet())

        val chemBucket = plan.buckets.firstOrNull { it.suggestedNewPackName == "化学" }
        assertTrue("Chemistry term should form a new Chemistry bucket", chemBucket != null)
        assertTrue(chemBucket!!.terms.any { it.canonicalTerm == "对映异构体" })
    }

    @Test
    fun llmSplitRecoversOmittedTermsAndMergesDuplicateTargetBuckets() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            // LLM returns two separate groups both targeting existing_pack_id=1 and omits index 2 ("神经网络")
            val contentJson = """
                {
                  "summary": "测试容错",
                  "groups": [
                    {"existing_pack_id": 1, "category_name": "生物A", "term_indices": [0]},
                    {"existing_pack_id": 1, "category_name": "生物B", "term_indices": [1]}
                  ]
                }
            """.trimIndent()
            val escaped = contentJson.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"choices":[{"message":{"role":"assistant","content":"$escaped"}}]}"""))

            val terms = listOf(
                GlossaryTerm(id = 1L, canonicalTerm = "蛋白质折叠", translation = "Protein folding"),
                GlossaryTerm(id = 2L, canonicalTerm = "分子动力学", translation = "Molecular dynamics"),
                GlossaryTerm(id = 3L, canonicalTerm = "神经网络", translation = "Neural network")
            )
            val classifier = GlossaryPackClassifier(OpenAiCompatibleClient())
            val plan = classifier.suggestSplitClassification(
                sourcePackName = "AI现场 · 混合",
                sourceDescription = "",
                sourceTerms = terms,
                existingTargetPacks = existingPacks,
                llmConfig = LlmApiConfig(baseUrl = server.url("/v1").toString(), apiKey = "sk-test", modelName = "mock")
            )

            assertEquals(3, plan.buckets.sumOf { it.terms.size })
            val mergedBio = plan.buckets.filter { it.recommendedExistingPackId == 1L }
            assertEquals(1, mergedBio.size)
            assertEquals(2, mergedBio.first().terms.size)
            assertTrue(plan.buckets.any { b -> b.terms.any { it.canonicalTerm == "神经网络" } })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun deduplicatedMergeHandlesCaseInsensitiveCrossLanguageAndIntraBatchDuplicates() {
        val existing = listOf(
            GlossaryTerm(id = 10L, canonicalTerm = "Cysteine", translation = "半胱氨酸", aliases = listOf("半光氨酸")),
            GlossaryTerm(id = 11L, canonicalTerm = "Protein folding", translation = "蛋白质折叠", aliases = listOf("蛋白折叠"))
        )
        val incoming = listOf(
            // Case-insensitive canonical match
            GlossaryTerm(id = 99L, canonicalTerm = "cysteine", translation = "半胱氨酸", aliases = listOf("办公安装")),
            // Cross-language canonical <-> translation match
            GlossaryTerm(id = 100L, canonicalTerm = "蛋白质折叠", translation = "Protein folding", aliases = listOf("蛋白质折迭"), notes = "三维构象形成"),
            // Brand-new term with an intra-batch duplicate right after it
            GlossaryTerm(id = 101L, canonicalTerm = "Disulfide bond", translation = "二硫键", aliases = listOf("二流键")),
            GlossaryTerm(id = 102L, canonicalTerm = "二硫键", translation = "Disulfide bond", aliases = listOf("二留键"), notes = "半胱氨酸残基共价键")
        )
        val plan = GlossaryPackClassifier.planDeduplicatedMerge(existing, incoming)

        assertEquals(2, plan.updatedExistingTerms.size)
        val mergedCys = plan.updatedExistingTerms.first { it.id == 10L }
        assertEquals(listOf("半光氨酸", "办公安装"), mergedCys.aliases)

        val mergedFold = plan.updatedExistingTerms.first { it.id == 11L }
        assertEquals("Protein folding", mergedFold.canonicalTerm)
        assertEquals("蛋白质折叠", mergedFold.translation)
        assertEquals(listOf("蛋白折叠", "蛋白质折迭"), mergedFold.aliases)
        assertEquals("三维构象形成", mergedFold.notes)

        assertEquals(1, plan.newTermsToInsert.size)
        val newDisulfide = plan.newTermsToInsert.first()
        assertEquals("Disulfide bond", newDisulfide.canonicalTerm)
        assertEquals("二硫键", newDisulfide.translation)
        assertEquals(listOf("二流键", "二留键"), newDisulfide.aliases)
        assertEquals("半胱氨酸残基共价键", newDisulfide.notes)
        assertEquals(3, plan.mergedDuplicateCount)
    }
}
