package com.example.pos.payment

/** Rules for attributing a credit sale to a customer party. */
object CreditSalePolicy {
    fun requiresCustomer(paymentMode: String): Boolean = paymentMode == "credit"

    fun validateCustomer(paymentMode: String, customerId: Int?): String? {
        if (!requiresCustomer(paymentMode)) return null
        return if (customerId != null && customerId > 0) null
        else "Select a customer before charging a credit sale."
    }

    /** Only credit sales carry party attribution to the server. */
    fun partyIdForUpload(paymentMode: String, customerId: Int?): Int? =
        customerId?.takeIf { requiresCustomer(paymentMode) && it > 0 }
}
