package com.hailo.app.exchange

import android.nfc.cardemulation.HostApduService
import android.os.Bundle
import android.util.Log
import com.hailo.app.model.CardPayload
import com.hailo.app.model.cardFromJson
import java.io.ByteArrayOutputStream

class HailoHceService : HostApduService() {

    private val incomingBuffer = ByteArrayOutputStream()
    @Volatile private var peerTokenVerified = false

    override fun processCommandApdu(commandApdu: ByteArray?, extras: Bundle?): ByteArray {
        val apdu = commandApdu ?: return SW_ERROR
        val localBytes = activeLocalCardBytes ?: return SW_NOT_FOUND
        lastApduMs = System.currentTimeMillis()

        // SELECT AID (00 A4 04 00 Lc AID...)
        if (apdu.size >= 5 && apdu[0] == 0x00.toByte() && apdu[1] == 0xA4.toByte() && apdu[2] == 0x04.toByte()) {
            incomingBuffer.reset()
            peerTokenVerified = false
            Log.d(TAG, "HCE: SELECT AID ok")
            return SW_OK
        }

        // PUT_TOKEN (80 03 00 00 Lc TokenBytes...) — must pass before any card PII is exchanged
        if (apdu.size >= 5 && apdu[0] == CLA_HAILO && apdu[1] == INS_PUT_TOKEN) {
            val len = apdu[4].toInt() and 0xFF
            if (apdu.size < 5 + len) return SW_ERROR
            val tokenStr = apdu.copyOfRange(5, 5 + len).decodeToString()
            val verifier = verifyPeerToken ?: return SW_NOT_FOUND
            val ok = verifier(tokenStr)
            peerTokenVerified = ok
            Log.d(TAG, "HCE: PUT_TOKEN verified=$ok")
            return if (ok) SW_OK else SW_SECURITY_ERROR
        }

        // GET_TOKEN (80 04 00 00 [Le]) — returns HCE's NFC_TAP token only after reader's token verified
        if (apdu.size >= 4 && apdu[0] == CLA_HAILO && apdu[1] == INS_GET_TOKEN) {
            if (!peerTokenVerified) return SW_SECURITY_ERROR
            val token = issueLocalToken?.invoke() ?: return SW_ERROR
            Log.d(TAG, "HCE: GET_TOKEN sent (${token.length} chars)")
            return token.encodeToByteArray() + SW_OK
        }

        // GET_CHUNK (80 02 P1=chunkIndex P2=00 [Le]) — blocked until peer token verified
        if (apdu.size >= 4 && apdu[0] == CLA_HAILO && apdu[1] == INS_GET_CHUNK) {
            if (!peerTokenVerified) return SW_SECURITY_ERROR
            val index = apdu[2].toInt() and 0xFF
            val start = index * CHUNK_SIZE
            if (start >= localBytes.size) return SW_OK
            val end = minOf(start + CHUNK_SIZE, localBytes.size)
            val chunk = localBytes.copyOfRange(start, end)
            val status = if (end < localBytes.size) SW_MORE else SW_OK
            return chunk + status
        }

        // PUT_CHUNK (80 01 P1=isLast P2=00 Lc Data...) — blocked until peer token verified
        if (apdu.size >= 5 && apdu[0] == CLA_HAILO && apdu[1] == INS_PUT_CHUNK) {
            if (!peerTokenVerified) return SW_SECURITY_ERROR
            val isLast = apdu[2] == 1.toByte()
            val len = apdu[4].toInt() and 0xFF
            if (apdu.size < 5 + len) return SW_ERROR
            incomingBuffer.write(apdu, 5, len)
            if (isLast) {
                val json = incomingBuffer.toByteArray().decodeToString()
                incomingBuffer.reset()
                val card = runCatching { cardFromJson(json) }.getOrNull() ?: return SW_ERROR
                peerTokenVerified = false
                Log.d(TAG, "HCE: received full peer card")
                onPeerCard?.invoke(card)
            }
            return SW_OK
        }

        return SW_UNSUPPORTED
    }

    override fun onDeactivated(reason: Int) {
        incomingBuffer.reset()
        peerTokenVerified = false
    }

    companion object {
        private const val TAG = "HailoNFC"
        val AID_BYTES = byteArrayOf(
            0xF0.toByte(), 0x48, 0x41, 0x49, 0x4C, 0x4F, 0x01,
        )
        const val CLA_HAILO: Byte = 0x80.toByte()
        const val INS_PUT_CHUNK: Byte = 0x01
        const val INS_GET_CHUNK: Byte = 0x02
        const val INS_PUT_TOKEN: Byte = 0x03
        const val INS_GET_TOKEN: Byte = 0x04
        const val CHUNK_SIZE = 200

        val SW_OK = byteArrayOf(0x90.toByte(), 0x00)
        val SW_MORE = byteArrayOf(0x61.toByte(), 0x00)
        val SW_SECURITY_ERROR = byteArrayOf(0x69.toByte(), 0x82.toByte())
        val SW_NOT_FOUND = byteArrayOf(0x6A.toByte(), 0x82.toByte())
        val SW_UNSUPPORTED = byteArrayOf(0x6D.toByte(), 0x00)
        val SW_ERROR = byteArrayOf(0x6F.toByte(), 0x00)

        @Volatile
        var lastApduMs: Long = 0L

        @Volatile
        var activeLocalCardBytes: ByteArray? = null

        @Volatile
        var verifyPeerToken: ((String) -> Boolean)? = null

        @Volatile
        var issueLocalToken: (() -> String)? = null

        @Volatile
        var onPeerCard: ((CardPayload) -> Unit)? = null

        fun clearSession() {
            activeLocalCardBytes = null
            verifyPeerToken = null
            issueLocalToken = null
            onPeerCard = null
            lastApduMs = 0L
        }
    }
}
