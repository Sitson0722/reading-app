package com.duiye.reader.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.duiye.reader.core.Lang
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.util.Calendar

/** 一次查词记录，即生词本条目。 */
data class WordRecord(
    val id: Long = 0,
    val word: String,
    val sentence: String,
    /** 中文版里对应的句子 */
    val zhSentence: String = "",
    val bookId: String = "",
    val bookTitle: String = "",
    val phonetic: String = "",
    val brief: String = "",
    /** DeepSeek 的解释原文，未取到时为空 */
    val answer: String = "",
    val starred: Boolean = false,
    val at: Long = 0,
)

data class ReadStats(val todayMs: Long = 0, val weekMs: Long = 0, val todayEnMs: Long = 0, val todayZhMs: Long = 0, val days: List<Long> = List(7) { 0L })

class Db(context: Context) : SQLiteOpenHelper(context, "duiye.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE word(id INTEGER PRIMARY KEY AUTOINCREMENT, word TEXT NOT NULL, sentence TEXT NOT NULL, zh TEXT, book TEXT, " +
                "title TEXT, phonetic TEXT, brief TEXT, answer TEXT, starred INTEGER DEFAULT 0, at INTEGER, UNIQUE(word, sentence))"
        )
        db.execSQL("CREATE INDEX word_at ON word(at)")
        db.execSQL("CREATE TABLE session(id INTEGER PRIMARY KEY AUTOINCREMENT, book TEXT, lang TEXT, at INTEGER, ms INTEGER)")
        db.execSQL("CREATE INDEX session_at ON session(at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) = Unit

    private val _words = MutableStateFlow<List<WordRecord>>(emptyList())
    val words: StateFlow<List<WordRecord>> = _words
    private val _stats = MutableStateFlow(ReadStats())
    val stats: StateFlow<ReadStats> = _stats

    private fun Cursor.record() = WordRecord(
        getLong(0), getString(1).orEmpty(), getString(2).orEmpty(), getString(3).orEmpty(), getString(4).orEmpty(), getString(5).orEmpty(),
        getString(6).orEmpty(), getString(7).orEmpty(), getString(8).orEmpty(), getInt(9) == 1, getLong(10),
    )

    suspend fun refresh() = withContext(Dispatchers.IO) {
        _words.value = readableDatabase.rawQuery(
            "SELECT id,word,sentence,zh,book,title,phonetic,brief,answer,starred,at FROM word ORDER BY at DESC LIMIT 5000", null
        ).use { c -> buildList { while (c.moveToNext()) add(c.record()) } }
        refreshStats()
    }

    fun find(word: String, sentence: String) = _words.value.firstOrNull { it.sentence == sentence && it.word.equals(word, true) }

    suspend fun save(r: WordRecord): WordRecord = withContext(Dispatchers.IO) {
        val v = ContentValues().apply {
            put("word", r.word); put("sentence", r.sentence); put("zh", r.zhSentence); put("book", r.bookId); put("title", r.bookTitle)
            put("phonetic", r.phonetic); put("brief", r.brief); put("answer", r.answer); put("starred", if (r.starred) 1 else 0)
            put("at", if (r.at == 0L) System.currentTimeMillis() else r.at)
        }
        val db = writableDatabase
        val old = find(r.word, r.sentence)
        val id = if (old != null) { db.update("word", v, "id=?", arrayOf(old.id.toString())); old.id } else db.insert("word", null, v)
        refresh()
        r.copy(id = id)
    }

    suspend fun remove(id: Long) = withContext(Dispatchers.IO) {
        writableDatabase.delete("word", "id=?", arrayOf(id.toString()))
        refresh()
    }

    suspend fun addSession(book: String, lang: Lang, ms: Long) = withContext(Dispatchers.IO) {
        if (ms < 1000) return@withContext
        writableDatabase.insert("session", null, ContentValues().apply {
            put("book", book); put("lang", lang.name); put("at", System.currentTimeMillis()); put("ms", ms)
        })
        refreshStats()
    }

    private fun refreshStats() {
        val cal = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        // 逐日取边界，避免夏令时切换日少算一小时
        val starts = (0..6).map { k -> (cal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, k - 6) }.timeInMillis }
        val days = LongArray(7)
        var en = 0L
        var zh = 0L
        readableDatabase.rawQuery("SELECT at, ms, lang FROM session WHERE at>=?", arrayOf(starts[0].toString())).use { c ->
            while (c.moveToNext()) {
                val d = starts.indexOfLast { it <= c.getLong(0) }.coerceAtLeast(0)
                days[d] += c.getLong(1)
                if (d == 6) if (c.getString(2) == "EN") en += c.getLong(1) else zh += c.getLong(1)
            }
        }
        _stats.value = ReadStats(days[6], days.sum(), en, zh, days.toList())
    }
}
