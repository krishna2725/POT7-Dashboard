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
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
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
    private var libVlc: LibVLC? = null
    private var mediaPlayer: MediaPlayer? = null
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
        val isImage = mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "webp", "bmp", "gif", "heic", "heif", "avif", "tif", "tiff")

        if (isVideo || isAudio) {
            try {
                val vlc = LibVLC(context, arrayListOf("--no-drop-late-frames", "--no-skip-frames", "--avcodec-hw=any", "--network-caching=1200"))
                val player = MediaPlayer(vlc)
                libVlc = vlc; mediaPlayer = player
                // Keep the video surface until the fullscreen Dialog has a real window.
                // Attaching/starting VLC before d.show() can leave an audio/video session
                // alive behind a black, non-rendering surface on some Android devices.
                val videoLayout = if (isVideo) VLCVideoLayout(context).also { layout ->
                    stage.addView(layout, FrameLayout.LayoutParams(-1, -1).apply { topMargin = dp(54); bottomMargin = dp(112) })
                } else null
                val media = Media(vlc, Uri.fromFile(file)).apply {
                    setHWDecoderEnabled(true, false)
                    addOption(":file-caching=1200")
                    addOption(":network-caching=1200")
                }
                player.media = media
                media.release()
                player.setEventListener { event ->
                    when (event.type) {
                        MediaPlayer.Event.EncounteredError -> status.post { status.text = "Playback error: unsupported or unreadable media" }
                        MediaPlayer.Event.Playing -> status.post { status.text = "Playing · ${displayName}" }
                        MediaPlayer.Event.Paused -> status.post { status.text = "Paused · ${displayName}" }
                        MediaPlayer.Event.Stopped -> status.post { status.text = "Stopped · ${displayName}" }
                    }
                }
                toggle.text = "Ⅱ"
                d.setOnShowListener {
                    try {
                        if (videoLayout != null) player.attachViews(videoLayout, null, false, false)
                        player.play()
                    } catch (e: Exception) {
                        status.text = "Native playback failed: ${e.message ?: "unknown error"}"
                    }
                }
                playButton = toggle
                toggle.setOnClickListener { if (player.isPlaying) { player.pause(); toggle.text = "▶" } else { player.play(); toggle.text = "Ⅱ" } }
                prev.setOnClickListener { player.time = (player.time - 10_000).coerceAtLeast(0) }
                next.setOnClickListener { val len = player.length; player.time = if (len > 0) (player.time + 10_000).coerceAtMost(len) else player.time + 10_000 }
                var looping = false
                repeat.setOnClickListener { looping = !looping; repeat.alpha = if (looping) 1f else .55f; player.setEventListener { ev -> if (ev.type == MediaPlayer.Event.EndReached && looping) player.play() } }
                progress.isEnabled = true
                progress.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onStartTrackingTouch(bar: SeekBar?) { userSeeking = true }
                    override fun onStopTrackingTouch(bar: SeekBar?) { userSeeking = false; val len = player.length; if (len > 0) player.time = len * (bar?.progress ?: 0) / 1000L }
                    override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) { if (fromUser) { val len = player.length; if (len > 0) status.text = formatTime(len * value / 1000L) + " / " + formatTime(len) } }
                })
                handler.post(object : Runnable { override fun run() { if (dialog?.isShowing != true) return; val len = player.length; if (len > 0 && !userSeeking) progress.progress = ((player.time * 1000L) / len).toInt().coerceIn(0, 1000); status.text = if (len > 0) formatTime(player.time) + " / " + formatTime(len) else "POT 7 Native Player"; handler.postDelayed(this, 500) } })
                if (isAudio) {
                    val audioTitle = TextView(context).apply { text = displayName; textSize = 20f; gravity = Gravity.CENTER; setTextColor(Color.WHITE); setPadding(dp(24), 0, dp(24), 0) }
                    stage.addView(audioTitle, FrameLayout.LayoutParams(-1, -1).apply { topMargin = dp(54); bottomMargin = dp(112) })
                }
            } catch (e: Exception) { status.text = "Native playback failed: ${e.message ?: "unknown error"}" }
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
        try { mediaPlayer?.stop(); mediaPlayer?.detachViews(); mediaPlayer?.release() } catch (_: Exception) { }
        mediaPlayer = null
        try { libVlc?.release() } catch (_: Exception) { }
        libVlc = null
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
