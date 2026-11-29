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
    }
}
