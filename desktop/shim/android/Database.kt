package android.database

import java.io.Closeable
import java.sql.ResultSet

/** 一次读完再关闭语句，调用方不必担心结果集悬着。 */
class Cursor(r: ResultSet) : Closeable {
    private val rows = ArrayList<Array<Any?>>()
    private var at = -1

    init { val n = r.metaData.columnCount; while (r.next()) rows.add(Array(n) { r.getObject(it + 1) }) }

    fun moveToFirst(): Boolean { at = 0; return rows.isNotEmpty() }
    fun moveToNext(): Boolean = ++at < rows.size
    fun getString(i: Int): String? = rows[at][i]?.toString()
    fun getLong(i: Int): Long = (rows[at][i] as? Number)?.toLong() ?: 0L
    fun getInt(i: Int): Int = getLong(i).toInt()
    override fun close() = Unit
}
