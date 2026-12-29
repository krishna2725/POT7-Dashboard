package com.mypot.player

import android.app.Activity
import android.content.Intent
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import android.view.MotionEvent
import kotlin.math.abs
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private val filePickerRequest = 7401
    private lateinit var nativeGesture: Pot7NativeGesture
    private var backSwipeTracking = false
    private var backSwipeTriggered = false
    private var backSwipeStartX = 0f
    private var backSwipeStartY = 0f
    private val backSwipeEdgePx by lazy { 28f * resources.displayMetrics.density }
    private val backSwipeDistancePx by lazy { 96f * resources.displayMetrics.density }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        nativeGesture = Pot7NativeGesture(this)
        webView = WebView(this).apply {
            setBackgroundColor(android.graphics.Color.rgb(17, 16, 25))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            settings.allowContentAccess = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.setSupportMultipleWindows(true)
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val url = request.url.toString()
                    if (url.startsWith("intent://") || url.startsWith("market://")) {
                        try { startActivity(Intent(Intent.ACTION_VIEW, request.url)) } catch (_: Exception) { }
                        return true
                    }
                    return false
                }
            }
            webChromeClient = object : WebChromeClient() {
                // HTML file inputs use Android's native Storage Access Framework picker.
                override fun onShowFileChooser(
                    view: WebView,
                    callback: ValueCallback<Array<Uri>>,
                    params: FileChooserParams
                ): Boolean {
                    filePathCallback?.onReceiveValue(null)
                    filePathCallback = callback
                    val accepted = params.acceptTypes.flatMap { it.split(",") }.map { it.trim() }.filter { it.isNotEmpty() && it != "*/*" }.distinct()
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = if (accepted.size == 1) accepted[0] else "*/*"
                        if (accepted.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, accepted.toTypedArray())
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                    }
                    return try {
                        startActivityForResult(intent, filePickerRequest)
                        true
                    } catch (_: Exception) {
                        filePathCallback?.onReceiveValue(null)
                        filePathCallback = null
                        false
                    }
                }

                // Google OAuth and other window.open flows are handed to the installed browser,
                // avoiding the embedded-WebView popup restriction used by Google sign-in.
                override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message): Boolean {
                    val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                    val popup = WebView(this@MainActivity)
                    popup.settings.javaScriptEnabled = true
                    popup.webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                            val uri = request.url
                            return try {
                                startActivity(Intent(Intent.ACTION_VIEW, uri))
                                true
                            } catch (_: Exception) { false }
                        }
                    }
                    transport.webView = popup
                    resultMsg.sendToTarget()
                    return true
                }
            }
            addJavascriptInterface(nativeGesture, "POT7NativeGestureNative")
            addJavascriptInterface(Pot7PlayerDeviceBridge(this@MainActivity), "POT7PlayerDeviceBridge")
        }
        setContentView(webView)
        webView.loadUrl("file:///android_asset/MYPOT%20PLAYER.html")
    }

    @Deprecated("Deprecated by Android; retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == filePickerRequest) {
            val callback = filePathCallback
            filePathCallback = null
            val uris = if (resultCode == RESULT_OK) {
                val clip = data?.clipData
                when {
                    clip != null -> Array(clip.itemCount) { i -> clip.getItemAt(i).uri }
                    data?.data != null -> arrayOf(data.data!!)
                    else -> null
                }
            } else null
            callback?.onReceiveValue(uris)
        }
    }

    /**
     * App-level single-finger back gesture. A swipe beginning at the left edge
     * and moving right navigates back inside the MYPOT Player before exiting.
     * Player's own volume/brightness gestures remain handled by the HTML bridge.
     */
    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                backSwipeTracking = event.pointerCount == 1 && event.x <= backSwipeEdgePx
                backSwipeTriggered = false
                if (backSwipeTracking) {
                    backSwipeStartX = event.x
                    backSwipeStartY = event.y
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> backSwipeTracking = false
            MotionEvent.ACTION_MOVE -> {
                if (backSwipeTracking && !backSwipeTriggered && event.pointerCount == 1) {
                    val dx = event.x - backSwipeStartX
                    val dy = event.y - backSwipeStartY
                    if (dx >= backSwipeDistancePx && abs(dy) < dx * 0.8f) {
                        backSwipeTriggered = true
                        backSwipeTracking = false
                        onBackPressed()
                        return true
                    }
                    if (abs(dy) > backSwipeDistancePx || dx < -backSwipeDistancePx) {
                        backSwipeTracking = false
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                backSwipeTracking = false
                backSwipeTriggered = false
            }
        }
        return super.dispatchTouchEvent(event)
    }

    @Deprecated("Deprecated by Android; retained for broad device compatibility")
    override fun onBackPressed() {
        webView.evaluateJavascript(
            "(function(){var v=document.getElementById('potAssetViewer');if(v&&v.style.display!=='none'){var c=document.querySelector('#potAssetViewer [data-a=close]');if(c){c.click();return true;}}var b=document.getElementById('potDeviceBrowser');if(b&&b.style.display==='flex'){var x=document.getElementById('pdbBack');if(x&&!x.disabled){x.click();return true;}var q=document.getElementById('pdbClose');if(q){q.click();return true;}}return false;})()"
        ) { value -> if (value != "true") finish() }
    }

    override fun onResume() {
        super.onResume()
        if (::webView.isInitialized) webView.evaluateJavascript("window.dispatchEvent(new Event('focus'));", null)
    }
}
