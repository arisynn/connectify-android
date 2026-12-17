package id.connectify.android

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import id.connectify.core.Beat
import java.util.Locale

/** Main-thread feedback sink. Never waits for audio, and never drives board state. */
class GameFeel(context: Context) {
    private val pool = runCatching {
        SoundPool.Builder().setMaxStreams(5)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build())
            .build()
    }.getOrNull()
    private val ids = IntArray(Beat.values().size)
    private val loaded = mutableSetOf<Int>()
    private val playing = IntArray(12)
    private var nextStream = 0
    private val lastPlayed = LongArray(ids.size)
    private var lastHaptic = -1_000L
    private var disposed = false
    var muted = false
        set(value) {
            if (value && !field && !disposed) stop()
            field = value // Stale cues are never resumed.
        }
    var haptics = true

    init {
        // SoundPool.load is asynchronous. A late load or missing cue may not block input.
        pool?.let { sink ->
            sink.setOnLoadCompleteListener { _, id, status ->
                if (!disposed && status == 0) loaded.add(id)
            }
            for (beat in Beat.values()) {
                ids[beat.ordinal] = runCatching {
                    context.assets.openFd("sfx/${beat.name.lowercase(Locale.ROOT)}.wav").use {
                        sink.load(it, 1)
                    }
                }.getOrDefault(0)
            }
        }
    }

    fun play(kind: Beat, chain: Int = 0, view: View? = null) {
        if (disposed) return
        val now = SystemClock.uptimeMillis()
        val i = kind.ordinal
        if (lastPlayed[i] > 0 && now - lastPlayed[i] < if (kind == Beat.FALL) 68L else 32L) return
        lastPlayed[i] = now
        if (haptics && view != null && now - lastHaptic >= 70) {
            val feedback = when (kind) {
                Beat.LINK, Beat.CLEAR, Beat.SWAP -> HapticFeedbackConstants.CLOCK_TICK
                Beat.SPECIAL, Beat.WIN -> HapticFeedbackConstants.VIRTUAL_KEY
                else -> null
            }
            // Respect system and View haptic settings. No vibration permission required.
            if (feedback != null && view.performHapticFeedback(feedback)) lastHaptic = now
        }
        val id = ids[i]
        if (muted || pool == null || id == 0 || id !in loaded) return
        val pitch = when (kind) {
            Beat.LINK, Beat.CLEAR, Beat.SPECIAL -> pitches[(chain.coerceIn(1, pitches.size) - 1)]
            else -> 1f
        }
        val priority = when (kind) {
            Beat.WIN, Beat.LOSE -> 4
            Beat.LINK, Beat.CLEAR, Beat.SPECIAL -> 3
            Beat.FALL, Beat.SELECT -> 1
            else -> 2
        }
        val stream = pool.play(id, .82f, .82f, priority, 0, pitch)
        if (stream != 0) {
            playing[nextStream] = stream
            nextStream = (nextStream + 1) % playing.size
        }
    }

    fun stop() {
        if (disposed) return
        for (stream in playing) if (stream != 0) pool?.stop(stream)
        playing.fill(0)
    }

    fun release() {
        if (disposed) return
        disposed = true
        pool?.setOnLoadCompleteListener(null)
        pool?.release()
        loaded.clear()
    }

    private companion object {
        // Major pentatonic ascent, clamped instead of wrapping on long combo runs.
        val pitches = floatArrayOf(1f, 1.12246f, 1.25992f, 1.49831f, 1.68179f, 2f)
    }
}
