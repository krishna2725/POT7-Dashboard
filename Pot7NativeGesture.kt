package com.mypot.player

import android.app.Activity
import android.content.Context
import android.media.AudioManager
import android.view.WindowManager
import android.webkit.JavascriptInterface
import kotlin.math.roundToInt

/** Native audio-volume and screen-brightness bridge used by the Player's single-finger gestures. */
class Pot7NativeGesture(private val activity: Activity) {
    private val audio = activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    @JavascriptInterface
    fun getVolumePercent(): Int {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return (audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100f / max).roundToInt().coerceIn(0, 100)
    }

    @JavascriptInterface
    fun setVolumePercent(percent: Int) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val value = (percent.coerceIn(0, 100) * max / 100f).roundToInt().coerceIn(0, max)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, value, 0)
    }

    @JavascriptInterface
    fun getBrightnessPercent(): Int {
        val current = activity.window.attributes.screenBrightness
        if (current < 0f) return 50
        return (current.coerceIn(0f, 1f) * 100f).roundToInt().coerceIn(1, 100)
    }

    @JavascriptInterface
    fun setBrightnessPercent(percent: Int) {
        val value = percent.coerceIn(1, 100) / 100f
        activity.runOnUiThread {
            val params = activity.window.attributes
            params.screenBrightness = value
            activity.window.attributes = params
        }
    }
}
