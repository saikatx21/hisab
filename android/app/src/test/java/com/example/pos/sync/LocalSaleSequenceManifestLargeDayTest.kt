package com.example.pos.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
class LocalSaleSequenceManifestLargeDayTest {
    @Test
    fun manifestAcceptsMoreThanOneHundredContiguousSales() {
        val deviceId = "a".repeat(64)
        val cutoff = Instant.parse("2026-12-19T00:00:00Z").toString()
        val manifest = LocalSaleSequenceManifestPolicy.create(
            deviceId = deviceId,
            businessDate = "2026-12-18",
            cutoffAt = cutoff,
            entries = (1L..101L).map { sequence ->
                LocalSaleSequenceManifestPolicy.Entry(sequence, "sale-$sequence")
            },
        )

        assertNotNull(manifest)
        assertEquals(101, manifest?.count)
        assertEquals(1L, manifest?.firstSequence)
        assertEquals(101L, manifest?.lastSequence)
    }
}
