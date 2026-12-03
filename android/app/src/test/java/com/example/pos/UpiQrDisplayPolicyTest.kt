package com.example.pos

import com.example.pos.payment.UpiQrDisplayPolicy
import org.junit.Assert.assertEquals
import org.junit.Test

class UpiQrDisplayPolicyTest {
    @Test fun raisesDefaultBrightnessForQr() {
        assertEquals(0.82f, UpiQrDisplayPolicy.temporaryBrightness(-1f), 0.001f)
    }

    @Test fun doesNotLowerAnAlreadyBrighterWindow() {
        assertEquals(0.95f, UpiQrDisplayPolicy.temporaryBrightness(0.95f), 0.001f)
    }
}
