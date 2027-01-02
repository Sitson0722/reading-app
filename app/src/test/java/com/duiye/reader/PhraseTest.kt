package com.duiye.reader

import com.duiye.reader.ai.WordPrompt
import com.duiye.reader.core.Lexicon
import com.duiye.reader.core.Words
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** 选几个词一起查：扩选规则、离线释义、提问方式。 */
class PhraseTest {
    private val assets = File("src/main/assets").takeIf { it.exists() } ?: File("../app/src/main/assets")
    private val lex by lazy { Lexicon(File(assets, "dict.tsv.gz").inputStream()) }

    private val text = "He said no. She had finally given up hope, \"really\" and truly, in 1905. Then he left."
    private fun pick(from: String, to: Int) = Words.span(text, Words.at(text, text.indexOf(from))!!, to).let { text.substring(it.first, it.last + 1) }
    private fun pick(from: String, to: String) = pick(from, text.indexOf(to))

    @Test fun spanTakesWholeWords() {
        assertEquals("given up", pick("given", "up hope"))
        assertEquals("往回选", "finally given", pick("given", "inally"))
        assertEquals("落在空格和标点上时不多带词", "given up hope", pick("given", text.indexOf(", \"really")))
        assertEquals("落在引号上", "given up hope", pick("given", text.indexOf("\"really")))
        assertEquals("数字也能选到", "truly, in 1905", pick("truly", "905"))
        assertEquals("原地不动就是一个词", "given", pick("given", "iven"))
    }

    @Test fun spanStaysInSentence() {
        assertEquals("truly, in 1905", pick("truly", "left"))
        assertEquals("She had finally", pick("finally", "said"))
    }

    @Test fun endsOfSelection() {
        val r = text.indexOf("given")..text.indexOf("hope") + 3
        assertEquals("given", text.substring(Words.first(text, r)))
        assertEquals("hope", text.substring(Words.last(text, r)))
    }

    private fun whole(s: String) = lex.phrase(s).whole?.word
    private fun parts(s: String) = lex.phrase(s).parts.map { it.word }

    @Test fun findsPhrasesInAnyForm() {
        assertEquals("give up", whole("gave up"))
        assertEquals("give up", whole("Giving up"))
        assertEquals("leave behind", whole("left behind"))
        assertEquals("make up one's mind", whole("made up his mind"))
        assertEquals("pull oneself together", whole("pulled himself together"))
        assertEquals("look forward to", whole("looked forward to"))
        assertEquals("两头多带了虚词", "take a look", whole("to take a look"))
        assertEquals("take a look at", whole("take a look at the"))
        assertTrue(lex.phrase("out of the question").whole!!.meaning.startsWith("不可能"))
    }

    @Test fun listsPartsWhenThereIsNoEntry() {
        assertEquals(listOf("look forward to", "seeing"), parts("was looking forward to seeing"))
        assertEquals("被宾语隔开的短语", listOf("pick up", "heavy", "book"), parts("picked the heavy book up"))
        assertFalse("小词后面还有宾语就不算", "put on" in parts("put the book on the table"))
        // 以前会错拿连字符前面那个词的释义当成整个短语的
        assertEquals("只写着“某某的过去式”的词条换成原形", listOf("cheek", "burn"), parts("cheeks burned"))
        assertNull(whole("eighty-seven cents. And the"))
        assertFalse("不跨标点", "give up" in parts("give, up"))
        assertTrue(parts("She had been looking forward to seeing the magnificent cathedral whose extraordinary windows everybody admired throughout neighbouring countries").let { it.size <= 8 && "look forward to" in it })
    }

    @Test fun lookupOfSingleWordsIsUnchanged() {
        assertEquals("walk", lex.lookup("walks")?.word)
        assertEquals("left", lex.lookup("left")?.word)
        assertNull(lex.lookup("gave up hope entirely"))
    }

    @Test fun longSentenceIsFast() {
        val s = "her his it them that ".repeat(12) + "give her up"
        lex.phrase("give up")
        val t = System.nanoTime()
        lex.phrase(s)
        assertTrue((System.nanoTime() - t) / 1_000_000 < 500)
    }

    @Test fun asksDifferentlyByLength() {
        val s = "She had finally given up hope, really and truly, in 1905."
        assertEquals(WordPrompt.Kind.WORD, WordPrompt.kind("given", s))
        assertEquals(WordPrompt.Kind.WORD, WordPrompt.kind("well-known", s))
        assertEquals(WordPrompt.Kind.PHRASE, WordPrompt.kind("given up", s))
        assertEquals(WordPrompt.Kind.SENTENCE, WordPrompt.kind("She had finally given up hope, really and truly, in 1905", s))
        assertEquals(WordPrompt.Kind.SENTENCE, WordPrompt.kind("That was all indeed", "That was all indeed."))
        assertEquals("两三个词的短句仍按短语解释", WordPrompt.Kind.PHRASE, WordPrompt.kind("Never mind", "Never mind."))
        assertTrue(WordPrompt.user("given up", s, "", "", "").endsWith("要解释的短语：given up"))
    }

    @Test fun parsesPhraseAndSentenceAnswers() {
        val a = WordPrompt.parse("【原形】give up\n【词义】放弃\n认输\n【句中】她彻底不抱希望了。\n【易混】无")
        assertEquals("give up", a.headword)
        assertEquals("", a.phonetic)
        assertEquals(listOf("放弃", "认输"), a.senses)
        assertFalse(a.whole)
        val b = WordPrompt.parse("【大意】她终于死心了。\n【结构】主干是 She had given up hope。\n【易")
        assertTrue(b.whole)
        assertEquals("她终于死心了。", b.inContext)
        assertEquals("主干是 She had given up hope。", b.structure)
    }
}
