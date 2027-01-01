package com.duiye.reader.ai

/** 查词的提示词与回复解析。用【】分节的纯文本，边生成边显示。 */
object WordPrompt {
    val SYSTEM = """
你是一位英语阅读老师，帮助中文母语者读懂英文原著。用户给出一个单词或短语以及它所在的句子，请用简体中文解释。

严格按下面的格式输出，每节以【】标题开头，不要使用 Markdown，不要有任何多余的话：

【音标】词典原形与美式音标，例如 linger /ˈlɪŋɡər/；短语没有音标就只写原形
【词义】这个词最常用的一到三个意思，每个意思一行，行首写词性，例如 v. 逗留，徘徊
【句中】它在这个句子里的确切意思，再用一两句话说明在这里怎么理解（语气、搭配、指代、修辞等有助于读懂的信息）
【易混】只有当它确实可能让中文读者误解时才写这一节，例如熟词生义、固定搭配、时代用法、双关、易混近义词或特殊语法。没有就整节省略，不要写“无”

要求：准确、简洁，总共不超过 180 个汉字；句中含义必须符合上下文，不要罗列无关义项。
""".trim()

    fun user(word: String, sentence: String, before: String, zh: String, book: String) = buildString {
        if (book.isNotBlank()) append("书名：").append(book).append('\n')
        if (before.isNotBlank()) append("前文：").append(before.takeLast(240)).append('\n')
        append("句子：").append(sentence).append('\n')
        if (zh.isNotBlank()) append("该句的已出版中文译文（仅供参考，可能是意译）：").append(zh.take(300)).append('\n')
        append("要解释的词：").append(word)
    }

    class Answer(val headword: String, val phonetic: String, val senses: List<String>, val inContext: String, val confusion: String) {
        val isEmpty get() = senses.isEmpty() && inContext.isEmpty()
    }

    private val SECTION = Regex("【\\s*(音标|词义|句中|易混)[^】]*】")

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
        val head = map["音标"].orEmpty()
        val slash = head.indexOfFirst { it == '/' || it == '[' }
        val confusion = map["易混"].orEmpty()
        return Answer(
            headword = (if (slash >= 0) head.substring(0, slash) else head).trim(),
            phonetic = if (slash >= 0) head.substring(slash).lines().first().trim() else "",
            senses = map["词义"].orEmpty().lines().map { it.trim().trimStart('-', '•', ' ') }.filter { it.isNotEmpty() },
            inContext = map["句中"].orEmpty().ifEmpty { if (marks.isEmpty()) t.trim() else "" },
            confusion = if (confusion.trim('。', '.', ' ') in setOf("无", "没有", "暂无", "省略")) "" else confusion,
        )
    }
}
