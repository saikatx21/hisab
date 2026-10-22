package com.example.pos

import com.example.pos.sync.SyncOutcome
import com.example.pos.sync.syncOutcomeForHttpStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class SyncOutcomePolicyTest {
    @Test fun successfulResponsesIncludeNewAndIdempotentSales() {
        assertEquals(SyncOutcome.STORED, syncOutcomeForHttpStatus(200))
        assertEquals(SyncOutcome.STORED, syncOutcomeForHttpStatus(201))
    }

    @Test fun temporaryResponsesRemainRetryable() {
        listOf(408, 425, 429, 500, 503).forEach { status ->
            assertEquals(SyncOutcome.RETRY, syncOutcomeForHttpStatus(status))
        }
    }

    @Test fun expiredSessionIsNotMarkedAsBadSale() {
        assertEquals(SyncOutcome.AUTH_REQUIRED, syncOutcomeForHttpStatus(401))
    }

    @Test fun otherClientErrorsStayForOperatorReview() {
        listOf(400, 403, 404, 409, 422).forEach { status ->
            assertEquals(SyncOutcome.PERMANENT_REJECTION, syncOutcomeForHttpStatus(status))
        }
    }
}
