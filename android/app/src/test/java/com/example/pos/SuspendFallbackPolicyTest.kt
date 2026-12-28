package com.example.pos

import com.example.pos.net.PosApi

import com.example.pos.ui.shell.SuspendFallbackPolicy
import com.example.pos.ui.shell.companyProfileReadNeedsRetry
import com.example.pos.ui.shell.merchantUpiReadNeedsRetry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SuspendFallbackPolicyTest {
    @Test
    fun `successful suspend reads keep their value`() = runBlocking {
        assertEquals("cached", SuspendFallbackPolicy.capture { "cached" }.getOrNull())
    }

    @Test
    fun `ordinary suspend failures remain available as a fallback result`() = runBlocking {
        val failure = IllegalStateException("cache unavailable")
        val result = SuspendFallbackPolicy.capture<String> { throw failure }

        assertSame(failure, result.exceptionOrNull())
        assertNull(result.getOrNull())
    }

    @Test
    fun `a failed parallel read does not discard successful sibling reads`() = runBlocking {
        coroutineScope {
            val failed = async {
                SuspendFallbackPolicy.capture<String> {
                    throw IllegalStateException("party list unavailable")
                }.getOrNull()
            }
            val succeeded = async {
                SuspendFallbackPolicy.capture { "customer balances" }.getOrNull()
            }

            assertNull(failed.await())
            assertEquals("customer balances", succeeded.await())
        }
    }

    @Test
    fun `independent reads preserve successful sibling results when one fails`() = runBlocking {
        var accountReads = 0
        var paymentLinkReads = 0

        val (accounts, links) = SuspendFallbackPolicy.captureBoth(
            first = { accountReads++; listOf("account-1") },
            second = { paymentLinkReads++; throw IllegalStateException("links unavailable") },
        )

        assertEquals(listOf("account-1"), accounts.getOrNull())
        assertNull(links.getOrNull())
        assertEquals(1, accountReads)
        assertEquals(1, paymentLinkReads)
    }

    @Test
    fun `a failed profile read does not suppress a successful contact read`() = runBlocking {
        val (profile, phone) = SuspendFallbackPolicy.captureBoth(
            first = { throw IllegalStateException("profile unavailable") },
            second = { "+911234567890" },
        )

        assertNull(profile.getOrNull())
        assertEquals("+911234567890", phone.getOrNull())
    }

    @Test
    fun `independent triple reads preserve available opening balance status`() = runBlocking {
        val (accounts, links, openingBalances) = SuspendFallbackPolicy.captureTriple(
            first = { listOf("account-1") },
            second = { throw IllegalStateException("links unavailable") },
            third = { "cash-and-bank-opening-status" },
        )

        assertEquals(listOf("account-1"), accounts.getOrNull())
        assertNull(links.getOrNull())
        assertEquals("cash-and-bank-opening-status", openingBalances.getOrNull())
    }

    @Test
    fun `missing profile response keeps retry visible even when optional contact read succeeds`() {
        assertTrue(
            companyProfileReadNeedsRetry(
                profile = Result.success(null),
                phone = Result.success(null),
            ),
        )
    }

    @Test
    fun `UPI settings retry is required for null or failed reads only`() {
        assertTrue(merchantUpiReadNeedsRetry(Result.success(null)))
        assertTrue(merchantUpiReadNeedsRetry(Result.failure(IllegalStateException("network unavailable"))))
        assertTrue(
            !merchantUpiReadNeedsRetry(
                Result.success(PosApi.MerchantUpi("shop@bank", "Payee Name")),
            ),
        )
    }

    @Test
    fun `cancellation from either independent read propagates`() = runBlocking {
        val cancellation = CancellationException("screen stopped")
        val thrown = try {
            SuspendFallbackPolicy.captureBoth(
                first = { "accounts" },
                second = { throw cancellation },
            )
            null
        } catch (error: CancellationException) {
            error
        }

        assertTrue("parallel read cancellation should propagate", thrown is CancellationException)
    }

    @Test
    fun `cancellation propagates instead of becoming a fallback result`() = runBlocking {
        val cancellation = CancellationException("screen stopped")
        val thrown = try {
            SuspendFallbackPolicy.capture<String> { throw cancellation }
            null
        } catch (error: CancellationException) {
            error
        }

        assertSame(cancellation, thrown)
    }
}
