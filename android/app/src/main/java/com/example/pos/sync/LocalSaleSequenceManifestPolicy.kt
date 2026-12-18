package com.example.pos.sync

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.LocalDate
import java.time.OffsetDateTime

/** Small canonical manifest for the contiguous sales allocated by one enrolled device. */
object LocalSaleSequenceManifestPolicy {
    data class Entry(val sequence: Long, val clientRef: String)

    data class Manifest(
        val deviceId: String,
        val businessDate: String,
        val cutoffAt: String,
        val count: Int,
        val firstSequence: Long?,
        val lastSequence: Long?,
        val orderedDigest: String,
    )

    fun create(
        deviceId: String,
        businessDate: String,
        cutoffAt: String,
        entries: List<Entry>,
    ): Manifest? {
        if (!DEVICE_ID.matches(deviceId) || entries.size > MAX_ENTRIES) return null
        if (runCatching { LocalDate.parse(businessDate) }.isFailure) return null
        if (runCatching { OffsetDateTime.parse(cutoffAt) }.isFailure) return null
        if (entries.any {
                it.sequence <= 0L || it.clientRef.isBlank() ||
                    it.clientRef.length > MAX_CLIENT_REF_LENGTH || CLIENT_REF_DELIMITER.containsMatchIn(it.clientRef)
            }
        ) return null
        if (entries.map { it.clientRef }.toSet().size != entries.size) return null
        for (index in 1 until entries.size) {
            val expected = runCatching { Math.addExact(entries[index - 1].sequence, 1L) }.getOrNull() ?: return null
            if (entries[index].sequence != expected) return null
        }

        val canonical = buildString {
            entries.forEach { append(it.sequence).append('\t').append(it.clientRef).append('\n') }
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(StandardCharsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        return Manifest(
            deviceId = deviceId,
            businessDate = businessDate,
            cutoffAt = cutoffAt,
            count = entries.size,
            firstSequence = entries.firstOrNull()?.sequence,
            lastSequence = entries.lastOrNull()?.sequence,
            orderedDigest = digest,
        )
    }

    private const val MAX_ENTRIES = 100
    private const val MAX_CLIENT_REF_LENGTH = 128
    private val DEVICE_ID = Regex("^[0-9a-f]{64}$")
    private val CLIENT_REF_DELIMITER = Regex("[\\t\\r\\n]")
}
