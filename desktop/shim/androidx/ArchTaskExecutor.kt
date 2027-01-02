package androidx.arch.core.executor

/** lifecycle 库用它检查主线程；桌面上由 Compose 保证，不再检查。 */
class ArchTaskExecutor private constructor() {
    fun isMainThread() = true

    companion object {
        private val it = ArchTaskExecutor()
        @JvmStatic fun getInstance() = it
    }
}
