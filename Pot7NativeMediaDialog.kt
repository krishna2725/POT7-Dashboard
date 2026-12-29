package com.pot7.dashboard

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.os.Build
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.net.Uri
import android.media.MediaPlayer
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.webkit.WebView
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import java.io.File
import kotlin.math.abs

/** In-app native renderer shown over the existing POT 7 Player WebView (never launches another app/activity). */
class Pot7NativeMediaDialog(private val context: Context) {
    private var dialog: Dialog? = null
    private var pdfRenderer: PdfRenderer? = null
    private var pdfDescriptor: ParcelFileDescriptor? = null
    private var pdfPage = 0
    private var imageView: ImageView? = null
    private var pageLabel: TextView? = null
    private val handler = Handler(Looper.getMainLooper())
    private var volumeStart = 0
    private var brightnessStart = 0f
    private var mediaPlayer: MediaPlayer? = null
    private var videoSurface: SurfaceView? = null
    private var repeatEnabled = false
    private var seek: SeekBar? = null
    private var playButton: TextView? = null
    private var userSeeking = false

    fun show(file: File, mime: String, displayName: String = file.name) {
        if (!file.isFile || !file.canRead()) return
        close()
        val d = Dialog(context, android.R.style.Theme_Material_NoActionBar_Fullscreen)
        dialog = d
        d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = FrameLayout(context).apply { setBackgroundColor(Color.rgb(5, 4, 12)) }
        val stage = FrameLayout(context).apply { setBackgroundColor(Color.BLACK) }
        root.addView(stage, FrameLayout.LayoutParams(-1, -1))

        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(5), dp(12), dp(5))
            setBackgroundColor(0x55000000)
        }
        val back = TextView(context).apply {
            text = "‹"; textSize = 38f; gravity = Gravity.CENTER
            setTextColor(Color.WHITE); setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { d.dismiss() }
        }
        val title = TextView(context).apply {
            text = displayName; textSize = 14f; maxLines = 1; setTextColor(Color.WHITE)
            setPadding(dp(8), 0, 0, 0)
        }
        top.addView(back, LinearLayout.LayoutParams(dp(44), dp(44)))
        top.addView(title, LinearLayout.LayoutParams(0, dp(44), 1f))
        root.addView(top, FrameLayout.LayoutParams(-1, dp(54), Gravity.TOP))

        val bottom = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(7), dp(16), dp(12))
            setBackgroundColor(0x55000000)
        }
        val controls = LinearLayout(context).apply { gravity = Gravity.CENTER; orientation = LinearLayout.HORIZONTAL }
        val prev = control("‹")
        val toggle = control("•")
        val next = control("›")
        val repeat = control(" ")
        controls.addView(prev, LinearLayout.LayoutParams(dp(58), dp(52)))
        controls.addView(toggle, LinearLayout.LayoutParams(dp(58), dp(52)))
        controls.addView(next, LinearLayout.LayoutParams(dp(58), dp(52)))
        controls.addView(repeat, LinearLayout.LayoutParams(dp(58), dp(52)))
        bottom.addView(controls)
        val progress = SeekBar(context).apply { max = 1000; isEnabled = false }
        bottom.addView(progress, LinearLayout.LayoutParams(-1, dp(30)))
        val status = TextView(context).apply { text = "POT 7 Native Player"; textSize = 11f; setTextColor(0xCCFFFFFF.toInt()); gravity = Gravity.CENTER }
        bottom.addView(status)
        root.addView(bottom, FrameLayout.LayoutParams(-1, dp(112), Gravity.BOTTOM))

        val ext = file.extension.lowercase()
        val isVideo = mime.startsWith("video/") || ext in setOf("mp4", "m4v", "mkv", "avi", "mov", "webm", "ts", "3gp", "flv", "wmv", "mpeg", "mpg", "ogv", "vob", "asf", "mts", "m2ts")
        val isAudio = mime.startsWith("audio/") || ext in setOf("mp3", "m4a", "aac", "wav", "ogg", "oga", "flac", "opus", "wma", "aiff", "aif")
        val isPdf = mime == "application/pdf" || ext == "pdf"
        val isHtml = mime.contains("html") || ext in setOf("html", "htm")
        val isImage = mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif", "avif", "tif", "tiff")

        if (isVideo || isAudio) {
            try {
                val player = MediaPlayer()
                mediaPlayer = player
                if (isVideo) {
                    val surface = SurfaceView(context)
                    videoSurface = surface
                    stage.addView(surface, FrameLayout.LayoutParams(-1, -1).apply { topMargin = dp(54); bottomMargin = dp(112) })
                    surface.holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) { try { player.setDisplay(holder) } catch (_: Exception) { } }
                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) { }
                        override fun surfaceDestroyed(holder: SurfaceHolder) { try { player.setDisplay(null) } catch (_: Exception) { } }
                    })
                }
                player.setOnPreparedListener { mp ->
                    if (dialog !== d || !d.isShowing) { try { mp.release() } catch (_: Exception) { }; return@setOnPreparedListener }
                    progress.isEnabled = true
                    toggle.text = "Ⅱ"
                    status.text = "00:00 / ${formatTime(mp.duration.toLong())}"
                    mp.start()
                    if (isVideo) try { videoSurface?.holder?.let { mp.setDisplay(it) } } catch (_: Exception) { }
                }
                player.setOnCompletionListener { mp ->
                    if (repeatEnabled) { try { mp.seekTo(0); mp.start(); toggle.text = "Ⅱ" } catch (_: Exception) { } }
                    else toggle.text = "▶"
                }
                player.setOnErrorListener { _, what, extra ->
                    status.text = "Android decoder error ($what/$extra) — format/codec unsupported"
                    toggle.text = "▶"
                    true
                }
                player.setDataSource(file.absolutePath)
                player.setOnBufferingUpdateListener { _, percent -> if (percent < 100 && !player.isPlaying) status.text = "Preparing… $percent%" }
                status.text = "Preparing POT 7 Player…"
                // Start preparation only after the fullscreen dialog is attached and visible.
                // Otherwise a fast onPrepared callback can run before show() and release the player.
                handler.post {
                    if (dialog === d && d.isShowing) {
                        try { player.prepareAsync() }
                        catch (e: Exception) { status.text = "POT 7 playback failed: ${e.message ?: "prepare error"}" }
                    }
                }
                playButton = toggle
                toggle.setOnClickListener {
                    try {
                        if (player.isPlaying) { player.pause(); toggle.text = "▶" }
                        else if (player.duration > 0) { player.start(); toggle.text = "Ⅱ" }
                    } catch (_: Exception) { status.text = "Player is not ready" }
                }
                prev.setOnClickListener { try { if (player.duration > 0) player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0)) } catch (_: Exception) { } }
                next.setOnClickListener { try { if (player.duration > 0) player.seekTo((player.currentPosition + 10_000).coerceAtMost(player.duration)) } catch (_: Exception) { } }
                repeat.setOnClickListener { repeatEnabled = !repeatEnabled; repeat.alpha = if (repeatEnabled) 1f else .55f }
                progress.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(bar: SeekBar?) { userSeeking = true }
                    override fun onStopTrackingTouch(bar: SeekBar?) {
                        userSeeking = false
                        try { if (player.duration > 0) player.seekTo(player.duration * (bar?.progress ?: 0) / 1000) } catch (_: Exception) { }
                    }
                    override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                        if (fromUser) try { if (player.duration > 0) status.text = formatTime((player.duration * value / 1000).toLong()) + " / " + formatTime(player.duration.toLong()) } catch (_: Exception) { }
                    }
                })
                handler.post(object : Runnable {
                    override fun run() {
                        if (dialog !== d || !d.isShowing) return
                        try {
                            val duration = player.duration
                            val position = player.currentPosition
                            if (duration > 0) {
                                if (!userSeeking) progress.progress = (position.toLong() * 1000L / duration).toInt().coerceIn(0, 1000)
                                status.text = formatTime(position.toLong()) + " / " + formatTime(duration.toLong())
                            }
                        } catch (_: Exception) { }
                        handler.postDelayed(this, 500)
                    }
                })
                if (isAudio) {
                    val audioTitle = TextView(context).apply { text = displayName; textSize = 20f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); setPadding(dp(24), 0, dp(24), 0) }
                    stage.addView(audioTitle, FrameLayout.LayoutParams(-1, -1).apply { topMargin = dp(54); bottomMargin = dp(112) })
                }
            } catch (e: Exception) { status.text = "POT 7 playback failed: ${e.message ?: "unsupported media"}" }
        } else if (isHtml) {
            val web = WebView(context)
            web.setBackgroundColor(Color.BLACK)
            web.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                allowFileAccess = true
                allowContentAccess = true
                javaScriptCanOpenWindowsAutomatically = false
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            }
            web.webChromeClient = WebChromeClient()
            stage.addView(web, FrameLayout.LayoutParams(-1, -1).apply { topMargin = dp(54); bottomMargin = dp(112) })
            controls.visibility = View.GONE
            progress.visibility = View.GONE
            try {
                web.loadUrl(file.toURI().toString())
                status.text = displayName
            } catch (e: Exception) {
                status.text = "HTML open failed: ${e.message ?: "unknown error"}"
            }
        } else if (isImage) {
            val image = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER; adjustViewBounds = true }
            imageView = image
            stage.addView(image, FrameLayout.LayoutParams(-1, -1).apply { topMargin = dp(54); bottomMargin = dp(112) })
            Thread {
                var bitmap: Bitmap? = null
                var failure: Exception? = null
                try {
                    bitmap = decodeImageForDisplay(file)
                    if (bitmap == null) throw IllegalArgumentException("Unsupported, damaged, or unavailable image decoder")
                } catch (e: Exception) {
                    failure = e
                }
                handler.post {
                    if (dialog === d && d.isShowing) {
                        if (bitmap != null) {
                            image.setImageBitmap(bitmap)
                            status.text = displayName
                        } else {
                            status.text = "POT 7 Native Viewer could not decode this image: ${failure?.message ?: "unsupported format"}"
                        }
                    } else {
                        bitmap?.recycle()
                    }
                }
            }.start()
            controls.visibility = View.GONE; progress.visibility = View.GONE
        } else if (isPdf) {
            val page = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
            imageView = page
            stage.addView(page, FrameLayout.LayoutParams(-1, -1).apply { topMargin = dp(54); bottomMargin = dp(112) })
            pageLabel = status
            try {
                pdfDescriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                pdfRenderer = PdfRenderer(pdfDescriptor!!)
                renderPdf(0)
                prev.text = "‹"; next.text = "›"; toggle.visibility = View.GONE; repeat.visibility = View.GONE
                prev.setOnClickListener { renderPdf(-1) }; next.setOnClickListener { renderPdf(1) }
            } catch (e: Exception) { status.text = "PDF could not be opened: ${e.message ?: "unsupported or damaged file"}" }
            progress.visibility = View.GONE
        } else {
            status.text = "This format is not supported by the POT 7 native renderer."
        }

        // Preserve POT 7's single-finger area-based vertical gesture model on the media stage.
        var downX = 0f; var downY = 0f; var moved = false
        stage.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y; moved = false; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - downX; val dy = event.y - downY
                    if (abs(dy) > dp(18) && abs(dy) > abs(dx) * 1.15f) {
                        moved = true
                        if (downX < stage.width / 2f) {
                            val am = context.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                            val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
                            val current = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
                            val change = ((downY - event.y) / stage.height * max * 1.5f).toInt()
                            am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, (current + change).coerceIn(0, max), 0)
                        } else {
                            val lp = (context as? android.app.Activity)?.window?.attributes
                            if (lp != null) { val change = (downY - event.y) / stage.height * 1.5f; lp.screenBrightness = ((lp.screenBrightness.takeIf { it >= 0 } ?: .5f) + change).coerceIn(.01f, 1f); (context as android.app.Activity).window.attributes = lp }
                        }
                        downY = event.y
                    }
                    moved
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> moved
                else -> false
            }
        }
        d.setContentView(root)
        d.setOnDismissListener { releaseMedia() }
        d.window?.apply { setBackgroundDrawableResource(android.R.color.black); setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT); addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        d.show()
        d.window?.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
    }


    /**
     * Decode on a worker thread and cap the decoded bitmap dimensions to avoid
     * exhausting memory on very large phone photos. ImageDecoder (Android 9+)
     * supports additional platform image codecs such as HEIF/HEIC where available.
     * Older Android versions use the BitmapFactory fallback.
     */
    private fun decodeImageForDisplay(file: File): Bitmap? {
        val maxDimension = 4096
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                val source = ImageDecoder.createSource(file)
                return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                    val width = info.size.width.coerceAtLeast(1)
                    val height = info.size.height.coerceAtLeast(1)
                    val sample = kotlin.math.ceil(
                        maxOf(width.toDouble() / maxDimension, height.toDouble() / maxDimension)
                    ).toInt().coerceAtLeast(1)
                    decoder.setTargetSampleSize(sample)
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = false
                }
            } catch (e: Exception) {
                // Try the legacy decoder too; it can handle formats not exposed by ImageDecoder.
            }
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxDimension) {
            sample *= 2
        }
        return BitmapFactory.decodeFile(
            file.absolutePath,
            BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inDither = true
            }
        )
    }

    private fun renderPdf(delta: Int) {
        val renderer = pdfRenderer ?: return
        pdfPage = if (delta == 0) 0 else (pdfPage + delta).coerceIn(0, renderer.pageCount - 1)
        try {
            renderer.openPage(pdfPage).use { p ->
                val scale = minOf(3f, 3000f / maxOf(p.width, p.height))
                val bitmap = Bitmap.createBitmap((p.width * scale).toInt().coerceAtLeast(1), (p.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(Color.WHITE); p.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY); imageView?.setImageBitmap(bitmap)
            }
            pageLabel?.text = "${pdfPage + 1} / ${renderer.pageCount}"
        } catch (e: Exception) { pageLabel?.text = "PDF render failed: ${e.message}" }
    }

    private fun releaseMedia() {
        handler.removeCallbacksAndMessages(null)
        try { mediaPlayer?.setOnPreparedListener(null); mediaPlayer?.setOnCompletionListener(null); mediaPlayer?.setOnErrorListener(null); mediaPlayer?.stop() } catch (_: Exception) { }
        try { mediaPlayer?.reset(); mediaPlayer?.release() } catch (_: Exception) { }
        mediaPlayer = null
        videoSurface = null
        try { pdfRenderer?.close() } catch (_: Exception) { }
        pdfRenderer = null
        try { pdfDescriptor?.close() } catch (_: Exception) { }
        pdfDescriptor = null
    }

    fun close() { try { dialog?.dismiss() } catch (_: Exception) { }; dialog = null; releaseMedia() }
    private fun control(label: String) = TextView(context).apply { text = label; textSize = 22f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); setBackgroundColor(0x33000000); isClickable = true }
    private fun formatTime(ms: Long): String { val s = (ms.coerceAtLeast(0) / 1000).toInt(); return String.format("%02d:%02d", s / 60, s % 60) }
    private fun dp(value: Int) = (value * context.resources.displayMetrics.density + .5f).toInt()
}
