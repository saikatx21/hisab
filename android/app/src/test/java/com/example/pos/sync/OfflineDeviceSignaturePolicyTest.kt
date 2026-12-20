package com.example.pos.sync

import java.security.KeyPairGenerator
import java.security.Signature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OfflineDeviceSignaturePolicyTest {
    @Test
    fun signsExactUnsignedBytesAndAppendsSignatureAsFinalProperty() {
        val generator = KeyPairGenerator.getInstance("EC").apply { initialize(256) }
        val keyPair = generator.generateKeyPair()
        val deviceId = OfflineDeviceSignaturePolicy.deviceId(keyPair.public.encoded)
        val unsigned = OfflineDeviceSignaturePolicy.unsignedRequest(
            "{\"batch_id\":\"b1\",\"entries\":[]}",
            deviceId,
        )
        assertNotNull(unsigned)
        val signed = OfflineDeviceSignaturePolicy.sign(unsigned!!, keyPair.private)
        assertNotNull(signed)

        val verifier = Signature.getInstance("SHA256withECDSA")
        verifier.initVerify(keyPair.public)
        verifier.update(signed!!.unsignedJson.toByteArray(Charsets.UTF_8))
        assertTrue(verifier.verify(signed.signatureDer))

        val mutated = Signature.getInstance("SHA256withECDSA")
        mutated.initVerify(keyPair.public)
        mutated.update((signed.unsignedJson + " ").toByteArray(Charsets.UTF_8))
        assertFalse(mutated.verify(signed.signatureDer))

        val base64 = java.util.Base64.getEncoder().encodeToString(signed.signatureDer)
        val request = OfflineDeviceSignaturePolicy.appendSignature(signed.unsignedJson, base64)
        assertNotNull(request)
        assertTrue(request!!.endsWith("\"signature\":\"$base64\"}"))
        assertNull(OfflineDeviceSignaturePolicy.unsignedRequest("{\"signature\":\"old\"}", deviceId))
        assertNull(OfflineDeviceSignaturePolicy.unsignedRequest("{}", deviceId))
        assertEquals(64, deviceId.length)
    }

    @Test
    fun signsNestedManifestWithoutAcceptingDuplicateTopLevelIdentity() {
        val deviceId = "a".repeat(64)
        val payload = """{"batch_id":"day","entries":[],"manifest":{"device_id":"$deviceId","count":0}}"""
        val unsigned = OfflineDeviceSignaturePolicy.unsignedRequest(payload, deviceId)
        assertEquals(payload.dropLast(1) + ""","device_id":"$deviceId"}""", unsigned)
        assertNull(OfflineDeviceSignaturePolicy.unsignedRequest(unsigned!!, deviceId))
        assertNull(OfflineDeviceSignaturePolicy.unsignedRequest(payload, "b".repeat(64)))
        assertNull(OfflineDeviceSignaturePolicy.unsignedRequest("""{"device_id":"$deviceId","entries":[]}""", deviceId))
        assertNull(OfflineDeviceSignaturePolicy.unsignedRequest("""{"entries":[],"signature":"old"}""", deviceId))
    }

    @Test
    fun localPostingApprovalRequiresTheCurrentCompanyUserAndActiveAdminWriter() {
        val deviceId = "a".repeat(64)
        assertTrue(OfflineDeviceSignaturePolicy.canCachePrimaryWriterAssignment(deviceId, "admin", "active", true))
        assertFalse(OfflineDeviceSignaturePolicy.canCachePrimaryWriterAssignment(deviceId, "sales", "active", true))
        assertFalse(OfflineDeviceSignaturePolicy.canCachePrimaryWriterAssignment(deviceId, "admin", "revoked", true))
        assertFalse(OfflineDeviceSignaturePolicy.canCachePrimaryWriterAssignment(deviceId, "admin", "active", false))

        val approval = OfflineDeviceSignaturePolicy.approvedPrimaryWriterValue("company-a", deviceId, 7)
        assertTrue(OfflineDeviceSignaturePolicy.hasApprovedPrimaryWriter("company-a", 7, deviceId, approval))
        assertFalse(OfflineDeviceSignaturePolicy.hasApprovedPrimaryWriter("company-b", 7, deviceId, approval))
        assertFalse(OfflineDeviceSignaturePolicy.hasApprovedPrimaryWriter("company-a", 8, deviceId, approval))
        assertFalse(OfflineDeviceSignaturePolicy.hasApprovedPrimaryWriter("company-a", 7, "bad", approval))
    }
}
