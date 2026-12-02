package com.hailo.app.model

import com.hailo.app.crypto.EventCrypto

data class BlePacket(
    val eventHash: Int,
    val userShortId: Long,
    val skillMask: Int,
    val nonce: Int
) {
    fun toBytes(): ByteArray {
        val out = ByteArray(SIZE)
        out.putInt(0, eventHash)
        out.putLong(4, userShortId)
        out.putInt(12, skillMask)
        out.putInt(16, nonce)
        return out
    }

    fun toEncryptedBytes(key16: ByteArray): ByteArray {
        val raw = toBytes()
        val encrypted = EventCrypto.encryptBleBlock(raw.copyOfRange(4, SIZE), key16)
        val out = ByteArray(SIZE)
        raw.copyInto(out, destinationOffset = 0, startIndex = 0, endIndex = 4)
        encrypted.copyInto(out, destinationOffset = 4, startIndex = 0, endIndex = 16)
        return out
    }

    companion object {
        const val SIZE = 20

        fun rawEventHash(b: ByteArray): Int? = if (b.size < SIZE) null else b.getInt(0)

        fun fromBytes(b: ByteArray): BlePacket? {
            if (b.size < SIZE) return null
            return BlePacket(b.getInt(0), b.getLong(4), b.getInt(12), b.getInt(16))
        }

        fun fromEncryptedBytes(b: ByteArray, key16: ByteArray): BlePacket? {
            if (b.size < SIZE) return null
            val decrypted = EventCrypto.decryptBleBlock(b.copyOfRange(4, SIZE), key16) ?: return null
            if (decrypted.size < 16) return null
            val userShortId = decrypted.getLong(0)
            val skillMask = decrypted.getInt(8)
            val nonce = decrypted.getInt(12)
            // Upper 16 bits of skillMask are always 0; rejects wrong-key garbage cleanly.
            if ((skillMask ushr 16) != 0) return null
            return BlePacket(b.getInt(0), userShortId, skillMask, nonce)
        }

        fun encodeEncryptedName(name: String, key16: ByteArray?): ByteArray? {
            val clean = name.trim()
            if (clean.isEmpty()) return null
            val utf8 = truncateUtf8(clean, MAX_NAME_BYTES)
            if (utf8.isEmpty()) return null
            val block = ByteArray(16)
            block[0] = utf8.size.toByte()
            utf8.copyInto(block, destinationOffset = 1)
            return if (key16 != null) EventCrypto.encryptBleBlock(block, key16) else block
        }

        fun decodeEncryptedName(bytes: ByteArray, key16: ByteArray?): String? {
            if (bytes.size < 16) return null
            val block = if (key16 != null) {
                EventCrypto.decryptBleBlock(bytes.copyOf(16), key16) ?: return null
            } else {
                bytes.copyOf(16)
            }
            val len = block[0].toInt() and 0xFF
            if (len !in 1..MAX_NAME_BYTES) return null
            for (i in (1 + len) until 16) {
                if (block[i] != 0.toByte()) return null
            }
            return runCatching { block.copyOfRange(1, 1 + len).decodeToString().trim() }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
        }

        private const val MAX_NAME_BYTES = 15

        private fun truncateUtf8(text: String, maxBytes: Int): ByteArray {
            val full = text.encodeToByteArray()
            if (full.size <= maxBytes) return full
            var end = text.length
            while (end > 0) {
                val slice = text.substring(0, end).trimEnd().encodeToByteArray()
                if (slice.size <= maxBytes) return slice
                end--
            }
            return ByteArray(0)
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
