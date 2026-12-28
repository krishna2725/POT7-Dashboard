package com.pot7.dashboard

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

/** Native fallback renderer for files the Android WebView cannot decode. */
class NativeVlcPlayerActivity : Activity() {
    companion object {
        const val EXTRA_PATH = "pot7.native.path"
        const val EXTRA_MIME = "pot7.native.mime"
        const val EXTRA_NAME = "pot7.native.name"
    }

    private var libVlc: LibVLC? = null
    private var mediaPlayer: MediaPlayer? = null
    private var pdf: PdfRenderer? = null
    private var pdfDescriptor: ParcelFileDescriptor? = null
    private var pdfPageIndex = 0
    private var imageView: ImageView? = null
    private var pdfCounter: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
        val mime = intent.getStringExtra(EXTRA_MIME).orEmpty().lowercase()
        val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
        val file = File(path)
        if (!file.isFile || !file.canRead()) { showMessage("File is not readable"); return }
        when {
            mime.startsWith("video/") || file.extension.lowercase() in setOf("mp4", "mkv", "avi", "mov", "webm", "m4v", "ts", "3gp", "flv", "wmv") -> showVideo(file)
            mime == "application/pdf" || file.extension.equals("pdf", true) -> showPdf(file)
            mime.startsWith("image/") || file.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif", "avif", "tif", "tiff") -> showImage(file)
            mime.startsWith("audio/") || file.extension.lowercase() in setOf("mp3", "m4a", "aac", "wav", "ogg", "flac", "opus") -> showAudio(file, name)
            else -> showMessage("This file type is not supported by the native viewer")
        }
    }

    private fun base(title: String): FrameLayout {
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(12, 8, 12, 8)
            setBackgroundColor(0x99000000.toInt())
        }
        val back = Button(this).apply { text = "‹"; textSize = 28f; setTextColor(Color.WHITE); setBackgroundColor(Color.TRANSPARENT); setOnClickListener { finish() } }
        val label = TextView(this).apply { text = title; textSize = 14f; setTextColor(Color.WHITE); maxLines = 1 }
        top.elevation = 20f
        top.addView(back, LinearLayout.LayoutParams(48, 48))
        top.addView(label, LinearLayout.LayoutParams(0, 48, 1f))
        root.addView(top, FrameLayout.LayoutParams(-1, 56, Gravity.TOP))
        setContentView(root)
        return root
    }

    private fun showVideo(file: File) {
        val root = base(file.name)
        val video = VLCVideoLayout(this)
        root.addView(video, FrameLayout.LayoutParams(-1, -1))
        try {
            val vlc = LibVLC(this, arrayListOf("--no-drop-late-frames", "--no-skip-frames", "--avcodec-hw=any", "--network-caching=1200"))
            val player = MediaPlayer(vlc)
            libVlc = vlc; mediaPlayer = player
            player.attachViews(video, null, false, false)
            val media = Media(vlc, Uri.fromFile(file)).apply {
                setHWDecoderEnabled(true, false)
                addOption(":file-caching=1200")
                addOption(":clock-jitter=0")
            }
            player.media = media
            media.release()
            player.play()
        } catch (e: Exception) { showMessage("Native video player could not start: ${e.message ?: "unknown error"}") }
    }

    private fun showAudio(file: File, name: String) {
        val root = base(name.ifBlank { file.name })
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(24, 24, 24, 24) }
        val title = TextView(this).apply { text = file.name; setTextColor(Color.WHITE); textSize = 18f; gravity = Gravity.CENTER }
        val play = Button(this).apply { text = "PLAY" }
        panel.addView(title); panel.addView(play)
        root.addView(panel, FrameLayout.LayoutParams(-1, -1))
        try {
            val vlc = LibVLC(this, arrayListOf("--no-video"))
            val player = MediaPlayer(vlc)
            libVlc = vlc; mediaPlayer = player
            val media = Media(vlc, Uri.fromFile(file)); player.media = media; media.release()
            play.setOnClickListener { if (player.isPlaying) { player.pause(); play.text = "PLAY" } else { player.play(); play.text = "PAUSE" } }
        } catch (e: Exception) { title.text = "Audio playback failed: ${e.message}" }
    }

    private fun showImage(file: File) {
        val root = base(file.name)
        val image = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; adjustViewBounds = true }
        imageView = image
        root.addView(image, FrameLayout.LayoutParams(-1, -1).apply { topMargin = 56 })
        Thread {
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, bounds)
                val maxSide = 8192
                var sample = 1
                while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) sample *= 2
                val options = BitmapFactory.Options().apply { inSampleSize = sample.coerceAtLeast(1); inPreferredConfig = Bitmap.Config.ARGB_8888 }
                val bitmap = BitmapFactory.decodeFile(file.absolutePath, options)
                runOnUiThread { if (bitmap != null) image.setImageBitmap(bitmap) else showMessage("Image decoder could not read this file") }
            } catch (e: Exception) { runOnUiThread { showMessage("Image decode failed: ${e.message}") } }
        }.start()
    }

    private fun showPdf(file: File) {
        val root = base(file.name)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        val pageImage = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        pdfCounter = TextView(this).apply { setTextColor(Color.WHITE); textSize = 13f; gravity = Gravity.CENTER; setPadding(8, 4, 8, 4) }
        val controls = LinearLayout(this).apply { gravity = Gravity.CENTER; setBackgroundColor(0xDD111111.toInt()) }
        val prev = Button(this).apply { text = "‹ PREVIOUS"; setOnClickListener { renderPdfPage(-1) } }
        val next = Button(this).apply { text = "NEXT ›"; setOnClickListener { renderPdfPage(1) } }
        controls.addView(prev); controls.addView(pdfCounter); controls.addView(next)
        body.addView(pageImage, LinearLayout.LayoutParams(-1, 0, 1f)); body.addView(controls)
        root.addView(body, FrameLayout.LayoutParams(-1, -1).apply { topMargin = 56 })
        try {
            pdfDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            pdf = PdfRenderer(pdfDescriptor!!)
            imageView = pageImage
            renderPdfPage(0)
        } catch (e: Exception) { showMessage("PDF could not be opened: ${e.message ?: "unsupported or damaged file"}") }
    }

    private fun renderPdfPage(delta: Int) {
        val renderer = pdf ?: return
        val next = if (delta == 0) 0 else (pdfPageIndex + delta).coerceIn(0, renderer.pageCount - 1)
        pdfPageIndex = next
        try {
            renderer.openPage(next).use { page ->
                val scale = minOf(2.5f, 2400f / maxOf(page.width, page.height))
                val bitmap = Bitmap.createBitmap((page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                imageView?.setImageBitmap(bitmap)
            }
            pdfCounter?.text = "${next + 1} / ${renderer.pageCount}"
        } catch (e: Exception) { showMessage("PDF page render failed: ${e.message}") }
    }

    private fun showMessage(message: String) {
        val root = base("POT 7 Viewer")
        val text = TextView(this).apply { text = message; setTextColor(Color.WHITE); textSize = 16f; gravity = Gravity.CENTER; setPadding(28, 28, 28, 28) }
        root.addView(text, FrameLayout.LayoutParams(-1, -1))
    }

    override fun onDestroy() {
        try { mediaPlayer?.stop(); mediaPlayer?.detachViews(); mediaPlayer?.release() } catch (_: Exception) { }
        mediaPlayer = null
        try { libVlc?.release() } catch (_: Exception) { }
        libVlc = null
        try { pdf?.close() } catch (_: Exception) { }
        pdf = null
        try { pdfDescriptor?.close() } catch (_: Exception) { }
        pdfDescriptor = null
        super.onDestroy()
    }
}
