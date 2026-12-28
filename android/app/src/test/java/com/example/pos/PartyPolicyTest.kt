package com.example.pos

import com.example.pos.party.PartyPolicy
import com.example.pos.party.PartyPolicy.PartyType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PartyPolicyTest {

    @Test fun listSearchMatchesTrimmedNameCodeAndPhoneIgnoringCase() {
        assertTrue(PartyPolicy.matchesListFilter("किराना Acme", "CUST-1", "9991234567", "customer", "  ACME  ", null))
        assertTrue(PartyPolicy.matchesListFilter("किराना Acme", "CUST-1", null, "customer", "cust-1", null))
        assertTrue(PartyPolicy.matchesListFilter("किराना Acme", "CUST-1", null, "customer", "किराना", null))
        assertTrue(PartyPolicy.matchesListFilter("Acme", "C1", "9991234567", "customer", "12345", null))
        assertFalse(PartyPolicy.matchesListFilter("Acme", "C1", null, "customer", "12345", null))
    }

    @Test fun listSearchAndTypeFilterMustBothMatch() {
        assertTrue(PartyPolicy.matchesListFilter("Acme", "S1", null, "supplier", "acme", PartyType.SUPPLIER))
        assertFalse(PartyPolicy.matchesListFilter("Acme", "S1", null, "supplier", "acme", PartyType.CUSTOMER))
        assertFalse(PartyPolicy.matchesListFilter("Acme", "S1", null, "supplier", "different", PartyType.SUPPLIER))
        assertFalse(PartyPolicy.matchesListFilter("Acme", "S1", null, "other", "", PartyType.CUSTOMER))
    }

    @Test fun clearingListFiltersRestoresEveryRowWithoutChangingInput() {
        val names = listOf("Acme", "Beta", "Acme")
        val types = listOf("supplier", "customer", "customer")
        fun shown(query: String, type: PartyType?) = names.indices.filter {
            PartyPolicy.matchesListFilter(names[it], "P$it", null, types[it], query, type)
        }
        assertTrue(shown("acme", PartyType.CUSTOMER) == listOf(2))
        assertTrue(shown("missing", null).isEmpty())
        assertTrue(shown(" \t ", null) == listOf(0, 1, 2))
        assertTrue(names == listOf("Acme", "Beta", "Acme"))
    }

    @Test fun validPartyPasses() {
        assertNull(PartyPolicy.validate("CUST-1", "Acme Traders", ""))
        assertNull(PartyPolicy.validate("c1", "A", "27AAPFU0939F1ZV"))
    }

    @Test fun generatedPartyCodesAreTypeScopedAndValid() {
        val customer = PartyPolicy.generateCode(PartyType.CUSTOMER)
        val supplier = PartyPolicy.generateCode(PartyType.SUPPLIER)
        assertTrue(customer.matches(Regex("CUST-[0-9A-F]{32}")))
        assertTrue(supplier.matches(Regex("SUPP-[0-9A-F]{32}")))
        assertNull(PartyPolicy.validate(customer, "Acme Traders", ""))
        assertNull(PartyPolicy.validate(supplier, "Supplier Co", ""))
        assertTrue(customer != PartyPolicy.generateCode(PartyType.CUSTOMER))
    }

    @Test fun rejectsBadInputs() {
        assertTrue(PartyPolicy.validate("", "Acme", "") != null)          // empty code
        assertTrue(PartyPolicy.validate("-bad", "Acme", "") != null)      // code can't start with -
        assertTrue(PartyPolicy.validate("c1", "", "") != null)            // empty name
        assertTrue(PartyPolicy.validate("c1", "Acme", "NOTAGSTIN") != null) // malformed GSTIN
    }

    @Test fun bodyCarriesRequiredFields() {
        val body = PartyPolicy.requestBody("CUST-1", "Acme Traders", PartyType.CUSTOMER)
        assertTrue(body.contains("\"code\":\"CUST-1\""))
        assertTrue(body.contains("\"name\":\"Acme Traders\""))
        assertTrue(body.contains("\"party_type\":\"customer\""))
        assertTrue(!body.contains("gstin"))
        assertTrue(!body.contains("opening_balance_"))
    }

    @Test fun bodyIncludesOptionalsWhenPresentAndUppercasesGstin() {
        val body = PartyPolicy.requestBody(
            "S1", "Supplier Co", PartyType.SUPPLIER,
            gstin = "27aapfu0939f1zv", phone = "9999999999", email = "a@b.com",
        )
        assertTrue(body.contains("\"party_type\":\"supplier\""))
        assertTrue(body.contains("\"gstin\":\"27AAPFU0939F1ZV\"")) // uppercased
        assertTrue(body.contains("\"phone\":\"9999999999\""))
        assertTrue(body.contains("\"email\":\"a@b.com\""))
    }

    @Test fun openingBalanceIsSentOnceWithThePartyNaturalDirection() {
        val customerBody = PartyPolicy.requestBody(
            "C1", "Customer", PartyType.CUSTOMER,
            openingBalancePaise = 12_345L,
            openingBalanceAsOn = "2026-04-01",
        )
        val supplierBody = PartyPolicy.requestBody(
            "S1", "Supplier", PartyType.SUPPLIER,
            openingBalancePaise = 6_789L,
            openingBalanceAsOn = "2026-04-01",
        )
        assertTrue(customerBody.contains("\"opening_balance_paise\":12345"))
        assertTrue(customerBody.contains("\"opening_balance_dir\":\"dr\""))
        assertTrue(supplierBody.contains("\"opening_balance_paise\":6789"))
        assertTrue(supplierBody.contains("\"opening_balance_dir\":\"cr\""))
        assertTrue(supplierBody.contains("\"opening_balance_as_on\":\"2026-04-01\""))
    }

    @Test fun openingBalanceRequiresPositiveAmountAndValidDate() {
        val withoutDate = runCatching {
            PartyPolicy.requestBody("C1", "Customer", PartyType.CUSTOMER, openingBalancePaise = 100L)
        }
        val zero = runCatching {
            PartyPolicy.requestBody(
                "C1", "Customer", PartyType.CUSTOMER,
                openingBalanceAsOn = "2026-04-01",
            )
        }
        val invalidDate = runCatching {
            PartyPolicy.requestBody(
                "C1", "Customer", PartyType.CUSTOMER,
                openingBalancePaise = 100L,
                openingBalanceAsOn = "2026-02-30",
            )
        }
        assertTrue(withoutDate.isFailure)
        assertTrue(zero.isFailure)
        assertTrue(invalidDate.isFailure)
    }

    @Test fun patchBodyIncludesEmptyOptionalFieldsSoTheServerCanClearThem() {
        val body = PartyPolicy.patchRequestBody("C1", "Acme Updated", PartyType.CUSTOMER, "", "")
        assertTrue(body.contains("\"code\":\"C1\""))
        assertTrue(body.contains("\"name\":\"Acme Updated\""))
        assertTrue(body.contains("\"party_type\":\"customer\""))
        assertTrue(body.contains("\"gstin\":\"\""))
        assertTrue(body.contains("\"phone\":\"\""))
    }

    @Test fun patchBodyCarriesGroupAssignmentOrExplicitClear() {
        val assigned = PartyPolicy.patchRequestBody("C1", "Acme", PartyType.CUSTOMER, "", "", 7)
        val cleared = PartyPolicy.patchRequestBody("C1", "Acme", PartyType.CUSTOMER, "", "", null)
        assertTrue(assigned.contains("\"group_id\":7"))
        assertTrue(cleared.contains("\"group_id\":null"))
    }
}
