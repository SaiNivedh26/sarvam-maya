package com.sarvammaya.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import java.io.ByteArrayOutputStream

private const val WIDEST = 2000 // enough to read small print
private const val PAGES = 3

/** A photo, or the first pages of a PDF, as one JPEG. Made anew, so where a photo was taken stays on the phone. */
fun paperPicture(context: Context, from: Uri): ByteArray {
    val pdf = context.contentResolver.getType(from) == "application/pdf"
    val picture = if (pdf) pages(context, from) else ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, from)) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val scale = WIDEST.toFloat() / maxOf(info.size.width, info.size.height)
        if (scale < 1) decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
    }
    return ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
}

private fun pages(context: Context, from: Uri): Bitmap = context.contentResolver.openFileDescriptor(from, "r")!!.use { file ->
    PdfRenderer(file).use { pdf ->
        val made = List(minOf(pdf.pageCount, PAGES)) { n ->
            pdf.openPage(n).use { page ->
                val wide = WIDEST * 7 / 10
                Bitmap.createBitmap(wide, (wide.toLong() * page.height / page.width).toInt().coerceIn(1, WIDEST * 2), Bitmap.Config.ARGB_8888).also {
                    it.eraseColor(Color.WHITE)
                    page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
        Bitmap.createBitmap(made.maxOf { it.width }, made.sumOf { it.height }, Bitmap.Config.ARGB_8888).also { all ->
            var y = 0f
            Canvas(all).run { made.forEach { drawBitmap(it, 0f, y, null); y += it.height } }
        }
    }
}
