package dev.kidguard

import android.app.Activity
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper

/** Player of one parent's voice note on [MessageActivity]: play / pause, time, other sound pauses meanwhile. UI thread only. */
class MessageVoice(private val a: Activity, private val e: FilesLogic.Entry, private val ui: (playing: Boolean, time: String, heard: Boolean) -> Unit) {
    private val h = Handler(Looper.getMainLooper())
    private val am = a.getSystemService(AudioManager::class.java)
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(attrs)
        .setOnAudioFocusChangeListener({ if (it == AudioManager.AUDIOFOCUS_LOSS || it == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pause() }, h).build()
    private var p: MediaPlayer? = null
    private var heard = false   // played to the end once
    private val tick = object : Runnable { override fun run() { show(); if (playing()) h.postDelayed(this, 250) } }

    init { a.volumeControlStream = AudioManager.STREAM_MUSIC }

    private fun playing() = p?.let { runCatching { it.isPlaying }.getOrDefault(false) } ?: false

    fun show() {
        val pos = p?.let { runCatching { it.currentPosition }.getOrDefault(0) } ?: 0
        // a browser's webm has no length in its header (duration 0 / -1): the page sends it with the file
        val len = if (e.dur > 0) e.dur else p?.let { runCatching { it.duration }.getOrDefault(0) / 1000 } ?: 0
        ui(playing(), VoiceTime.text(pos / 1000, len, p != null), heard)
    }

    fun toggle() { if (playing()) pause() else play() }

    private fun play() {
        try {
            val m = p ?: MediaPlayer().also { n ->
                p = n
                n.setAudioAttributes(attrs)
                n.setDataSource(a, FilesProvider.uri(a, e.id))
                n.setOnCompletionListener { heard = true; stop() }
                n.setOnErrorListener { _, _, _ -> stop(); true }
                n.prepare()
                Files.viewIntent(a, e.id)   // marks it opened
            }
            am.requestAudioFocus(focus)
            // muted phone: show the system volume slider, else "Listen" seems to do nothing
            if (am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) runCatching { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI) }
            m.start(); h.removeCallbacks(tick); h.post(tick)
        } catch (x: Exception) { stop(); Toasts.show(a.applicationContext, a.getString(R.string.files_gone), true) }
    }

    private fun pause() { runCatching { p?.pause() }; am.abandonAudioFocusRequest(focus); h.removeCallbacks(tick); show() }

    fun stop() {
        h.removeCallbacks(tick)
        p?.let { runCatching { it.stop() }; runCatching { it.release() }; am.abandonAudioFocusRequest(focus) }
        p = null; show()
    }
}

/** Pure: the line under the play button. */
object VoiceTime {
    private fun mmss(s: Int) = "%d:%02d".format(java.util.Locale.ROOT, s.coerceAtLeast(0) / 60, s.coerceAtLeast(0) % 60)
    /** [started] false = only the length ("" when unknown); else "pos / length", the position never past the length. */
    fun text(pos: Int, len: Int, started: Boolean): String = when {
        !started -> if (len > 0) mmss(len) else ""
        len > 0 -> mmss(pos.coerceAtMost(len)) + " / " + mmss(len)
        else -> mmss(pos)
    }
}
