@file:Suppress("UNUSED_PARAMETER")

package android.database.sqlite

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import java.io.File
import java.sql.Connection
import java.sql.DriverManager

class SQLiteDatabase(private val c: Connection) {
    private fun exec(sql: String, args: List<Any?>): Int = c.prepareStatement(sql).use { s ->
        args.forEachIndexed { i, a -> s.setObject(i + 1, a) }
        s.executeUpdate()
    }

    @Synchronized fun execSQL(sql: String) { c.createStatement().use { it.execute(sql) } }

    @Synchronized fun rawQuery(sql: String, args: Array<String>?): Cursor = c.prepareStatement(sql).use { s ->
        // 安卓的参数都按文本绑定，与整数列比较时由列的类型转换；这里同样处理
        args?.forEachIndexed { i, a -> s.setString(i + 1, a) }
        s.executeQuery().use { Cursor(it) }
    }

    @Synchronized fun insert(table: String, hack: String?, v: ContentValues): Long {
        val k = v.map.keys
        exec("INSERT INTO $table(${k.joinToString(",")}) VALUES(${k.joinToString(",") { "?" }})", v.map.values.toList())
        return c.createStatement().use { s -> s.executeQuery("SELECT last_insert_rowid()").use { it.next(); it.getLong(1) } }
    }

    @Synchronized fun update(table: String, v: ContentValues, where: String, args: Array<String>): Int =
        exec("UPDATE $table SET ${v.map.keys.joinToString(",") { "$it=?" }} WHERE $where", v.map.values + args)

    @Synchronized fun delete(table: String, where: String, args: Array<String>): Int = exec("DELETE FROM $table WHERE $where", args.toList())
}

abstract class SQLiteOpenHelper(context: Context, name: String, factory: Any?, private val version: Int) {
    private val file = File(context.filesDir, name)

    val writableDatabase: SQLiteDatabase by lazy {
        // 驱动的本地库解压到自己的缓存目录，不受 /tmp 挂载选项影响
        System.setProperty("org.sqlite.tmpdir", context.cacheDir.path)
        val c = DriverManager.getConnection("jdbc:sqlite:${file.path}")
        val db = SQLiteDatabase(c)
        db.execSQL("PRAGMA journal_mode=WAL")
        db.execSQL("PRAGMA synchronous=NORMAL")
        val old = db.rawQuery("PRAGMA user_version", null).let { it.moveToFirst(); it.getInt(0) }
        if (old == 0) onCreate(db) else if (old < version) onUpgrade(db, old, version)
        if (old != version) db.execSQL("PRAGMA user_version=$version")
        db
    }
    val readableDatabase get() = writableDatabase

    abstract fun onCreate(db: SQLiteDatabase)
    abstract fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int)
}
