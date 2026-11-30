package com.phy4l.tcfy.ui.record

import com.phy4l.tcfy.glossary.PhoneticUtils
import com.phy4l.tcfy.glossary.TermCorrectionSpan

/**
 * Pure JVM helper computing highlight ranges for both source text and translated text
 * so corrected terms and their corresponding target translations highlight simultaneously.
 */
object TranscriptHighlightHelper {

    /**
     * Finds non-overlapping character ranges in [translationText] corresponding to [spans]'
     * target translations (and, in offline annotation format, the matched target phrase).
     */
    fun findTranslationHighlightRanges(
        translationText: String,
        spans: List<TermCorrectionSpan>
    ): List<IntRange> {
        if (translationText.isBlank() || spans.isEmpty()) return emptyList()

        val targets = spans
            .map { it.translation.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .sortedByDescending { it.length }

        if (targets.isEmpty()) return emptyList()

        val occupied = BooleanArray(translationText.length)
        val ranges = mutableListOf<IntRange>()

        for (target in targets) {
            val isLatin = target.none { PhoneticUtils.isCjkChar(it) }
            val regex = if (isLatin) {
                Regex("(?i)(?<![A-Za-z0-9])${Regex.escape(target)}(?![A-Za-z0-9])")
            } else {
                Regex(Regex.escape(target))
            }
            for (match in regex.findAll(translationText)) {
                val range = match.range
                if (range.first < 0 || range.last >= occupied.size) continue
                var overlaps = false
                for (i in range) {
                    if (occupied[i]) {
                        overlaps = true
                        break
                    }
                }
                if (!overlaps) {
                    for (i in range) occupied[i] = true
                    ranges.add(range)
                }
            }
        }
        return ranges.sortedBy { it.first }
    }

    /**
     * Finds highlight ranges in [sourceText] for [spans]. Uses exact span offsets when [useExactOffsets]
     * is true (unrefined text), or searches by correctedText when text has been AI-refined.
     */
    fun findSourceHighlightRanges(
        sourceText: String,
        spans: List<TermCorrectionSpan>,
        useExactOffsets: Boolean
    ): List<IntRange> {
        if (sourceText.isBlank() || spans.isEmpty()) return emptyList()
        if (useExactOffsets) {
            return spans.mapNotNull { s ->
                val start = s.startIndex.coerceIn(0, sourceText.length)
                val end = s.endIndex.coerceIn(start, sourceText.length)
                if (end > start) start until end else null
            }.sortedBy { it.first }
        }
        val targets = spans
            .map { it.correctedText.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .sortedByDescending { it.length }
        val occupied = BooleanArray(sourceText.length)
        val ranges = mutableListOf<IntRange>()
        for (target in targets) {
            val isLatin = target.none { PhoneticUtils.isCjkChar(it) }
            val regex = if (isLatin) {
                Regex("(?i)(?<![A-Za-z0-9])${Regex.escape(target)}(?![A-Za-z0-9])")
            } else {
                Regex(Regex.escape(target))
            }
            for (match in regex.findAll(sourceText)) {
                val range = match.range
                if (range.first < 0 || range.last >= occupied.size) continue
                if (range.none { occupied[it] }) {
                    for (i in range) occupied[i] = true
                    ranges.add(range)
                }
            }
        }
        return ranges.sortedBy { it.first }
    }
}
