package com.example.pos.ui.shell

import com.example.pos.net.PosApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OtherIncomeHistorySnapshotPolicyTest {
    private val rows = listOf(PosApi.OtherIncomeTransaction(8, 1250, "cash", "2026-12-20", "Interest", "oi-8", "Item", "Other"))

    @Test
    fun encodesAndDecodesServerHistoryRows() {
        assertEquals(rows, OtherIncomeHistorySnapshotPolicy.decode(OtherIncomeHistorySnapshotPolicy.encode(rows)))
    }

    @Test
    fun dateRangesHaveDistinctKeys() {
        assertEquals("/other-income?from=2026-12-01&to=2026-12-31", OtherIncomeHistorySnapshotPolicy.cacheKey("2026-12-01", "2026-12-31"))
        assertEquals("/other-income?from=&to=", OtherIncomeHistorySnapshotPolicy.cacheKey(null, null))
        assertEquals(
            OtherIncomeHistorySnapshotPolicy.cacheKey("2026-12-01", "2026-12-31"),
            OtherIncomeHistorySnapshotPolicy.cacheKey("2026-12-01", "2026-12-31"),
        )
        org.junit.Assert.assertNotEquals(
            OtherIncomeHistorySnapshotPolicy.cacheKey("2026-12-01", "2026-12-31"),
            OtherIncomeHistorySnapshotPolicy.cacheKey("2026-11-01", "2026-11-30"),
        )
    }

    @Test
    fun successfulRemoteEmptyPageWinsAndCacheMustBeFresh() {
        val payload = OtherIncomeHistorySnapshotPolicy.encode(rows)
        assertEquals(emptyList<PosApi.OtherIncomeTransaction>(), OtherIncomeHistorySnapshotPolicy.select(emptyList(), payload, 10_000L, 10_000L))
        assertEquals(rows, OtherIncomeHistorySnapshotPolicy.select(null, payload, 10_000L, 10_000L + 86_400_000L))
        assertNull(OtherIncomeHistorySnapshotPolicy.select(null, payload, 10_000L, 10_000L + 86_400_001L))
        assertNull(OtherIncomeHistorySnapshotPolicy.select(null, payload, 10_001L, 10_000L))
    }

    @Test
    fun malformedCacheIsRejected() {
        assertNull(OtherIncomeHistorySnapshotPolicy.decode("not-json"))
        assertNull(OtherIncomeHistorySnapshotPolicy.decode("[{\"id\":1}]"))
        assertNull(OtherIncomeHistorySnapshotPolicy.select(null, "not-json", 10_000L, 10_000L))
    }
}
