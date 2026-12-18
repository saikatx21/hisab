package com.example.pos.sync

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.spec.ECGenParameterSpec

/** Non-exportable P-256 signing identity used only for offline verification requests. */
class OfflineDeviceKeyStore(context: Context) {
    data class Identity(val deviceId: String, val publicKeySpkiBase64: String)

    private val appContext = context.applicationContext
    private val approvals = appContext.getSharedPreferences(APPROVALS_PREFS, Context.MODE_PRIVATE)

    fun identity(): Identity? = runCatching {
        val pair = keyPair(createIfMissing = false) ?: return null
        Identity(
            deviceId = OfflineDeviceSignaturePolicy.deviceId(pair.public.encoded),
            publicKeySpkiBase64 = Base64.encodeToString(pair.public.encoded, Base64.NO_WRAP),
        )
    }.getOrNull()

    /** Signs the exact compact JSON prefix consumed by the Worker verifier. */
    /** Creates the persistent key only after an admin explicitly enrolls this device. */
    fun createIdentity(): Identity? = runCatching {
        val pair = keyPair(createIfMissing = true) ?: return null
        Identity(
            deviceId = OfflineDeviceSignaturePolicy.deviceId(pair.public.encoded),
            publicKeySpkiBase64 = Base64.encodeToString(pair.public.encoded, Base64.NO_WRAP),
        )
    }.getOrNull()

    fun signRequest(payloadJson: String): String? = runCatching {
        val pair = keyPair(createIfMissing = false) ?: return null
        val deviceId = OfflineDeviceSignaturePolicy.deviceId(pair.public.encoded)
        val unsignedJson = OfflineDeviceSignaturePolicy.unsignedRequest(payloadJson, deviceId) ?: return null
        val signed = OfflineDeviceSignaturePolicy.sign(unsignedJson, pair.private) ?: return null
        val signature = Base64.encodeToString(signed.signatureDer, Base64.NO_WRAP)
        OfflineDeviceSignaturePolicy.appendSignature(signed.unsignedJson, signature)
    }.getOrNull()

    /** Last server-confirmed writer assignment; a key alone is not posting authorization. */
    fun isApprovedPrimaryWriter(companyId: String, userId: Int): Boolean {
        val deviceId = identity()?.deviceId ?: return false
        val approvedValue = approvals.getString(approvalKey(companyId, deviceId), null)
        return OfflineDeviceSignaturePolicy.hasApprovedPrimaryWriter(companyId, userId, deviceId, approvedValue)
    }

    fun rememberWriterAssignment(
        companyId: String,
        deviceId: String,
        userId: Int,
        role: String,
        status: String,
        primaryWriter: Boolean,
    ) {
        val key = approvalKey(companyId, deviceId)
        if (userId > 0 && OfflineDeviceSignaturePolicy.canCachePrimaryWriterAssignment(deviceId, role, status, primaryWriter)) {
            val approvedValue = OfflineDeviceSignaturePolicy.approvedPrimaryWriterValue(companyId, deviceId, userId)
            if (approvedValue != null) approvals.edit().putString(key, approvedValue).apply()
            else approvals.edit().remove(key).apply()
        } else {
            approvals.edit().remove(key).apply()
        }
    }

    fun clearWriterApproval(companyId: String) {
        val deviceId = identity()?.deviceId ?: return
        approvals.edit().remove(approvalKey(companyId, deviceId)).apply()
    }

    private fun approvalKey(companyId: String, deviceId: String) = "$companyId:$deviceId"

    private fun keyPair(createIfMissing: Boolean): KeyPair? {
        val store = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val privateKey = store.getKey(KEY_ALIAS, null) as? PrivateKey
        val publicKey = store.getCertificate(KEY_ALIAS)?.publicKey
        if (privateKey != null && publicKey != null) return KeyPair(publicKey, privateKey)
        if (!createIfMissing) return null

        if (store.containsAlias(KEY_ALIAS)) store.deleteEntry(KEY_ALIAS)
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
        generator.initialize(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec(CURVE))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(false)
                .build(),
        )
        return generator.generateKeyPair()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "hisab.offline-verification.p256.v1"
        const val CURVE = "secp256r1"
        const val APPROVALS_PREFS = "hisab.offline_writer_approvals"
    }
}
