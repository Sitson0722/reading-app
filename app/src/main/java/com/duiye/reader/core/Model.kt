package com.duiye.reader.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class Lang {
    @SerialName("en") EN,
    @SerialName("zh") ZH;

    val other: Lang get() = if (this == EN) ZH else EN
}

/** 段落内的行内样式，[s, e) 为字符区间；note 不为空时是注释标记，指向 Edition.notes。 */
@Serializable
data class Span(val s: Int, val e: Int, val k: Int = 0, val note: String? = null) {
    companion object {
        const val ITALIC = 1
        const val BOLD = 2
        const val SUP = 4
    }
}

@Serializable
enum class BlockType {
    @SerialName("p") P,
    @SerialName("h1") H1,
    @SerialName("h2") H2,
    @SerialName("h3") H3,
    @SerialName("q") QUOTE,
    @SerialName("i") IMAGE,
    @SerialName("r") RULE;

    val isHeading get() = this == H1 || this == H2 || this == H3
}

@Serializable
data class Block(
    val t: BlockType = BlockType.P,
    val s: String = "",
    val sp: List<Span> = emptyList(),
    /** 图片文件名，相对于书籍目录下的 img/ */
    val img: String? = null,
)

/** 章节覆盖 blocks 的 [start, end)。 */
@Serializable
data class Chapter(val title: String, val start: Int, val end: Int, val level: Int = 0)

/** 一本书的一个语言版本。 */
@Serializable
data class Edition(
    val lang: Lang,
    val title: String,
    val author: String = "",
    val blocks: List<Block>,
    val chapters: List<Chapter>,
    val notes: Map<String, String> = emptyMap(),
) {
    /** 显示用的章节名；没有分章的书显示书名。 */
    fun heading(chapter: Int): String {
        val t = chapters[chapter].title
        val whole = if (lang == Lang.ZH) Chapters.WHOLE_ZH else Chapters.WHOLE_EN
        // 很长的书会再切成几段，名字形如“正文 (2)”
        return if (title.isNotBlank() && (t == whole || t.startsWith("$whole ("))) title + t.substring(whole.length) else t
    }

    fun chapterAt(block: Int): Int {
        var lo = 0
        var hi = chapters.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (chapters[mid].start <= block) lo = mid else hi = mid - 1
        }
        return lo
    }
}

/** 正文中的一个精确位置。 */
@Serializable
data class Pos(val block: Int, val char: Int = 0) : Comparable<Pos> {
    override fun compareTo(other: Pos): Int =
        if (block != other.block) block.compareTo(other.block) else char.compareTo(other.char)
}
