package com.example.pos

import com.example.pos.ui.shell.HomeTransactionActionPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeTransactionActionPolicyTest {
    @Test
    fun syncedSaleProvidesBillActionsAndPartyNavigation() {
        assertEquals(
            listOf(
                HomeTransactionActionPolicy.Action.OPEN_PARTY,
                HomeTransactionActionPolicy.Action.PRINT_BILL,
                HomeTransactionActionPolicy.Action.SHARE_BILL,
                HomeTransactionActionPolicy.Action.OPEN_SALES_REGISTER,
            ),
            HomeTransactionActionPolicy.actions("sale", "sale-1", hasParty = true),
        )
    }

    @Test
    fun creditNoteDoesNotOfferSaleBillActions() {
        assertEquals(
            listOf(
                HomeTransactionActionPolicy.Action.OPEN_PARTY,
                HomeTransactionActionPolicy.Action.OPEN_SALES_REGISTER,
            ),
            HomeTransactionActionPolicy.actions("credit_note", "sale-1", hasParty = true),
        )
    }

    @Test
    fun unsyncedSaleDoesNotOfferBillActions() {
        assertEquals(
            listOf(HomeTransactionActionPolicy.Action.OPEN_SALES_REGISTER),
            HomeTransactionActionPolicy.actions("sale", null, hasParty = false),
        )
    }
}
