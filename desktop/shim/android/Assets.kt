package android.content.res

import java.io.File
import java.io.InputStream

class AssetManager(val root: File) {
    fun file(name: String) = File(root, name)
    fun open(name: String): InputStream = file(name).inputStream()
}
