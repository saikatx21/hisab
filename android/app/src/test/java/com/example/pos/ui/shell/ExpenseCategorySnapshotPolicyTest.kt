package com.example.pos.ui.shell

import com.example.pos.net.PosApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ExpenseCategorySnapshotPolicyTest {
    @Test
    fun roundTripsCompanyCategoryRows() {
        val rows = listOf(PosApi.ExpenseCategory(4, "Rent", "5100", true))
        assertEquals(rows, ExpenseCategorySnapshotPolicy.decode(ExpenseCategorySnapshotPolicy.encode(rows)))
    }

    @Test
    fun rejectsMalformedOrInvalidRows() {
        assertNull(ExpenseCategorySnapshotPolicy.decode("not-json"))
        assertNull(ExpenseCategorySnapshotPolicy.decode("[{\"id\":-1,\"name\":\"x\",\"account_code\":\"5100\",\"is_active\":true}]"))
    }

    @Test
    fun successfulRemoteRowsWinAndUnavailableRemoteUsesCache() {
        val cached = listOf(PosApi.ExpenseCategory(4, "Rent", "5100", true))
        val remote = listOf(PosApi.ExpenseCategory(5, "Travel", "5200", true))
        val payload = ExpenseCategorySnapshotPolicy.encode(cached)

        assertEquals(remote, ExpenseCategorySnapshotPolicy.select(remote, payload, null, 10_000L))
        assertEquals(emptyList<PosApi.ExpenseCategory>(), ExpenseCategorySnapshotPolicy.select(emptyList(), payload, null, 10_000L))
        assertEquals(cached, ExpenseCategorySnapshotPolicy.select(null, payload, 10_000L, 10_000L))
        assertNull(ExpenseCategorySnapshotPolicy.select(null, payload, 10_000L, 10_000L + 86_400_001L))
        assertNull(ExpenseCategorySnapshotPolicy.select(null, payload, 10_001L, 10_000L))
        assertNull(ExpenseCategorySnapshotPolicy.select(null, null, null, 10_000L))
    }

    @Test
    fun localPostRequiresSameActiveCategoryInFreshSnapshotAtSubmitTime() {
        val category = PosApi.ExpenseCategory(4, "Rent", "5100", true)
        val payload = ExpenseCategorySnapshotPolicy.encode(listOf(category))
        assertEquals(true, ExpenseCategorySnapshotPolicy.allowsLocalPost(category, payload, 10_000L, 10_000L + 86_400_000L))
        assertEquals(false, ExpenseCategorySnapshotPolicy.allowsLocalPost(category, payload, 10_000L, 10_000L + 86_400_001L))
        assertEquals(false, ExpenseCategorySnapshotPolicy.allowsLocalPost(category.copy(accountCode = "5200"), payload, 10_000L, 10_000L))
        assertEquals(false, ExpenseCategorySnapshotPolicy.allowsLocalPost(category.copy(active = false), payload, 10_000L, 10_000L))
    }
}
