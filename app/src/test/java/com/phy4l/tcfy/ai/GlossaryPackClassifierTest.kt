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

    @Test
    fun llmClassificationRecommendsExistingPackWhenDomainMatches() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val body = """{"choices":[{"message":{"role":"assistant","content":"{\"existing_pack_id\":1,\"suggested_new_name\":\"蛋白质结构\",\"suggested_new_description\":\"蛋白质折叠与半胱氨酸二硫键\",\"reason\":\"属于分子生物学蛋白质与基因调控范畴\"}"}}]}"""
            server.enqueue(MockResponse().setResponseCode(200).setBody(body))

            val classifier = GlossaryPackClassifier(OpenAiCompatibleClient())
            val res = classifier.suggestClassification(
                sourcePackName = "AI现场 · 蛋白质折叠",
                sourceDescription = "课堂自动建库",
                sourceTerms = listOf(GlossaryTerm(canonicalTerm = "Cysteine", translation = "半胱氨酸")),
                existingTargetPacks = existingPacks,
                llmConfig = LlmApiConfig(
                    providerName = "Mock",
                    baseUrl = server.url("/v1").toString(),
                    apiKey = "sk-test",
                    modelName = "mock"
                )
            )
            assertTrue(res.usedLlm)
            assertEquals(1L, res.recommendedExistingPackId)
            assertEquals("分子生物学核心术语", res.recommendedExistingPackName)
            assertEquals("蛋白质结构", res.suggestedNewPackName)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun offlineFallbackMatchesExistingPackOrSuggestsCleanNewName() = runTest {
        val classifier = GlossaryPackClassifier(OpenAiCompatibleClient())

        val bioRes = classifier.suggestClassification(
            sourcePackName = "AI现场 · 分子生物学实验",
            sourceDescription = "转录翻译与蛋白质",
            sourceTerms = listOf(GlossaryTerm(canonicalTerm = "Promoter", translation = "启动子")),
            existingTargetPacks = existingPacks,
            llmConfig = LlmApiConfig(apiKey = "")
        )
        assertFalse(bioRes.usedLlm)
        assertEquals(1L, bioRes.recommendedExistingPackId)

        val econRes = classifier.suggestClassification(
            sourcePackName = "AI现场 · 宏观经济学",
            sourceDescription = "货币政策与通胀",
            sourceTerms = listOf(GlossaryTerm(canonicalTerm = "Phillips Curve", translation = "菲利普斯曲线")),
            existingTargetPacks = existingPacks,
            llmConfig = LlmApiConfig(apiKey = "")
        )
        assertNull(econRes.recommendedExistingPackId)
        assertEquals("宏观经济学", econRes.suggestedNewPackName)
    }

    @Test
    fun deduplicatedMergeCombinesNewAliasesAndInsertsOnlyMissingTerms() {
        val existing = listOf(
            GlossaryTerm(id = 10L, canonicalTerm = "Cysteine", translation = "半胱氨酸", aliases = listOf("半光氨酸"))
        )
        val incoming = listOf(
            GlossaryTerm(id = 99L, canonicalTerm = "cysteine", translation = "半胱氨酸", aliases = listOf("办公安装")),
            GlossaryTerm(id = 100L, canonicalTerm = "Disulfide bond", translation = "二硫键", aliases = listOf("二流键"))
        )
        val plan = GlossaryPackClassifier.planDeduplicatedMerge(existing, incoming)
        assertEquals(1, plan.updatedExistingTerms.size)
        assertEquals(10L, plan.updatedExistingTerms[0].id)
        assertEquals(listOf("半光氨酸", "办公安装"), plan.updatedExistingTerms[0].aliases)
        assertEquals(1, plan.newTermsToInsert.size)
        assertEquals("Disulfide bond", plan.newTermsToInsert[0].canonicalTerm)
    }
}
