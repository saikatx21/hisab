package com.example.pos.payment

/** Temporary app-window brightness override for scanning a payment QR. */
object UpiQrDisplayPolicy {
    const val SCAN_BRIGHTNESS = 0.82f

    fun temporaryBrightness(previous: Float): Float =
        if (previous.isFinite() && previous >= 0f) maxOf(previous, SCAN_BRIGHTNESS)
        else SCAN_BRIGHTNESS
}
