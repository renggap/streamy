package com.streamy.app.service

import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import androidx.core.content.ContextCompat
import com.streamy.app.audio.AudioCaptureSource
import com.streamy.app.audio.DenoiseStrength
import com.streamy.app.audio.ProcessingPreset

/**
 * How to open the mic for one session. Built by the UI from its prefs and passed via Intent
 * extras — NOT SharedPreferences — so an immediate start after a change can't lose to an
 * in-flight apply(). Defines the AudioRecord, so it only applies at start.
 */
data class MicSettings(
    /** User-selected input device productName (null = system default). */
    val deviceName: String?,
    val source: AudioCaptureSource,
    val preset: ProcessingPreset,
    /** DeepFilterNet noise suppression (adds ~30–34 ms latency). Off by default. */
    val denoise: Boolean = false,
    /** DeepFilterNet attenuation limit when [denoise] is on. */
    val denoiseStrength: DenoiseStrength = DenoiseStrength.BALANCED,
) {
    companion object {
        /** System default input, clean speech source, speech preset: what the services fall back to. */
        val DEFAULT = MicSettings(null, AudioCaptureSource.VOICE_RECOGNITION, ProcessingPreset.SPEECH)
    }
}

/**
 * Static entry points for the UI layer. Keeps the [Intent] extras + action keys in
 * one place so callers never touch raw strings.
 */
object ServiceController {

    /**
     * Component-explicit [Intent] + [ContextCompat.startForegroundService].
     * [mic] (input device, capture source, processing preset) is passed via Intent — NOT
     * SharedPreferences — so an immediate start after a change can't lose to an in-flight apply().
     */
    /** [title], when set, is the now-playing title the stream announces as soon as it connects. */
    fun start(context: Context, profileId: Long, mic: MicSettings = MicSettings.DEFAULT, title: String? = null) {
        val intent = Intent(context, StreamService::class.java).apply {
            action = StreamService.ACTION_START
            putExtra(StreamService.EXTRA_PROFILE_ID, profileId)
            putMicExtras(mic, StreamService.EXTRA_DEVICE_NAME, StreamService.EXTRA_SOURCE, StreamService.EXTRA_PRESET, StreamService.EXTRA_DENOISE, StreamService.EXTRA_DENOISE_STRENGTH)
            title?.let { putExtra(StreamService.EXTRA_TITLE, it) }
        }
        ContextCompat.startForegroundService(context, intent)
    }

    /** The two services declare their own extra names (equal values, kept independent); pass them in. */
    private fun Intent.putMicExtras(mic: MicSettings, device: String, source: String, preset: String, denoise: String, denoiseStrength: String) {
        mic.deviceName?.let { putExtra(device, it) }
        putExtra(source, mic.source.name)
        putExtra(preset, mic.preset.name)
        putExtra(denoise, mic.denoise)
        putExtra(denoiseStrength, mic.denoiseStrength.name)
    }

    fun stop(context: Context) {
        deliverStop(context, Intent(context, StreamService::class.java).apply {
            action = StreamService.ACTION_STOP
        })
    }

    /**
     * Push now-playing metadata to the running stream via Ultravox 0x902 (no admin creds).
     * Service must already be foreground (Live); just delivers the action — `startService`
     * is a no-op restart if the service is already running.
     */
    fun updateNowPlaying(context: Context, title: String) {
        val intent = Intent(context, StreamService::class.java).apply {
            action = StreamService.ACTION_META
            putExtra(StreamService.EXTRA_TITLE, title)
        }
        context.startService(intent)
    }

    /** Toggle local MP3 recording on the running (Live) stream. No-op if not Live. */
    fun setRecording(context: Context, on: Boolean) {
        val intent = Intent(context, StreamService::class.java).apply {
            action = if (on) StreamService.ACTION_RECORD_ON else StreamService.ACTION_RECORD_OFF
        }
        context.startService(intent)
    }

    /** Start the standalone recorder (independent of streaming). Foreground-service safe. */
    fun startRecording(context: Context, profileId: Long, mic: MicSettings) {
        val intent = Intent(context, RecordService::class.java).apply {
            action = RecordService.ACTION_START
            putExtra(RecordService.EXTRA_PROFILE_ID, profileId)
            putMicExtras(mic, RecordService.EXTRA_DEVICE_NAME, RecordService.EXTRA_SOURCE, RecordService.EXTRA_PRESET, RecordService.EXTRA_DENOISE, RecordService.EXTRA_DENOISE_STRENGTH)
        }
        ContextCompat.startForegroundService(context, intent)
    }

    /** Stop the standalone recorder. */
    fun stopRecording(context: Context) {
        deliverStop(context, Intent(context, RecordService::class.java).apply {
            action = RecordService.ACTION_STOP
        })
    }

    /**
     * STOP is a plain `startService`, never `startForegroundService`: the latter promises a
     * startForeground() within ~5 s, which a service that is already torn down (or just stops)
     * never keeps → ForegroundServiceDidNotStartInTimeException. STOP is only sent from the
     * visible UI (or the service's own notification), so a background-start refusal is not
     * expected; if one happens anyway there is nothing running worth stopping.
     */
    private fun deliverStop(context: Context, intent: Intent) {
        try {
            context.startService(intent)
        } catch (e: IllegalStateException) {
            android.util.Log.w("ServiceController", "stop not delivered", e)
        }
    }

    /** Convenience for binders; UI owns the [ServiceConnection] lifecycle. */
    fun bind(context: Context, conn: ServiceConnection) {
        context.bindService(
            Intent(context, StreamService::class.java),
            conn,
            Context.BIND_AUTO_CREATE,
        )
    }

    /** Bind the standalone recorder so the UI mirrors its state (BIND_AUTO_CREATE keeps an
     *  idle instance alive; recording only runs after an explicit startRecording). */
    fun bindRecord(context: Context, conn: ServiceConnection) {
        context.bindService(
            Intent(context, RecordService::class.java),
            conn,
            Context.BIND_AUTO_CREATE,
        )
    }
}
