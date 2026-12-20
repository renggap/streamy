package com.streamy.app.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Reads 16-bit PCM from the mic in fixed-size frames, off the main thread.
 *
 * Default source is [AudioCaptureSource.VOICE_RECOGNITION]: Android's CDD requires AGC and noise
 * reduction OFF for it, so the [ProcessingPreset] chain below is the only processing. Pre-1.15 the
 * source was hard-wired to VOICE_COMMUNICATION, whose AGC fought the user's gain slider and whose
 * noise suppression pumped on quiet speech. Capture dropouts (e.g. another app grabs the mic)
 * surface as repeated short reads; callers map persistent short/zero reads to a stream error.
 *
 * [gain] is a linear software gain applied to captured PCM before it leaves [start] —
 * the only mic-"volume" knob that works uniformly across Android (hardware gain is not
 * exposed). It feeds both the live encode and the level tap, so the VU meter reflects
 * what the encoder sees. Clipping past 0 dBFS is then caught by the preset's limiter, which
 * latches [clipped] for the UI.
 *
 * [preset] is the fixed processing chain (high-pass, compressor, limiter); [denoise] adds
 * DeepFilterNet suppression before it (with strength controlled by [denoiseStrength]). Both
 * run before the buffer leaves [start], so the live encode, any local recording and the level
 * tap all see the same audio. DeepFilterNet adds ~30–34 ms latency and expects a healthy
 * level, so it sits after [gain] and before the preset, whose limiter stays last in the chain.
 *
 * [preferredDevice] routes capture to a user-chosen input (USB / BT / wired). Must be set
 * BEFORE [AudioRecord.startRecording] — post-start re-routing is OEM-flaky. Caveat: the
 * voice-communication preprocessor is bound to the built-in voice path on some OEMs and
 * may ignore [AudioRecord.setPreferredDevice] for non-built-in sources; the return value is
 * checked and a failure is warn-logged.
 */
class AudioCapture(
    private val context: Context,
    private val sampleRateHz: Int,
    private val mono: Boolean,
    private val frameSamples: Int = 1024,   // ~23ms @44.1k
    initialGain: Float = 1.0f,
    private val preferredDevice: AudioDeviceInfo? = null,
    private val source: AudioCaptureSource = AudioCaptureSource.VOICE_RECOGNITION,
    private val preset: ProcessingPreset = ProcessingPreset.SPEECH,
    private val denoise: Boolean = false,
    denoiseStrength: DenoiseStrength = DenoiseStrength.BALANCED,
) {
    private val channelConfig =
        if (mono) AudioFormat.CHANNEL_IN_MONO else AudioFormat.CHANNEL_IN_STEREO
    @Volatile private var record: AudioRecord? = null
    @Volatile private var running = false
    @Volatile private var thread: Thread? = null

    /** Linear mic gain (1.0 = unity). Written from UI thread via binder, read on streamy-audio;
     *  @Volatile gives the happens-before for a 32-bit float. */
    @Volatile var gain: Float = initialGain

    /** Live noise suppression toggle and strength. Updated from UI thread via binder and
     *  applied at frame boundaries on streamy-audio without restarting capture. */
    @Volatile var denoiseEnabled: Boolean = denoise
    @Volatile var denoiseStrength: DenoiseStrength = denoiseStrength

    /** Update noise suppression live; takes effect on the next captured frame. */
    fun setDenoise(enabled: Boolean, strength: DenoiseStrength) {
        denoiseStrength = strength
        denoiseEnabled = enabled
    }

    /** The input the system actually opened, for the Settings line ("Built-in mic", a USB interface…). */
    @Volatile var routedDeviceName: String? = null
        private set

    /** Latched: the limiter had to take more than [Limiter.CLIP_REPORT_DB] out of a peak since
     *  [start]. Cleared only by a new capture session. */
    @Volatile var clipped: Boolean = false
        private set

    /**
     * Called repeatedly with a freshly-filled buffer; return false to stop. A zero-length frame
     * is the dead-mic signal: ~[DEAD_READ_LIMIT] x 10 ms (~1 s) of consecutive failed reads
     * (ERROR_DEAD_OBJECT after a USB unplug / audioserver restart, or another app holding the
     * mic). Consumers must not treat it as audio.
     *
     * An exception thrown by [onFrame] ends capture (logged) instead of escaping the daemon
     * thread — an uncaught throw on `streamy-audio` would kill the whole process mid-broadcast.
     */
    /** RECORD_AUDIO is checked by the callers' permission flow before the service starts. */
    @SuppressLint("MissingPermission")
    fun start(onFrame: (ShortArray) -> Boolean) {
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRateHz, channelConfig, AudioFormat.ENCODING_PCM_16BIT
        )
        require(minBuf > 0) { "min buffer $minBuf (bad params?)" }
        val frameBytes = frameSamples * 2 * (if (mono) 1 else 2)
        // ~500 ms of headroom. The old ~93 ms (4 frames) overran whenever the audio thread was
        // descheduled for longer than that: GC, a binder-heavy UI update, or a busy core. The
        // cost is at most 0.5 s of extra latency on the FIRST frame only (AudioRecord delivers
        // as data arrives, it does not wait for the buffer to fill), so it is nearly free.
        val bufferMs = 500
        val bufBytes = maxOf(minBuf * 2, frameBytes, sampleRateHz * 2 * (if (mono) 1 else 2) * bufferMs / 1000)
        // Load the denoiser BEFORE opening AudioRecord when enabled at start: ONNX model init
        // takes ~150-300 ms and must not stall an already-recording capture buffer. Created here,
        // not in the constructor: a failed load must not throw from a service's field initialiser.
        val initialDenoise = denoiseEnabled
        val initialStrength = denoiseStrength
        val initialDenoiser = if (initialDenoise) {
            DeepFilterDenoiser(context, sampleRateHz, if (mono) 1 else 2, frameSamples, initialStrength)
        } else {
            null
        }
        val rec = try {
            val r = AudioRecord(
                source.toMediaRecorderSource(),
                sampleRateHz, channelConfig, AudioFormat.ENCODING_PCM_16BIT, bufBytes
            )
            if (r.state != AudioRecord.STATE_INITIALIZED) {
                // Release now: stop() never sees an uninitialised record (its stop() would throw).
                r.release()
                throw IllegalStateException("AudioRecord not initialized")
            }
            r
        } catch (t: Throwable) {
            initialDenoiser?.close()
            throw t
        }
        // setPreferredDevice must precede startRecording; post-start routing is OEM-flaky.
        preferredDevice?.let { dev ->
            if (!rec.setPreferredDevice(dev)) {
                Log.w(TAG, "setPreferredDevice rejected for ${dev.productName}")
            }
        }
        record = rec
        try {
            rec.startRecording()
        } catch (t: Throwable) {
            rec.release()
            record = null
            initialDenoiser?.close()
            throw t
        }
        // Routing is settled once recording starts; a later change needs a new session anyway.
        routedDeviceName = runCatching { rec.routedDevice?.productName?.toString() }.getOrNull()
        clipped = false
        val chain = VoiceChain(preset, sampleRateHz, channels = if (mono) 1 else 2)
        val channels = if (mono) 1 else 2
        val appContext = context.applicationContext
        val pendingDenoiser = AtomicReference<DeepFilterDenoiser?>(null)
        val loadingDenoiser = AtomicBoolean(false)
        val loaderClosed = AtomicBoolean(false)
        running = true
        thread = kotlin.concurrent.thread(name = "streamy-audio", isDaemon = true) {
          // The capture loop is a soft real-time task: without this it shares a plain thread's
          // scheduling with the encoder and the UI, and a busy core shows up as dropped frames.
          Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
          val buf = ShortArray(frameSamples * channels)
          var consecutiveErrors = 0
          var activeDenoiser: DeepFilterDenoiser? = initialDenoiser
          var appliedStrength: DenoiseStrength? = if (initialDenoiser != null) initialStrength else null
          var wasDenoising = initialDenoiser != null
          try {
              while (running) {
                  val n = try { rec.read(buf, 0, buf.size) } catch (_: Throwable) { -1 }
                  if (n > 0) {
                      consecutiveErrors = 0
                      applyGain(buf, n)
                      // Absorb any denoiser finished by the background init thread.
                      pendingDenoiser.getAndSet(null)?.let { ready ->
                          if (activeDenoiser == null) {
                              val targetStrength = denoiseStrength
                              ready.setStrength(targetStrength)
                              activeDenoiser = ready
                              appliedStrength = targetStrength
                              wasDenoising = false
                          } else {
                              ready.close()
                          }
                      }
                      val wantDenoise = denoiseEnabled
                      if (wantDenoise) {
                          val d = activeDenoiser
                          if (d != null) {
                              if (!wasDenoising) {
                                  d.reset()
                                  wasDenoising = true
                              }
                              val wantStrength = denoiseStrength
                              if (wantStrength != appliedStrength) {
                                  d.setStrength(wantStrength)
                                  appliedStrength = wantStrength
                              }
                              d.process(buf, n)
                          } else if (loadingDenoiser.compareAndSet(false, true)) {
                              // Load off the audio thread so live capture never drops frames
                              // during ~150-300 ms ONNX model initialization.
                              val initStrength = denoiseStrength
                              kotlin.concurrent.thread(name = "streamy-denoise-init", isDaemon = true) {
                                  var built: DeepFilterDenoiser? = null
                                  try {
                                      if (loaderClosed.get() || !running) return@thread
                                      built = DeepFilterDenoiser(appContext, sampleRateHz, channels, frameSamples, initStrength)
                                      if (loaderClosed.get() || !running) {
                                          built.close()
                                          built = null
                                          return@thread
                                      }
                                      if (pendingDenoiser.compareAndSet(null, built)) {
                                          built = null
                                          // Re-check after publish so a concurrent finally teardown
                                          // can neither leak nor double-close the instance.
                                          if (loaderClosed.get()) {
                                              pendingDenoiser.getAndSet(null)?.close()
                                          }
                                      }
                                  } catch (t: Throwable) {
                                      Log.e(TAG, "live denoiser init failed", t)
                                      loadingDenoiser.set(false)
                                  } finally {
                                      built?.close()
                                  }
                              }
                          }
                      } else {
                          // Keep activeDenoiser warm so toggling back ON is instant.
                          wasDenoising = false
                      }
                      chain.process(buf, n)
                      if (chain.clipped) clipped = true
                      if (!onFrame(buf.copyOf(n))) running = false
                  } else {
                      // Zero/negative = dead mic or transient underrun. Back off instead of
                      // spin-looping; only a sustained run is reported (as an empty frame).
                      consecutiveErrors++
                      try { Thread.sleep(10) } catch (_: InterruptedException) {}
                      if (consecutiveErrors > DEAD_READ_LIMIT) {
                          if (!onFrame(DEAD_FRAME)) running = false
                          consecutiveErrors = 0
                      }
                  }
              }
          } catch (t: Throwable) {
              Log.e(TAG, "capture loop aborted", t)
              running = false
          } finally {
              // Audio thread only after loaderClosed latches: no cross-thread close race.
              loaderClosed.set(true)
              pendingDenoiser.getAndSet(null)?.close()
              activeDenoiser?.close()
          }
        }
    }

    /** In-place linear gain. Fast path at unity (no work, MP3/AAC path unchanged). */
    private fun applyGain(buf: ShortArray, n: Int) {
        val g = gain
        if (g == 1.0f) return
        for (i in 0 until n) {
            buf[i] = (buf[i].toFloat() * g).toInt().coerceIn(-32768, 32767).toShort()
        }
    }

    /**
     * Stops capture and joins the audio thread (bounded). Returns true if the thread has exited,
     * so callers know whether the encoder is safe to flush. Safe from any thread — including the
     * audio thread itself (mic-busy teardown runs inside onFrame), where joining would just burn
     * the full timeout waiting on ourselves.
     */
    fun stop(): Boolean {
        running = false
        record?.run {
            // stop() throws IllegalStateException if recording never started; release regardless.
            try { stop() } catch (_: IllegalStateException) {} finally { release() }
        }
        record = null
        val t = thread ?: return true
        if (t === Thread.currentThread()) {
            thread = null
            return true   // we ARE the audio thread: no further onFrame after this returns false
        }
        // Bounded so a stuck thread can't wedge stop(). If it outlives the join, the encoders'
        // synchronized + closed-check turn a late frame into a caught failure, not UB.
        try { t.join(JOIN_MS) } catch (_: InterruptedException) {}
        thread = null
        return !t.isAlive
    }

    companion object {
        private const val TAG = "AudioCapture"
        private const val JOIN_MS = 500L
        /** Consecutive failed reads (10 ms apart) before reporting a dead mic: ~1 s. */
        private const val DEAD_READ_LIMIT = 100
        /** The dead-mic signal handed to onFrame. Shared, never written. */
        private val DEAD_FRAME = ShortArray(0)
    }
}

private fun AudioCaptureSource.toMediaRecorderSource(): Int = when (this) {
    AudioCaptureSource.VOICE_RECOGNITION -> MediaRecorder.AudioSource.VOICE_RECOGNITION
    AudioCaptureSource.MIC -> MediaRecorder.AudioSource.MIC
    AudioCaptureSource.UNPROCESSED -> MediaRecorder.AudioSource.UNPROCESSED
    AudioCaptureSource.VOICE_COMMUNICATION -> MediaRecorder.AudioSource.VOICE_COMMUNICATION
}
