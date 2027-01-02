package android.util

open class LruCache<K : Any, V : Any>(private val max: Int) {
    private val map = LinkedHashMap<K, V>(16, 0.75f, true)
    private var size = 0

    protected open fun sizeOf(key: K, value: V) = 1

    @Synchronized fun get(k: K): V? = map[k]

    @Synchronized fun put(k: K, v: V) {
        map.put(k, v)?.let { size -= sizeOf(k, it) }
        size += sizeOf(k, v)
        val it = map.entries.iterator()
        while (size > max && it.hasNext()) { val e = it.next(); size -= sizeOf(e.key, e.value); it.remove() }
    }
}
