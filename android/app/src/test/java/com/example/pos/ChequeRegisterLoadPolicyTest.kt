package com.example.pos

import com.example.pos.ui.shell.ChequeRegisterLoadPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class ChequeRegisterLoadPolicyTest {
    @Test
    fun `bank account failure does not hide a successfully loaded cheque list`() = runBlocking {
        var chequeReads = 0
        var bankReads = 0

        val loaded = ChequeRegisterLoadPolicy.load(
            fetchCheques = { chequeReads++; listOf("cheque-1") },
            fetchAccounts = { bankReads++; throw IOException("bank service unavailable") },
        )

        assertEquals(listOf("cheque-1"), loaded.cheques)
        assertNull(loaded.accounts)
        assertEquals(1, chequeReads)
        assertEquals(1, bankReads)
    }

    @Test
    fun `cheque failure still loads bank accounts for retry context`() = runBlocking {
        val loaded = ChequeRegisterLoadPolicy.load(
            fetchCheques = { throw IOException("cheque service unavailable") },
            fetchAccounts = { listOf("bank-1") },
        )

        assertNull(loaded.cheques)
        assertEquals(listOf("bank-1"), loaded.accounts)
    }

    @Test
    fun `lifecycle cancellation propagates`() = runBlocking {
        val cancellation = CancellationException("screen stopped")
        val thrown = try {
            ChequeRegisterLoadPolicy.load(
                fetchCheques = { throw cancellation },
                fetchAccounts = { emptyList<String>() },
            )
            null
        } catch (error: CancellationException) {
            error
        }

        assertTrue("load cancellation should propagate", thrown is CancellationException)
    }
}
