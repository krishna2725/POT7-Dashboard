package com.pot7.dashboard

import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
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
    private var oauthPopupDialog: Dialog? = null
    private var oauthPopupWebView: WebView? = null
    private var pendingDownloadBytes: ByteArray? = null
    private var pendingDownloadName: String = "POT7-Backup.json"
    private var pendingDownloadMime: String = "application/json"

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
                wv.evaluateJavascript("(function(){try{return window.pot7HandleNativeBack?window.pot7HandleNativeBack():false}catch(e){return false}})();") { result ->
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
        showGate(!prefs.contains(PIN_HASH))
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

        val root = FrameLayout(this).apply { setBackgroundColor(0xFF06111B.toInt()) }
        val bg = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        prefs.getString(BG_URI, null)?.let { try { bg.setImageURI(Uri.parse(it)) } catch (_: Exception) { } }
        root.addView(bg, FrameLayout.LayoutParams(-1, -1))
        root.addView(View(this).apply { setBackgroundColor(0x9906111B.toInt()) }, FrameLayout.LayoutParams(-1, -1))

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(18), dp(22), dp(18))
        }
        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        scroll.addView(page, FrameLayout.LayoutParams(-1, -2))
        root.addView(scroll, FrameLayout.LayoutParams(-1, -1))

        val topRow = FrameLayout(this)
        val settings = TextView(this).apply {
            text = "⚙"; textSize = 27f; gravity = Gravity.CENTER
            setTextColor(0xFFFFE4B0.toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(0x55304050); setStroke(dp(1), 0x99F5D18A.toInt())
            }
            isClickable = true; isFocusable = true; contentDescription = "Photo and appearance settings"
            setOnClickListener { showPhotoSettingsDialog(firstSetup) }
        }
        topRow.addView(settings, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.END or Gravity.TOP))
        page.addView(topRow, LinearLayout.LayoutParams(-1, dp(54)).apply { bottomMargin = dp(12) })

        val shield = TextView(this).apply {
            text = "🛡"; textSize = 70f; gravity = Gravity.CENTER
            setTextColor(0xFFFFD27A.toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(0x663A2B18); setStroke(dp(3), 0xFFFFC76A.toInt())
            }
            setShadowLayer(18f, 0f, 0f, 0xFFFFB84D.toInt())
        }
        page.addView(shield, LinearLayout.LayoutParams(dp(142), dp(142)).apply { bottomMargin = dp(10) })

        val heading = TextView(this).apply {
            text = "Secure Vault"; textSize = 28f; gravity = Gravity.CENTER
            typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
            setTextColor(0xFFF7F8FA.toInt())
        }
        page.addView(heading, LinearLayout.LayoutParams(-1, -2))
        page.addView(TextView(this).apply {
            text = "Private • Encrypted • Protected"; textSize = 16f; gravity = Gravity.CENTER
            setTextColor(0xFFD6E0E8.toInt())
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(20) })

        val passwordRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(15), dp(3), dp(12), dp(3))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(32).toFloat(); setColor(0xBB172431.toInt())
                setStroke(dp(1), 0xFFB9C9D1.toInt())
            }
            elevation = dp(8).toFloat()
        }
        passwordRow.addView(TextView(this).apply {
            text = "♙"; textSize = 25f; gravity = Gravity.CENTER
            setTextColor(0xFFFFD078.toInt())
        }, LinearLayout.LayoutParams(dp(34), dp(52)))
        val pin = EditText(this).apply {
            hint = "Enter PIN"; textSize = 17f; isSingleLine = true
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
            gravity = Gravity.CENTER_VERTICAL; setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFFB8C4CE.toInt()); background = null
            filters = arrayOf(android.text.InputFilter.LengthFilter(12))
            contentDescription = "Enter MYPOT PIN"
        }
        pinField = pin
        passwordRow.addView(pin, LinearLayout.LayoutParams(0, dp(56), 1f).apply { leftMargin = dp(8) })
        val eye = TextView(this).apply {
            text = "◉"; textSize = 24f; gravity = Gravity.CENTER; setTextColor(0xFFEAF4F8.toInt())
            isClickable = true; contentDescription = "Show or hide PIN"
        }
        var pinVisible = false
        eye.setOnClickListener {
            pinVisible = !pinVisible
            pin.inputType = android.text.InputType.TYPE_CLASS_NUMBER or (if (pinVisible)
                android.text.InputType.TYPE_NUMBER_VARIATION_NORMAL
                else android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD)
            pin.setSelection(pin.text?.length ?: 0)
            eye.text = if (pinVisible) "⊘" else "◉"
        }
        passwordRow.addView(eye, LinearLayout.LayoutParams(dp(42), dp(52)))
        page.addView(passwordRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })

        val pinMessage = TextView(this).apply { textSize = 12f; gravity = Gravity.CENTER; setTextColor(0xFFFFB6A8.toInt()) }
        page.addView(pinMessage, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })

        val fingerprintWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        val fingerprint = TextView(this).apply {
            text = "◎"; textSize = 64f; gravity = Gravity.CENTER
            setTextColor(0xFFFFD47A.toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(0xAA17232E.toInt()); setStroke(dp(4), 0xFFFFC45D.toInt())
            }
            elevation = dp(12).toFloat(); isClickable = true; isFocusable = true
            contentDescription = "Use fingerprint to unlock"
            setOnClickListener { if (firstSetup) Toast.makeText(this@MainActivity, "Save your PIN first.", Toast.LENGTH_SHORT).show() else authenticateBiometric() }
        }
        val pulse = android.view.animation.ScaleAnimation(.94f, 1.06f, .94f, 1.06f,
            android.view.animation.Animation.RELATIVE_TO_SELF, .5f,
            android.view.animation.Animation.RELATIVE_TO_SELF, .5f).apply {
            duration = 1000; repeatMode = android.view.animation.Animation.REVERSE
            repeatCount = android.view.animation.Animation.INFINITE
        }
        fingerprint.startAnimation(pulse)
        fingerprintWrap.addView(fingerprint, LinearLayout.LayoutParams(dp(150), dp(150)))
        fingerprintWrap.addView(TextView(this).apply {
            text = "Use Fingerprint"; textSize = 17f; gravity = Gravity.CENTER
            setTextColor(0xFFF5F7FA.toInt())
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        page.addView(fingerprintWrap, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })

        page.addView(TextView(this).apply {
            text = "──────────────    or    ──────────────"; textSize = 14f; gravity = Gravity.CENTER
            setTextColor(0xFFC3CBD2.toInt())
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val options = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; weightSum = 3f }
        fun option(label: String, symbol: String, action: () -> Unit) {
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                setPadding(dp(5), dp(9), dp(5), dp(9))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(20).toFloat(); setColor(0xAA1B2935.toInt())
                    setStroke(dp(1), 0x99C7D4DC.toInt())
                }
                isClickable = true; isFocusable = true; setOnClickListener { action() }
            }
            tile.addView(TextView(this).apply { text = symbol; textSize = 25f; gravity = Gravity.CENTER; setTextColor(0xFFFFD68A.toInt()) })
            tile.addView(TextView(this).apply { text = label; textSize = 14f; gravity = Gravity.CENTER; setTextColor(0xFFF5F7FA.toInt()) })
            options.addView(tile, LinearLayout.LayoutParams(0, dp(88), 1f).apply { leftMargin = dp(5); rightMargin = dp(5) })
        }
        option("Pattern", "⠿") { Toast.makeText(this, "Pattern unlock is not configured yet.", Toast.LENGTH_LONG).show() }
        option("PIN", "•••") { pin.requestFocus(); val imm = getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager; imm.showSoftInput(pin, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT) }
        option("Passkey", "⚿") { Toast.makeText(this, "Passkey requires account and server setup; it is not enabled yet.", Toast.LENGTH_LONG).show() }
        page.addView(options, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })

        val forgot = TextView(this).apply {
            text = "Forgot Password?"; textSize = 16f; gravity = Gravity.CENTER
            setTextColor(0xFFFFD16D.toInt()); paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
            isClickable = true; setOnClickListener {
                Toast.makeText(this@MainActivity, "PIN recovery is not configured. Keep your PIN safe.", Toast.LENGTH_LONG).show()
            }
        }
        page.addView(forgot, LinearLayout.LayoutParams(-1, -2))

        val submit = TextView(this).apply {
            text = if (firstSetup) "SAVE PIN" else "UNLOCK WITH PIN"; textSize = 14f; gravity = Gravity.CENTER
            setTextColor(0xFF07111B.toInt()); typeface = android.graphics.Typeface.DEFAULT_BOLD
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(24).toFloat(); setColor(0xFFFFD17A.toInt())
            }
            setPadding(dp(18), dp(12), dp(18), dp(12)); isClickable = true; isFocusable = true
            setOnClickListener {
                val entered = pin.text.toString()
                if (entered.length < 4) pinMessage.text = "Please enter at least 4 digits."
                else if (firstSetup) { savePin(entered); Toast.makeText(this@MainActivity, "PIN saved.", Toast.LENGTH_SHORT).show(); unlockApp() }
                else if (verifyPin(entered)) unlockApp()
                else { pinMessage.text = "Incorrect PIN. Please try again."; pin.setText("") }
            }
        }
        page.addView(submit, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })

        setContentView(root)
        if (!firstSetup && biometricAvailable()) contentFingerprintAutostart(root)
    }

    private fun showPhotoSettingsDialog(firstSetup: Boolean) {
        val choices = arrayOf("Choose Background Photo", "Choose Card Photo", "Remove Background Photo", "Remove Card Photo")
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
        if (webView == null) createDashboard() else { setContentView(webView); webView?.visibility = View.VISIBLE }
    }

    /**
     * Native media gestures for the trusted POT 7 Player Viewer.
     * Volume controls Android's media stream; brightness is scoped to this Activity window.
     */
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
                if (request != null) assetLoader.shouldInterceptRequest(request.url)?.let { return it }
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
        setContentView(wv)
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
    override fun onDestroy() { closeOAuthPopup(); fileChooserCallback?.onReceiveValue(null); webView?.destroy(); super.onDestroy() }
}
