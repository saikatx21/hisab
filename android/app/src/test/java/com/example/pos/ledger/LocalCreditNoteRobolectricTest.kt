package com.example.pos.ledger

import com.example.pos.data.LocalBootstrapStateEntity
import com.example.pos.data.LocalCreditNoteEntity
import com.example.pos.data.LocalFifoLotEntity
import com.example.pos.data.LocalLedgerAccountEntity
import com.example.pos.data.LocalSaleDocumentEntity
import com.example.pos.data.LocalSaleFifoAllocationEntity
import com.example.pos.data.LocalShopSnapshotEntity
import com.example.pos.data.LocalVoucherCounterEntity
import com.example.pos.data.PosDb
import com.example.pos.payment.ChequePayloadProtector
import com.example.pos.party.PartyTransactionPolicy
import com.example.pos.data.ProductEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalCreditNoteRobolectricTest {
    private val databases = mutableListOf<PosDb>()

    @After
    fun closeDatabases() = databases.forEach(PosDb::close)

    @Test
    fun partialAndFinalReturnsRestoreOriginalFifoAndPostOnceOffline() = runBlocking {
        val db = database()
        val dao = db.dao()
        val scope = "company-a"
        val saleRef = "sale-local-1"
        seed(db, scope)
        dao.insertLocalSaleDocument(
            LocalSaleDocumentEntity(
                scope = scope,
                clientRef = saleRef,
                businessDate = "2026-12-20",
                documentNumber = "A/26-27/0001",
                totalPaise = 1_180L,
                paymentMode = "cash",
                partyId = null,
                sourceJson = "{\"source\":\"test\"}",
                calculationJson = """{"total_paise":1180,"round_off_paise":0,"lines":[{"product_id":"item-1","kind":"good","quantity_milli":2000,"taxable_paise":1000,"cgst_paise":0,"sgst_paise":0,"igst_paise":180}]}""",
                createdAtMillis = 100L,
            ),
        )
        dao.insertLocalSaleFifoAllocations(
            listOf(LocalSaleFifoAllocationEntity(scope, saleRef, 0, 0, 1L, 2_000L, 1_000L)),
        )
        LocalLedgerRepository(db).post(
            LocalJournalVoucherDraft(scope, saleRef, "sale", "A/26-27/0001", "Sale", "2026-12-20", 100L, 7),
            LocalSaleVoucherPolicy.build(1_180L, 1_000L, 0L, 0L, 0L, 180L, 0L, 1_000L, "cash"),
        )
        val repository = LocalCreditNotePostingRepository(db)
        val first = draft(scope, "cn-1", saleRef, quantityMilli = 1_000L)

        val firstPosted = repository.post(first)
        assertEquals(LocalLedgerPostResult.POSTED, firstPosted.ledgerResult)
        assertEquals("CN/26-27/0001", firstPosted.documentNumber)
        assertEquals(9_000L, dao.product("item-1")?.stockMilli)
        assertEquals(1_000L, dao.allLocalFifoLots(scope).single().qtyRemainingMilli)
        assertEquals(500L, dao.allLocalFifoLots(scope).single().costRemainingPaise)
        assertEquals(1_090L, dao.localLedgerVoucher(scope, first.clientRef)?.totalPaise)
        assertEquals(1_090L, dao.localLedgerLines(scope, first.clientRef).sumOf { it.debitPaise })
        assertEquals(1_090L, dao.localLedgerLines(scope, first.clientRef).sumOf { it.creditPaise })
        assertEquals(LocalLedgerPostResult.ALREADY_POSTED, repository.post(first).ledgerResult)
        assertThrows(LocalCreditNoteIdentityConflict::class.java) {
            runBlocking { repository.post(first.copy(lines = listOf(LocalCreditNoteLineRequest(0, 500L)))) }
        }
        assertThrows(LocalCreditNoteIdentityConflict::class.java) {
            runBlocking { repository.post(first.copy(actorUserId = 8)) }
        }

        val second = draft(scope, "cn-2", saleRef, quantityMilli = 1_000L)
        val secondPosted = repository.post(second)
        assertEquals(LocalLedgerPostResult.POSTED, secondPosted.ledgerResult)
        assertEquals("CN/26-27/0002", secondPosted.documentNumber)
        assertEquals(10_000L, dao.product("item-1")?.stockMilli)
        assertEquals(2_000L, dao.allLocalFifoLots(scope).single().qtyRemainingMilli)
        assertEquals(1_000L, dao.allLocalFifoLots(scope).single().costRemainingPaise)
        assertEquals(1_180L, dao.localCreditNotesForSale(scope, saleRef).sumOf(LocalCreditNoteEntity::totalPaise))
        assertEquals(3L, dao.nextLocalVoucherNumber(scope, "26-27", "CN"))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.post(draft(scope, "cn-over", saleRef, quantityMilli = 1_000L)) }
        }
        assertEquals(3L, dao.nextLocalVoucherNumber(scope, "26-27", "CN"))
    }

    @Test
    fun bankRefundPersistsWithBalancedLocalVoucherAndHistory() = runBlocking {
        val db = database()
        val dao = db.dao()
        val scope = "company-a"
        val saleRef = "sale-bank-refund"
        seedSale(db, scope, saleRef)

        val draft = draft(scope, "cn-bank-refund", saleRef, quantityMilli = 1_000L).copy(refundMode = "bank")
        val posted = LocalCreditNotePostingRepository(db).post(draft)
        val voucher = dao.localLedgerVoucher(scope, draft.clientRef)
        val lines = dao.localLedgerLines(scope, draft.clientRef)

        assertEquals(LocalLedgerPostResult.POSTED, posted.ledgerResult)
        assertEquals("bank", dao.localCreditNote(scope, draft.clientRef)?.refundMode)
        assertEquals("credit_note", voucher?.type)
        assertEquals(590L, lines.single { it.accountCode == "1010" }.creditPaise)
        assertEquals(lines.sumOf { it.debitPaise }, lines.sumOf { it.creditPaise })
        assertEquals(draft.clientRef, dao.localCreditNotes(scope, "2026-12-20", "2026-12-21").single().clientRef)
        assertEquals(9_000L, dao.product("item-1")?.stockMilli)
    }

    @Test
    fun taxAdjustedGoodsReturnRequiresAndBindsRecipientEvidenceAndUsesOutputTaxAccounts() = runBlocking {
        val db = database()
        val dao = db.dao()
        val scope = "company-a"
        val saleRef = "sale-tax-adjusted"
        seedSale(db, scope, saleRef, registration = "regular", recipientGstin = "27ABCDE1234F1Z5")
        val repository = LocalCreditNotePostingRepository(db)
        val base = draft(scope, "cn-tax-adjusted", saleRef, 1_000L)
        val evidence = LocalCreditNotePolicy.TaxDecisionInput(
            LocalCreditNotePolicy.TaxReason.GOODS_RETURN,
            java.time.LocalDate.parse("2026-12-20"), java.time.LocalDate.parse("2027-11-30"),
            LocalCreditNotePolicy.RecipientType.REGISTERED,
            LocalCreditNotePolicy.TaxEvidence.ITC_REVERSED, "ims:accepted-123", annualReturnNotFiled = true,
        )
        val adjusted = base.copy(taxAdjusted = true, taxDecision = evidence, recipientGstin = "27ABCDE1234F1Z5")
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.post(adjusted.copy(clientRef = "cn-wrong-recipient", recipientGstin = "27ABCDE1234F1Z6")) }
        }
        assertEquals(null, dao.localCreditNote(scope, "cn-wrong-recipient"))
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.post(adjusted.copy(clientRef = "cn-no-filing-declaration", taxDecision = evidence.copy(annualReturnNotFiled = false))) }
        }
        assertEquals(null, dao.localCreditNote(scope, "cn-no-filing-declaration"))

        val posted = repository.post(adjusted)
        val note = requireNotNull(dao.localCreditNote(scope, adjusted.clientRef))
        val source = org.json.JSONObject(note.sourceJson)
        val ledger = dao.localLedgerLines(scope, adjusted.clientRef)
        assertEquals(LocalLedgerPostResult.POSTED, posted.ledgerResult)
        assertEquals(true, note.taxAdjusted)
        assertEquals("goods_return", source.getString("tax_reason"))
        assertEquals("registered", source.getString("recipient_type"))
        assertEquals("27ABCDE1234F1Z5", source.getString("recipient_gstin"))
        assertEquals("A/26-27/0001", source.getJSONObject("original_invoice").getString("document_number"))
        assertEquals("2026-12-20", source.getJSONObject("original_invoice").getString("document_date"))
        assertEquals("26-27", source.getJSONObject("original_invoice").getString("financial_year"))
        assertEquals("27FGHIJ5678K1Z5", source.getJSONObject("original_invoice").getString("supplier_gstin"))
        assertEquals("27ABCDE1234F1Z5", source.getJSONObject("original_invoice").getString("recipient_gstin"))
        assertEquals("27", source.getJSONObject("original_invoice").getString("place_of_supply"))
        assertEquals("0902", source.getJSONObject("original_invoice").getJSONArray("lines").getJSONObject(0).getString("tax_code"))
        assertEquals(1800L, source.getJSONObject("original_invoice").getJSONArray("lines").getJSONObject(0).getLong("gst_rate_bps"))
        assertEquals("itc_reversed", source.getString("tax_evidence"))
        assertEquals("ims:accepted-123", source.getString("tax_evidence_reference"))
        assertEquals("2027-11-30", source.getString("s34_deadline"))
        assertEquals(90L, ledger.single { it.accountCode == "2120" }.debitPaise)
        assertEquals(590L, ledger.single { it.accountCode == "1000" }.creditPaise)
        assertEquals(1_090L, ledger.sumOf { it.debitPaise })
        assertEquals(1_090L, ledger.sumOf { it.creditPaise })
        assertEquals(LocalLedgerPostResult.ALREADY_POSTED, repository.post(adjusted).ledgerResult)
        assertThrows(LocalCreditNoteIdentityConflict::class.java) {
            runBlocking { repository.post(adjusted.copy(taxDecision = evidence.copy(evidenceReference = "ims:changed"))) }
        }
        assertThrows(LocalCreditNoteIdentityConflict::class.java) {
            runBlocking { repository.post(adjusted.copy(taxDecision = evidence.copy(recipientType = LocalCreditNotePolicy.RecipientType.UNREGISTERED))) }
        }
        assertThrows(LocalCreditNoteIdentityConflict::class.java) {
            runBlocking { repository.post(adjusted.copy(recipientGstin = "27ABCDE1234F1Z6")) }
        }
        val finalDraft = draft(scope, "cn-tax-adjusted-final", saleRef, 1_000L).copy(
            taxAdjusted = true,
            taxDecision = evidence,
            recipientGstin = "27ABCDE1234F1Z5",
        )
        repository.post(finalDraft)
        val allTaxNotes = dao.localCreditNotesForSale(scope, saleRef).filter(LocalCreditNoteEntity::taxAdjusted)
        val returnedTax = allTaxNotes.sumOf { note ->
            org.json.JSONObject(note.calculationJson).getJSONArray("lines").getJSONObject(0).getLong("igst_paise")
        }
        assertEquals(180L, returnedTax)
        assertEquals(10_000L, dao.product("item-1")?.stockMilli)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.post(adjusted.copy(clientRef = "cn-tax-over-cap")) }
        }
        assertEquals(3L, dao.nextLocalVoucherNumber(scope, "26-27", "CN"))
    }

    @Test
    fun taxAdjustedReturnRollsBackNumberStockAndVoucherOnCatalogRestoreFailure() = runBlocking {
        val db = database()
        val dao = db.dao()
        val scope = "company-a"
        val saleRef = "sale-tax-rollback"
        seedSale(db, scope, saleRef, registration = "regular")
        dao.upsertProducts(listOf(ProductEntity("item-1", "Item 1", 100, null)))
        val evidence = LocalCreditNotePolicy.TaxDecisionInput(
            LocalCreditNotePolicy.TaxReason.GOODS_RETURN,
            java.time.LocalDate.parse("2026-12-20"), java.time.LocalDate.parse("2027-11-30"),
            LocalCreditNotePolicy.RecipientType.UNREGISTERED,
            LocalCreditNotePolicy.TaxEvidence.INCIDENCE_NOT_PASSED, "refund-voucher-1",
            annualReturnNotFiled = true,
        )
        val attempted = draft(scope, "cn-tax-rollback", saleRef, 1_000L).copy(taxAdjusted = true, taxDecision = evidence)
        val failure = assertThrows(IllegalStateException::class.java) {
            runBlocking { LocalCreditNotePostingRepository(db).post(attempted) }
        }
        assertEquals("Cached item quantity cannot accept the returned stock", failure.message)
        assertEquals(null, dao.product("item-1")?.stockMilli)
        assertEquals(0L, dao.allLocalFifoLots(scope).single().costRemainingPaise)
        assertEquals(null, dao.localCreditNote(scope, attempted.clientRef))
        assertEquals(null, dao.localLedgerVoucher(scope, attempted.clientRef))
        assertEquals(1L, dao.nextLocalVoucherNumber(scope, "26-27", "CN"))
        assertEquals(0L, dao.allLocalFifoLots(scope).single().qtyRemainingMilli)
    }

    @Test
    fun commercialReturnCannotBeRelabelledAsTaxAdjustedOnFinalQuantity() = runBlocking {
        val db = database()
        val dao = db.dao()
        val scope = "company-a"
        val saleRef = "sale-mixed-tax"
        seedSale(db, scope, saleRef, registration = "regular")
        val repository = LocalCreditNotePostingRepository(db)
        repository.post(draft(scope, "cn-commercial-first", saleRef, 1_000L))
        val taxDecision = LocalCreditNotePolicy.TaxDecisionInput(
            LocalCreditNotePolicy.TaxReason.GOODS_RETURN,
            java.time.LocalDate.parse("2026-12-20"), java.time.LocalDate.parse("2027-11-30"),
            LocalCreditNotePolicy.RecipientType.UNREGISTERED,
            LocalCreditNotePolicy.TaxEvidence.INCIDENCE_NOT_PASSED, "refund-proof-1",
        )
        val attempted = draft(scope, "cn-adjust-after-commercial", saleRef, 1_000L).copy(taxAdjusted = true, taxDecision = taxDecision)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repository.post(attempted) } }
        assertEquals(null, dao.localCreditNote(scope, attempted.clientRef))
        assertEquals(null, dao.localLedgerVoucher(scope, attempted.clientRef))
        assertEquals(2L, dao.nextLocalVoucherNumber(scope, "26-27", "CN"))
        assertEquals(9_000L, dao.product("item-1")?.stockMilli)
        assertEquals(1_000L, dao.allLocalFifoLots(scope).single().qtyRemainingMilli)
    }

    @Test
    fun taxAdjustmentRejectsSaleWithoutOutputGstOrUnsupportedRegistration() = runBlocking {
        val db = database()
        val dao = db.dao()
        seedSale(db, "company-a", "sale-no-tax", registration = "composition")
        val evidence = LocalCreditNotePolicy.TaxDecisionInput(
            LocalCreditNotePolicy.TaxReason.GOODS_RETURN,
            java.time.LocalDate.parse("2026-12-20"), java.time.LocalDate.parse("2027-11-30"),
            LocalCreditNotePolicy.RecipientType.UNREGISTERED,
            LocalCreditNotePolicy.TaxEvidence.INCIDENCE_NOT_PASSED, "refund-proof-2",
        )
        val draft = draft("company-a", "cn-no-output-tax", "sale-no-tax", 1_000L).copy(taxAdjusted = true, taxDecision = evidence)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { LocalCreditNotePostingRepository(db).post(draft) }
        }
        assertEquals(null, dao.localCreditNote("company-a", draft.clientRef))
        assertEquals(1L, dao.nextLocalVoucherNumber("company-a", "26-27", "CN"))
    }

    @Test
    fun registeredRecipientWithoutImmutableInvoiceGstinCannotReduceOutputTax() = runBlocking {
        val db = database()
        val dao = db.dao()
        val scope = "company-a"
        val saleRef = "sale-registered-no-original-buyer"
        seedSale(db, scope, saleRef, registration = "regular")
        val evidence = LocalCreditNotePolicy.TaxDecisionInput(
            LocalCreditNotePolicy.TaxReason.GOODS_RETURN,
            java.time.LocalDate.parse("2026-12-20"), java.time.LocalDate.parse("2027-11-30"),
            LocalCreditNotePolicy.RecipientType.REGISTERED,
            LocalCreditNotePolicy.TaxEvidence.ITC_NOT_AVAILED, "recipient-declaration-1",
        )
        val draft = draft(scope, "cn-registered-unverified", saleRef, 1_000L).copy(
            taxAdjusted = true, taxDecision = evidence, recipientGstin = "27ABCDE1234F1Z5",
        )
        assertThrows(IllegalArgumentException::class.java) { runBlocking { LocalCreditNotePostingRepository(db).post(draft) } }
        assertEquals(null, dao.localCreditNote(scope, draft.clientRef))
        assertEquals(1L, dao.nextLocalVoucherNumber(scope, "26-27", "CN"))
    }

    @Test
    fun unregisteredRefundEvidenceAllowsOutputTaxReductionWithoutRecipientGstin() = runBlocking {
        val db = database()
        val dao = db.dao()
        val scope = "company-a"
        val saleRef = "sale-consumer-return"
        seedSale(db, scope, saleRef, registration = "regular")
        val evidence = LocalCreditNotePolicy.TaxDecisionInput(
            LocalCreditNotePolicy.TaxReason.GOODS_RETURN,
            java.time.LocalDate.parse("2026-12-20"), java.time.LocalDate.parse("2027-11-30"),
            LocalCreditNotePolicy.RecipientType.UNREGISTERED,
            LocalCreditNotePolicy.TaxEvidence.INCIDENCE_NOT_PASSED, "refund-voucher-22", annualReturnNotFiled = true,
        )
        val draft = draft(scope, "cn-consumer-return", saleRef, 1_000L).copy(taxAdjusted = true, taxDecision = evidence)
        LocalCreditNotePostingRepository(db).post(draft)
        val note = requireNotNull(dao.localCreditNote(scope, draft.clientRef))
        val snapshot = org.json.JSONObject(note.sourceJson)
        assertEquals(true, note.taxAdjusted)
        assertEquals("unregistered", snapshot.getString("recipient_type"))
        assertEquals("incidence_not_passed", snapshot.getString("tax_evidence"))
        assertEquals("refund-voucher-22", snapshot.getString("tax_evidence_reference"))
        assertEquals(false, snapshot.has("recipient_gstin"))
        assertEquals(90L, dao.localLedgerLines(scope, draft.clientRef).single { it.accountCode == "2120" }.debitPaise)
        assertEquals(LocalLedgerPostResult.ALREADY_POSTED, LocalCreditNotePostingRepository(db).post(draft).ledgerResult)
    }

    @Test
    fun invalidPendingTaxEvidenceAndNonGoodsTaxAdjustmentFailBeforeAnyWrites() = runBlocking {
        val db = database()
        val dao = db.dao()
        seedSale(db, "company-a", "sale-tax-invalid", registration = "regular")
        val base = draft("company-a", "cn-tax-invalid", "sale-tax-invalid", 1_000L)
        val pending = LocalCreditNotePolicy.TaxDecisionInput(
            LocalCreditNotePolicy.TaxReason.GOODS_RETURN,
            java.time.LocalDate.parse("2026-12-20"), java.time.LocalDate.parse("2027-11-30"),
            LocalCreditNotePolicy.RecipientType.REGISTERED, LocalCreditNotePolicy.TaxEvidence.IMS_PENDING, "ims:pending",
        )
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { LocalCreditNotePostingRepository(db).post(base.copy(taxAdjusted = true, taxDecision = pending)) }
        }
        listOf(
            pending.copy(evidence = LocalCreditNotePolicy.TaxEvidence.UNKNOWN),
            pending.copy(evidence = LocalCreditNotePolicy.TaxEvidence.ITC_REVERSED, evidenceReference = ""),
            pending.copy(evidence = LocalCreditNotePolicy.TaxEvidence.INCIDENCE_NOT_PASSED, evidenceReference = "refund-proof"),
        ).forEachIndexed { index, invalid ->
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { LocalCreditNotePostingRepository(db).post(base.copy(
                    clientRef = "cn-tax-invalid-$index", taxAdjusted = true, taxDecision = invalid,
                    recipientGstin = "27ABCDE1234F1Z5",
                )) }
            }
            assertEquals(null, dao.localCreditNote("company-a", "cn-tax-invalid-$index"))
        }
        assertEquals(null, dao.localCreditNote("company-a", base.clientRef))
        assertEquals(null, dao.localLedgerVoucher("company-a", base.clientRef))
        assertEquals(1L, dao.nextLocalVoucherNumber("company-a", "26-27", "CN"))
        assertEquals(8_000L, dao.product("item-1")?.stockMilli)
        assertEquals(0L, dao.allLocalFifoLots("company-a").single().qtyRemainingMilli)
        val commercialPending = base.copy(clientRef = "cn-tax-pending-commercial", taxDecision = pending)
        LocalCreditNotePostingRepository(db).post(commercialPending)
        val saved = requireNotNull(dao.localCreditNote("company-a", commercialPending.clientRef))
        assertEquals(false, saved.taxAdjusted)
        assertEquals("ims_pending", org.json.JSONObject(saved.sourceJson).getString("tax_evidence"))
        assertEquals(90L, dao.localLedgerLines("company-a", commercialPending.clientRef).single { it.accountCode == "5910" }.debitPaise)
    }

    @Test
    fun chequeRefundStoresEncryptedSourceAndBindsExactRetryAtomically() = runBlocking {
        val db = database()
        val dao = db.dao()
        val scope = "company-a"
        val saleRef = "sale-cheque-refund"
        seedSale(db, scope, saleRef)
        dao.insertLocalLedgerAccounts(listOf(LocalLedgerAccountEntity(scope, "2040", "Cheques Issued", "liability")))
        val protector = TestChequeProtector()
        val repository = LocalCreditNotePostingRepository(db, protector)
        val cheque = PartyTransactionPolicy.ChequeDetails("9876543210", "2026-12-20", "Example Bank")
        val draft = draft(scope, "cn-cheque-refund", saleRef, 1_000L).copy(refundMode = "cheque", cheque = cheque)
        listOf(
            cheque.copy(instrumentNumber = "12A"),
            cheque.copy(instrumentDate = "2026-02-30"),
            cheque.copy(bankName = "  "),
        ).forEachIndexed { index, invalidCheque ->
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking {
                    repository.post(draft.copy(clientRef = "cn-cheque-invalid-$index", cheque = invalidCheque))
                }
            }
        }
        assertEquals(1L, dao.nextLocalVoucherNumber(scope, "26-27", "CN"))

        val posted = repository.post(draft)
        val note = dao.localCreditNote(scope, draft.clientRef)!!
        val source = org.json.JSONObject(note.sourceJson)
        val encrypted = source.getString("cheque_number_enc")
        assertEquals(LocalLedgerPostResult.POSTED, posted.ledgerResult)
        assertEquals("enc:v1:", encrypted.take(7))
        assertEquals(false, note.sourceJson.contains(cheque.instrumentNumber))
        assertEquals(cheque.instrumentNumber, protector.decrypt(encrypted))
        assertEquals("3210", source.getString("cheque_last4"))
        assertEquals(cheque.instrumentDate, source.getString("cheque_date"))
        assertEquals(cheque.bankName, source.getString("cheque_bank_name"))
        val lines = dao.localLedgerLines(scope, draft.clientRef)
        assertEquals(590L, lines.single { it.accountCode == "2040" }.creditPaise)
        assertEquals(lines.sumOf { it.debitPaise }, lines.sumOf { it.creditPaise })
        assertEquals(LocalLedgerPostResult.ALREADY_POSTED, repository.post(draft).ledgerResult)
        assertThrows(LocalCreditNoteIdentityConflict::class.java) {
            runBlocking { repository.post(draft.copy(cheque = cheque.copy(instrumentNumber = "9876543211"))) }
        }

        val failingRef = "cn-cheque-rollback"
        dao.upsertProducts(listOf(ProductEntity("item-1", "Item 1", 100, null)))
        assertThrows(IllegalStateException::class.java) {
            runBlocking { repository.post(draft(scope, failingRef, saleRef, 1_000L).copy(refundMode = "cheque", cheque = cheque)) }
        }
        assertEquals(null, dao.localCreditNote(scope, failingRef))
        assertEquals(null, dao.localLedgerVoucher(scope, failingRef))
        assertEquals(1_000L, dao.allLocalFifoLots(scope).single().qtyRemainingMilli)
        assertEquals(2L, dao.nextLocalVoucherNumber(scope, "26-27", "CN"))
    }

    @Test
    fun crossCompanySaleReferenceIsNotVisibleToPostingCompany() = runBlocking {
        val db = database()
        val dao = db.dao()
        seed(db, "company-a")
        dao.insertLocalSaleDocument(
            LocalSaleDocumentEntity(
                scope = "company-b",
                clientRef = "sale-private-to-b",
                businessDate = "2026-12-20",
                documentNumber = "B/26-27/0001",
                totalPaise = 1_180L,
                paymentMode = "cash",
                partyId = null,
                sourceJson = "{}",
                calculationJson = """{"total_paise":1180,"round_off_paise":0,"lines":[{"product_id":"item-1","kind":"good","quantity_milli":2000,"taxable_paise":1000,"cgst_paise":0,"sgst_paise":0,"igst_paise":180}]}""",
                createdAtMillis = 100L,
            ),
        )
        val repository = LocalCreditNotePostingRepository(db)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.post(draft("company-a", "cn-cross-tenant", "sale-private-to-b", 1_000L)) }
        }
        assertEquals(null, dao.localLedgerVoucher("company-a", "cn-cross-tenant"))
        assertEquals(1L, dao.nextLocalVoucherNumber("company-a", "26-27", "CN"))
    }

    @Test
    fun lockedFinancialYearLeavesStockAndLedgerUntouched() = runBlocking {
        val db = database()
        val dao = db.dao()
        seedSale(db, "company-a", "sale-locked")
        dao.updateLocalVoucherCounterLock("company-a", "26-27", "CN", true)

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                LocalCreditNotePostingRepository(db).post(
                    draft("company-a", "cn-locked", "sale-locked", 1_000L),
                )
            }
        }
        assertEquals(null, dao.localLedgerVoucher("company-a", "cn-locked"))
        assertEquals(null, dao.localCreditNote("company-a", "cn-locked"))
        assertEquals(8_000L, dao.product("item-1")?.stockMilli)
        assertEquals(0L, dao.allLocalFifoLots("company-a").single().qtyRemainingMilli)
        assertEquals(1L, dao.nextLocalVoucherNumber("company-a", "26-27", "CN"))
    }

    @Test
    fun catalogRestoreFailureRollsBackTentativeFifoRestoreAndCreditNote() = runBlocking {
        val db = database()
        val dao = db.dao()
        val scope = "company-a"
        val saleRef = "sale-catalog-rollback"
        val creditNoteRef = "cn-catalog-rollback"
        seedSale(db, scope, saleRef)
        dao.upsertProducts(listOf(ProductEntity("item-1", "Item 1", 100, null)))

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                LocalCreditNotePostingRepository(db).post(
                    draft(scope, creditNoteRef, saleRef, quantityMilli = 1_000L),
                )
            }
        }

        val lot = dao.allLocalFifoLots(scope).single()
        assertEquals(0L, lot.qtyRemainingMilli)
        assertEquals(0L, lot.costRemainingPaise)
        assertEquals(null, dao.localCreditNote(scope, creditNoteRef))
        assertEquals(null, dao.localLedgerVoucher(scope, creditNoteRef))
        assertEquals(1L, dao.nextLocalVoucherNumber(scope, "26-27", "CN"))
    }

    @Test
    fun financialYearMustMatchTheCreditNoteBusinessDate() = runBlocking {
        val db = database()
        val dao = db.dao()
        seed(db, "company-a")
        val invalid = draft("company-a", "cn-wrong-fy", "sale-missing", 1_000L)
            .copy(financialYear = "25-26")

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { LocalCreditNotePostingRepository(db).post(invalid) }
        }
        assertEquals(1L, dao.nextLocalVoucherNumber("company-a", "26-27", "CN"))
    }

    private fun database(): PosDb = PosDb.open(
        RuntimeEnvironment.getApplication(),
        "cn-${UUID.randomUUID()}.db",
    ).also(databases::add)

    private suspend fun seed(db: PosDb, scope: String) {
        val dao = db.dao()
        dao.upsertLocalBootstrapState(LocalBootstrapStateEntity(scope, ready = true, completedAtMillis = 1L))
        dao.upsertLocalShopSnapshot(LocalShopSnapshotEntity(scope, scope, """{"financial_year_start":"04-01","credit_note_cutoff_mmdd":"11-30"}""", 1L))
        dao.upsertProducts(listOf(ProductEntity("item-1", "Item 1", 100, 8_000L)))
        dao.insertLocalLedgerAccounts(
            listOf(
                LocalLedgerAccountEntity(scope, "1000", "Cash", "asset"),
                LocalLedgerAccountEntity(scope, "1010", "Bank", "asset"),
                LocalLedgerAccountEntity(scope, "1200", "Stock", "asset"),
                LocalLedgerAccountEntity(scope, "4000", "Sales", "income"),
                LocalLedgerAccountEntity(scope, "4100", "Service Income", "income"),
                LocalLedgerAccountEntity(scope, "5000", "Cost of Goods Sold", "expense"),
                LocalLedgerAccountEntity(scope, "2100", "Output CGST", "liability"),
                LocalLedgerAccountEntity(scope, "2110", "Output SGST", "liability"),
                LocalLedgerAccountEntity(scope, "2120", "Output IGST", "liability"),
                LocalLedgerAccountEntity(scope, "5100", "Goods Written Off", "expense"),
                LocalLedgerAccountEntity(scope, "5900", "Round Off", "income"),
                LocalLedgerAccountEntity(scope, "5910", "GST Not Recoverable", "expense"),
            ),
        )
        dao.upsertLocalFifoLots(listOf(LocalFifoLotEntity(scope, 1L, "item-1", null, 0L, 0L, "2026-12-19")))
        dao.insertLocalVoucherCounter(LocalVoucherCounterEntity(scope, "26-27", "CN", 1L))
    }

    private suspend fun seedSale(
        db: PosDb, scope: String, saleRef: String, registration: String = "unregistered", recipientGstin: String? = null,
    ) {
        seed(db, scope)
        val dao = db.dao()
        dao.insertLocalSaleDocument(
            LocalSaleDocumentEntity(
                scope = scope,
                clientRef = saleRef,
                businessDate = "2026-12-20",
                documentNumber = "A/26-27/0001",
                totalPaise = 1_180L,
                paymentMode = "cash",
                partyId = null,
                sourceJson = org.json.JSONObject().put("items", org.json.JSONArray().put(
                    org.json.JSONObject().put("id", "item-1").put("tax_code", "0902").put("gst_rate_bps", 1800),
                )).put("document_details", org.json.JSONObject().put("_offline_bill_settings", org.json.JSONObject()
                    .put("gstin", "27FGHIJ5678K1Z5")))
                    .put("recipient_known", true)
                    .put("recipient_gstin", recipientGstin ?: org.json.JSONObject.NULL).toString(),
                calculationJson = """{"registration":"$registration","place_of_supply":"27","total_paise":1180,"round_off_paise":0,"lines":[{"product_id":"item-1","kind":"good","quantity_milli":2000,"taxable_paise":1000,"cgst_paise":0,"sgst_paise":0,"igst_paise":180}]}""",
                createdAtMillis = 100L,
            ),
        )
        dao.insertLocalSaleFifoAllocations(
            listOf(LocalSaleFifoAllocationEntity(scope, saleRef, 0, 0, 1L, 2_000L, 1_000L)),
        )
        LocalLedgerRepository(db).post(
            LocalJournalVoucherDraft(scope, saleRef, "sale", "A/26-27/0001", "Sale", "2026-12-20", 100L, 7),
            LocalSaleVoucherPolicy.build(1_180L, 1_000L, 0L, 0L, 0L, 180L, 0L, 1_000L, "cash"),
        )
    }

    private fun draft(scope: String, ref: String, saleRef: String, quantityMilli: Long) =
        LocalCreditNotePostingDraft(
            scope = scope,
            clientRef = ref,
            originalSaleClientRef = saleRef,
            businessDate = "2026-12-20",
            financialYear = "26-27",
            series = "CN",
            postedAtMillis = 200L,
            actorUserId = 7,
            refundMode = "cash",
            narration = "Returned item",
            lines = listOf(LocalCreditNoteLineRequest(0, quantityMilli)),
        )

    private class TestChequeProtector : ChequePayloadProtector {
        override fun encrypt(plaintext: String): String = "enc:v1:" + java.util.Base64.getEncoder()
            .encodeToString(plaintext.toByteArray(Charsets.UTF_8))

        override fun decrypt(payload: String): String = String(
            java.util.Base64.getDecoder().decode(payload.removePrefix("enc:v1:")), Charsets.UTF_8,
        )
    }
}
