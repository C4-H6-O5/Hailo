package com.hailo.app.model

data class BlePacket(
    val eventHash: Int,
    val userShortId: Long,
    val skillMask: Int,
    val nonce: Int,
) {
    val pureSkillMask: Int get() = skillMask and SKILL_BITS_MASK
    val interestTag: Int get() = (skillMask ushr 16) and 0xFFFF
    fun isInterestedIn(myId: Long): Boolean = interestTag != 0 && interestTag == interestTagFor(myId)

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
        const val SKILL_BITS_MASK = 0x0000FFFF

        fun interestTagFor(peerId: Long): Int {
            val h = (peerId xor (peerId ushr 32)).toInt() and 0xFFFF
            return if (h == 0) 1 else h
        }

        fun packSkillAndInterest(skillMask: Int, targetPeerId: Long?): Int {
            val tag = targetPeerId?.let(::interestTagFor) ?: 0
            return (skillMask and SKILL_BITS_MASK) or (tag shl 16)
        }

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
