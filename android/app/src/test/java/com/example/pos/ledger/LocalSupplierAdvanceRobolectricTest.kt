package com.example.pos.ledger

import com.example.pos.data.CachedPartyEntity
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.LocalSupplierAdvancePaymentEntity
import com.example.pos.data.PosDb
import com.example.pos.party.PartyTransactionPolicy
import com.example.pos.payment.ChequePayloadProtector
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class LocalSupplierAdvanceRobolectricTest {
    @Test
    fun postsBankAdvanceOnceAndRejectsChangedPayload() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "sa-${UUID.randomUUID()}.db")
        try {
            val dao = db.dao()
            seedCompany(dao, "supplier-advance-a")
            seedCompany(dao, "supplier-advance-b")
            val draft = advanceDraft("supplier-advance-a", "supplier-payment-1").copy(amountPaise = 2_147_483_648L)
            val repository = LocalLedgerRepository(db)

            assertEquals(LocalLedgerPostResult.POSTED, repository.postSupplierAdvancePayment(draft))
            assertEquals(LocalLedgerPostResult.ALREADY_POSTED, repository.postSupplierAdvancePayment(draft))
            assertThrows(LocalSupplierAdvanceIdentityConflict::class.java) {
                runBlocking { repository.postSupplierAdvancePayment(draft.copy(amountPaise = 12_501L)) }
            }
            val secondCompanyDraft = advanceDraft("supplier-advance-b", draft.clientRef)
            assertEquals(LocalLedgerPostResult.POSTED, repository.postSupplierAdvancePayment(secondCompanyDraft))

            val lines = dao.localLedgerLines(draft.scope, draft.clientRef)
            assertEquals(listOf("1120", "1010"), lines.map { it.accountCode })
            assertEquals(draft.amountPaise, lines.single { it.accountCode == "1120" }.debitPaise)
            assertEquals(draft.amountPaise, lines.single { it.accountCode == "1010" }.creditPaise)
            assertEquals(lines.sumOf { it.debitPaise }, lines.sumOf { it.creditPaise })
            assertEquals(1, dao.localLedgerVoucherCountForType(draft.scope, "party_payment"))
            assertNotNull(dao.localLedgerVoucher(draft.scope, draft.clientRef))
            assertEquals(1, dao.localLedgerVoucherCountForType(secondCompanyDraft.scope, "party_payment"))
            assertNotNull(dao.localLedgerVoucher(secondCompanyDraft.scope, secondCompanyDraft.clientRef))
            val savedAdvance = dao.localSupplierAdvancePayments(draft.scope, draft.partyId).single()
            assertEquals(draft.amountPaise, savedAdvance.amountPaise)
            assertEquals(1, dao.localSupplierAdvancePayments(secondCompanyDraft.scope, secondCompanyDraft.partyId).size)
        } finally {
            db.close()
        }
    }

    @Test
    fun splitSupplierAdvancePersistsBreakdownAndBindsItToRetry() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "ss-${UUID.randomUUID()}.db")
        try {
            val dao = db.dao()
            seedCompany(dao, "supplier-split")
            dao.insertLocalLedgerAccounts(
                listOf(LocalLedgerAccountEntity("supplier-split", "1000", "Cash", "asset")),
            )
            val parts = listOf(
                LocalReceiptSettlement("cash", 2_000L),
                LocalReceiptSettlement("bank", 3_000L),
                LocalReceiptSettlement("upi", 5_000L),
            )
            val draft = advanceDraft("supplier-split", "supplier-split-1").copy(
                amountPaise = 10_000L,
                mode = "split",
                settlements = parts,
            )
            val repository = LocalLedgerRepository(db)

            assertEquals(LocalLedgerPostResult.POSTED, repository.postSupplierAdvancePayment(draft))
            assertEquals(
                LocalLedgerPostResult.ALREADY_POSTED,
                repository.postSupplierAdvancePayment(
                    draft.copy(settlements = parts.reversed(), linkPaymentsToInvoicesEnabled = true),
                ),
            )
            assertEquals(
                parts.sortedBy { it.mode },
                dao.localSupplierAdvanceSettlements(draft.scope, draft.clientRef)
                    .map { LocalReceiptSettlement(it.mode, it.amountPaise) },
            )
            assertEquals(
                parts.sortedBy { it.mode },
                dao.localSupplierAdvanceSettlementsForPayments(draft.scope, listOf(draft.clientRef))
                    .map { LocalReceiptSettlement(it.mode, it.amountPaise) },
            )
            val lines = dao.localLedgerLines(draft.scope, draft.clientRef)
            assertEquals(4, lines.size)
            assertEquals(10_000L, lines.single { it.accountCode == "1120" }.debitPaise)
            assertEquals(2_000L, lines.single { it.accountCode == "1000" }.creditPaise)
            assertEquals(8_000L, lines.filter { it.accountCode == "1010" }.sumOf { it.creditPaise })
            assertEquals(lines.sumOf { it.debitPaise }, lines.sumOf { it.creditPaise })
            assertThrows(LocalSupplierAdvanceIdentityConflict::class.java) {
                runBlocking {
                    repository.postSupplierAdvancePayment(
                        draft.copy(settlements = listOf(
                            LocalReceiptSettlement("cash", 2_001L),
                            LocalReceiptSettlement("bank", 2_999L),
                            LocalReceiptSettlement("upi", 5_000L),
                        )),
                    )
                }
            }
            assertEquals(1, dao.localLedgerVoucherCountForType(draft.scope, "party_payment"))
        } finally {
            db.close()
        }
    }

    @Test
    fun chequeNumberIsEncryptedAndRetryIdentityUsesFullNumber() = runBlocking {
        val db = PosDb.open(RuntimeEnvironment.getApplication(), "sc-${UUID.randomUUID()}.db")
        try {
            val dao = db.dao()
            seedCompany(dao, "supplier-cheque")
            val protector = TestChequeProtector()
            val repository = LocalLedgerRepository(db, protector)
            val draft = advanceDraft("supplier-cheque", "supplier-cheque-1").copy(
                mode = "cheque",
                cheque = PartyTransactionPolicy.ChequeDetails("123456789012", "2026-12-20", "Example Bank"),
            )

            assertEquals(LocalLedgerPostResult.POSTED, repository.postSupplierAdvancePayment(draft))
            assertEquals(LocalLedgerPostResult.ALREADY_POSTED, repository.postSupplierAdvancePayment(draft))
            assertThrows(LocalSupplierAdvanceIdentityConflict::class.java) {
                runBlocking {
                    repository.postSupplierAdvancePayment(
                        draft.copy(cheque = draft.cheque!!.copy(instrumentNumber = "999956789012")),
                    )
                }
            }

            val source = dao.localSupplierAdvancePayment(draft.scope, draft.clientRef)!!
            assertEquals("9012", source.chequeLast4)
            assertNotEquals(draft.cheque!!.instrumentNumber, source.encryptedChequeNumber)
            assertTrue(source.encryptedChequeNumber!!.startsWith("test-encrypted:"))
            assertEquals(draft.cheque.instrumentNumber, protector.decrypt(source.encryptedChequeNumber))
            assertEquals(1, dao.localLedgerVoucherCountForType(draft.scope, "party_payment"))
            assertEquals(2, dao.localLedgerLines(draft.scope, draft.clientRef).size)
        } finally {
            db.close()
        }
    }

    private suspend fun seedCompany(dao: com.example.pos.data.PosDao, scope: String) {
        dao.upsertCompanyParties(
            listOf(CachedPartyEntity(scope, 61, "SUP-61", "Supplier A", "supplier", null, null, null, null)),
        )
        dao.insertLocalLedgerAccounts(
            listOf(
                LocalLedgerAccountEntity(scope, "1010", "Bank", "asset"),
                LocalLedgerAccountEntity(scope, "1120", "Supplier Advances", "asset"),
                LocalLedgerAccountEntity(scope, "2040", "Cheques Issued", "liability"),
            ),
        )
    }

    private fun advanceDraft(scope: String, clientRef: String) = LocalSupplierAdvanceDraft(
        scope = scope,
        clientRef = clientRef,
        amountPaise = 12_500L,
        date = "2026-12-20",
        mode = "bank",
        narration = "Supplier advance",
        actorUserId = 7,
        partyId = 61,
        partyName = "Supplier A",
        postedAtMillis = 1_000L,
        linkPaymentsToInvoicesEnabled = false,
    )

    private class TestChequeProtector : ChequePayloadProtector {
        override fun encrypt(plaintext: String) = "test-encrypted:$plaintext"
        override fun decrypt(payload: String): String {
            require(payload.startsWith("test-encrypted:"))
            return payload.removePrefix("test-encrypted:")
        }
    }
}
