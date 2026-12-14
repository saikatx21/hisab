package com.example.pos.ui

import java.math.BigInteger
import java.math.BigDecimal
import java.math.RoundingMode

/** Exact paise allocation matching the Worker largest-remainder rule. */
object SaleDiscountPolicy {
    fun parsePaise(raw: String): Int? = runCatching {
        val amount = BigDecimal(raw.trim())
            .setScale(2, RoundingMode.UNNECESSARY)
            .movePointRight(2)
            .intValueExact()
        amount.takeIf { it >= 0 }
    }.getOrNull()

    fun decimalText(paise: Int): String = BigDecimal.valueOf(paise.toLong())
        .movePointLeft(2).stripTrailingZeros().toPlainString()

    fun allocateInvoiceDiscount(
        taxablePaise: List<Int>,
        lineDiscountPaise: List<Int>,
        invoiceDiscountPaise: Int,
    ): List<Int> {
        require(taxablePaise.isNotEmpty() && taxablePaise.size == lineDiscountPaise.size)
        require(invoiceDiscountPaise >= 0)
        val capacity = taxablePaise.indices.map { index ->
            val taxable = taxablePaise[index]
            val lineDiscount = lineDiscountPaise[index]
            require(taxable >= 0 && lineDiscount in 0..taxable)
            taxable - lineDiscount
        }
        require(invoiceDiscountPaise <= capacity.sumOf(Int::toLong)) {
            "Invoice discount exceeds remaining taxable value"
        }
        val allocated = MutableList(taxablePaise.size) { 0 }
        var remaining = BigInteger.valueOf(invoiceDiscountPaise.toLong())
        while (remaining.signum() > 0) {
            val eligible = taxablePaise.indices.filter {
                capacity[it] > allocated[it] && taxablePaise[it] > 0
            }
            require(eligible.isNotEmpty()) { "Invoice discount cannot be allocated" }
            val weightTotal = eligible.fold(BigInteger.ZERO) { total, index ->
                total.add(BigInteger.valueOf(taxablePaise[index].toLong()))
            }
            val shares = eligible.map { index ->
                val numerator = remaining.multiply(BigInteger.valueOf(taxablePaise[index].toLong()))
                val division = numerator.divideAndRemainder(weightTotal)
                Share(index, division[0], division[1])
            }
            val floorTotal = shares.fold(BigInteger.ZERO) { total, share -> total.add(share.floor) }
            var pennies = remaining.subtract(floorTotal)
            val ranked = shares.sortedWith(
                compareByDescending<Share> { it.remainder }.thenBy { it.index },
            ).mapIndexed { rank, share ->
                if (BigInteger.valueOf(rank.toLong()) < pennies) share.copy(floor = share.floor + BigInteger.ONE)
                else share
            }
            var applied = BigInteger.ZERO
            ranked.forEach { share ->
                val available = capacity[share.index] - allocated[share.index]
                val amount = share.floor.min(BigInteger.valueOf(available.toLong())).intValueExact()
                allocated[share.index] += amount
                applied = applied.add(BigInteger.valueOf(amount.toLong()))
            }
            require(applied.signum() > 0) { "Invoice discount cannot be allocated" }
            remaining = remaining.subtract(applied)
        }
        return allocated
    }

    private data class Share(val index: Int, val floor: BigInteger, val remainder: BigInteger)
}
