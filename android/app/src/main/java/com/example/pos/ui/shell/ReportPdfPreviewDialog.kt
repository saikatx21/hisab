package com.example.pos.ui.shell

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.example.pos.R
import com.google.android.material.color.MaterialColors
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.min

/** In-app, one-page-at-a-time preview for generated report PDFs. */
internal object ReportPdfPreviewDialog {
    fun show(context: Context, file: File, share: () -> Unit) {
        val mainHandler = Handler(Looper.getMainLooper())
        val executor = Executors.newSingleThreadExecutor()
        val currentBitmap = AtomicReference<Bitmap?>(null)
        var renderer: PdfRenderer? = null // Accessed only by the serial PDF executor.
        var pageCount = 0
        var pageIndex = 0
        val surface = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorSurface,
            Color.WHITE,
        )
        val ink = MaterialColors.getColor(
            context,
            com.google.android.material.R.attr.colorOnSurface,
            Color.BLACK,
        )
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12))
            setBackgroundColor(surface)
        }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(context).apply {
            text = context.getString(R.string.report_pdf_preview_title)
            textSize = 20f
            setTextColor(ink)
            typeface = ResourcesCompat.getFont(context, R.font.navi_body_demibold) ?: Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, dp(context, 52), 1f)
            gravity = Gravity.CENTER_VERTICAL
        }
        val close = Button(context).apply {
            text = context.getString(R.string.close)
            minHeight = dp(context, 48)
            contentDescription = context.getString(R.string.close)
        }
        header.addView(title)
        header.addView(close)
        root.addView(header)

        val pageLabel = TextView(context).apply {
            textSize = 14f
            setTextColor(ink)
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPadding(0, dp(context, 4), 0, dp(context, 8))
        }
        root.addView(pageLabel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        val preview = ImageView(context).apply {
            contentDescription = context.getString(R.string.report_pdf_page_preview)
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            setBackgroundColor(Color.WHITE)
            setPadding(dp(context, 8), dp(context, 8), dp(context, 8), dp(context, 8))
        }
        root.addView(preview, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            0,
            1f,
        ))
        val status = TextView(context).apply {
            textSize = 14f
            setTextColor(ink)
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPadding(0, dp(context, 8), 0, dp(context, 8))
        }
        status.text = context.getString(R.string.report_pdf_loading)
        root.addView(status, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))

        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val previous = Button(context).apply {
            text = context.getString(R.string.report_pdf_previous_page)
            minHeight = dp(context, 48)
            isEnabled = false
        }
        val next = Button(context).apply {
            text = context.getString(R.string.report_pdf_next_page)
            minHeight = dp(context, 48)
            isEnabled = false
        }
        val shareButton = Button(context).apply {
            text = context.getString(R.string.report_share_pdf)
            minHeight = dp(context, 48)
        }
        fun addAction(button: Button) {
            actions.addView(button, LinearLayout.LayoutParams(0, dp(context, 52), 1f).apply {
                marginStart = dp(context, 4)
                marginEnd = dp(context, 4)
            })
        }
        addAction(previous)
        addAction(next)
        root.addView(actions)
        root.addView(shareButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            dp(context, 52),
        ).apply { topMargin = dp(context, 8) })

        val dialog = Dialog(context)
        dialog.setContentView(root)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        fun updateNavigation() {
            pageLabel.text = context.getString(R.string.report_pdf_page_of, pageIndex + 1, pageCount)
            previous.isEnabled = pageIndex > 0
            next.isEnabled = pageIndex < pageCount - 1
        }

        fun renderPage(index: Int) {
            if (pageCount <= 0) return
            pageIndex = index.coerceIn(0, pageCount - 1)
            updateNavigation()
            status.text = context.getString(R.string.report_pdf_loading)
            preview.setImageDrawable(null)
            val requestedPage = pageIndex
            executor.execute {
                val bitmap = runCatching {
                    val activeRenderer = renderer ?: error("PDF renderer is unavailable")
                    activeRenderer.openPage(requestedPage).use { page ->
                        val metrics = context.resources.displayMetrics
                        val maxWidth = min(metrics.widthPixels - dp(context, 56), 1600).coerceAtLeast(1)
                        val maxHeight = min((metrics.heightPixels * 0.70f).toInt(), 2200).coerceAtLeast(1)
                        val scale = min(
                            maxWidth.toFloat() / page.width,
                            maxHeight.toFloat() / page.height,
                        )
                        val width = (page.width * scale).toInt().coerceAtLeast(1)
                        val height = (page.height * scale).toInt().coerceAtLeast(1)
                        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
                            it.eraseColor(Color.WHITE)
                            page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        }
                    }
                }.getOrNull()
                mainHandler.post {
                    if (dialog.isShowing && pageIndex == requestedPage && bitmap != null) {
                        currentBitmap.getAndSet(bitmap)?.recycle()
                        preview.setImageBitmap(bitmap)
                        status.text = ""
                    } else {
                        bitmap?.recycle()
                        if (dialog.isShowing && pageIndex == requestedPage) {
                            status.text = context.getString(R.string.report_pdf_preview_failed)
                        }
                    }
                }
            }
        }

        previous.setOnClickListener { if (pageIndex > 0) renderPage(pageIndex - 1) }
        next.setOnClickListener { if (pageIndex < pageCount - 1) renderPage(pageIndex + 1) }
        close.setOnClickListener { dialog.dismiss() }
        shareButton.setOnClickListener { dialog.dismiss(); share() }
        dialog.setOnDismissListener {
            preview.setImageDrawable(null)
            currentBitmap.getAndSet(null)?.recycle()
            executor.execute { renderer?.close(); renderer = null }
            executor.shutdown()
        }
        dialog.show()
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)

        // PdfRenderer construction can block on large files, so keep file I/O off the UI thread.
        executor.execute {
            runCatching {
                val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                try {
                    PdfRenderer(descriptor).also { renderer = it }
                } catch (error: Throwable) {
                    descriptor.close()
                    throw error
                }
            }.onSuccess { opened ->
                val count = opened.pageCount
                mainHandler.post {
                    if (dialog.isShowing) {
                        pageCount = count
                        if (count > 0) {
                            updateNavigation()
                            renderPage(0)
                        } else {
                            status.text = context.getString(R.string.report_pdf_preview_failed)
                        }
                    }
                }
            }.onFailure {
                mainHandler.post {
                    if (dialog.isShowing) {
                        status.text = context.getString(R.string.report_pdf_preview_failed)
                    }
                }
            }
        }
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}
