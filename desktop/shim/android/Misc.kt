package android.net

import java.io.File

class Uri(val file: File) {
    val scheme = "file"
    val lastPathSegment: String? get() = file.name
    override fun equals(other: Any?) = other is Uri && other.file == file
    override fun hashCode() = file.hashCode()
}
