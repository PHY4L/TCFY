package com.phy4l.tcfy.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechFluencyCleanerTest {

    @Test
    fun removesStutteredPhraseRepetitionsAcrossSpacesAndCommas() {
        assertEquals(
            "液体一般是均一的",
            SpeechFluencyCleaner.clean("液体一般是均一 均一的")
        )
        assertEquals(
            "这些是我自己",
            SpeechFluencyCleaner.clean("这些是我自己，我自己")
        )
        assertEquals(
            "我们可以先看这个蛋白质",
            SpeechFluencyCleaner.clean("我们可以我们可以先看这个这个蛋白质")
        )
        assertEquals(
            "we should observe the protein structure",
            SpeechFluencyCleaner.clean("we should, we should observe the the protein structure")
        )
    }

    @Test
    fun strictlyPreservesValidScientificReduplicationsAndSlashTerms() {
        assertEquals(
            "细胞内发生液液分离形成无膜细胞器",
            SpeechFluencyCleaner.clean("细胞内发生液液分离形成无膜细胞器")
        )
        assertEquals(
            "这两个集合存在一一对应关系，我们慢慢研究研究",
            SpeechFluencyCleaner.clean("这两个集合存在一一对应关系，我们慢慢研究研究")
        )
        assertEquals(
            "DNA/RNA聚合酶催化转录过程",
            SpeechFluencyCleaner.clean("DNA/RNA聚合酶催化转录过程")
        )
    }

    @Test
    fun trimsSubsumedBrokenFalseStartPrefixesBeforeCompleteClause() {
        assertEquals(
            "我们先把这个蛋白质结构观察出来",
            SpeechFluencyCleaner.clean("观察出/先这个/当然要，我们先把这个蛋白质结构观察出来")
        )
        assertEquals(
            "我们先把这个蛋白质结构观察出来",
            SpeechFluencyCleaner.clean("观察出，我们先把这个蛋白质结构观察出来")
        )
    }

    @Test
    fun stripsLeadingOralFillerBurstsWithoutLosingContent() {
        assertEquals(
            "今天继续讲半胱氨酸的二硫键",
            SpeechFluencyCleaner.clean("嗯，呃，那个，今天继续讲半胱氨酸的二硫键")
        )
        assertEquals(
            "回过头来我们再去对这个小分子进行化学修饰",
            SpeechFluencyCleaner.clean("回过头来我们再去呃对这个小分子进行化学修饰")
        )
    }

    @Test
    fun cleansRealLectureSingleSyllableCascadingAndBridgedStutters() {
        // Real classroom examples from lecture_20261128_085154_778 diagnostic dump
        assertEquals(
            "他们的目标是生成一个结合位点",
            SpeechFluencyCleaner.clean("他他们的目标是生成一个结合位点")
        )
        assertEquals(
            "我们先第一步把蛋白质结构解析出来",
            SpeechFluencyCleaner.clean("我们先第一第第一步把蛋白质结构解析出来")
        )
        assertEquals(
            "比较常规的方法比较难",
            SpeechFluencyCleaner.clean("比较比较比较常规的方法比较难")
        )
        assertEquals(
            "我们去估算一下它的结合自由能有多大",
            SpeechFluencyCleaner.clean("我们去估算一下它的结合就结合自由能有多大")
        )
        assertEquals(
            "他这是目标",
            SpeechFluencyCleaner.clean("他这是这个这是目标")
        )
        assertEquals(
            "这就是这个像蓝色的蛋白质结构",
            SpeechFluencyCleaner.clean("这就是这个还这个像蓝色的蛋白质结构")
        )
        assertEquals(
            "直接把其中一个点位变掉",
            SpeechFluencyCleaner.clean("直接把其中一个点位，把其中一个点位变掉")
        )
        assertEquals(
            "所以我们需要很多的计算资源",
            SpeechFluencyCleaner.clean("所以我们需要很我们需要很多的计算资源")
        )
        assertEquals(
            "如果大家有兴趣可以看一下",
            SpeechFluencyCleaner.clean("如果如果大家如果大家有兴趣可以看一下")
        )
        assertEquals(
            "还是我目前现在做的工作，下面就介绍一下",
            SpeechFluencyCleaner.clean("还是我目前现现在做的工作，下下面就介绍一下")
        )
        assertEquals(
            "它原子数较多，然后它的电子数多",
            SpeechFluencyCleaner.clean("它原子数较多，分，然后它的它的电子数多")
        )
        assertEquals(
            "这是这样一个过程，我们进行试验验证",
            SpeechFluencyCleaner.clean("这是这样一个一个过程，我们进行试试验验证")
        )
    }

    @Test
    fun preservesValidGrammarAndScientificTermsUnderExpandedRules() {
        assertEquals(
            "我们一个一个地分析这些目标的目的的实现过程",
            SpeechFluencyCleaner.clean("我们一个一个地分析这些目标的目的的实现过程")
        )
        assertEquals(
            "喜欢就喜欢。我们可以先试试看。",
            SpeechFluencyCleaner.clean("喜欢就喜欢。我们可以先试试看。")
        )
        assertEquals(
            "最简单的相互作用就是拍拍堆积",
            SpeechFluencyCleaner.clean("最简单的相互作用就是拍拍拍拍堆积")
        )
    }

    @Test
    fun cleansMidSentenceSubsumedFalseStartAfterSentenceBoundary() {
        assertEquals(
            "下面看第二个问题。我们先把这个蛋白质结构观察出来",
            SpeechFluencyCleaner.clean("下面看第二个问题。观察出，我们先把这个蛋白质结构观察出来")
        )
    }
}
