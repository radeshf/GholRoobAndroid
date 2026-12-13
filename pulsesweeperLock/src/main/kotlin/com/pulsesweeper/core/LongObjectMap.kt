package com.pulsesweeper.core

/**
 * Minimal open-addressing `Long -> V` map. Unlike `HashMap<Long, V>` a lookup never boxes the key,
 * so the render loop can query thousands of sections per second without allocating.
 */
internal class LongObjectMap<V : Any>(initialCapacity: Int = 64) {

    private var keys: LongArray
    private var vals: Array<Any?>

    var size: Int = 0
        private set

    init {
        var cap = 16
        while (cap < initialCapacity) cap = cap shl 1
        keys = LongArray(cap)
        vals = arrayOfNulls(cap)
    }

    private fun slot(key: Long, mask: Int): Int {
        val h = key * -0x61c8864680b583ebL
        return ((h ushr 32).toInt() xor h.toInt()) and mask
    }

    @Suppress("UNCHECKED_CAST")
    operator fun get(key: Long): V? {
        val mask = keys.size - 1
        var i = slot(key, mask)
        while (true) {
            val v = vals[i] ?: return null
            if (keys[i] == key) return v as V
            i = (i + 1) and mask
        }
    }

    fun put(key: Long, value: V) {
        if ((size + 1) * 4 > keys.size * 3) grow()
        insert(keys, vals, key, value)
    }

    fun clear() {
        java.util.Arrays.fill(vals, null)
        size = 0
    }

    @Suppress("UNCHECKED_CAST")
    fun forEach(action: (Long, V) -> Unit) {
        for (i in keys.indices) {
            val v = vals[i] ?: continue
            action(keys[i], v as V)
        }
    }

    private fun insert(k: LongArray, v: Array<Any?>, key: Long, value: V) {
        val mask = k.size - 1
        var i = slot(key, mask)
        while (true) {
            if (v[i] == null) {
                k[i] = key
                v[i] = value
                size++
                return
            }
            if (k[i] == key) {
                v[i] = value
                return
            }
            i = (i + 1) and mask
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun grow() {
        val oldKeys = keys
        val oldVals = vals
        val cap = oldKeys.size shl 1
        val nk = LongArray(cap)
        val nv = arrayOfNulls<Any>(cap)
        size = 0
        for (i in oldKeys.indices) {
            val v = oldVals[i] ?: continue
            insert(nk, nv, oldKeys[i], v as V)
        }
        keys = nk
        vals = nv
    }
}
