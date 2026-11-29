package com.phy4l.tcfy.audio

/**
 * Pure JVM offline speech disfluency & stutter cleaner (<1ms per sentence).
 *
 * Cleans common lecture oral disfluencies while strictly preserving legitimate scientific
 * compounds and reduplications (e.g. "液液分离", "一一对应", "层层递进", "研究研究", "DNA/RNA"):
 *
 * 1. Separated/punctuated stuttered phrase repetitions:
 *    - "液体一般是均一 均一的" -> "液体一般是均一的"
 *    - "这些是我自己，我自己" -> "这些是我自己"
 *    - "we should, we should check" -> "we should check"
 * 2. Immediate multi-character stutters (>=2 chars, excluding whitelisted natural ABAB verbs):
 *    - "这个这个" -> "这个", "我们可以我们可以" -> "我们可以"
 *    - NEVER touches single-char AA compounds like "液液分离", "常常", "往往", "慢慢".
 * 3. Broken false-start prefix restarts before a complete clause:
 *    - "观察出，我们先把这个蛋白质结构观察出来" -> "我们先把这个蛋白质结构观察出来"
 *    - "观察出/先这个/我们先把这个蛋白质结构观察出来" -> "我们先把这个蛋白质结构观察出来"
 *
 * Non-destructive: callers always store the original untouched ASR text in `rawText`.
 */
object SpeechFluencyCleaner {

    // Whitelisted natural Chinese ABAB expressions that must never be collapsed
    private val LEGITIMATE_ABAB = setOf(
        "研究", "讨论", "考虑", "分析", "思考", "观察", "比较", "体会",
        "了解", "检查", "测试", "实验", "练习", "复习", "整理", "商量",
        "休息", "放松", "介绍", "解释", "说明", "学习", "交流", "沟通",
        "打听", "收拾", "活动", "运动", "注意", "提醒", "欣赏", "鼓励"
    )

    // Separated CJK phrase stutter: e.g. "均一 均一", "我自己，我自己", "这个、这个"
    private val SEPARATED_CJK_STUTTER = Regex(
        "([\\u4E00-\\u9FFF]{2,8})(?:[\\s,，、；;…·/]+)\\1"
    )

    // Contiguous multi-char CJK stutter: e.g. "这个这个", "我们可以我们可以" (never matches 1-char AA like "液液")
    private val CONTIGUOUS_CJK_STUTTER = Regex(
        "([\\u4E00-\\u9FFF]{2,6})\\1"
    )

    // English word/phrase stutter across space or comma: e.g. "the the", "we should, we should"
    private val ENGLISH_STUTTER = Regex(
        "(?i)\\b([A-Za-z]+(?:\\s+[A-Za-z]+){0,3})(?:\\s*[,，]?\\s+)\\1\\b"
    )

    // Leading standalone oral hesitation fillers
    private val LEADING_FILLER = Regex(
        "^(?:(?:嗯+|呃+|啊+|额+|那个|就是说|uh+|um+|er+)\\s*[,，、\\s]+)+"
    )

    fun clean(rawText: String): String {
        if (rawText.isBlank()) return rawText
        var text = rawText.trim()

        // 1. Strip obvious leading hesitation bursts (only if meaningful text remains)
        val afterFiller = text.replace(LEADING_FILLER, "").trim()
        if (afterFiller.length >= 4) {
            text = afterFiller
        }

        // 2. Collapse separated CJK phrase stutters ("均一 均一的" -> "均一的", "我自己，我自己" -> "我自己")
        var prev: String
        var guard = 0
        do {
            prev = text
            text = text.replace(SEPARATED_CJK_STUTTER) { match ->
                val phrase = match.groupValues[1]
                // Keep natural ABAB verbs when only separated by nothing? Here they ARE separated by pause/comma/space,
                // so "均一 均一" or "我自己，我自己" is clearly a stutter.
                phrase
            }
            guard++
        } while (text != prev && guard < 4)

        // 3. Collapse contiguous multi-char CJK stutters while protecting legitimate ABAB verbs
        //    and NEVER touching 1-char AA compounds like "液液分离"
        guard = 0
        do {
            prev = text
            text = text.replace(CONTIGUOUS_CJK_STUTTER) { match ->
                val phrase = match.groupValues[1]
                if (phrase in LEGITIMATE_ABAB) match.value else phrase
            }
            guard++
        } while (text != prev && guard < 4)

        // 4. Collapse English word/phrase stutters ("the the protein" -> "the protein")
        guard = 0
        do {
            prev = text
            text = text.replace(ENGLISH_STUTTER) { match -> match.groupValues[1] }
            guard++
        } while (text != prev && guard < 4)

        // 5. Trim broken false-start prefixes subsumed by the following complete restart clause
        text = trimSubsumedFalseStarts(text)

        return text.replace(Regex("\\s{2,}"), " ").trim()
    }

    /**
     * Detects broken oral false-starts at the beginning of an utterance separated by comma/slash/pause
     * (e.g. "观察出/先这个/我们先把这个蛋白质结构观察出来") where short broken prefix fragments are
     * subsumed by the immediately following fuller clause.
     *
     * Strictly preserves normal slash pairs like "DNA/RNA" or "A/B" by requiring CJK fragments
     * and high character overlap with a longer complete restart clause.
     */
    private fun trimSubsumedFalseStarts(text: String): String {
        val delimiterRegex = Regex("[,，/、]+")
        if (!delimiterRegex.containsMatchIn(text)) return text

        val parts = text.split(delimiterRegex).map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.size < 2) return text

        // Find the first substantial clause (>= 7 CJK chars) that could be a clean restart
        val restartIdx = parts.indexOfFirst { countCjk(it) >= 7 }
        if (restartIdx <= 0) return text

        val restartClause = parts[restartIdx]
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

            if (directSubstr || overlapRatio >= 0.65f || (matchedAnySubsumed && isStumbleConnector)) {
                if (directSubstr || overlapRatio >= 0.65f) matchedAnySubsumed = true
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
