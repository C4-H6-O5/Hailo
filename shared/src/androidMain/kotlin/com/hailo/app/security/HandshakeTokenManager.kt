package com.hailo.app.security

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Issues and verifies 30-second expiring, event and peer-bound, single-use handshake tokens
 * for Mutual Swipe and NFC Tap flows before opening Wi-Fi Direct / Nearby Connections.
 *
 * Raw token layout (58 bytes -> 78-char Base64URL string):
 *   [0]      version    (1 B)  0x01
 *   [1]      channel    (1 B)  0x01 (MUTUAL_SWIPE) | 0x02 (NFC_TAP)
 *   [2..5]   eventHash  (4 B)
 *   [6..13]  issuerId   (8 B)
 *   [14..21] targetId   (8 B)  (0L wildcard allowed ONLY for NFC_TAP)
 *   [22..29] issuedAtMs (8 B)
 *   [30..41] nonce      (12 B)
 *   [42..57] mac        (16 B) Trunc128(HMAC-SHA256(handshakeKey, bytes 0..41))
 */
class HandshakeTokenManager(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {

    enum class Channel(val code: Byte) {
        MUTUAL_SWIPE(0x01),
        NFC_TAP(0x02);

        companion object {
            fun fromCode(code: Byte): Channel? = entries.firstOrNull { it.code == code }
        }
    }

    data class VerifiedHandshake(
        val channel: Channel,
        val eventHash: Int,
        val issuerId: Long,
        val targetId: Long,
        val issuedAtMs: Long,
        val expiresAtMs: Long,
    )

    enum class FailureReason {
        MALFORMED,
        BAD_SIGNATURE,
        WRONG_EVENT,
        WRONG_CHANNEL,
        WRONG_PEER,
        SELF_REFLECTION,
        EXPIRED,
        CLOCK_SKEW,
        REPLAY_DETECTED,
    }

    sealed interface VerificationResult {
        data class Valid(val handshake: VerifiedHandshake) : VerificationResult
        data class Invalid(val reason: FailureReason) : VerificationResult
    }

    class HandshakeKey internal constructor(
        val eventHash: Int,
        internal val mackey: SecretKeySpec,
    ) {
        override fun toString(): String = "HandshakeKey(eventHash=$eventHash)"
    }

    // Maps hex(nonce) -> expiry timestamp (ms) to reject replays within the validity window
    private val consumedNonces = ConcurrentHashMap<String, Long>()
    private val secureRandom = SecureRandom()

    fun issueToken(
        key: HandshakeKey,
        channel: Channel,
        issuerId: Long,
        targetPeerId: Long = OPEN_NFC_TARGET,
    ): String {
        if (channel == Channel.MUTUAL_SWIPE) {
            require(targetPeerId != OPEN_NFC_TARGET) {
                "MUTUAL_SWIPE tokens must bind to a specific targetPeerId."
            }
            require(targetPeerId != issuerId) {
                "Cannot issue a handshake token to self."
            }
        }
        val now = clockMs()
        val nonce = ByteArray(NONCE_SIZE).also(secureRandom::nextBytes)
        val raw = ByteArray(RAW_SIZE)
        raw[0] = VERSION
        raw[1] = channel.code
        raw.putIntBE(2, key.eventHash)
        raw.putLongBE(6, issuerId)
        raw.putLongBE(14, targetPeerId)
        raw.putLongBE(22, now)
        nonce.copyInto(raw, destinationOffset = 30)
        val mac = computeMac(key.mackey, raw, 0, AUTH_LEN)
        mac.copyInto(raw, destinationOffset = AUTH_LEN)
        return encodeBase64Url(raw)
    }

    /**
     * Verifies signature, event binding, peer binding, channel, 30-second TTL, and single-use replay status.
     * Consumes the nonce atomically on success so the token can never be replayed.
     */
    fun verifyAndConsume(
        key: HandshakeKey,
        encodedToken: String,
        localUserId: Long,
        expectedChannel: Channel,
        expectedPeerId: Long? = null,
    ): VerificationResult {
        val raw = decodeBase64Url(encodedToken) ?: return VerificationResult.Invalid(FailureReason.MALFORMED)
        if (raw.size != RAW_SIZE || raw[0] != VERSION) {
            return VerificationResult.Invalid(FailureReason.MALFORMED)
        }

        // 1. Constant-time MAC verification before parsing claims
        val expectedMac = computeMac(key.mackey, raw, 0, AUTH_LEN)
        val receivedMac = raw.copyOfRange(AUTH_LEN, RAW_SIZE)
        if (!MessageDigest.isEqual(expectedMac, receivedMac)) {
            return VerificationResult.Invalid(FailureReason.BAD_SIGNATURE)
        }

        val channel = Channel.fromCode(raw[1])
            ?: return VerificationResult.Invalid(FailureReason.MALFORMED)
        if (channel != expectedChannel) {
            return VerificationResult.Invalid(FailureReason.WRONG_CHANNEL)
        }

        val eventHash = raw.getIntBE(2)
        if (eventHash != key.eventHash) {
            return VerificationResult.Invalid(FailureReason.WRONG_EVENT)
        }

        val issuerId = raw.getLongBE(6)
        val targetId = raw.getLongBE(14)
        if (issuerId == localUserId) {
            return VerificationResult.Invalid(FailureReason.SELF_REFLECTION)
        }
        if (expectedPeerId != null && issuerId != expectedPeerId) {
            return VerificationResult.Invalid(FailureReason.WRONG_PEER)
        }
        val targetAllowed = when (channel) {
            Channel.MUTUAL_SWIPE -> targetId == localUserId
            Channel.NFC_TAP -> targetId == localUserId || targetId == OPEN_NFC_TARGET
        }
        if (!targetAllowed) {
            return VerificationResult.Invalid(FailureReason.WRONG_PEER)
        }

        // 2. Freshness check (30s TTL + 5s offline clock-skew allowance)
        val now = clockMs()
        val issuedAtMs = raw.getLongBE(22)
        if (issuedAtMs - now > MAX_FUTURE_SKEW_MS) {
            return VerificationResult.Invalid(FailureReason.CLOCK_SKEW)
        }
        val expiresAtMs = issuedAtMs + TOKEN_TTL_MS
        if (now > expiresAtMs) {
            return VerificationResult.Invalid(FailureReason.EXPIRED)
        }

        // 3. Atomic anti-replay consumption
        pruneExpiredNonces(now)
        val nonceKey = raw.copyOfRange(30, 30 + NONCE_SIZE).toHex()
        val replayRetentionUntil = expiresAtMs + MAX_FUTURE_SKEW_MS
        if (consumedNonces.putIfAbsent(nonceKey, replayRetentionUntil) != null) {
            return VerificationResult.Invalid(FailureReason.REPLAY_DETECTED)
        }

        return VerificationResult.Valid(
            VerifiedHandshake(
                channel = channel,
                eventHash = eventHash,
                issuerId = issuerId,
                targetId = targetId,
                issuedAtMs = issuedAtMs,
                expiresAtMs = expiresAtMs,
            )
        )
    }

    fun clearSession() {
        consumedNonces.clear()
    }

    private fun pruneExpiredNonces(nowMs: Long) {
        val it = consumedNonces.entries.iterator()
        while (it.hasNext()) {
            if (it.next().value < nowMs) it.remove()
        }
    }

    companion object {
        const val VERSION: Byte = 0x01
        const val OPEN_NFC_TARGET: Long = 0L
        const val TOKEN_TTL_MS: Long = 30_000L
        const val MAX_FUTURE_SKEW_MS: Long = 5_000L

        private const val NONCE_SIZE = 12
        private const val MAC_SIZE = 16
        private const val AUTH_LEN = 42 // 1 + 1 + 4 + 8 + 8 + 8 + 12
        private const val RAW_SIZE = AUTH_LEN + MAC_SIZE // 58 B
        private const val HMAC_ALGORITHM = "HmacSHA256"

        private val HKDF_SALT = "Hailo-Handshake-v1-Salt".toByteArray(Charsets.UTF_8)
        private val INFO_MAC = "hailo-handshake-v1-mac".toByteArray(Charsets.UTF_8)
        private val INFO_ID = "hailo-ble-v1-id".toByteArray(Charsets.UTF_8)
        private val BLE_SALT = "Hailo-BLE-v1-Salt".toByteArray(Charsets.UTF_8)

        /** Derives a domain-separated handshake key from the shared Event Key material. */
        fun deriveHandshakeKey(eventSecret: ByteArray): HandshakeKey {
            require(eventSecret.isNotEmpty()) { "Event key material must not be empty." }
            val prk = hmacSha256(HKDF_SALT, eventSecret)
            val blePrk = hmacSha256(BLE_SALT, eventSecret)
            val macBytes = hkdfExpand(prk, INFO_MAC, 32)
            val idBytes = hkdfExpand(blePrk, INFO_ID, 4)
            return try {
                HandshakeKey(
                    eventHash = idBytes.getIntBE(0),
                    mackey = SecretKeySpec(macBytes, HMAC_ALGORITHM),
                )
            } finally {
                prk.fill(0)
                blePrk.fill(0)
                macBytes.fill(0)
                idBytes.fill(0)
            }
        }

        fun deriveHandshakeKey(eventCode: String): HandshakeKey {
            val trimmed = eventCode.trim()
            require(trimmed.isNotEmpty()) { "Event code must not be blank." }
            val raw = trimmed.toByteArray(Charsets.UTF_8)
            return try {
                deriveHandshakeKey(raw)
            } finally {
                raw.fill(0)
            }
        }

        private fun computeMac(key: SecretKeySpec, data: ByteArray, offset: Int, length: Int): ByteArray {
            val mac = Mac.getInstance(HMAC_ALGORITHM)
            mac.init(key)
            mac.update(data, offset, length)
            return mac.doFinal().copyOf(MAC_SIZE)
        }

        private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray =
            Mac.getInstance(HMAC_ALGORITHM).run {
                init(SecretKeySpec(key, HMAC_ALGORITHM))
                doFinal(data)
            }

        private fun hkdfExpand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
            val input = ByteArray(info.size + 1)
            info.copyInto(input)
            input[info.size] = 0x01
            return hmacSha256(prk, input).copyOf(length)
        }

        // Pure-Kotlin Base64URL (no padding) so API 24+ and JVM tests work without android.util.Base64
        private const val B64_ALPHABET =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

        private fun encodeBase64Url(input: ByteArray): String {
            val sb = StringBuilder((input.size * 4 + 2) / 3)
            var i = 0
            while (i < input.size) {
                val b0 = input[i++].toInt() and 0xFF
                val hasB1 = i < input.size
                val b1 = if (hasB1) input[i++].toInt() and 0xFF else 0
                val hasB2 = i < input.size
                val b2 = if (hasB2) input[i++].toInt() and 0xFF else 0
                sb.append(B64_ALPHABET[b0 ushr 2])
                sb.append(B64_ALPHABET[((b0 and 0x03) shl 4) or (b1 ushr 4)])
                if (hasB1) sb.append(B64_ALPHABET[((b1 and 0x0F) shl 2) or (b2 ushr 6)])
                if (hasB2) sb.append(B64_ALPHABET[b2 and 0x3F])
            }
            return sb.toString()
        }

        private fun decodeBase64Url(input: String): ByteArray? {
            if (input.isEmpty() || input.length % 4 == 1) return null
            val out = ByteArray((input.length * 3) / 4)
            var outIdx = 0
            var i = 0
            while (i < input.length) {
                val c0 = b64Val(input[i++])
                val c1 = b64Val(input[i++])
                val c2 = if (i < input.length) b64Val(input[i++]) else -2
                val c3 = if (i < input.length) b64Val(input[i++]) else -2
                if (c0 < 0 || c1 < 0 || c2 == -1 || c3 == -1) return null
                out[outIdx++] = ((c0 shl 2) or (c1 ushr 4)).toByte()
                if (c2 >= 0) out[outIdx++] = (((c1 and 0x0F) shl 4) or (c2 ushr 2)).toByte()
                if (c3 >= 0) out[outIdx++] = (((c2 and 0x03) shl 6) or c3).toByte()
            }
            return out.copyOf(outIdx)
        }

        private fun b64Val(c: Char): Int = when (c) {
            in 'A'..'Z' -> c - 'A'
            in 'a'..'z' -> c - 'a' + 26
            in '0'..'9' -> c - '0' + 52
            '-' -> 62
            '_' -> 63
            else -> -1
        }

        private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

        private fun ByteArray.putIntBE(offset: Int, value: Int) {
            for (i in 0 until 4) this[offset + i] = (value ushr (24 - 8 * i)).toByte()
        }

        private fun ByteArray.putLongBE(offset: Int, value: Long) {
            for (i in 0 until 8) this[offset + i] = (value ushr (56 - 8 * i)).toByte()
        }

        private fun ByteArray.getIntBE(offset: Int): Int {
            var result = 0
            for (i in 0 until 4) result = (result shl 8) or (this[offset + i].toInt() and 0xFF)
            return result
        }

        private fun ByteArray.getLongBE(offset: Int): Long {
            var result = 0L
            for (i in 0 until 8) result = (result shl 8) or (this[offset + i].toLong() and 0xFF)
            return result
        }
    }
}
