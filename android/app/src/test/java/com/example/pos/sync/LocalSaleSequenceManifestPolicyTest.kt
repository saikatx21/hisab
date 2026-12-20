package com.example.pos.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LocalSaleSequenceManifestPolicyTest {
    @Test
    fun buildsDigestForOnlyAContiguousOrderedDay() {
        val manifest = LocalSaleSequenceManifestPolicy.create(
            deviceId = "a".repeat(64),
            businessDate = "2026-12-16",
            cutoffAt = "2026-12-16T16:00:00+05:30",
            entries = listOf(
                LocalSaleSequenceManifestPolicy.Entry(41, "sale-a"),
                LocalSaleSequenceManifestPolicy.Entry(42, "sale-b"),
            ),
        )

        assertEquals(2, manifest?.count)
        assertEquals(41L, manifest?.firstSequence)
        assertEquals(42L, manifest?.lastSequence)
        assertEquals(64, manifest?.orderedDigest?.length)
        assertEquals(manifest, LocalSaleSequenceManifestPolicy.create(
            deviceId = "a".repeat(64),
            businessDate = "2026-12-16",
            cutoffAt = "2026-12-16T16:00:00+05:30",
            entries = listOf(
                LocalSaleSequenceManifestPolicy.Entry(41, "sale-a"),
                LocalSaleSequenceManifestPolicy.Entry(42, "sale-b"),
            ),
        ))
    }

    @Test
    fun refusesGapsDuplicatesReorderingAndInvalidScope() {
        val base = listOf(
            LocalSaleSequenceManifestPolicy.Entry(5, "sale-a"),
            LocalSaleSequenceManifestPolicy.Entry(6, "sale-b"),
        )
        fun create(entries: List<LocalSaleSequenceManifestPolicy.Entry>) =
            LocalSaleSequenceManifestPolicy.create("b".repeat(64), "2026-12-16", "2026-12-16T16:00:00+05:30", entries)

        assertNull(create(listOf(base[0], base[1].copy(sequence = 7))))
        assertNull(create(listOf(base[0], base[1].copy(sequence = 5))))
        assertNull(create(base.reversed()))
        assertNull(create(listOf(base[0], base[1].copy(clientRef = "sale-a"))))
        assertNull(create(listOf(base[0].copy(clientRef = "sale\tbad"))))
        assertNull(create(listOf(base[0].copy(clientRef = "sale\nbad"))))
        assertNull(LocalSaleSequenceManifestPolicy.create("bad", "2026-12-16", "cutoff", base))
        assertNull(LocalSaleSequenceManifestPolicy.create("b".repeat(64), "bad", "2026-12-16T16:00:00+05:30", base))
        assertNull(LocalSaleSequenceManifestPolicy.create("b".repeat(64), "2026-12-16", "cutoff", base))
    }

    @Test
    fun representsAnEmptyDayWithoutInventingASequenceRange() {
        val manifest = LocalSaleSequenceManifestPolicy.create(
            deviceId = "c".repeat(64),
            businessDate = "2026-12-16",
            cutoffAt = "2026-12-16T16:00:00+05:30",
            entries = emptyList(),
        )

        assertEquals(0, manifest?.count)
        assertEquals(null, manifest?.firstSequence)
        assertEquals(null, manifest?.lastSequence)
        assertEquals(64, manifest?.orderedDigest?.length)
    }
}
