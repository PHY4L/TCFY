package com.phy4l.tcfy.ui.record

import com.phy4l.tcfy.glossary.GlossaryTerm
import com.phy4l.tcfy.glossary.OfflineTermCorrector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptHighlightHelperTest {

    @Test
    fun englishLectureKeepsEnglishTermEvenWhenGlossaryCanonicalIsChineseAndHighlightsBothLanguages() {
        // Glossary term stored with Chinese canonical + English translation + English misheard alias
        val terms = listOf(
            GlossaryTerm(
                canonicalTerm = "转录因子",
                translation = "Transcription factor",
                aliases = listOf("trans cription factor", "transciption factor")
            )
        )
        val corrector = OfflineTermCorrector(terms, enablePinyinFuzzy = true, enableEnglishFuzzy = true)

        val result = corrector.correct("The trans cription factor binds to the promoter region.")
        // Source MUST stay English ("Transcription factor"), NOT turned into Chinese "转录因子"!
        assertEquals("The Transcription factor binds to the promoter region.", result.correctedText)
        assertFalse("English source must not contain Chinese replacement", result.correctedText.contains("转录因子"))
        assertEquals(1, result.spans.size)
        assertEquals("Transcription factor", result.spans[0].correctedText)
        assertEquals("转录因子", result.spans[0].translation)

        // Translation text highlights the corresponding Chinese term simultaneously!
        val zhTranslation = "该转录因子结合到启动子区域。"
        val trRanges = TranscriptHighlightHelper.findTranslationHighlightRanges(zhTranslation, result.spans)
        assertEquals(1, trRanges.size)
        assertEquals("转录因子", zhTranslation.substring(trRanges[0]))
    }

    @Test
    fun englishFuzzyMatchAgainstChineseCanonicalTermKeepsEnglishForm() {
        val terms = listOf(
            GlossaryTerm(
                canonicalTerm = "端粒酶",
                translation = "Telomerase"
            )
        )
        val corrector = OfflineTermCorrector(terms)
        val result = corrector.correct("Cells activate telomerace to extend chromosome ends.")
        assertEquals("Cells activate Telomerase to extend chromosome ends.", result.correctedText)
        assertEquals("端粒酶", result.spans.first().translation)

        val zhTranslation = "[离线术语注译] Telomerase → 端粒酶"
        val trRanges = TranscriptHighlightHelper.findTranslationHighlightRanges(zhTranslation, result.spans)
        assertTrue(trRanges.isNotEmpty())
        assertEquals("端粒酶", zhTranslation.substring(trRanges.first()))
    }
}
