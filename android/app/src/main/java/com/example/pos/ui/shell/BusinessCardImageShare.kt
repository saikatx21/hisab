package com.example.pos.ui.shell

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

/** Shares the already-rendered company card through the app's scoped FileProvider. */
object BusinessCardImageShare {
    fun share(context: Context, preview: View, chooserTitle: String): Boolean = runCatching {
        require(preview.width > 0 && preview.height > 0) { "Card preview is not laid out" }
        val directory = File(context.cacheDir, "business_cards").apply { mkdirs() }
        require(directory.isDirectory) { "Could not prepare card image" }
        val expiredBefore = System.currentTimeMillis() - 24L * 60 * 60 * 1000
        directory.listFiles()?.filter { it.isFile && it.lastModified() < expiredBefore }
            ?.forEach(File::delete)

        val file = File(directory, "business-card-${UUID.randomUUID()}.png")
        val bitmap = Bitmap.createBitmap(preview.width, preview.height, Bitmap.Config.ARGB_8888)
        try {
            preview.draw(Canvas(bitmap))
            FileOutputStream(file).use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                    "Could not render card image"
                }
            }
        } finally {
            bitmap.recycle()
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, chooserTitle)
            clipData = ClipData.newUri(context.contentResolver, chooserTitle, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, chooserTitle))
    }.isSuccess
}
