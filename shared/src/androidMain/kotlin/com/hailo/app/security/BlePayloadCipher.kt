package com.hailo.app.security

import com.hailo.app.model.BlePacket
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypts and authenticates Hailo BLE advertising payloads within the 31-byte legacy BLE limit.
 *
 * Total BLE ADV frame = 31 bytes:
 *   3 B BLE Flags AD (reserved by BLE stack)
 * + 4 B Manufacturer Data header (1 B len + 1 B type 0xFF + 2 B Company ID)
 * + 24 B Hailo encrypted payload:
 *   [0]      version    (1 B)  0x01
 *   [1..5]   nonce      (5 B)  40-bit CSPRNG per broadcast rotation
 *   [6..17]  ciphertext (12 B) AES-128-CTR(userShortId: 8 B || skillMask: 4 B)
 *   [18..23] mac        (6 B)  48-bit truncated HMAC-SHA256 over bytes 0..17 (Encrypt-then-MAC)
 */
object BlePayloadCipher {

    const val VERSION: Byte = 0x01
    const val VERSION_SIZE = 1
    const val NONCE_SIZE = 5
    const val PLAINTEXT_SIZE = 12 // userShortId (8 B) + skillMask (4 B)
    const val MAC_SIZE = 6
    const val PAYLOAD_SIZE = VERSION_SIZE + NONCE_SIZE + PLAINTEXT_SIZE + MAC_SIZE // 24 B
    const val BLE_ADV_OVERHEAD_BYTES = 7 // 3 B Flags + 4 B Manufacturer Specific Data header
    const val MAX_BLE_ADV_BYTES = 31

    private const val AES_CTR_TRANSFORMATION = "AES/CTR/NoPadding"
    private const val HMAC_ALGORITHM = "HmacSHA256"
    private const val IV_SALT_SIZE = 7 // 7 B salt + 5 B nonce + 4 B counter = 16 B AES IV

    private val HKDF_SALT = "Hailo-BLE-v1-Salt".toByteArray(Charsets.UTF_8)
    private val INFO_ENC = "hailo-ble-v1-enc".toByteArray(Charsets.UTF_8)
    private val INFO_MAC = "hailo-ble-v1-mac".toByteArray(Charsets.UTF_8)
    private val INFO_IV = "hailo-ble-v1-iv".toByteArray(Charsets.UTF_8)
    private val INFO_ID = "hailo-ble-v1-id".toByteArray(Charsets.UTF_8)

    private val secureRandom = SecureRandom()

    class EventKey internal constructor(
        val eventHash: Int,
        internal val enckey: SecretKeySpec,
        internal val mackey: SecretKeySpec,
        internal val ivSalt: ByteArray,
    ) {
        override fun toString(): String = "EventKey(eventHash=$eventHash)"
    }

    fun deriveEventKey(eventSecret: ByteArray): EventKey {
        require(eventSecret.isNotEmpty()) { "Event key material must not be empty." }
        val prk = hmacSha256(HKDF_SALT, eventSecret)
        val encBytes = hkdfExpand(prk, INFO_ENC, 16)
        val macBytes = hkdfExpand(prk, INFO_MAC, 32)
        val ivSalt = hkdfExpand(prk, INFO_IV, IV_SALT_SIZE)
        val idBytes = hkdfExpand(prk, INFO_ID, 4)
        return try {
            EventKey(
                eventHash = idBytes.getIntBE(0),
                enckey = SecretKeySpec(encBytes, "AES"),
                mackey = SecretKeySpec(macBytes, HMAC_ALGORITHM),
                ivSalt = ivSalt,
            )
        } finally {
            prk.fill(0)
            encBytes.fill(0)
            macBytes.fill(0)
            idBytes.fill(0)
        }
    }

    fun deriveEventKey(eventCode: String): EventKey {
        val trimmed = eventCode.trim()
        require(trimmed.isNotEmpty()) { "Event code must not be blank." }
        val raw = trimmed.toByteArray(Charsets.UTF_8)
        return try {
            deriveEventKey(raw)
        } finally {
            raw.fill(0)
        }
    }

    fun encrypt(eventKey: EventKey, packet: BlePacket): ByteArray =
        encrypt(eventKey, packet.userShortId, packet.skillMask)

    fun encrypt(eventKey: EventKey, userShortId: Long, skillMask: Int): ByteArray {
        val nonce = ByteArray(NONCE_SIZE).also(secureRandom::nextBytes)
        val plaintext = ByteArray(PLAINTEXT_SIZE).apply {
            putLongBE(0, userShortId)
            putIntBE(8, skillMask)
        }
        val iv = buildIv(eventKey.ivSalt, nonce)
        val ciphertext = aesCtr(Cipher.ENCRYPT_MODE, eventKey.enckey, iv, plaintext)
        plaintext.fill(0)

        val out = ByteArray(PAYLOAD_SIZE)
        out[0] = VERSION
        nonce.copyInto(out, destinationOffset = VERSION_SIZE)
        ciphertext.copyInto(out, destinationOffset = VERSION_SIZE + NONCE_SIZE)
        val mac = computeTruncatedMac(eventKey.mackey, out, 0, VERSION_SIZE + NONCE_SIZE + PLAINTEXT_SIZE)
        mac.copyInto(out, destinationOffset = VERSION_SIZE + NONCE_SIZE + PLAINTEXT_SIZE)
        return out
    }

    fun decrypt(eventKey: EventKey, payload: ByteArray): BlePacket? {
        if (payload.size != PAYLOAD_SIZE || payload[0] != VERSION) return null
        val authLen = VERSION_SIZE + NONCE_SIZE + PLAINTEXT_SIZE
        val expectedMac = computeTruncatedMac(eventKey.mackey, payload, 0, authLen)
        val receivedMac = payload.copyOfRange(authLen, PAYLOAD_SIZE)
        if (!MessageDigest.isEqual(expectedMac, receivedMac)) return null

        val nonce = payload.copyOfRange(VERSION_SIZE, VERSION_SIZE + NONCE_SIZE)
        val ciphertext = payload.copyOfRange(VERSION_SIZE + NONCE_SIZE, authLen)
        val iv = buildIv(eventKey.ivSalt, nonce)
        val plaintext = aesCtr(Cipher.DECRYPT_MODE, eventKey.enckey, iv, ciphertext)
        return try {
            BlePacket(
                eventHash = eventKey.eventHash,
                userShortId = plaintext.getLongBE(0),
                skillMask = plaintext.getIntBE(8),
                nonce = nonce.getIntBE(1),
            )
        } finally {
            plaintext.fill(0)
        }
    }

    private fun buildIv(ivSalt: ByteArray, nonce: ByteArray): ByteArray {
        val iv = ByteArray(16)
        ivSalt.copyInto(iv, destinationOffset = 0)
        nonce.copyInto(iv, destinationOffset = IV_SALT_SIZE)
        iv[15] = 1 // 32-bit block counter starts at 1
        return iv
    }

    private fun aesCtr(mode: Int, key: SecretKeySpec, iv: ByteArray, input: ByteArray): ByteArray =
        Cipher.getInstance(AES_CTR_TRANSFORMATION).run {
            init(mode, key, IvParameterSpec(iv))
            doFinal(input)
        }

    private fun computeTruncatedMac(
        key: SecretKeySpec,
        data: ByteArray,
        offset: Int,
        length: Int,
    ): ByteArray {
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
        require(length in 1..32)
        val input = ByteArray(info.size + 1)
        info.copyInto(input)
        input[info.size] = 0x01
        return hmacSha256(prk, input).copyOf(length)
    }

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
