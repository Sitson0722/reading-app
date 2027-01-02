package com.duiye.reader.ai

import com.duiye.reader.core.Words

/** 查词的提示词与回复解析。用【】分节的纯文本，边生成边显示。 */
object WordPrompt {
    /** 选中的是一个词、一个短语，还是一整句（或半句）。问法和要的内容不同。 */
    enum class Kind { WORD, PHRASE, SENTENCE }

    fun kind(text: String, sentence: String): Kind {
        val n = Words.count(text)
        return if (n <= 1) Kind.WORD else if (n > 8 || n >= 4 && n == Words.count(sentence)) Kind.SENTENCE else Kind.PHRASE
    }

    private const val TEACHER = "你是一位英语阅读老师，帮助中文母语者读懂英文原著。"
    private const val FORMAT = "严格按下面的格式输出，每节以【】标题开头，不要使用 Markdown，不要有任何多余的话："
    private const val MISREAD = "【易混】只有当它确实可能让中文读者误解时才写这一节，例如熟词生义、固定搭配、时代用法、双关、易混近义词或特殊语法。没有就整节省略，不要写“无”"

    private val WORD = """
${TEACHER}用户给出一个单词以及它所在的句子，请用简体中文解释。

$FORMAT

【音标】词典原形与美式音标，例如 linger /ˈlɪŋɡər/
【词义】这个词最常用的一到三个意思，每个意思一行，行首写词性，例如 v. 逗留，徘徊
【句中】它在这个句子里的确切意思，再用一两句话说明在这里怎么理解（语气、搭配、指代、修辞等有助于读懂的信息）
$MISREAD

要求：准确、简洁，总共不超过 180 个汉字；句中含义必须符合上下文，不要罗列无关义项。
""".trim()

    private val PHRASE = """
${TEACHER}用户在句子里选中了连续的几个词，请把它们当成一个整体，用简体中文解释，不要逐词翻译。

$FORMAT

【原形】如果其中有固定短语，写它的词典原形，例如 gave up 写 give up；短语被宾语隔开时把宾语去掉，例如 pick the book up 写 pick up。没有固定短语就照抄选中的词
【词义】这个短语整体的意思，一到两个，每个意思一行；不是固定短语就写这几个词合起来的意思
【句中】它在这个句子里的确切意思，再用一两句话说明在这里怎么理解（语气、搭配、指代、修辞等有助于读懂的信息）
$MISREAD

要求：准确、简洁，总共不超过 180 个汉字；句中含义必须符合上下文。选中的词如果没有选全一个短语，按完整的短语解释，并在【句中】说明。
""".trim()

    private val SENTENCE = """
${TEACHER}用户选中了一整句或者句子的一大截，请用简体中文讲清楚它怎么读懂。

$FORMAT

【大意】这一截说的是什么，用自然的中文说出来
【结构】主干是什么，从句、插入语、分词短语各修饰谁，省略或倒装了什么；引用原文时用英文原词。句子简单就只用一句话说明
【易混】其中确实可能让中文读者误解的短语、熟词生义、指代或时代用法。没有就整节省略，不要写“无”

要求：准确、简洁，总共不超过 260 个汉字；只讲选中的部分，不要逐词翻译。
""".trim()

    fun system(k: Kind) = when (k) { Kind.WORD -> WORD; Kind.PHRASE -> PHRASE; Kind.SENTENCE -> SENTENCE }

    fun user(word: String, sentence: String, before: String, zh: String, book: String) = buildString {
        if (book.isNotBlank()) append("书名：").append(book).append('\n')
        if (before.isNotBlank()) append("前文：").append(before.takeLast(240)).append('\n')
        append("句子：").append(sentence).append('\n')
        if (zh.isNotBlank()) append("该句的已出版中文译文（仅供参考，可能是意译）：").append(zh.take(300)).append('\n')
        append(when (kind(word, sentence)) { Kind.WORD -> "要解释的词："; Kind.PHRASE -> "要解释的短语："; Kind.SENTENCE -> "要讲解的部分：" }).append(word)
    }

    /** whole 为真时 inContext 是整句的大意，structure 讲句子结构。 */
    class Answer(
        val headword: String, val phonetic: String, val senses: List<String>, val inContext: String, val confusion: String,
        val structure: String = "", val whole: Boolean = false,
    )

    private val SECTION = Regex("【\\s*(音标|原形|词义|句中|大意|结构|易混)[^】]*】")

    /** 允许内容不完整（流式生成中）。 */
    fun parse(text: String): Answer {
        val t = text.replace("**", "")
        val marks = SECTION.findAll(t).toList()
        val map = HashMap<String, String>()
        marks.forEachIndexed { i, m ->
            val end = marks.getOrNull(i + 1)?.range?.first ?: t.length
            // 末尾还没写完的“【…”不显示
            val body = t.substring(m.range.last + 1, end).let { b -> if (i == marks.size - 1 && b.lastIndexOf('【') > b.lastIndexOf('】')) b.substring(0, b.lastIndexOf('【')) else b }
            map[m.groupValues[1]] = body.trim(' ', '\n', '：', ':')
        }
        val head = map["音标"] ?: map["原形"].orEmpty()
        val slash = head.indexOfFirst { it == '/' || it == '[' }
        val confusion = map["易混"].orEmpty()
        return Answer(
            headword = (if (slash >= 0) head.substring(0, slash) else head).trim(),
            phonetic = if (slash >= 0) head.substring(slash).lines().first().trim() else "",
            senses = map["词义"].orEmpty().lines().map { it.trim().trimStart('-', '•', ' ') }.filter { it.isNotEmpty() },
            inContext = (map["句中"] ?: map["大意"]).orEmpty().ifEmpty { if (marks.isEmpty()) t.trim() else "" },
            confusion = if (confusion.trim('。', '.', ' ') in setOf("无", "没有", "暂无", "省略")) "" else confusion,
            structure = map["结构"].orEmpty(),
            whole = "大意" in map || "结构" in map,
        )
    }
}
