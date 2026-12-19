package com.example.pos

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintManager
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowWebView
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [PrintingWebViewShadow::class])
class BillPrinterRobolectricTest {
    @Test
    fun savedBillLoadsInAnIsolatedWebViewWithJavaScriptDisabled() {
        PrintServiceRecorder.lastCall = null
        PrintingWebViewShadow.adapterName = null
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        try {
            val activity = controller.get()
            val manager = createPrintManager(activity)
            val printContext = object : ContextWrapper(activity) {
                override fun getSystemService(name: String): Any? =
                    if (name == Context.PRINT_SERVICE) manager else super.getSystemService(name)
            }
            val savedBillHtml = "<html><body>Saved offline invoice OFFLINE-0042</body></html>"

            BillPrinter.print(printContext, savedBillHtml, "OFFLINE-0042")
            val webView = BillPrinter::class.java.getDeclaredField("held")
                .apply { isAccessible = true }
                .get(BillPrinter) as WebView
            assertEquals(savedBillHtml, shadowOf(webView).lastLoadDataWithBaseURL.data)
            val client = shadowOf(webView).webViewClient as WebViewClient
            assertFalse(webView.settings.javaScriptEnabled)
            assertTrue(client.shouldOverrideUrlLoading(webView, null as WebResourceRequest?))
            client.onPageFinished(webView, "data:text/html")
            assertEquals("OFFLINE-0042", PrintingWebViewShadow.adapterName)
            val call = requireNotNull(PrintServiceRecorder.lastCall)
            assertEquals("OFFLINE-0042", call.jobName)
            assertTrue(call.adapterClass.contains("PrintDocumentAdapterDelegate"))
            assertEquals(activity.packageName, call.packageName)
            assertEquals(PrintAttributes.COLOR_MODE_MONOCHROME, call.attributes.colorMode)
        } finally {
            BillPrinter::class.java.getDeclaredField("held")
                .apply { isAccessible = true }
                .set(BillPrinter, null)
            controller.pause().stop().destroy()
        }
    }

    private fun createPrintManager(context: Activity): PrintManager {
        val serviceClass = Class.forName("android.print.IPrintManager")
        val service = Proxy.newProxyInstance(
            serviceClass.classLoader,
            arrayOf(serviceClass),
        ) { _, method, args ->
            if (method.name == "print") {
                val values = requireNotNull(args)
                PrintServiceRecorder.lastCall = PrintServiceRecorder.PrintCall(
                    jobName = values[0] as String,
                    adapterClass = values[1].javaClass.name,
                    attributes = values[2] as PrintAttributes,
                    packageName = values[3] as String,
                )
            }
            null
        }
        val constructor = PrintManager::class.java.declaredConstructors.single {
            it.parameterTypes.size == 4 && it.parameterTypes[0] == Context::class.java
        }.apply { isAccessible = true }
        return constructor.newInstance(context, service, 0, context.applicationInfo.uid) as PrintManager
    }
}

object PrintServiceRecorder {
    data class PrintCall(
        val jobName: String,
        val adapterClass: String,
        val attributes: PrintAttributes,
        val packageName: String,
    )

    var lastCall: PrintCall? = null
}

@Implements(WebView::class)
class PrintingWebViewShadow : ShadowWebView() {
    @Implementation
    fun createPrintDocumentAdapter(documentName: String): PrintDocumentAdapter {
        adapterName = documentName
        return adapter
    }

    companion object {
        var adapterName: String? = null
        val adapter: PrintDocumentAdapter = object : PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?,
                newAttributes: PrintAttributes?,
                cancellationSignal: CancellationSignal?,
                callback: LayoutResultCallback?,
                extras: Bundle?,
            ) = Unit

            override fun onWrite(
                pages: Array<out PageRange>?,
                destination: ParcelFileDescriptor?,
                cancellationSignal: CancellationSignal?,
                callback: WriteResultCallback?,
            ) = Unit
        }
    }
}
