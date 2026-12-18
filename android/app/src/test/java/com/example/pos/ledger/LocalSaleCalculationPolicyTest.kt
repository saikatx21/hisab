package com.example.pos.ledger

import com.example.pos.data.ProductEntity
import com.example.pos.ui.CartLine
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalSaleCalculationPolicyTest {
    private fun itemLine() = CartLine(
        ProductEntity(
            id = "item-1",
            name = "Item",
            pricePaise = 11_800,
            stockMilli = 1_000,
            kind = "good",
            taxCode = "HSN",
            gstRateBps = 1_800,
            unit = "PCS",
            priceMode = "inclusive",
        ),
        qty = 1,
    )

    @Test fun appliesInvoiceDiscountBeforeSplittingIntrastateTaxAndRoundOff() {
        val sale = LocalSaleCalculationPolicy.calculate(
            lines = listOf(itemLine()),
            sellerStateCode = "19",
            placeOfSupply = "19",
            defaultPriceMode = "inclusive",
            registration = "regular",
            invoiceDiscountPaise = 1_000,
            roundOffEnabled = true,
        )

        assertEquals(9_000L, sale.goodsTaxablePaise)
        assertEquals(810L, sale.cgstPaise)
        assertEquals(810L, sale.sgstPaise)
        assertEquals(0L, sale.igstPaise)
        assertEquals(-20L, sale.roundOffPaise)
        assertEquals(10_600L, sale.totalPaise)
    }

    @Test fun interStateSaleUsesIgstAndWalkInFallsBackToSellerState() {
        val interState = LocalSaleCalculationPolicy.calculate(
            lines = listOf(itemLine()), sellerStateCode = "19", placeOfSupply = "27",
            defaultPriceMode = "inclusive", registration = "regular",
            invoiceDiscountPaise = 1_000, roundOffEnabled = false,
        )
        assertEquals(0L, interState.cgstPaise)
        assertEquals(0L, interState.sgstPaise)
        assertEquals(1_620L, interState.igstPaise)

        val walkIn = LocalSaleCalculationPolicy.calculate(
            lines = listOf(itemLine()), sellerStateCode = "19", placeOfSupply = null,
            defaultPriceMode = "inclusive", registration = "regular",
            invoiceDiscountPaise = 0, roundOffEnabled = false,
        )
        assertEquals(900L, walkIn.cgstPaise)
        assertEquals(900L, walkIn.sgstPaise)
        assertEquals(0L, walkIn.igstPaise)
    }

    @Test fun nonRegularRegistrationNeverCollectsTax() {
        val sale = LocalSaleCalculationPolicy.calculate(
            lines = listOf(itemLine()), sellerStateCode = "19", placeOfSupply = "27",
            defaultPriceMode = "inclusive", registration = "composition",
            invoiceDiscountPaise = 1_000, roundOffEnabled = false,
        )
        assertEquals(10_800L, sale.goodsTaxablePaise)
        assertEquals(0L, sale.cgstPaise + sale.sgstPaise + sale.igstPaise)
        assertEquals(10_800L, sale.totalPaise)
    }

    @Test fun promotionalFreeQuantityChangesDeliveredQuantityButNotConsiderationOrTax() {
        val sale = LocalSaleCalculationPolicy.calculate(
            lines = listOf(itemLine().copy(freeQty = 1)),
            sellerStateCode = "19", placeOfSupply = "19",
            defaultPriceMode = "inclusive", registration = "regular",
            invoiceDiscountPaise = 0, roundOffEnabled = false,
        )

        assertEquals(10_000L, sale.goodsTaxablePaise)
        assertEquals(900L, sale.cgstPaise)
        assertEquals(900L, sale.sgstPaise)
        assertEquals(11_800L, sale.totalPaise)
        assertEquals(2_000L, sale.lines.single().quantityMilli)
    }

    @Test fun rejectsInvalidFreeQuantitiesAndDeliveredQuantityOverflow() {
        for (freeQty in listOf(-1, 100_000)) {
            val result = runCatching {
                LocalSaleCalculationPolicy.calculate(
                    lines = listOf(itemLine().copy(freeQty = freeQty)),
                    sellerStateCode = "19", placeOfSupply = null,
                    defaultPriceMode = "inclusive", registration = "regular",
                    invoiceDiscountPaise = 0, roundOffEnabled = false,
                )
            }
            assertEquals(true, result.isFailure)
        }
    }

    @Test fun rejectsLineGrossOutsideSafeIntegerRangeBeforeIntConversion() {
        val largeLine = itemLine().copy(
            product = itemLine().product.copy(pricePaise = Int.MAX_VALUE),
            qty = Int.MAX_VALUE,
        )
        val result = runCatching {
            LocalSaleCalculationPolicy.calculate(
                lines = listOf(largeLine), sellerStateCode = "19", placeOfSupply = null,
                defaultPriceMode = "inclusive", registration = "regular",
                invoiceDiscountPaise = 0, roundOffEnabled = false,
            )
        }
        assertEquals(true, result.isFailure)
    }
}
