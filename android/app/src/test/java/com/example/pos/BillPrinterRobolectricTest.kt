package com.example.pos

import android.app.Activity
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.pos.ui.BillPrinter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BillPrinterRobolectricTest {
    @Test
    fun savedBillLoadsInAnIsolatedWebViewWithJavaScriptDisabled() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            val savedBillHtml = "<html><body>Saved offline invoice OFFLINE-0042</body></html>"

            BillPrinter.print(activity, savedBillHtml, "OFFLINE-0042")
            val webView = BillPrinter::class.java.getDeclaredField("held")
                .apply { isAccessible = true }
                .get(BillPrinter) as WebView
            assertEquals(savedBillHtml, shadowOf(webView).lastLoadDataWithBaseURL.data)
            val client = shadowOf(webView).webViewClient as WebViewClient
            assertFalse(webView.settings.javaScriptEnabled)
            assertTrue(client.shouldOverrideUrlLoading(webView, null as WebResourceRequest?))
        } finally {
            BillPrinter::class.java.getDeclaredField("held")
                .apply { isAccessible = true }
                .set(BillPrinter, null)
            controller.pause().stop().destroy()
        }
    }
}
