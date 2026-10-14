package com.example.pos.payment

/**
 * Builds the request to the Worker's /upi/payment-uri endpoint for the current
 * cart total, and validates the inputs before any network call. Pure — no
 * Android, no network — so it is unit-testable on the JVM.
 *
 * The server owns the canonical UPI deep link (it holds the merchant VPA and
 * formats the amount from integer paise). The client's job is only to ask for
 * the right amount with a stable reference; generating a QR is NOT a payment and
 * must never be treated as money received.
 */
object UpiQrPolicy {

    /** A request we are willing to send: a positive paise amount and optional note/ref. */
    data class Request(val amountPaise: Int, val note: String?, val ref: String?)

    sealed class Result {
        data class Ok(val path: String, val request: Request) : Result()
        data class Invalid(val reason: String) : Result()
    }

    /**
     * Build the GET path (query-encoded) for a UPI payment URI request.
     *
     * @param amountPaise the cart total in integer paise (must be > 0)
     * @param note optional transaction note (e.g. a table or bill reference)
     * @param ref optional merchant transaction reference (e.g. the client_ref)
     */
    fun build(amountPaise: Int, note: String? = null, ref: String? = null): Result {
        if (amountPaise <= 0) return Result.Invalid("amount must be greater than zero")

        val params = StringBuilder("amount_paise=").append(amountPaise)
        val trimmedNote = note?.trim().orEmpty()
        if (trimmedNote.isNotEmpty()) {
            params.append("&note=").append(encode(trimmedNote.take(160)))
        }
        val trimmedRef = ref?.trim().orEmpty()
        if (trimmedRef.isNotEmpty()) {
            params.append("&ref=").append(encode(trimmedRef.take(64)))
        }
        return Result.Ok(
            path = "/upi/payment-uri?$params",
            request = Request(amountPaise, trimmedNote.ifEmpty { null }, trimmedRef.ifEmpty { null }),
        )
    }

    /** Percent-encode a query value. java.net.URLEncoder encodes space as '+'. */
    private fun encode(value: String): String =
        java.net.URLEncoder.encode(value, "UTF-8")
}
