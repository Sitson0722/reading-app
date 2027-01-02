@file:Suppress("UNUSED_PARAMETER")

package androidx.activity.result.contract

import android.net.Uri
import com.duiye.reader.platform.Files

/** 在后台线程上同步执行的“打开一个系统界面并取回结果”。 */
abstract class ActivityResultContract<I, O> { abstract fun run(i: I): O }

object ActivityResultContracts {
    class OpenMultipleDocuments : ActivityResultContract<Array<String>, List<Uri>>() {
        override fun run(i: Array<String>) = Files.open().map(::Uri)
    }

    class CreateDocument(type: String) : ActivityResultContract<String, Uri?>() {
        override fun run(i: String) = Files.save(i)?.let(::Uri)
    }
}
