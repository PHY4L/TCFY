package com.phy4l.tcfy.audio

/**
 * Pure JVM offline speech disfluency & stutter cleaner (<1ms per sentence).
 *
 * Cleans common lecture oral disfluencies observed in real classroom recordings while strictly
 * preserving legitimate scientific compounds and reduplications (e.g. "液液分离", "一一对应",
 * "层层递进", "研究研究", "一个一个地", "目的的实现", "拍拍 [π-π]", "DNA/RNA"):
 *
 * 1. Leading & isolated oral hesitation fillers ("嗯，呃，那个，...", "再去呃对这个...").
 * 2. Safe single-character stutters on non-reduplicable function words/pronouns ("这这个", "他他们",
 *    "我我们", "有有了", "第第一步", "先先测", "就就像", "再再通过", "对对我们的") and context-verified
 *    leading-syllable stutters ("现现在", "原原则上", "假假设", "分分离", "过过程中", "下下面", "试试验").
 * 3. Separated/punctuated and contiguous multi-char phrase stutters up to 12 chars
 *    ("把其中一个点表注，把其中一个点表注变掉", "我们需要很我们需要很多的", "比较比较比较常规",
 *    "we should, we should check").
 * 4. Hesitation-bridged phrase stutters ("结合就结合自由能", "这是这个这是目标", "这个还这个像蓝色").
 * 5. Broken false-start prefixes (both sentence-initial and mid-sentence comma-separated restarts)
 *    subsumed by the following complete clause, plus stray broken syllables between commas.
 *
 * Non-destructive: callers always store the original untouched ASR text in `rawText`.
 */
object SpeechFluencyCleaner {

    // Whitelisted natural Chinese ABAB expressions that must never be collapsed
    private val LEGITIMATE_ABAB = setOf(
        "研究", "讨论", "考虑", "分析", "思考", "观察", "比较", "体会",
        "了解", "检查", "测试", "练习", "复习", "整理", "商量",
        "休息", "放松", "介绍", "解释", "说明", "学习", "交流", "沟通",
        "打听", "收拾", "活动", "运动", "注意", "提醒", "欣赏", "鼓励",
        "一步", "一天", "一点", "一层", "一次", "一边", "一起", "一样"
    )

    // Leading standalone oral hesitation fillers
    private val LEADING_FILLER = Regex(
        "^(?:(?:嗯+|呃+|啊+|额+|那个|就是说|uh+|um+|er+)\\s*[,，、\\s]+)+",
        RegexOption.IGNORE_CASE
    )

    // Mid-sentence isolated "呃"/"嗯" hesitation (preserves "呃逆")
    private val MID_SENTENCE_HESITATION = Regex(
        "(?<![\\u4E00-\\u9FFF])(?:呃|嗯)+[,，、\\s]+|(?<=[\\u4E00-\\u9FFF])呃+(?!逆)(?=[\\u4E00-\\u9FFF])"
    )

    // Unambiguous non-reduplicable Chinese function words / pronouns / demonstratives
    private val SINGLE_FUNC_STUTTER = Regex(
        "([这那我你他她它是就再被有很都也还但先第像])\\1+"
    )
    private val SINGLE_DE_STUTTER = Regex("(?<!目)(?<!标)的的+")
    private val SINGLE_ZAI_STUTTER = Regex("在在+(?!皆)")
    private val SINGLE_DUI_STUTTER = Regex("对对+(?=[我你他她它这那于比照应])")

    // Context-verified leading-syllable stutters (A + AB -> AB), never touches valid AA like "试试看"
    private val CONTEXT_LEADING_SYLLABLE_STUTTERS = listOf(
        Regex("现(?=现在)"),
        Regex("原(?=原则|原来|原理|原因|原子|原始)"),
        Regex("假(?=假设|假如|假定)"),
        Regex("分(?=分离|分子|分析|分布|分类|分解|分别)"),
        Regex("过(?=过程|过去|过来|过滤|过渡)"),
        Regex("下(?=下面|下方|下降)"),
        Regex("试(?=试验|实验)"),
        Regex("使(?=使用)"),
        Regex("蛋(?=蛋白)")
    )

    // Adverb "比较比较(比较)+adj" is always a stutter (unlike standalone verb "比较比较")
    private val ADVERB_BIJIAO_STUTTER = Regex(
        "(?:比较){2,}(?=[常难大小多少高低好坏热早晚近远容复重明简准稳感])"
    )

    // "一个一个" is a stutter unless followed by distributive markers ("一个一个地/来/看/数/分析...")
    private val YIGE_STUTTER = Regex(
        "一个一个(?!(?:地|来|看|数|查|算|说|做|试|排|解决|分析|检查|通过|过关))"
    )

    // Separated CJK phrase stutter: e.g. "均一 均一", "我自己，我自己", "把其中一个点表注，把其中一个点表注"
    private val SEPARATED_CJK_STUTTER = Regex(
        "([\\u4E00-\\u9FFF]{2,12})(?:[\\s,，、；;…·/]+)\\1"
    )

    // Contiguous multi-char CJK stutter: e.g. "这个这个", "我们需要很我们需要很" (never matches 1-char AA like "液液")
    private val CONTIGUOUS_CJK_STUTTER = Regex(
        "([\\u4E00-\\u9FFF]{2,10})\\1"
    )

    // Hesitation-bridged phrase stutters:
    // - Strict bridge ("这个"/"那个"/"呃"/"嗯"): e.g. "这是这个这是目标" -> "这是目标"
    // - Soft bridge ("就"/"就是"/"还"/"他"/"它") only mid-clause (>=2 CJK chars follow), preserving "喜欢就喜欢。"
    private val BRIDGED_STRICT_STUTTER = Regex(
        "([\\u4E00-\\u9FFF]{2,5})(?:这个|那个|呃|嗯)\\1"
    )
    private val BRIDGED_SOFT_STUTTER = Regex(
        "([\\u4E00-\\u9FFF]{2,5})(?:就|就是|还|他|它)\\1(?=[\\u4E00-\\u9FFF]{2})"
    )

    // English word/phrase stutter across space or comma: e.g. "the the", "we should, we should"
    private val ENGLISH_STUTTER = Regex(
        "(?i)\\b([A-Za-z]+(?:\\s+[A-Za-z]+){0,3})(?:\\s*[,，]?\\s+)\\1\\b"
    )

    // Stray single aborted CJK syllable isolated between commas right before a clause connector
    // (e.g. "它原子数较多，分，然后它的原子数多" -> "它原子数较多，然后它的原子数多")
    private val STRAY_COMMA_SYLLABLE = Regex(
        "[,，]\\s*([\\u4E00-\\u9FFF])\\s*[,，](?=\\s*(?:然后|就是|所以|但是|因为|那么|我们|它|他))"
    )
    private val MEANINGFUL_SINGLE_CLAUSES = setOf('不', '对', '好', '是', '行', '嗯', '哦', '啊', '看', '听')

    fun clean(rawText: String): String {
        if (rawText.isBlank()) return rawText
        var text = rawText.trim()

        // 1. Strip obvious leading hesitation bursts (only if meaningful text remains)
        val afterFiller = text.replace(LEADING_FILLER, "").trim()
        if (afterFiller.length >= 4) {
            text = afterFiller
        }
        text = text.replace(MID_SENTENCE_HESITATION, "")

        // 2. Iteratively collapse single-char function/leading stutters, multi-char repeats,
        //    hesitation-bridged restarts, and English stutters (handles cascading stutters like
        //    "如果如果大家如果大家" -> "如果大家" and "第一第第一步" -> "第一步").
        var prev: String
        var guard = 0
        do {
            prev = text
            text = text.replace(SINGLE_FUNC_STUTTER, "$1")
            text = text.replace(SINGLE_DE_STUTTER, "的")
            text = text.replace(SINGLE_ZAI_STUTTER, "在")
            text = text.replace(SINGLE_DUI_STUTTER, "对")
            for (pat in CONTEXT_LEADING_SYLLABLE_STUTTERS) {
                text = text.replace(pat, "")
            }
            text = text.replace(ADVERB_BIJIAO_STUTTER, "比较")
            text = text.replace(YIGE_STUTTER, "一个")
            text = text.replace(SEPARATED_CJK_STUTTER) { it.groupValues[1] }
            text = text.replace(CONTIGUOUS_CJK_STUTTER) { match ->
                val phrase = match.groupValues[1]
                if (phrase in LEGITIMATE_ABAB || phrase == "一个") match.value else phrase
            }
            text = text.replace(BRIDGED_STRICT_STUTTER) { it.groupValues[1] }
            text = text.replace(BRIDGED_SOFT_STUTTER) { it.groupValues[1] }
            text = text.replace(ENGLISH_STUTTER) { it.groupValues[1] }
            guard++
        } while (text != prev && guard < 5)

        // 3. Remove stray aborted single syllable isolated between commas before a connector
        text = text.replace(STRAY_COMMA_SYLLABLE) { match ->
            val ch = match.groupValues[1].firstOrNull()
            if (ch != null && ch in MEANINGFUL_SINGLE_CLAUSES) match.value else "，"
        }

        // 4. Trim broken false-start prefixes subsumed by the following complete restart clause
        text = trimSubsumedFalseStarts(text)

        return text.replace(Regex("\\s{2,}"), " ").trim()
    }

    /**
     * Post-glossary fluency pass: collapses any newly adjacent duplicate terms exposed after
     * homophone correction (e.g. "军一军医的" -> "均一均一的" -> "均一的") while relocating
     * surviving [TermCorrectionSpan] indices so UI term highlighting stays 100% accurate.
     */
    fun cleanPostCorrection(
        result: com.phy4l.tcfy.glossary.CorrectionResult
    ): com.phy4l.tcfy.glossary.CorrectionResult {
        val cleaned = clean(result.correctedText)
        if (cleaned == result.correctedText) return result

        val occupied = BooleanArray(cleaned.length)
        val relocated = mutableListOf<com.phy4l.tcfy.glossary.TermCorrectionSpan>()
        val seenTerms = mutableSetOf<String>()

        for (span in result.spans) {
            val target = span.correctedText
            if (target.isEmpty()) continue
            var searchFrom = 0
            var placed = false
            while (searchFrom <= cleaned.length - target.length) {
                val idx = cleaned.indexOf(target, searchFrom)
                if (idx < 0) break
                val end = idx + target.length
                val overlaps = (idx until end).any { occupied[it] }
                if (!overlaps) {
                    for (i in idx until end) occupied[i] = true
                    relocated.add(span.copy(startIndex = idx, endIndex = end))
                    seenTerms.add(target)
                    placed = true
                    break
                }
                searchFrom = idx + 1
            }
            // Deduplicated twin term (e.g. second "均一" in "均一均一") is intentionally merged into the first span
            if (!placed && target in seenTerms) continue
        }

        return result.copy(
            correctedText = cleaned,
            spans = relocated.sortedBy { it.startIndex }
        )
    }

    private val CONTINUATION_CONNECTORS = listOf(
        "然后", "所以", "但是", "而且", "并且", "同时", "另外", "因此", "不过", "接着"
    )

    /**
     * Detects broken oral false-starts separated by comma/slash/pause
     * (e.g. "观察出/先这个/当然要，我们先把这个蛋白质结构观察出来") where short broken prefix fragments
     * are subsumed by the immediately following fuller clause.
     *
     * Handles both utterance-initial false starts and mid-sentence clause-initial false starts after
     * a sentence boundary ("。"). Strictly preserves normal slash pairs like "DNA/RNA" or "A/B"
     * and coordinate clauses connected by "然后/所以/但是".
     */
    private fun trimSubsumedFalseStarts(text: String): String {
        val sentenceSplitRegex = Regex("(?<=[。！？!?])")
        val sentences = text.split(sentenceSplitRegex)
        if (sentences.size <= 1) {
            return trimSubsumedFalseStartsInSentence(text)
        }
        return sentences.joinToString("") { part ->
            if (part.isBlank()) part else trimSubsumedFalseStartsInSentence(part)
        }
    }

    private fun trimSubsumedFalseStartsInSentence(text: String): String {
        val delimiterRegex = Regex("[,，/、]+")
        if (!delimiterRegex.containsMatchIn(text)) return text

        val parts = text.split(delimiterRegex).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size < 2) return text

        // Find the first substantial clause (>= 7 CJK chars) that could be a clean restart
        val restartIdx = parts.indexOfFirst { countCjk(it) >= 7 }
        if (restartIdx <= 0) return text

        val restartClause = parts[restartIdx]
        // Do NOT treat a preceding clause as a false-start if the next clause begins with a
        // coordinate continuation connector (e.g. "它原子数较多，然后它的电子数多").
        if (CONTINUATION_CONNECTORS.any { restartClause.startsWith(it) }) return text

        val restartCjkSet = restartClause.filter { isCjk(it) }.toSet()

        // Check how many leading short fragments (<= 6 CJK chars) are broken false-starts of restartClause
        var dropUntil = 0
        var matchedAnySubsumed = false
        for (i in 0 until restartIdx) {
            val frag = parts[i]
            val fragCjk = frag.filter { isCjk(it) }
            // Never touch Latin/code-switch slash tokens like "DNA/RNA"
            if (fragCjk.length < 2 || fragCjk.length > 6 || frag.any { it in 'A'..'Z' || it in 'a'..'z' }) {
                break
            }
            val directSubstr = restartClause.contains(fragCjk)
            val overlapRatio = fragCjk.count { it in restartCjkSet }.toFloat() / fragCjk.length
            val isStumbleConnector = fragCjk in setOf("当然要", "就是说", "然后那个", "先这个", "这个那个")

            if (directSubstr || overlapRatio >= 0.75f || (matchedAnySubsumed && isStumbleConnector)) {
                if (directSubstr || overlapRatio >= 0.75f) matchedAnySubsumed = true
                dropUntil = i + 1
            } else {
                break
            }
        }

        if (!matchedAnySubsumed || dropUntil == 0) return text

        // Reconstruct from the restart clause onward, preserving original punctuation after restartClause
        val restartPos = text.indexOf(restartClause)
        return if (restartPos >= 0) text.substring(restartPos).trim() else text
    }

    private fun isCjk(ch: Char): Boolean = ch.code in 0x4E00..0x9FFF

    private fun countCjk(s: String): Int = s.count { isCjk(it) }
}
