package com.pot7.dashboard

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File

/**
 * Legacy compatibility renderer for image/PDF-only callers.
 * Audio and video are intentionally NOT played here: MainActivity routes all
 * device and transferred media to the shared POT 7 Universal Player Bridge V3.
 */
class Pot7NativeMediaDialog(private val context: Context) {
    private var dialog: Dialog? = null
    private var pdfRenderer: PdfRenderer? = null
    private var pdfDescriptor: ParcelFileDescriptor? = null
    private var pdfPage = 0
    private var imageView: ImageView? = null
    private var pageLabel: TextView? = null
    private val handler = Handler(Looper.getMainLooper())

    fun show(file: File, mime: String, displayName: String = file.name) {
        if (!file.isFile || !file.canRead()) return
        close()
        val ext = file.extension.lowercase()
        val isPdf = mime.equals("application/pdf", true) || ext == "pdf"
        val isImage = mime.startsWith("image/") || ext in setOf(
            "jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif", "avif", "tif", "tiff"
        )
        if (!isImage && !isPdf) return

        val d = Dialog(context, android.R.style.Theme_Material_NoActionBar_Fullscreen)
        dialog = d
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = FrameLayout(context).apply { setBackgroundColor(Color.BLACK) }
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(12), dp(4))
            setBackgroundColor(0x55000000)
        }
        val back = TextView(context).apply {
            text = "‹"; textSize = 38f; gravity = Gravity.CENTER
            setTextColor(Color.WHITE); setOnClickListener { d.dismiss() }
        }
        val title = TextView(context).apply {
            text = displayName; textSize = 14f; maxLines = 1; setTextColor(Color.WHITE)
        }
        header.addView(back, LinearLayout.LayoutParams(dp(44), dp(48)))
        header.addView(title, LinearLayout.LayoutParams(0, dp(48), 1f))
        root.addView(header, FrameLayout.LayoutParams(-1, dp(54), Gravity.TOP))

        val stage = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        imageView = stage
        root.addView(stage, FrameLayout.LayoutParams(-1, -1).apply {
            topMargin = dp(54); bottomMargin = dp(42)
        })
        val footer = TextView(context).apply {
            text = displayName; textSize = 12f; gravity = Gravity.CENTER
            setTextColor(Color.WHITE); setBackgroundColor(0x55000000)
        }
        pageLabel = footer
        root.addView(footer, FrameLayout.LayoutParams(-1, dp(42), Gravity.BOTTOM))

        if (isPdf) {
            try {
                pdfDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                pdfRenderer = PdfRenderer(pdfDescriptor!!)
                renderPdf(0)
                footer.text = "1 / ${pdfRenderer?.pageCount ?: 1}"
                val prev = TextView(context).apply {
                    text = "‹"; textSize = 34f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
                    setBackgroundColor(0x55000000); setOnClickListener { renderPdf(-1) }
                }
                val next = TextView(context).apply {
                    text = "›"; textSize = 34f; gravity = Gravity.CENTER; setTextColor(Color.WHITE)
                    setBackgroundColor(0x55000000); setOnClickListener { renderPdf(1) }
                }
                root.addView(prev, FrameLayout.LayoutParams(dp(52), dp(60), Gravity.CENTER_VERTICAL or Gravity.START))
                root.addView(next, FrameLayout.LayoutParams(dp(52), dp(60), Gravity.CENTER_VERTICAL or Gravity.END))
            } catch (e: Exception) {
                footer.text = "PDF could not be opened: ${e.message ?: "unsupported or damaged file"}"
            }
        } else {
            Thread {
                var bitmap: Bitmap? = null
                var error: Exception? = null
                try { bitmap = decodeImage(file) } catch (e: Exception) { error = e }
                handler.post {
                    if (dialog === d && d.isShowing) {
                        if (bitmap != null) stage.setImageBitmap(bitmap)
                        else footer.text = "Image could not be decoded: ${error?.message ?: "unsupported format"}"
                    } else bitmap?.recycle()
                }
            }.start()
        }

        d.setContentView(root)
        d.setOnDismissListener { release() }
        d.window?.apply {
            setBackgroundDrawableResource(android.R.color.black)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        d.show()
        d.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
    }

    private fun decodeImage(file: File): Bitmap? {
        val maxDimension = 4096
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                return ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                    val w = info.size.width.coerceAtLeast(1)
                    val h = info.size.height.coerceAtLeast(1)
                    val sample = kotlin.math.ceil(maxOf(w.toDouble() / maxDimension, h.toDouble() / maxDimension))
                        .toInt().coerceAtLeast(1)
                    decoder.setTargetSampleSize(sample)
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } catch (_: Exception) { }
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxDimension) sample *= 2
        return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply {
            inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888
        })
    }

    private fun renderPdf(delta: Int) {
        val renderer = pdfRenderer ?: return
        pdfPage = (pdfPage + delta).coerceIn(0, renderer.pageCount - 1)
        try {
            renderer.openPage(pdfPage).use { page ->
                val scale = minOf(3f, 3000f / maxOf(page.width, page.height))
                val bitmap = Bitmap.createBitmap(
                    (page.width * scale).toInt().coerceAtLeast(1),
                    (page.height * scale).toInt().coerceAtLeast(1),
                    Bitmap.Config.ARGB_8888
                )
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                imageView?.setImageBitmap(bitmap)
            }
            pageLabel?.text = "${pdfPage + 1} / ${renderer.pageCount}"
        } catch (e: Exception) {
            pageLabel?.text = "PDF render failed: ${e.message ?: "unknown error"}"
        }
    }

    private fun release() {
        handler.removeCallbacksAndMessages(null)
        try { pdfRenderer?.close() } catch (_: Exception) { }
        pdfRenderer = null
        try { pdfDescriptor?.close() } catch (_: Exception) { }
        pdfDescriptor = null
    }

    fun close() { try { dialog?.dismiss() } catch (_: Exception) { }; dialog = null; release() }
    private fun dp(value: Int) = (value * context.resources.displayMetrics.density + .5f).toInt()
}
