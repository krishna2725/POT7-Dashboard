package com.pot7.dashboard

import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.DownloadListener
import android.webkit.CookieManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.*
import android.app.Dialog
import android.app.DownloadManager
import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import android.webkit.JavascriptInterface
import android.util.Base64
import androidx.fragment.app.FragmentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.webkit.WebViewAssetLoader
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

class MainActivity : FragmentActivity() {
    companion object {
        private const val DASHBOARD_URL = "https://krishna2725.github.io/POT7-Dashboard/index.html"
        private const val FILE_PICKER_REQUEST = 7107
        private const val JSON_SAVE_REQUEST = 7108
        private const val PREFS = "mypot_native_security"
        private const val BUILTIN_RENAME_PREFS = "pot7_builtin_module_renames_v1"
        private const val PIN_SALT = "pin_salt"
        private const val PIN_HASH = "pin_hash"
        private const val BG_URI = "background_uri"
        private const val CARD_URI = "card_uri"
        private const val ITERATIONS = 210000
        private const val ACCESS_MODE = "access_mode"
        private const val MODE_SECURE = "secure"
        private const val MODE_DIRECT = "direct"
        private const val CREDENTIAL_TYPE = "credential_type"
        private const val CREDENTIAL_PIN = "pin"
        private const val CREDENTIAL_PASSWORD = "password"
    }

    private lateinit var assetLoader: WebViewAssetLoader
    private var webView: WebView? = null
    private var offlineMode = false
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private var backCheckInProgress = false
    private var unlocked = false
    private var prompt: BiometricPrompt? = null
    private var pinField: EditText? = null
    private var setupMode = false
    private var logoTapCount = 0
    private var logoTapReset: Runnable? = null
    private var oauthPopupDialog: Dialog? = null
    private var oauthPopupWebView: WebView? = null
    private var pendingDownloadBytes: ByteArray? = null
    private var pendingDownloadName: String = "POT7-Backup.json"
    private var pendingDownloadMime: String = "application/json"

    // Serve device media through the trusted POT 7 HTTPS origin. Android WebView's
    // media elements do not reliably decode FileProvider content:// URLs on every device.
    private data class Pot7MediaEntry(val file: java.io.File, val mime: String, val name: String)
    private val pot7MediaEntries = java.util.concurrent.ConcurrentHashMap<String, Pot7MediaEntry>()

    private fun registerPot7MediaFile(file: java.io.File, mime: String): String {
        val token = java.util.UUID.randomUUID().toString().replace("-", "")
        pot7MediaEntries[token] = Pot7MediaEntry(file, mime, file.name)
        return "https://krishna2725.github.io/pot7-device-media/$token"
    }

    private fun interceptPot7Media(request: WebResourceRequest): android.webkit.WebResourceResponse? {
        val uri = request.url
        if (uri.host != "krishna2725.github.io" || !uri.path.orEmpty().startsWith("/pot7-device-media/")) return null
        if (!request.method.equals("GET", ignoreCase = true)) {
            return android.webkit.WebResourceResponse("text/plain", "UTF-8", 405, "Method Not Allowed", mapOf("Allow" to "GET"), java.io.ByteArrayInputStream(byteArrayOf()))
        }
        val token = uri.lastPathSegment ?: return android.webkit.WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), java.io.ByteArrayInputStream(byteArrayOf()))
        val entry = pot7MediaEntries[token] ?: return android.webkit.WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), java.io.ByteArrayInputStream(byteArrayOf()))
        return try {
            val file = entry.file
            if (!file.isFile || !file.canRead()) throw java.io.FileNotFoundException("Media file is unavailable")
            val length = file.length()
            val range = request.requestHeaders.entries.firstOrNull { it.key.equals("Range", true) }?.value
            var start = 0L
            var end = (length - 1).coerceAtLeast(0L)
            var status = 200
            var reason = "OK"
            if (!range.isNullOrBlank() && range.startsWith("bytes=")) {
                val parts = range.removePrefix("bytes=").substringBefore(',').split('-', limit = 2)
                val left = parts.getOrNull(0)?.trim().orEmpty()
                val right = parts.getOrNull(1)?.trim().orEmpty()
                if (length <= 0L) {
                    return android.webkit.WebResourceResponse("text/plain", "UTF-8", 416, "Range Not Satisfiable", mapOf("Content-Range" to "bytes */$length"), java.io.ByteArrayInputStream(byteArrayOf()))
                }
                if (left.isBlank()) {
                    // Suffix byte range: bytes=-N
                    val suffixLength = right.toLongOrNull() ?: 0L
                    if (suffixLength <= 0L) return android.webkit.WebResourceResponse("text/plain", "UTF-8", 416, "Range Not Satisfiable", mapOf("Content-Range" to "bytes */$length"), java.io.ByteArrayInputStream(byteArrayOf()))
                    start = (length - suffixLength).coerceAtLeast(0L)
                    end = length - 1L
                } else {
                    start = left.toLongOrNull() ?: -1L
                    end = right.takeIf { it.isNotBlank() }?.toLongOrNull() ?: (length - 1L)
                }
                if (start < 0L || start >= length || end < start) {
                    return android.webkit.WebResourceResponse("text/plain", "UTF-8", 416, "Range Not Satisfiable", mapOf("Content-Range" to "bytes */$length"), java.io.ByteArrayInputStream(byteArrayOf()))
                }
                end = end.coerceAtMost(length - 1L)
                status = 206
                reason = "Partial Content"
            }
            val count = if (length == 0L) 0L else end - start + 1L
            val stream = java.io.FileInputStream(file)
            var skipped = 0L
            while (skipped < start) { val n = stream.skip(start - skipped); if (n <= 0) break; skipped += n }
            val bounded = object : java.io.FilterInputStream(stream) {
                private var remaining = count
                override fun read(): Int { if (remaining <= 0) return -1; val v = super.read(); if (v >= 0) remaining--; return v }
                override fun read(b: ByteArray, off: Int, len: Int): Int { if (remaining <= 0) return -1; val n = super.read(b, off, minOf(len.toLong(), remaining).toInt()); if (n > 0) remaining -= n; return n }
            }
            val headers = mutableMapOf("Accept-Ranges" to "bytes", "Content-Length" to count.toString(), "Access-Control-Allow-Origin" to "*")
            if (status == 206) headers["Content-Range"] = "bytes $start-$end/$length"
            android.webkit.WebResourceResponse(entry.mime, null, status, reason, headers, bounded)
        } catch (e: Exception) {
            android.webkit.WebResourceResponse("text/plain", "UTF-8", 500, "Media Read Failed", mapOf("Access-Control-Allow-Origin" to "*"), java.io.ByteArrayInputStream((e.message ?: "Media read failed").toByteArray()))
        }
    }

    // APK-wide native gesture state. Edge zones keep ordinary taps, scrolling and
    // player controls usable while providing gestures on every POT 7 screen.
    private var apkGestureDownX = 0f
    private var apkGestureDownY = 0f
    private var apkGestureMode: String? = null
    private var apkGestureActive = false
    private var apkGestureBase = 0
    private var apkGestureLastValue = -1
    private var apkGestureIndicator: TextView? = null
    private var apkGestureIndicatorHide: Runnable? = null

    private val prefs by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }
    private val photoPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) { }
            val key = if (photoTarget == "background") BG_URI else CARD_URI
            prefs.edit().putString(key, uri.toString()).apply()
            showGate(setupMode)
        }
    }
    private var photoTarget = "background"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        assetLoader = WebViewAssetLoader.Builder().setDomain("krishna2725.github.io")
            .addPathHandler("/", WebViewAssetLoader.AssetsPathHandler(this)).build()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val wv = webView
                if (!unlocked || wv == null) return
                if (backCheckInProgress) return
                backCheckInProgress = true
                // Ask POT 7 to close the currently active viewer/module directly. Do not
                // consume a generic WebView history entry: module screens maintain their own
                // history guards, and mixing both back stacks can skip the module close step.
                wv.evaluateJavascript("(function(){try{var bridgeHost=document.getElementById('pot7BridgeHtmlHost');if(bridgeHost&&getComputedStyle(bridgeHost).display!=='none'){if(typeof bridgeHost.__pot7Close==='function')bridgeHost.__pot7Close();else bridgeHost.remove();return true;}var handled=false;if(typeof window.pot7HandleNativeBack==='function')handled=!!window.pot7HandleNativeBack();if(handled)return true;var v=document.getElementById('potAssetViewer');if(v&&getComputedStyle(v).display!=='none'){var x=v.querySelector('[data-a=close]');if(x)x.click();else v.style.display='none';return true;}var m=document.getElementById('moduleScreen');if(m&&getComputedStyle(m).display!=='none'){if(typeof window.closeEmbeddedModule==='function')window.closeEmbeddedModule();else{m.style.display='none';var f=document.getElementById('moduleFrame');if(f)f.srcdoc='';}return true;}var c=document.getElementById('creditScreen');if(c&&getComputedStyle(c).display!=='none'){if(typeof window.closeCreditTracker==='function')window.closeCreditTracker();else{c.style.display='none';}return true;}return false;}catch(e){return false}})();") { result ->
                    backCheckInProgress = false
                    if (isFinishing || isDestroyed) return@evaluateJavascript
                    // WebView returns a JSON-encoded JavaScript result. Accept both
                    // boolean and quoted boolean forms across WebView versions.
                    val handled = result?.trim()?.trim('"') == "true"
                    if (!handled) {
                        // Only fall back to WebView history when POT 7 reports that
                        // no viewer/module is open. Never consume a second edge-swipe
                        // while the first JavaScript close request is still pending.
                        if (wv.canGoBack()) wv.goBack() else finish()
                    }
                }
            }
        })
        when (prefs.getString(ACCESS_MODE, null)) {
            MODE_DIRECT -> unlockApp()
            MODE_SECURE -> showGate(!prefs.contains(PIN_HASH))
            else -> showAccessModeChooser()
        }
    }

    private fun showAccessModeChooser() {
        val choices = arrayOf("Secure App — require PIN / fingerprint", "Direct Open — open POT 7 directly")
        android.app.AlertDialog.Builder(this)
            .setTitle("Choose how POT 7 opens")
            .setItems(choices) { _, which ->
                if (which == 0) {
                    prefs.edit().putString(ACCESS_MODE, MODE_SECURE).apply()
                    showGate(!prefs.contains(PIN_HASH))
                } else {
                    prefs.edit().putString(ACCESS_MODE, MODE_DIRECT).apply()
                    unlockApp()
                }
            }
            .setCancelable(false)
            .show()
    }

    private fun showSecuritySettings() {
        val secureSelected = prefs.getString(ACCESS_MODE, MODE_SECURE) == MODE_SECURE
        val choices = arrayOf(
            if (secureSelected) "✓ Secure App (lock required)" else "Secure App (lock required)",
            if (!secureSelected) "✓ Direct Open (no lock)" else "Direct Open (no lock)",
            "Change appearance / background"
        )
        android.app.AlertDialog.Builder(this).setTitle("Secure Access Settings")
            .setItems(choices) { _, which ->
                when (which) {
                    0 -> { prefs.edit().putString(ACCESS_MODE, MODE_SECURE).apply(); showGate(!prefs.contains(PIN_HASH)) }
                    1 -> { prefs.edit().putString(ACCESS_MODE, MODE_DIRECT).apply(); unlockApp() }
                    2 -> showPhotoSettingsDialog(setupMode)
                }
            }.setNegativeButton("Close", null).show()
    }

    /**
     * APK-wide native volume/brightness swipes. A gesture starts in the outer
     * 22% edge strip, then must travel vertically before native handling begins.
     * This avoids stealing normal taps and most in-page/player controls.
     */
    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        if (!unlocked || webView == null || isFinishing || isDestroyed) {
            return super.dispatchTouchEvent(event)
        }
        val width = resources.displayMetrics.widthPixels.toFloat().coerceAtLeast(1f)
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                apkGestureDownX = event.x
                apkGestureDownY = event.y
                apkGestureActive = false
                apkGestureLastValue = -1
                apkGestureMode = when {
                    event.x <= width * 0.22f -> "volume"
                    event.x >= width * 0.78f -> "brightness"
                    else -> null
                }
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                val mode = apkGestureMode
                if (mode != null) {
                    val dx = event.x - apkGestureDownX
                    val dy = event.y - apkGestureDownY
                    if (!apkGestureActive && kotlin.math.abs(dy) >= dp(28) && kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.25f) {
                        apkGestureActive = true
                        apkGestureBase = if (mode == "volume") nativeGestureBridge.getVolumePercent()
                            else nativeGestureBridge.getBrightnessPercent()
                    }
                    if (apkGestureActive) {
                        val range = (resources.displayMetrics.heightPixels * 0.72f).coerceAtLeast(1f)
                        val delta = ((apkGestureDownY - event.y) / range * 100f).toInt()
                        val value = (apkGestureBase + delta).coerceIn(if (mode == "volume") 0 else 1, 100)
                        if (value != apkGestureLastValue) {
                            apkGestureLastValue = value
                            if (mode == "volume") nativeGestureBridge.setVolumePercent(value)
                            else nativeGestureBridge.setBrightnessPercent(value)
                            showApkGestureIndicator(if (mode == "volume") "Volume" else "Brightness", value)
                        }
                        return true
                    }
                }
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                val consumed = apkGestureActive
                apkGestureMode = null
                apkGestureActive = false
                if (consumed) return true
            }
        }
        return super.dispatchTouchEvent(event)
    }

    private fun showApkGestureIndicator(label: String, value: Int) {
        val decor = window.decorView as? android.view.ViewGroup ?: return
        var chip = apkGestureIndicator
        if (chip == null) {
            chip = TextView(this).apply {
                setTextColor(android.graphics.Color.WHITE)
                textSize = 15f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(18), dp(12), dp(18), dp(12))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(18).toFloat()
                    setColor(0xDD101820.toInt())
                    setStroke(dp(1), 0x66FFFFFF)
                }
                elevation = dp(12).toFloat()
                isClickable = false
            }
            apkGestureIndicator = chip
            decor.addView(chip, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = dp(72)
            })
        }
        val target = chip ?: return
        target.text = "$label  $value%"
        target.visibility = View.VISIBLE
        apkGestureIndicatorHide?.let { target.removeCallbacks(it) }
        val hide = Runnable { target.visibility = View.GONE }
        apkGestureIndicatorHide = hide
        target.postDelayed(hide, 700)
    }

    private val nativeGestureBridge by lazy { Pot7NativeGestureBridge() }

    private fun derivePin(pin: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin, salt, ITERATIONS, 256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }

    private fun savePin(pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val hash = derivePin(pin.toCharArray(), salt)
        prefs.edit().putString(PIN_SALT, android.util.Base64.encodeToString(salt, android.util.Base64.NO_WRAP))
            .putString(PIN_HASH, android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP)).apply()
    }

    private fun verifyPin(pin: String): Boolean {
        return try {
            val salt = android.util.Base64.decode(prefs.getString(PIN_SALT, ""), android.util.Base64.NO_WRAP)
            val expected = android.util.Base64.decode(prefs.getString(PIN_HASH, ""), android.util.Base64.NO_WRAP)
            MessageDigest.isEqual(expected, derivePin(pin.toCharArray(), salt))
        } catch (_: Exception) { false }
    }

    private fun showGate(firstSetup: Boolean) {
        setupMode = firstSetup
        unlocked = false
        webView?.visibility = View.GONE
        val gold = 0xFFFFC85A.toInt()
        val goldBright = 0xFFFFE08A.toInt()
        val white = 0xFFF7F7F7.toInt()
        val muted = 0xFFBFC0C5.toInt()
        val currentType = prefs.getString(CREDENTIAL_TYPE, CREDENTIAL_PIN) ?: CREDENTIAL_PIN
        var selectedType = currentType
        var entered = StringBuilder()

        fun panelBackground(radius: Int, fill: Int = 0xFF111318.toInt(), stroke: Int = 0xFF8E7442.toInt(), width: Int = 1): android.graphics.drawable.GradientDrawable =
            android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(radius).toFloat(); setColor(fill); setStroke(dp(width), stroke)
            }

        val root = FrameLayout(this).apply {
            setBackground(android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF05070C.toInt(), 0xFF0B0E15.toInt(), 0xFF030407.toInt())
            ))
        }
        // If the user selected a background photo, render it behind the native
        // Secure Access UI. Keep a dark scrim above it so gold/white controls stay
        // readable. The persisted URI permission is retained by the picker callback.
        prefs.getString(BG_URI, null)?.let { savedUri ->
            try {
                val photo = contentResolver.openInputStream(Uri.parse(savedUri))?.use { stream ->
                    android.graphics.BitmapFactory.decodeStream(stream)
                }
                if (photo != null) {
                    val photoLayer = ImageView(this).apply {
                        setImageBitmap(photo)
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        contentDescription = "Custom Secure Access background"
                    }
                    root.addView(photoLayer, FrameLayout.LayoutParams(-1, -1))
                    root.addView(View(this).apply { setBackgroundColor(0x9903070D.toInt()) },
                        FrameLayout.LayoutParams(-1, -1))
                }
            } catch (_: Exception) {
                // A revoked/unavailable photo falls back safely to the default theme.
            }
        }
        // Restrained gold corner accents create the premium reference look without
        // using the user's optional photo as the security-screen background.
        val accentTop = View(this).apply {
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0x00FFC85A.toInt(), 0xAAFFC85A.toInt(), 0x00FFC85A.toInt())
            )
        }
        root.addView(accentTop, FrameLayout.LayoutParams(-1, dp(2), Gravity.TOP))

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(18), dp(24), dp(20))
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        scroll.addView(page, ViewGroup.LayoutParams(-1, -2))
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))

        val logo = TextView(this).apply {
            text = "POT 7"; textSize = 37f; gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD_ITALIC)
            setTextColor(goldBright); setShadowLayer(18f, 0f, 0f, 0xCCFFB52E.toInt())
            isClickable = true; isFocusable = true; contentDescription = "POT 7 logo — tap three times for secure settings"
            setOnClickListener { handleSecureLogoTap() }
        }
        page.addView(logo, LinearLayout.LayoutParams(-1, dp(48)))
        page.addView(TextView(this).apply {
            text = "SECURED ACCESS"; textSize = 19f; gravity = Gravity.CENTER
            letterSpacing = .16f; typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(goldBright); setShadowLayer(10f, 0f, 0f, 0x99FFB52E.toInt())
        }, LinearLayout.LayoutParams(-1, dp(34)).apply { bottomMargin = dp(12) })

        val shield = TextView(this).apply {
            text = "🔐"; textSize = 66f; gravity = Gravity.CENTER
            setTextColor(goldBright); background = panelBackground(100, 0xFF10131A.toInt(), gold, 3)
            setShadowLayer(16f, 0f, 0f, 0xAAFFB52E.toInt())
        }
        page.addView(shield, LinearLayout.LayoutParams(dp(116), dp(116)).apply { bottomMargin = dp(14) })
        page.addView(TextView(this).apply {
            text = "POT 7"; textSize = 32f; gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD_ITALIC)
            setTextColor(white)
        }, LinearLayout.LayoutParams(-1, dp(42)))
        page.addView(TextView(this).apply {
            text = "Secured Access"; textSize = 16f; gravity = Gravity.CENTER; setTextColor(muted)
        }, LinearLayout.LayoutParams(-1, dp(30)).apply { bottomMargin = dp(20) })

        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; background = panelBackground(40, 0xFF090B10.toInt(), 0xFF77777B.toInt())
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        val input = EditText(this).apply {
            isSingleLine = true; gravity = Gravity.CENTER; textSize = 23f
            setTextColor(white); setHintTextColor(muted); background = null
            filters = arrayOf(android.text.InputFilter.LengthFilter(64))
        }
        pinField = input
        val message = TextView(this).apply { textSize = 12f; gravity = Gravity.CENTER; setTextColor(0xFFFF8F7A.toInt()) }
        fun updateCredentialUi() {
            entered = StringBuilder()
            input.setText("")
            val pinMode = selectedType == CREDENTIAL_PIN
            input.hint = if (pinMode) "••••" else "Enter Alphanumeric Password"
            input.inputType = if (pinMode) android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
                else android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            input.isFocusable = !pinMode
            input.isFocusableInTouchMode = !pinMode
            input.showSoftInputOnFocus = !pinMode
            message.text = if (firstSetup) "Create your ${if (pinMode) "PIN" else "password"}" else "Enter your saved ${if (pinMode) "PIN" else "password"}"
        }
        fun selectType(type: String) {
            if (!firstSetup && type != currentType) {
                val verify = EditText(this).apply {
                    hint = "Current PIN / password"; isSingleLine = true
                    inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
                android.app.AlertDialog.Builder(this).setTitle("Change Secure Access type")
                    .setMessage("Verify your current credential before changing its type.")
                    .setView(verify)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Continue") { _, _ ->
                        if (verifyPin(verify.text.toString())) {
                            prefs.edit().putString(CREDENTIAL_TYPE, type).remove(PIN_HASH).remove(PIN_SALT).apply()
                            showGate(true)
                        } else Toast.makeText(this, "Incorrect current credential.", Toast.LENGTH_SHORT).show()
                    }.show()
                return
            }
            selectedType = type
            for (i in 0 until tabs.childCount) {
                val v = tabs.getChildAt(i)
                val isSelected = (v.tag as? String) == type
                v.background = if (isSelected) panelBackground(32, 0xFF604315.toInt(), gold, 2) else null
            }
            updateCredentialUi()
        }
        fun addTab(label: String, type: String, icon: String) {
            val tab = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
                setPadding(dp(6), dp(10), dp(6), dp(10)); tag = type
                isClickable = true; isFocusable = true
                setOnClickListener {
                    if (type == "fingerprint") {
                        if (firstSetup) Toast.makeText(this@MainActivity, "Save a PIN or password first.", Toast.LENGTH_SHORT).show()
                        else authenticateBiometric()
                    } else selectType(type)
                }
            }
            tab.addView(TextView(this).apply { text = icon; textSize = 19f; setTextColor(white) })
            tab.addView(TextView(this).apply { text = label; textSize = 13f; setTextColor(white); setPadding(dp(5), 0, 0, 0) })
            tabs.addView(tab, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        addTab("PIN", CREDENTIAL_PIN, "⠿")
        addTab("Alphanumeric", CREDENTIAL_PASSWORD, "A▣")
        addTab("Fingerprint", "fingerprint", "◎")
        page.addView(tabs, LinearLayout.LayoutParams(-1, dp(54)).apply { bottomMargin = dp(20) })

        val promptText = TextView(this).apply { textSize = 20f; gravity = Gravity.CENTER; setTextColor(white); typeface = android.graphics.Typeface.DEFAULT_BOLD }
        page.addView(promptText, LinearLayout.LayoutParams(-1, dp(38)))
        page.addView(input, LinearLayout.LayoutParams(-1, dp(48)).apply { bottomMargin = dp(8) })
        page.addView(message, LinearLayout.LayoutParams(-1, dp(24)).apply { bottomMargin = dp(8) })

        val keypad = GridLayout(this).apply { columnCount = 3; rowCount = 4; alignmentMode = GridLayout.ALIGN_BOUNDS }
        fun updateDots() {
            if (selectedType == CREDENTIAL_PIN) promptText.text = if (entered.isEmpty()) "Enter PIN" else "Enter PIN   " + "● ".repeat(entered.length).trim()
            else promptText.text = if (firstSetup) "Create Password" else "Enter Password"
            input.setText(entered.toString())
        }
        val keys = listOf("1","2","3","4","5","6","7","8","9","⌫","0","✓")
        keys.forEach { key ->
            val btn = TextView(this).apply {
                text = key; textSize = if (key == "⌫" || key == "✓") 25f else 27f
                gravity = Gravity.CENTER; setTextColor(if (key == "✓") goldBright else white)
                background = panelBackground(50, 0xFF17191E.toInt(), 0xFF9B8A6A.toInt())
                elevation = dp(3).toFloat(); isClickable = true; isFocusable = true
                setOnClickListener {
                    if (selectedType != CREDENTIAL_PIN) return@setOnClickListener
                    when (key) {
                        "⌫" -> if (entered.isNotEmpty()) entered.deleteCharAt(entered.length - 1)
                        "✓" -> root.findViewWithTag<View>("submitCredential")?.performClick()
                        else -> if (entered.length < 12) entered.append(key)
                    }
                    updateDots()
                }
            }
            val lp = GridLayout.LayoutParams().apply {
                width = dp(78); height = dp(78); setMargins(dp(8), dp(5), dp(8), dp(5))
            }
            keypad.addView(btn, lp)
        }
        page.addView(keypad, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(12) })

        val or = TextView(this).apply { text = "────────────   OR   ────────────"; textSize = 14f; gravity = Gravity.CENTER; setTextColor(muted) }
        page.addView(or, LinearLayout.LayoutParams(-1, dp(30)).apply { bottomMargin = dp(8) })
        val fingerprint = TextView(this).apply {
            text = "◎"; textSize = 54f; gravity = Gravity.CENTER; setTextColor(goldBright)
            background = panelBackground(80, 0xFF10131A.toInt(), gold, 3)
            setShadowLayer(18f, 0f, 0f, 0xCCFFB52E.toInt())
            isClickable = true; isFocusable = true; contentDescription = "Use fingerprint"
            setOnClickListener { if (firstSetup) Toast.makeText(this@MainActivity, "Save a PIN or password first.", Toast.LENGTH_SHORT).show() else authenticateBiometric() }
        }
        page.addView(fingerprint, LinearLayout.LayoutParams(dp(112), dp(112)).apply { bottomMargin = dp(6) })
        page.addView(TextView(this).apply { text = "Use Fingerprint"; textSize = 16f; gravity = Gravity.CENTER; setTextColor(white) }, LinearLayout.LayoutParams(-1, dp(28)))

        fun submitCredential() {
            val value = if (selectedType == CREDENTIAL_PIN) entered.toString() else input.text.toString()
            if (value.length < 4) { message.text = "Enter at least 4 characters."; return }
            if (firstSetup) {
                prefs.edit().putString(CREDENTIAL_TYPE, selectedType).apply()
                savePin(value)
                Toast.makeText(this@MainActivity, "Secure credential saved.", Toast.LENGTH_SHORT).show()
                unlockApp()
            } else if (verifyPin(value)) unlockApp()
            else { message.text = "Incorrect credential. Try again."; entered.clear(); input.setText(""); updateDots() }
        }
        // Local function reference used by the keypad click listener above.
        val submitButton = TextView(this).apply {
            tag = "submitCredential"
            text = if (firstSetup) "SAVE SECURE CREDENTIAL" else "UNLOCK"
            textSize = 15f; gravity = Gravity.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(0xFF08090D.toInt()); background = panelBackground(32, gold, goldBright, 1)
            setPadding(dp(12), dp(12), dp(12), dp(12)); isClickable = true; isFocusable = true
            setOnClickListener { submitCredential() }
        }
        page.addView(submitButton, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(12); bottomMargin = dp(8) })

        selectType(currentType)
        if (selectedType == CREDENTIAL_PIN) updateDots()
        setContentView(root)
        if (!firstSetup && biometricAvailable()) contentFingerprintAutostart(root)
    }

    private fun showPhotoSettingsDialog(firstSetup: Boolean) {
        val choices = arrayOf(
            "Choose Lock Screen Background Photo",
            "Choose Card Photo",
            "Restore Default Black + Gold Background",
            "Remove Card Photo"
        )
        android.app.AlertDialog.Builder(this).setTitle("Appearance Settings").setItems(choices) { _, which ->
            when (which) {
                0 -> { photoTarget = "background"; photoPicker.launch(arrayOf("image/*")) }
                1 -> { photoTarget = "card"; photoPicker.launch(arrayOf("image/*")) }
                2 -> { prefs.edit().remove(BG_URI).apply(); showGate(firstSetup) }
                3 -> { prefs.edit().remove(CARD_URI).apply(); showGate(firstSetup) }
            }
        }.setNegativeButton("Close", null).show()
    }

    private fun contentFingerprintAutostart(root: View) {
        root.postDelayed({ if (!isFinishing && !unlocked && webView?.visibility != View.VISIBLE) authenticateBiometric() }, 350L)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + .5f).toInt()

    private fun biometricAvailable(): Boolean = BiometricManager.from(this)
        .canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

    private fun authenticateBiometric() {
        if (!biometricAvailable()) { Toast.makeText(this, "Fingerprint is not available. Use your MYPOT PIN.", Toast.LENGTH_LONG).show(); return }
        val executor = ContextCompat.getMainExecutor(this)
        prompt = BiometricPrompt(this, executor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { unlockApp() }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON) Toast.makeText(this@MainActivity, errString, Toast.LENGTH_SHORT).show() }
        })
        val info = BiometricPrompt.PromptInfo.Builder().setTitle("Unlock MYPOT")
            .setSubtitle("Use your registered fingerprint")
            .setNegativeButtonText("Use PIN").build()
        prompt?.authenticate(info)
    }

    private fun unlockApp() {
        if (unlocked) return
        unlocked = true
        if (webView == null) createDashboard() else showDashboardContainer()
    }

    private fun showDashboardContainer() {
        val wv = webView ?: return
        wv.visibility = View.VISIBLE
        // Dashboard Settings gear is intentionally not overlaid after unlock.
        // The lock-screen POT 7 logo's concealed three-tap gesture is the only
        // entry point, and it opens only after re-authentication.
        setContentView(wv)
    }

    private fun handleSecureLogoTap() {
        logoTapCount++
        logoTapReset?.let { window.decorView.removeCallbacks(it) }
        if (logoTapCount >= 3) {
            logoTapCount = 0
            showSettingsAuthenticationDialog()
        } else {
            val reset = Runnable { logoTapCount = 0 }
            logoTapReset = reset
            window.decorView.postDelayed(reset, 900L)
        }
    }

    private fun showSettingsAuthenticationDialog() {
        val field = EditText(this).apply {
            hint = "Enter saved PIN or password"
            isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFFB8A98A.toInt())
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), dp(2))
            addView(field, LinearLayout.LayoutParams(-1, dp(52)))
        }
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle("POT 7 • Verify to open Settings")
            .setMessage("Enter your saved Secure Access credential.")
            .setView(wrap)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("VERIFY", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val entered = field.text.toString()
                if (entered.isNotEmpty() && verifyPin(entered)) {
                    dialog.dismiss()
                    showSecuritySettings()
                } else {
                    field.error = "Incorrect PIN or password"
                    field.setText("")
                }
            }
        }
        dialog.show()
    }

    /**
     * Native media gestures for the trusted POT 7 Player Viewer.
     * Volume controls Android's media stream; brightness is scoped to this Activity window.
     */

    /** Full-device file scanner exposed only inside the trusted POT 7 WebView.
     * Android may restrict protected app/system folders even with broad access.
     */
    inner class Pot7DeviceScanBridge {
        @JavascriptInterface
        fun hasAllFilesAccess(): Boolean = android.os.Build.VERSION.SDK_INT < 30 || android.os.Environment.isExternalStorageManager()

        @JavascriptInterface
        fun requestAllFilesAccess() {
            runOnUiThread {
                try {
                    if (android.os.Build.VERSION.SDK_INT >= 30 && !android.os.Environment.isExternalStorageManager()) {
                        val intent = Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
                        startActivity(intent)
                    }
                } catch (_: Exception) {
                    try { startActivity(Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) } catch (_: Exception) { }
                }
            }
        }

        /** Returns a read-granted FileProvider URI for the existing in-app POT7 Player Viewer.
         * The file remains in its original phone-storage location; no copy or IndexedDB write is made.
         */
        @JavascriptInterface
        fun getDeviceFileUri(path: String): String {
            return try {
                if (!hasAllFilesAccess()) return "permission_required"
                val file = safeDeviceFile(path) ?: return "invalid_path"
                if (!file.isFile || !file.canRead()) return "unreadable"
                // Return a same-origin HTTPS media URL. The WebView client streams the
                // original file and honours HTTP byte-range requests for video seeking.
                registerPot7MediaFile(file, android.webkit.MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream")
            } catch (e: Exception) {
                "uri_failed:" + (e.message ?: "unknown_error")
            }
        }

        /** Opens the original device file in POT 7's shared Universal Bridge V3 viewer (uses the shared POT 7 viewer). */
        @JavascriptInterface
        fun openNativeMedia(path: String, requestedMime: String, displayName: String = ""): String {
            return try {
                if (!hasAllFilesAccess()) return "permission_required"
                val file = safeDeviceFile(path) ?: return "invalid_path"
                if (!file.isFile || !file.canRead()) return "unreadable"
                val mime = requestedMime.takeIf { it.isNotBlank() }
                    ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
                    ?: "application/octet-stream"
                val mediaUrl = registerPot7MediaFile(file, mime)
                val name = displayName.ifBlank { file.name }
                val wv = webView ?: return "webview_unavailable"
                val jsName = org.json.JSONObject.quote(name)
                val jsMime = org.json.JSONObject.quote(mime)
                val jsUri = org.json.JSONObject.quote(mediaUrl)
                runOnUiThread {
                    wv.evaluateJavascript(
                        "(function(){" +
                            "var payload={name:$jsName,mimeType:$jsMime,src:$jsUri};" +
                            "function findAndOpen(win,depth){" +
                                "if(!win||depth>4)return false;" +
                                "try{" +
                                    "if(typeof win.pot7OpenFile==='function'){" +
                                        "win.pot7OpenFile(payload);return true;" +
                                    "}" +
                                    "var frames=win.document?win.document.querySelectorAll('iframe,frame'):[];" +
                                    "for(var i=0;i<frames.length;i++){" +
                                        "try{if(findAndOpen(frames[i].contentWindow,depth+1))return true;}catch(ignore){}" +
                                    "}" +
                                "}catch(ignore){}" +
                                "return false;" +
                            "}" +
                            "try{" +
                                "if(findAndOpen(window,0))return 'opened';" +
                                "console.error('POT7 V3: pot7OpenFile not found in dashboard or embedded player frames');" +
                                "return 'bridge_not_ready';" +
                            "}catch(e){console.error('POT7 V3 open failed',e);return 'open_failed:'+String(e&&e.message||e);}" +
                        "})();",
                        null
                    )
                }
                "queued"
            } catch (e: Exception) { "v3_open_failed:" + (e.message ?: "unknown_error") }
        }

        // Chunked transfer lets IndexedDB/HTML-imported files reach the shared POT 7 V3 viewer without a huge JS bridge call.
        private var nativeTransferFile: java.io.File? = null
        private var nativeTransferOut: java.io.FileOutputStream? = null
        private var nativeTransferName: String = "media.bin"
        private var nativeTransferMime: String = "application/octet-stream"

        @JavascriptInterface
        @Synchronized
        fun beginNativeMediaTransfer(name: String, mime: String): String {
            return try {
                nativeTransferOut?.close()
                nativeTransferName = name.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "media.bin" }
                nativeTransferMime = mime.ifBlank { "application/octet-stream" }
                val file = java.io.File(cacheDir, "pot7-native-" + System.currentTimeMillis() + "-" + nativeTransferName)
                nativeTransferFile = file
                nativeTransferOut = java.io.FileOutputStream(file, false)
                "ok"
            } catch (e: Exception) { "transfer_begin_failed:" + (e.message ?: "unknown") }
        }

        @JavascriptInterface
        @Synchronized
        fun appendNativeMediaChunk(base64: String): String {
            return try {
                val out = nativeTransferOut ?: return "transfer_not_started"
                val bytes = android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
                out.write(bytes)
                "ok"
            } catch (e: Exception) { "transfer_chunk_failed:" + (e.message ?: "unknown") }
        }

        @JavascriptInterface
        @Synchronized
        fun finishNativeMediaTransfer(): String {
            return try {
                nativeTransferOut?.flush(); nativeTransferOut?.close(); nativeTransferOut = null
                val file = nativeTransferFile ?: return "transfer_not_started"
                if (!file.isFile || file.length() == 0L) return "transfer_empty"
                val mime = nativeTransferMime
                val name = nativeTransferName
                nativeTransferFile = null
                val mediaUrl = registerPot7MediaFile(file, mime)
                val wv = webView ?: return "webview_unavailable"
                val jsName = org.json.JSONObject.quote(name)
                val jsMime = org.json.JSONObject.quote(mime)
                val jsUri = org.json.JSONObject.quote(mediaUrl)
                runOnUiThread {
                    wv.evaluateJavascript(
                        "(function(){try{" +
                            "if(typeof window.pot7OpenFile!=='function')return 'bridge_not_ready';" +
                            "window.pot7OpenFile({name:$jsName,mimeType:$jsMime,src:$jsUri});return 'opened';" +
                        "}catch(e){console.error('POT7 V3 transfer open failed',e);return 'open_failed:'+String(e&&e.message||e);}})();",
                        null
                    )
                }
                "queued"
            } catch (e: Exception) { "transfer_finish_failed:" + (e.message ?: "unknown") }
        }

        @JavascriptInterface
        @Synchronized
        fun cancelNativeMediaTransfer(): String {
            try { nativeTransferOut?.close() } catch (_: Exception) { }
            nativeTransferOut = null
            try { nativeTransferFile?.delete() } catch (_: Exception) { }
            nativeTransferFile = null
            return "ok"
        }

        /** Opens the original storage file with an installed Android app. No Blob or IndexedDB copy is created. */
        @JavascriptInterface
        fun openDeviceFile(path: String, requestedMime: String): String {
            return try {
                if (!hasAllFilesAccess()) return "permission_required"
                val file = safeDeviceFile(path) ?: return "invalid_path"
                if (!file.isFile || !file.canRead()) return "unreadable"
                val mime = requestedMime.takeIf { it.isNotBlank() }
                    ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
                    ?: "*/*"
                val uri = androidx.core.content.FileProvider.getUriForFile(
                    this@MainActivity,
                    "$packageName.pot7.files",
                    file
                )
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runOnUiThread {
                    try { startActivity(Intent.createChooser(intent, "Open with")) }
                    catch (_: Exception) { android.widget.Toast.makeText(this@MainActivity, "No app can open this file", android.widget.Toast.LENGTH_LONG).show() }
                }
                "ok"
            } catch (e: Exception) { e.message ?: "open_failed" }
        }

        @JavascriptInterface
        fun readDeviceFileBase64(path: String): String {
            return try {
                val f = java.io.File(path)
                if (!f.isFile || !f.canRead()) return "{\"error\":\"unreadable\"}"
                if (f.length() > 40L * 1024L * 1024L) return "{\"error\":\"file_too_large\"}"
                val encoded = android.util.Base64.encodeToString(f.readBytes(), android.util.Base64.NO_WRAP)
                org.json.JSONObject().put("data", encoded).toString()
            } catch (e: Exception) { org.json.JSONObject().put("error", e.message ?: "read_failed").toString() }
        }

        private fun deviceRoots(): List<java.io.File> {
            val roots = linkedSetOf<java.io.File>()
            roots.add(android.os.Environment.getExternalStorageDirectory().canonicalFile)
            getExternalFilesDirs(null).filterNotNull().forEach { appDir ->
                var root = appDir
                repeat(4) { root = root.parentFile ?: root }
                try { if (root.exists() && root.canRead()) roots.add(root.canonicalFile) } catch (_: Exception) { }
            }
            return roots.toList()
        }

        private fun safeDeviceFile(path: String): java.io.File? {
            return try {
                val f = java.io.File(path).canonicalFile
                if (deviceRoots().any { f.path == it.path || f.path.startsWith(it.path + java.io.File.separator) }) f else null
            } catch (_: Exception) { null }
        }

        @JavascriptInterface
        fun getDeviceStorageRoots(): String {
            return try {
                val arr = org.json.JSONArray()
                deviceRoots().forEach { root -> arr.put(org.json.JSONObject().put("name", root.name.ifBlank { "Internal Storage" }).put("path", root.canonicalPath)) }
                org.json.JSONObject().put("roots", arr).toString()
            } catch (e: Exception) { org.json.JSONObject().put("error", e.message ?: "roots_failed").toString() }
        }

        /** Lists one real storage directory; folders are navigated on demand, like a file manager. */
        @JavascriptInterface
        fun listDeviceDirectory(path: String): String {
            return try {
                if (!hasAllFilesAccess()) return org.json.JSONObject().put("error", "permission_required").toString()
                val dir = if (path.isBlank()) android.os.Environment.getExternalStorageDirectory().canonicalFile else safeDeviceFile(path)
                    ?: return org.json.JSONObject().put("error", "invalid_path").toString()
                if (!dir.isDirectory || !dir.canRead()) return org.json.JSONObject().put("error", "not_a_directory").toString()
                val arr = org.json.JSONArray()
                val children = dir.listFiles()?.sortedWith(compareBy<java.io.File>({ !it.isDirectory }, { it.name.lowercase() })) ?: emptyList()
                children.filterNot { it.name.equals(".nomedia", true) }.forEach { f ->
                    val item = org.json.JSONObject().put("name", f.name).put("path", f.canonicalPath)
                        .put("directory", f.isDirectory).put("size", if (f.isFile) f.length() else 0L)
                        .put("modified", f.lastModified())
                    arr.put(item)
                }
                org.json.JSONObject().put("path", dir.canonicalPath).put("name", dir.name.ifBlank { "Internal Storage" })
                    .put("parent", dir.parentFile?.canonicalPath ?: "").put("items", arr).toString()
            } catch (e: Exception) { org.json.JSONObject().put("error", e.message ?: "list_failed").toString() }
        }

        @JavascriptInterface
        fun createDeviceFolder(parentPath: String, folderName: String): String {
            return try {
                if (!hasAllFilesAccess()) return "permission_required"
                val parent = safeDeviceFile(parentPath) ?: return "invalid_path"
                val name = folderName.trim()
                if (!parent.isDirectory || name.isEmpty() || name == "." || name == ".." || name.contains('/') || name.contains('\\')) return "invalid_name"
                val target = java.io.File(parent, name)
                if (target.exists()) return "already_exists"
                if (target.mkdir()) "ok" else "create_failed"
            } catch (e: Exception) { e.message ?: "create_failed" }
        }

        @JavascriptInterface
        fun renameDeviceItem(path: String, newName: String): String {
            return try {
                val source = safeDeviceFile(path) ?: return "invalid_path"
                val name = newName.trim()
                if (!source.exists() || name.isEmpty() || name == "." || name == ".." || name.contains('/') || name.contains('\\')) return "invalid_name"
                val target = java.io.File(source.parentFile, name)
                if (target.exists()) return "already_exists"
                if (source.renameTo(target)) "ok" else "rename_failed"
            } catch (e: Exception) { e.message ?: "rename_failed" }
        }

        @JavascriptInterface
        fun deleteDeviceItem(path: String): String {
            return try {
                val target = safeDeviceFile(path) ?: return "invalid_path"
                if (deviceRoots().any { target == it } || !target.exists()) return "not_found"
                fun remove(f: java.io.File): Boolean {
                    if (f.isDirectory) f.listFiles()?.forEach { if (!remove(it)) return false }
                    return f.delete()
                }
                if (remove(target)) "ok" else "delete_failed"
            } catch (e: Exception) { e.message ?: "delete_failed" }
        }

        @JavascriptInterface
        fun moveDeviceItem(path: String, destinationDirectory: String, copy: Boolean): String {
            return try {
                val source = safeDeviceFile(path) ?: return "invalid_path"
                val dest = safeDeviceFile(destinationDirectory) ?: return "invalid_destination"
                if (!source.exists() || !dest.isDirectory) return "not_found"
                if (dest.canonicalPath == source.canonicalPath || dest.canonicalPath.startsWith(source.canonicalPath + java.io.File.separator)) return "invalid_destination"
                val target = java.io.File(dest, source.name)
                if (target.exists()) return "already_exists"
                if (!copy && source.renameTo(target)) return "ok"
                fun copyRec(from: java.io.File, to: java.io.File): Boolean {
                    if (from.isDirectory) {
                        if (!to.mkdir()) return false
                        return (from.listFiles() ?: emptyArray()).all { copyRec(it, java.io.File(to, it.name)) }
                    }
                    from.inputStream().use { input -> to.outputStream().use { output -> input.copyTo(output) } }
                    return true
                }
                if (!copyRec(source, target)) { target.deleteRecursively(); "copy_failed" }
                else { if (!copy) source.deleteRecursively(); "ok" }
            } catch (e: Exception) { e.message ?: "operation_failed" }
        }

        /** Reads a bounded slice so large device videos do not hit the 40 MB Base64 limit. */
        @JavascriptInterface
        fun readDeviceFileChunk(path: String, offset: Long, length: Int): String {
            return try {
                if (offset < 0L || length <= 0 || length > 1024 * 1024) {
                    return org.json.JSONObject().put("error", "invalid_range").toString()
                }
                val f = java.io.File(path)
                if (!f.isFile || !f.canRead()) return org.json.JSONObject().put("error", "unreadable").toString()
                if (offset >= f.length()) return org.json.JSONObject().put("error", "offset_out_of_range").toString()
                val wanted = minOf(length.toLong(), f.length() - offset).toInt()
                val buffer = ByteArray(wanted)
                val raf = java.io.RandomAccessFile(f, "r")
                val read = try { raf.seek(offset); raf.readFully(buffer); buffer.size } finally { raf.close() }
                if (read <= 0) return org.json.JSONObject().put("error", "read_failed").toString()
                val actual = buffer
                org.json.JSONObject()
                    .put("data", android.util.Base64.encodeToString(actual, android.util.Base64.NO_WRAP))
                    .put("bytes", read)
                    .put("offset", offset)
                    .toString()
            } catch (e: Exception) {
                org.json.JSONObject().put("error", e.message ?: "read_failed").toString()
            }
        }

        @JavascriptInterface
        fun scanDeviceFiles(): String {
            if (android.os.Build.VERSION.SDK_INT >= 30 && !android.os.Environment.isExternalStorageManager()) return "{\"error\":\"permission_required\",\"files\":[]}"
            val files = org.json.JSONArray()
            val roots = linkedSetOf<java.io.File>()
            roots.add(android.os.Environment.getExternalStorageDirectory())
            // Include removable/shared volumes when Android exposes their roots.
            getExternalFilesDirs(null).filterNotNull().forEach { appDir ->
                var root = appDir
                repeat(4) { root = root.parentFile ?: root }
                if (root.exists() && root.canRead()) roots.add(root)
            }
            // Android/data and Android/obb are protected by the OS even for most
            // all-files-access apps. Android/media is intentionally included.
            var count = 0
            fun dirRootFor(file: java.io.File, candidates: Set<java.io.File>): java.io.File =
                candidates.filter { file.absolutePath.startsWith(it.absolutePath) }.maxByOrNull { it.absolutePath.length }
                    ?: android.os.Environment.getExternalStorageDirectory()
            fun walk(dir: java.io.File, depth: Int) {
                if (count >= 30000 || depth > 22 || !dir.canRead()) return
                val children = try { dir.listFiles() } catch (_: Exception) { null } ?: return
                // Match Android media visibility: a .nomedia marker hides its folder contents.
                if (children.any { it.isFile && it.name.equals(".nomedia", ignoreCase = true) }) return
                for (f in children) {
                    if (f.name.equals(".nomedia", ignoreCase = true)) continue
                    if (count >= 30000) break
                    val rel = try { f.relativeTo(dirRootFor(f, roots)).path.replace('\\', '/') } catch (_: Exception) { f.name }
                    if (f.isDirectory) {
                        val protected = rel == "Android/data" || rel.startsWith("Android/data/") || rel == "Android/obb" || rel.startsWith("Android/obb/")
                        if (!protected) walk(f, depth + 1)
                    } else if (f.isFile && f.canRead()) {
                        val item = org.json.JSONObject()
                        item.put("name", f.name)
                        item.put("path", f.absolutePath)
                        item.put("size", f.length())
                        item.put("modified", f.lastModified())
                        item.put("extension", f.extension.lowercase())
                        item.put("mime", android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "application/octet-stream")
                        files.put(item); count++
                    }
                }
            }
            roots.forEach { walk(it, 0) }
            return org.json.JSONObject().put("files", files).put("count", count).put("truncated", count >= 30000).toString()
        }
    }

    inner class Pot7NativeGestureBridge {
        private val audioManager by lazy {
            getSystemService(AUDIO_SERVICE) as android.media.AudioManager
        }
        private var originalWindowBrightness: Float? = null

        @Volatile
        private var currentBrightnessPercent: Int = run {
            val current = window.attributes.screenBrightness
            val normalized = if (current >= 0f) {
                current
            } else {
                android.provider.Settings.System.getInt(
                    contentResolver,
                    android.provider.Settings.System.SCREEN_BRIGHTNESS,
                    128
                ) / 255f
            }
            (normalized.coerceIn(0.01f, 1f) * 100f).toInt().coerceIn(1, 100)
        }

        @JavascriptInterface
        fun getVolumePercent(): Int {
            val maximum = audioManager.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
            if (maximum <= 0) return 0
            val current = audioManager.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
            return ((current * 100f) / maximum).toInt().coerceIn(0, 100)
        }

        @JavascriptInterface
        fun setVolumePercent(percent: Int) {
            val maximum = audioManager.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
            if (maximum <= 0) return
            val target = ((maximum * percent.coerceIn(0, 100) / 100f) + 0.5f).toInt()
                .coerceIn(0, maximum)
            try {
                audioManager.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, target, 0)
            } catch (_: SecurityException) {
                // Some devices or managed profiles may restrict programmatic volume changes.
            }
        }

        @JavascriptInterface
        fun getBrightnessPercent(): Int = currentBrightnessPercent

        // Dashboard controls use the device-wide Android brightness setting.
        @JavascriptInterface
        fun hasWriteSettingsPermission(): Boolean = android.provider.Settings.System.canWrite(this@MainActivity)

        @JavascriptInterface
        fun getSystemBrightnessPercent(): Int {
            val raw = android.provider.Settings.System.getInt(
                contentResolver, android.provider.Settings.System.SCREEN_BRIGHTNESS, 128
            )
            return ((raw.coerceIn(0, 255) / 255f) * 100f).toInt().coerceIn(1, 100)
        }

        @JavascriptInterface
        fun setSystemBrightness(percent: Int) {
            val safePercent = percent.coerceIn(1, 100)
            runOnUiThread {
                if (!android.provider.Settings.System.canWrite(this@MainActivity)) {
                    try {
                        val intent = Intent(
                            android.provider.Settings.ACTION_MANAGE_WRITE_SETTINGS,
                            Uri.parse("package:$packageName")
                        )
                        startActivity(intent)
                        Toast.makeText(this@MainActivity, "Allow modify system settings for POT 7, then return to the app.", Toast.LENGTH_LONG).show()
                    } catch (_: Exception) {
                        Toast.makeText(this@MainActivity, "Unable to open system brightness permission settings.", Toast.LENGTH_LONG).show()
                    }
                    return@runOnUiThread
                }
                try {
                    android.provider.Settings.System.putInt(
                        contentResolver,
                        android.provider.Settings.System.SCREEN_BRIGHTNESS,
                        (safePercent * 255 / 100).coerceIn(1, 255)
                    )
                    val params = window.attributes
                    params.screenBrightness = -1f
                    window.attributes = params
                } catch (_: SecurityException) {
                    Toast.makeText(this@MainActivity, "System brightness permission is not granted.", Toast.LENGTH_LONG).show()
                }
            }
        }

        @JavascriptInterface
        fun setSystemVolume(percent: Int) = setVolumePercent(percent)

        @JavascriptInterface
        fun setBrightnessPercent(percent: Int) {
            val safePercent = percent.coerceIn(1, 100)
            currentBrightnessPercent = safePercent
            runOnUiThread {
                if (originalWindowBrightness == null) {
                    originalWindowBrightness = window.attributes.screenBrightness
                }
                val params = window.attributes
                params.screenBrightness = safePercent / 100f
                window.attributes = params
            }
        }

        @JavascriptInterface
        fun restoreBrightness() {
            runOnUiThread {
                val original = originalWindowBrightness ?: return@runOnUiThread
                val params = window.attributes
                params.screenBrightness = original
                window.attributes = params
                originalWindowBrightness = null
                val normalized = if (original >= 0f) {
                    original
                } else {
                    android.provider.Settings.System.getInt(
                        contentResolver,
                        android.provider.Settings.System.SCREEN_BRIGHTNESS,
                        128
                    ) / 255f
                }
                currentBrightnessPercent =
                    (normalized.coerceIn(0.01f, 1f) * 100f).toInt().coerceIn(1, 100)
            }
        }
    }

    /** Durable Built-in Module names stored by Android, independent of WebView storage. */
    inner class Pot7BuiltinRenameBridge {
        private val renamePrefs by lazy { getSharedPreferences(BUILTIN_RENAME_PREFS, MODE_PRIVATE) }

        @JavascriptInterface
        fun getBuiltinModuleName(moduleKey: String?): String {
            val key = moduleKey?.trim().orEmpty()
            if (key.isEmpty()) return ""
            return renamePrefs.getString(key, "") ?: ""
        }

        @JavascriptInterface
        fun setBuiltinModuleName(moduleKey: String?, moduleName: String?): Boolean {
            val key = moduleKey?.trim().orEmpty()
            val name = moduleName?.trim().orEmpty()
            if (key.isEmpty() || name.isEmpty()) return false
            return renamePrefs.edit().putString(key, name).commit()
        }
    }

    /** Receives generated Blob downloads from the trusted POT 7 page and saves them natively. */
    inner class Pot7DownloadBridge {
        @JavascriptInterface
        fun saveBase64File(fileName: String?, mimeType: String?, base64Data: String?) {
            val safeName = (fileName ?: "POT7-Backup.json").substringAfterLast('/').substringAfterLast('\\')
                .replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "POT7-Backup.json" }
            val safeMime = mimeType?.takeIf { it.isNotBlank() } ?: "application/json"
            val encoded = base64Data ?: ""
            Thread {
                try {
                    val bytes = Base64.decode(encoded, Base64.DEFAULT)
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                        val values = ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                            put(MediaStore.Downloads.MIME_TYPE, safeMime)
                            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/POT 7")
                            put(MediaStore.Downloads.IS_PENDING, 1)
                        }
                        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                            ?: throw IllegalStateException("Could not create a file in Downloads.")
                        try {
                            contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                                ?: throw IllegalStateException("Could not write the backup file.")
                            val ready = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                            contentResolver.update(uri, ready, null, null)
                        } catch (e: Exception) {
                            contentResolver.delete(uri, null, null)
                            throw e
                        }
                        runOnUiThread { finishNativeBackupDownload(true, "Saved to Downloads/POT 7/$safeName") }
                    } else {
                        runOnUiThread {
                            pendingDownloadBytes = bytes
                            pendingDownloadName = safeName
                            pendingDownloadMime = safeMime
                            try {
                                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                    addCategory(Intent.CATEGORY_OPENABLE)
                                    type = safeMime
                                    putExtra(Intent.EXTRA_TITLE, safeName)
                                }
                                startActivityForResult(intent, JSON_SAVE_REQUEST)
                            } catch (e: Exception) {
                                pendingDownloadBytes = null
                                finishNativeBackupDownload(false, e.message ?: "Unable to open the save dialog.")
                            }
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread { finishNativeBackupDownload(false, e.message ?: "Could not save JSON backup.") }
                }
            }.start()
        }
    }

    private fun finishNativeBackupDownload(success: Boolean, message: String) {
        val escaped = message.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ")
        webView?.post {
            webView?.evaluateJavascript("window.pot7NativeDownloadResult && window.pot7NativeDownloadResult($success, '$escaped');", null)
        }
        Toast.makeText(this, if (success) "JSON backup saved successfully." else "JSON backup failed: $message", Toast.LENGTH_LONG).show()
    }

    private fun createDashboard() {
        val wv = WebView(this); webView = wv
        wv.settings.apply {
            javaScriptEnabled = true; domStorageEnabled = true; databaseEnabled = true
            allowFileAccess = false; allowContentAccess = true; javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true); mediaPlaybackRequiresUserGesture = false
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                // Persistent POT 7 native gesture integration. This is injected after every
                // dashboard navigation/reload, so future hosted HTML revisions receive it too.
                view?.evaluateJavascript("""(function(){
                    if (window.__POT7_FULL_NATIVE_GESTURE_PATCH__) return;
                    window.__POT7_FULL_NATIVE_GESTURE_PATCH__ = true;
                    var bridge = window.POT7NativeGesture;
                    if (!bridge) return;
                    var viewer = document.getElementById('potAssetViewer');
                    if (!viewer) {
                        var tries = 0;
                        var wait = setInterval(function(){
                            viewer = document.getElementById('potAssetViewer');
                            if (viewer || ++tries > 40) { clearInterval(wait); if (viewer) install(viewer); }
                        }, 250);
                    } else install(viewer);
                    function install(root) {
                        if (!root || root.__pot7NativeSwipeBound) return;
                        root.__pot7NativeSwipeBound = true;
                        var start = null, lastSent = 0, mode = null, base = 0;
                        var indicator = document.createElement('div');
                        indicator.id = 'pot7NativeGestureIndicator';
                        indicator.style.cssText = 'position:absolute;left:50%;top:50%;transform:translate(-50%,-50%);z-index:2147483646;display:none;min-width:112px;padding:13px 18px;border-radius:16px;background:rgba(12,15,24,.82);border:1px solid rgba(255,255,255,.22);color:#fff;font:600 16px system-ui;text-align:center;pointer-events:none;backdrop-filter:blur(8px);';
                        root.appendChild(indicator);
                        function show(label, value) {
                            indicator.textContent = label + '  ' + value + '%';
                            indicator.style.display = 'block';
                            clearTimeout(indicator.__hide);
                            indicator.__hide = setTimeout(function(){ indicator.style.display='none'; }, 650);
                        }
                        function isControl(el) {
                            return !!(el && el.closest && el.closest('button,a,input,textarea,select,[role=button],#potAssetBar,[data-a=close],.pot-player-controls,.video-controls,.audio-controls'));
                        }
                        root.addEventListener('pointerdown', function(e){
                            if (e.pointerType === 'mouse' || isControl(e.target)) { start=null; return; }
                            var r=root.getBoundingClientRect();
                            if (e.clientX < r.left || e.clientX > r.right) return;
                            mode = e.clientX < r.left + r.width/2 ? 'volume' : 'brightness';
                            base = mode === 'volume' ? Number(bridge.getVolumePercent()) : Number(bridge.getBrightnessPercent());
                            start = {x:e.clientX,y:e.clientY,lastY:e.clientY,base:base,mode:mode,at:Date.now()};
                            lastSent = 0;
                        }, {passive:true,capture:true});
                        root.addEventListener('pointermove', function(e){
                            if (!start || !start.mode) return;
                            var dx=e.clientX-start.x, dy=e.clientY-start.y;
                            if (Math.abs(dy)<12 || Math.abs(dy)<Math.abs(dx)*1.15) return;
                            var delta=Math.round((start.y-e.clientY)/Math.max(1,root.clientHeight)*150);
                            var value=Math.max(start.mode==='volume'?0:1,Math.min(100,start.base+delta));
                            var now=Date.now();
                            if (now-lastSent<18) return;
                            lastSent=now;
                            if (start.mode==='volume') bridge.setVolumePercent(value);
                            else bridge.setBrightnessPercent(value);
                            show(start.mode==='volume'?'Volume':'Brightness',value);
                        }, {passive:true,capture:true});
                        ['pointerup','pointercancel','lostpointercapture'].forEach(function(name){
                            root.addEventListener(name,function(){ start=null; mode=null; },{passive:true,capture:true});
                        });
                    }
                    // Keep the existing dashboard's own 500 ms hold/drag handlers in control.
                    // Native WebView defaults that interfere with them are suppressed only on
                    // draggable module cards and section tabs; no app-level gestures are replaced.
                    var css=document.getElementById('pot7NativeGestureCompatStyle');
                    if(!css){ css=document.createElement('style'); css.id='pot7NativeGestureCompatStyle';
                        css.textContent='.grid > .tile:not(.add),#potSectionBar .pot-section-tab[data-section-name]{-webkit-user-select:none!important;user-select:none!important;-webkit-touch-callout:none!important;touch-action:pan-y!important;} .grid > .tile:not(.add).pot-dragging,#potSectionBar .pot-section-tab.pot-section-dragging{touch-action:none!important;}';
                        (document.head||document.documentElement).appendChild(css);
                    }
                    var mo=new MutationObserver(function(){ var v=document.getElementById('potAssetViewer'); if(v)install(v); });
                    mo.observe(document.documentElement,{childList:true,subtree:true});
                })();""", null)
                // Android WebView cannot reliably hand Blob/object URLs to DownloadManager.
                // Route the offline JSON backup through the native MediaStore bridge instead.
                view?.evaluateJavascript("""(function(){
                    if (typeof window.potCloudSnapshot !== 'function' || !window.POT7NativeDownload) return;
                    window.pot7NativeDownloadResult = function(success, message) {
                        var status = document.getElementById('potJSONBackupStatus');
                        if (status) status.textContent = success
                            ? 'JSON backup downloaded successfully. ' + (message || '')
                            : 'Backup failed: ' + (message || 'Unable to save JSON backup.');
                    };
                    window.potDownloadJSONBackup = async function() {
                        var status = document.getElementById('potJSONBackupStatus');
                        try {
                            if (status) status.textContent = 'Preparing JSON backup…';
                            var snapshot = await window.potCloudSnapshot();
                            var json = JSON.stringify(snapshot, null, 2);
                            var stamp = new Date().toISOString().replace(/[:.]/g, '-');
                            var filename = 'POT7-Backup-' + stamp + '.json';
                            var encoded = btoa(unescape(encodeURIComponent(json)));
                            if (status) status.textContent = 'Saving JSON backup to your device…';
                            window.POT7NativeDownload.saveBase64File(filename, 'application/json', encoded);
                        } catch (error) {
                            if (status) status.textContent = 'Backup failed: ' + (error && error.message ? error.message : 'Unknown error');
                        }
                    };
                })();""", null)
            }

            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): android.webkit.WebResourceResponse? {
                // Always serve POT 7 dashboard files from the APK bundle, online or offline.
                // Keep the HTTPS GitHub origin so WebView localStorage retains the same origin.
                if (request != null) {
                    interceptPot7Media(request)?.let { return it }
                    assetLoader.shouldInterceptRequest(request.url)?.let { return it }
                }
                return super.shouldInterceptRequest(view, request)
            }
            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: android.webkit.WebResourceError?) {
                super.onReceivedError(view, request, error); if (request?.isForMainFrame == true && !offlineMode) loadOfflineCopy()
            }
            override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: android.webkit.WebResourceResponse?) {
                super.onReceivedHttpError(view, request, errorResponse)
                if (request?.isForMainFrame == true && !offlineMode && (errorResponse?.statusCode ?: 0) >= 400) loadOfflineCopy()
            }
        }
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(wv, true)
        }
        wv.webChromeClient = createDashboardChromeClient()
        // The hosted dashboard and bundled offline dashboard both use this bridge for Blob downloads.
        wv.addJavascriptInterface(Pot7DownloadBridge(), "POT7NativeDownload")
        wv.addJavascriptInterface(Pot7BuiltinRenameBridge(), "POT7NativeBuiltinRename")
        // Native controls are exposed only to the trusted POT 7 dashboard WebView.
        wv.addJavascriptInterface(nativeGestureBridge, "POT7NativeGesture")
        wv.addJavascriptInterface(Pot7DeviceScanBridge(), "POT7NativeDevice")
        wv.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            try {
                val uri = Uri.parse(url)
                if (uri.scheme == "http" || uri.scheme == "https") {
                    val guessed = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType)
                        .replace(Regex("[^A-Za-z0-9._-]"), "_")
                    val request = DownloadManager.Request(uri).apply {
                        setMimeType(mimeType)
                        setTitle(guessed)
                        setDescription("Downloading from POT 7")
                        setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                        setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, guessed)
                        if (!userAgent.isNullOrBlank()) addRequestHeader("User-Agent", userAgent)
                        CookieManager.getInstance().getCookie(url)?.let { addRequestHeader("Cookie", it) }
                    }
                    (getSystemService(DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
                    Toast.makeText(this, "Download started: $guessed", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "This download type is not supported by the Android downloader.", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this, "Unable to download this file: ${e.message ?: "Unknown error"}", Toast.LENGTH_LONG).show()
            }
        })
        showDashboardContainer()
        // Always load the APK-bundled dashboard through WebViewAssetLoader.
        // The custom HTTPS origin is intentionally preserved so existing WebView
        // localStorage (including Built-in Module Rename) remains on the same origin.
        // Online services called by the dashboard can still use the network normally.
        offlineMode = true
        wv.loadUrl(DASHBOARD_URL)
    }

    /** Supports the window.open() popup used by Google Identity Services. */
    private fun createDashboardChromeClient(): WebChromeClient {
        return object : WebChromeClient() {
            override fun onShowFileChooser(webView: WebView?, callback: ValueCallback<Array<Uri>>?, params: FileChooserParams?): Boolean {
                // Finish any previous chooser request before starting a new one.
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = callback
                return try {
                    val intent = try {
                        params?.createIntent()
                    } catch (_: Exception) {
                        null
                    } ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }

                    // WebView's createIntent() normally supplies the accept MIME type.
                    // Explicitly preserve multi-select so Google Photos / document providers
                    // can return more than one selected item through ClipData.
                    if (params?.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
                        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    }
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    startActivityForResult(intent, FILE_PICKER_REQUEST)
                    true
                } catch (_: Exception) {
                    fileChooserCallback?.onReceiveValue(null)
                    fileChooserCallback = null
                    false
                }
            }

            override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message?): Boolean {
                if (isFinishing || isDestroyed || resultMsg == null) return false
                closeOAuthPopup()
                val popup = WebView(this@MainActivity).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.databaseEnabled = true
                    settings.javaScriptCanOpenWindowsAutomatically = true
                    settings.setSupportMultipleWindows(true)
                    settings.allowFileAccess = false
                    settings.allowContentAccess = true
                    settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = WebViewClient()
                    webChromeClient = createOAuthPopupChromeClient()
                }
                val dialog = Dialog(this@MainActivity).apply {
                    setContentView(popup)
                    setOnDismissListener {
                        if (oauthPopupWebView === popup) {
                            oauthPopupWebView = null; oauthPopupDialog = null
                            popup.stopLoading()
                            popup.destroy()
                        }
                    }
                }
                oauthPopupWebView = popup
                oauthPopupDialog = dialog
                dialog.show()
                dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.94f).toInt(),
                    (resources.displayMetrics.heightPixels * 0.88f).toInt())
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: run { closeOAuthPopup(); return false }
                transport.webView = popup
                resultMsg.sendToTarget()
                return true
            }
        }
    }

    private fun createOAuthPopupChromeClient(): WebChromeClient = object : WebChromeClient() {
        override fun onCloseWindow(window: WebView?) {
            if (window === oauthPopupWebView) closeOAuthPopup() else window?.destroy()
        }
    }

    private fun closeOAuthPopup() {
        val dialog = oauthPopupDialog
        val popup = oauthPopupWebView
        oauthPopupDialog = null; oauthPopupWebView = null
        if (dialog?.isShowing == true) dialog.dismiss()
        popup?.stopLoading()
        if (popup != null) popup.destroy()
    }

    private fun hasValidatedInternet(): Boolean {
        val manager = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
    private fun loadOfflineCopy() {
        if (offlineMode) return
        offlineMode = true; webView?.stopLoading(); webView?.loadUrl(DASHBOARD_URL)
        Toast.makeText(this, "Offline mode: using the bundled POT 7 copy.", Toast.LENGTH_SHORT).show()
    }

    override fun onPause() {
        nativeGestureBridge.restoreBrightness()
        super.onPause()
    }

    override fun onStop() {
        webView?.evaluateJavascript(
            "window.POT7NativeGesture && window.POT7NativeGesture.restoreBrightness();",
            null
        )
        super.onStop()
        if (unlocked && !isChangingConfigurations) {
            unlocked = false
            webView?.visibility = View.GONE
            showGate(false)
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == FILE_PICKER_REQUEST) {
            // FileChooserParams.parseResult() can return null with some cloud photo
            // providers even though the selected URI is present in data/ClipData.
            // Read both result shapes so Google Photos selections reach HTML input.files.
            val result: Array<Uri>? = if (resultCode == RESULT_OK && data != null) {
                val selected = ArrayList<Uri>()
                val clip = data.clipData
                if (clip != null) {
                    for (i in 0 until clip.itemCount) {
                        clip.getItemAt(i).uri?.let { if (!selected.contains(it)) selected.add(it) }
                    }
                }
                data.data?.let { if (!selected.contains(it)) selected.add(it) }
                if (selected.isNotEmpty()) selected.toTypedArray()
                else WebChromeClient.FileChooserParams.parseResult(resultCode, data)
            } else null

            fileChooserCallback?.onReceiveValue(result)
            fileChooserCallback = null
        } else if (requestCode == JSON_SAVE_REQUEST) {
            val bytes = pendingDownloadBytes
            pendingDownloadBytes = null
            if (resultCode == RESULT_OK && data?.data != null && bytes != null) {
                Thread {
                    try {
                        contentResolver.openOutputStream(data.data!!)?.use { it.write(bytes) }
                            ?: throw IllegalStateException("Could not write the selected file.")
                        runOnUiThread { finishNativeBackupDownload(true, "Saved as ${pendingDownloadName}") }
                    } catch (e: Exception) {
                        runOnUiThread { finishNativeBackupDownload(false, e.message ?: "Could not save JSON backup.") }
                    }
                }.start()
            } else {
                finishNativeBackupDownload(false, "Save cancelled.")
            }
        }
    }
    override fun onDestroy() { closeOAuthPopup(); fileChooserCallback?.onReceiveValue(null); pot7MediaEntries.clear(); webView?.destroy(); super.onDestroy() }
}
