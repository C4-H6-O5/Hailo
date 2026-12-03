package com.hailo.app.model

data class BlePacket(
    val eventHash: Int,
    val userShortId: Long,
    val skillMask: Int,
    val nonce: Int,
) {
    fun toBytes(): ByteArray {
        val out = ByteArray(SIZE)
        out.putInt(0, eventHash)
        out.putLong(4, userShortId)
        out.putInt(12, skillMask)
        out.putInt(16, nonce)
        return out
    }

    companion object {
        const val SIZE = 20

        fun fromBytes(b: ByteArray): BlePacket? {
            if (b.size < SIZE) return null
            return BlePacket(b.getInt(0), b.getLong(4), b.getInt(12), b.getInt(16))
        }
    }
}

private fun ByteArray.putInt(o: Int, v: Int) {
    for (i in 0 until 4) this[o + i] = (v ushr (24 - 8 * i)).toByte()
}

private fun ByteArray.putLong(o: Int, v: Long) {
    for (i in 0 until 8) this[o + i] = (v ushr (56 - 8 * i)).toByte()
}

private fun ByteArray.getInt(o: Int): Int {
    var r = 0
    for (i in 0 until 4) r = (r shl 8) or (this[o + i].toInt() and 0xFF)
    return r
}

private fun ByteArray.getLong(o: Int): Long {
    var r = 0L
    for (i in 0 until 8) r = (r shl 8) or (this[o + i].toLong() and 0xFF)
    return r
}
