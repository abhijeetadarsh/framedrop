package com.example.framedrop

internal object GroupRecovery {
    const val WIDTH = 1047

    // Same GF(256) and Cauchy matrix as the Python sender.
    private val powers = IntArray(510)
    private val logs = IntArray(256)
    init {
        var value = 1
        for (i in 0 until 255) {
            powers[i] = value
            powers[i + 255] = value
            logs[value] = i
            value = value shl 1
            if (value >= 256) value = value xor 0x11d
        }
    }

    private fun multiply(a: Int, b: Int) =
        if (a == 0 || b == 0) 0 else powers[logs[a] + logs[b]]

    private fun inverse(a: Int) = powers[255 - logs[a]]

    private fun addScaled(target: ByteArray, source: ByteArray, scale: Int) {
        for (i in source.indices) {
            target[i] = (target[i].toInt() xor multiply(scale, source[i].toInt() and 255)).toByte()
        }
    }

    fun restore(start: Int, size: Int, lastLength: Int, chunks: MutableMap<Int, ByteArray>,
                parity: Map<Int, ByteArray>, groupSize: Int) {
        val missing = (0 until size).filter { start + it !in chunks }
        if (missing.isEmpty()) return
        val rows = parity.keys.take(missing.size)
        val rhs = rows.map { parity.getValue(it).clone() }
        val matrix = rows.mapIndexed { i, row ->
            fun coefficient(column: Int) = inverse(column xor (groupSize + row))
            for (column in 0 until size) {
                chunks[start + column]?.let { addScaled(rhs[i], it, coefficient(column)) }
            }
            ByteArray(missing.size) { coefficient(missing[it]).toByte() }
        }
        // Every square Cauchy submatrix is nonsingular, including each leading minor.
        for (i in missing.indices) {
            val scale = inverse(matrix[i][i].toInt() and 255)
            for (array in listOf(matrix[i], rhs[i])) {
                for (j in array.indices) array[j] = multiply(scale, array[j].toInt() and 255).toByte()
            }
            for (j in missing.indices) {
                if (j == i) continue
                val factor = matrix[j][i].toInt() and 255
                addScaled(matrix[j], matrix[i], factor)
                addScaled(rhs[j], rhs[i], factor)
            }
        }
        missing.forEachIndexed { i, column ->
            chunks[start + column] = if (column == size - 1) rhs[i].copyOf(lastLength) else rhs[i]
        }
    }
}
