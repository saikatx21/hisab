package com.example.pos.ledger

import com.example.pos.ui.CartLine
import com.example.pos.ui.taxedSaleLineAmounts
import java.math.BigInteger

data class LocalSaleTaxLine(
    val productId: String,
    val kind: String,
    val quantityMilli: Long,
    val taxablePaise: Long,
    val cgstPaise: Long,
    val sgstPaise: Long,
    val igstPaise: Long,
)

data class LocalSaleCalculation(
    val lines: List<LocalSaleTaxLine>,
    val goodsTaxablePaise: Long,
    val serviceTaxablePaise: Long,
    val cgstPaise: Long,
    val sgstPaise: Long,
    val igstPaise: Long,
    val roundOffPaise: Long,
    val totalPaise: Long,
)

/** Aggregates the till's existing per-line GST and discount rules into local voucher inputs. */
object LocalSaleCalculationPolicy {
    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L

    fun calculate(
        lines: List<CartLine>,
        sellerStateCode: String?,
        placeOfSupply: String?,
        defaultPriceMode: String,
        registration: String,
        invoiceDiscountPaise: Int,
        roundOffEnabled: Boolean,
    ): LocalSaleCalculation {
        require(lines.isNotEmpty()) { "A local sale needs at least one line" }
        require(lines.all {
            it.qty in 1..100_000 && it.freeQty in 0..100_000 &&
                it.deliveredQty <= 100_000 &&
                (it.product.kind == "good" || it.product.kind == "service")
        }) {
            "Sale lines must have positive quantities and supported item kinds"
        }
        validateLineArithmetic(lines, registration)

        val sellerState = normalizeStateCode(sellerStateCode).orEmpty()
        val buyerState = normalizeStateCode(placeOfSupply) ?: sellerState
        val interState = buyerState.isNotEmpty() && buyerState != sellerState
        val taxed = taxedSaleLineAmounts(lines, defaultPriceMode, registration, invoiceDiscountPaise)

        var goodsTaxable = 0L
        var serviceTaxable = 0L
        var cgst = 0L
        var sgst = 0L
        var igst = 0L
        var subtotal = 0L
        val resultLines = lines.mapIndexed { index, line ->
            val taxable = taxed[index].taxablePaise.toLong()
            val tax = taxed[index].taxPaise.toLong()
            val lineCgst = if (interState) 0L else tax / 2
            val lineSgst = if (interState) 0L else tax - lineCgst
            val lineIgst = if (interState) tax else 0L

            if (line.product.kind == "good") goodsTaxable = safeAdd(goodsTaxable, taxable)
            else serviceTaxable = safeAdd(serviceTaxable, taxable)
            cgst = safeAdd(cgst, lineCgst)
            sgst = safeAdd(sgst, lineSgst)
            igst = safeAdd(igst, lineIgst)
            subtotal = safeAdd(subtotal, safeAdd(taxable, tax))

            LocalSaleTaxLine(
                productId = line.product.id,
                kind = line.product.kind,
                quantityMilli = Math.multiplyExact(line.deliveredQty.toLong(), 1_000L),
                taxablePaise = taxable,
                cgstPaise = lineCgst,
                sgstPaise = lineSgst,
                igstPaise = lineIgst,
            )
        }
        val total = if (roundOffEnabled) Math.multiplyExact(Math.addExact(subtotal, 50L) / 100L, 100L) else subtotal
        require(total <= MAX_SAFE_INTEGER) { "Sale total exceeds the Worker's safe integer range" }

        return LocalSaleCalculation(
            lines = resultLines,
            goodsTaxablePaise = goodsTaxable,
            serviceTaxablePaise = serviceTaxable,
            cgstPaise = cgst,
            sgstPaise = sgst,
            igstPaise = igst,
            roundOffPaise = total - subtotal,
            totalPaise = total,
        )
    }

    private fun normalizeStateCode(value: String?): String? {
        val raw = value?.trim()?.takeIf { it.matches(Regex("0?\\d{1,2}")) } ?: return null
        val code = raw.toIntOrNull() ?: return null
        if (code !in 1..38 && code != 97 && code != 99) return null
        return code.toString().padStart(2, '0')
    }

    private fun validateLineArithmetic(lines: List<CartLine>, registration: String) {
        val maxSafe = BigInteger.valueOf(MAX_SAFE_INTEGER)
        lines.forEach { line ->
            require(line.product.pricePaise >= 0 && line.lineDiscountPaise >= 0) {
                "Sale prices and discounts must be non-negative integer paise"
            }
            val gross = BigInteger.valueOf(line.product.pricePaise.toLong())
                .multiply(BigInteger.valueOf(line.qty.toLong()))
            require(gross <= maxSafe && gross <= BigInteger.valueOf(Int.MAX_VALUE.toLong()) &&
                BigInteger.valueOf(line.lineDiscountPaise.toLong()) <= gross) {
                "Sale line gross or discount exceeds the supported range"
            }
            if (registration == "regular") {
                val rate = BigInteger.valueOf(line.product.gstRateBps.toLong())
                require(rate.signum() >= 0 && gross.multiply(rate.max(BigInteger.valueOf(10_000L))) <= maxSafe) {
                    "Sale GST arithmetic exceeds the Worker's safe integer range"
                }
            }
        }
    }

    private fun safeAdd(left: Long, right: Long): Long {
        val total = Math.addExact(left, right)
        require(total <= MAX_SAFE_INTEGER) { "Sale amounts exceed the Worker's safe integer range" }
        return total
    }
}
