package com.example.pos.sync

import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.Signature

/** Wire-format helpers shared by the Android Keystore signer and JVM tests. */
object OfflineDeviceSignaturePolicy {
    data class SignedRequest(val unsignedJson: String, val signatureDer: ByteArray)

    fun canCachePrimaryWriterAssignment(deviceId: String, role: String, status: String, primaryWriter: Boolean): Boolean =
        DEVICE_ID.matches(deviceId) && (role == "owner" || role == "admin") && status == "active" && primaryWriter

    fun approvedPrimaryWriterValue(companyId: String, deviceId: String, userId: Int): String? =
        if (companyId.isNotBlank() && userId > 0 && DEVICE_ID.matches(deviceId)) "$companyId\u0000$deviceId\u0000$userId" else null

    fun hasApprovedPrimaryWriter(companyId: String, userId: Int, deviceId: String, approvedValue: String?): Boolean =
        approvedValue != null && approvedValue == approvedPrimaryWriterValue(companyId, deviceId, userId)

    fun deviceId(publicKeySpki: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(publicKeySpki)
        .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }

    /** The Worker verifies these exact UTF-8 bytes after removing the final signature property. */
    fun unsignedRequest(payloadJson: String, deviceId: String): String? {
        if (!DEVICE_ID.matches(deviceId)) return null
        if (payloadJson.trim() != payloadJson || payloadJson.length < 3 ||
            payloadJson.first() != '{' || payloadJson.last() != '}' ||
            payloadJson.drop(1).dropLast(1).isBlank()
        ) return null
        // Inspect the envelope only. Its signed manifest must repeat the writer identity.
        val body = runCatching { JSONObject(payloadJson) }.getOrNull() ?: return null
        if (body.has("device_id") || body.has("signature")) return null
        if (body.has("manifest") && body.optJSONObject("manifest")?.opt("device_id") != deviceId) return null
        return payloadJson.dropLast(1) + ",\"device_id\":\"$deviceId\"}"
    }

    fun sign(unsignedJson: String, privateKey: PrivateKey): SignedRequest? {
        if (unsignedJson.lastOrNull() != '}' || !unsignedJson.contains("\"device_id\":")) return null
        return runCatching {
            val signer = Signature.getInstance("SHA256withECDSA")
            signer.initSign(privateKey)
            signer.update(unsignedJson.toByteArray(StandardCharsets.UTF_8))
            SignedRequest(unsignedJson, signer.sign())
        }.getOrNull()
    }

    fun appendSignature(unsignedJson: String, signatureBase64: String): String? {
        if (unsignedJson.lastOrNull() != '}' || !unsignedJson.contains("\"device_id\":")) return null
        if (!Regex("^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$").matches(signatureBase64)) return null
        return unsignedJson.dropLast(1) + ",\"signature\":\"$signatureBase64\"}"
    }

    private val DEVICE_ID = Regex("^[0-9a-f]{64}$")
}
