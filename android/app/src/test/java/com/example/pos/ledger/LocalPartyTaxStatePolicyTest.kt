package com.example.pos.ledger

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LocalPartyTaxStatePolicyTest {
    @Test fun encodesNormalizedStatesAndPreservesMissingStates() {
        assertEquals(
            "[{\"id\":7,\"state_code\":\"19\"},{\"id\":8,\"state_code\":null}]",
            LocalPartyTaxStatePolicy.encode(listOf(PartyTaxState(7, "019"), PartyTaxState(8, null))),
        )
    }

    @Test fun returnsOnlyTheSelectedPartyState() {
        val rows = listOf(PartyTaxState(7, "19"), PartyTaxState(8, "29"))
        assertEquals("19", LocalPartyTaxStatePolicy.stateForParty(rows, 7))
        assertNull(LocalPartyTaxStatePolicy.stateForParty(rows, 9))
        assertNull(LocalPartyTaxStatePolicy.stateForParty(rows, null))
    }

    @Test fun decodesTheCachedSnapshotAndNormalizesStateCodes() {
        assertEquals(
            listOf(PartyTaxState(7, "19"), PartyTaxState(8, null)),
            LocalPartyTaxStatePolicy.decode("[{\"id\":7,\"state_code\":\"019\"},{\"id\":8,\"state_code\":null}]"),
        )
    }

    @Test fun rejectsDuplicateIdsAndInvalidStateCodes() {
        assertThrows(IllegalArgumentException::class.java) {
            LocalPartyTaxStatePolicy.encode(listOf(PartyTaxState(7, "19"), PartyTaxState(7, "29")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalPartyTaxStatePolicy.encode(listOf(PartyTaxState(7, "40")))
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalPartyTaxStatePolicy.stateForParty(listOf(PartyTaxState(7, "40")), 7)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalPartyTaxStatePolicy.encode(List(LocalPartyTaxStatePolicy.MAX_PARTIES + 1) { PartyTaxState(it + 1, "19") })
        }
    }
}
