package com.streamy.app.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import kotlin.random.Random

class StreamTransport(
    private val scope: CoroutineScope,
    private val connect: suspend () -> Unit,        // runs full handshake
    private val send: (ByteArray) -> Unit,
    /**
     * State-change callback. For [TransportState.Backpressure] this fires INLINE on the
     * audio capture thread (via [enqueue]) — it MUST be non-blocking; offload any heavy
     * work. Other states fire on this transport's own coroutine.
     */
    private val onState: (TransportState) -> Unit,
    /**
     * Reconnect backoff schedule. Injected so tests can use tiny delays and assert the
     * reported [TransportState.Backoff.ms] equals the value actually slept. Defaults to
     * [nextBackoffMs] — randomized ±20% jitter so concurrent clients don't reconnect in
     * lockstep (thundering herd).
     */
    private val backoffMs: (attempt: Int) -> Long = { nextBackoffMs(it) },
    /**
     * A session must stay up this long before a drop resets the give-up counter. Without it, a
     * server that accepts the handshake and then immediately drops us (mount kicked, bad codec)
     * reset `attempt` to 0 every time and looped forever at the 1 s rung.
     */
    private val stableSessionMs: Long = STABLE_SESSION_MS,
    /** Queue depth in encoded frames. Injected so tests can exercise backpressure with a tiny queue. */
    private val capacity: Int = CAPACITY,
) {
    private val queue = Channel<ByteArray>(capacity)

    // Atomic: [enqueue] is called from the audio capture thread AND from
    // AudioPipeline.stop()'s flush path (service scope) after capture exits.
    private val drops = AtomicLong(0)
    private val sentBytes = AtomicLong(0)

    @Volatile private var stopped = false
    private var job: Job? = null

    // drops value when the current session went Live: drops while (re)connecting are backlog the
    // transport throws away anyway (clearBacklog), not frames the listener lost mid-show.
    @Volatile private var sessionDropBaseline = 0L

    /** Total frames dropped since [start] (drop-newest policy). Monotonic; safe to poll. */
    val droppedFrames: Long get() = drops.get()

    /** Total encoded payload bytes successfully handed to [send] since [start]. Safe to poll. */
    val bytesSent: Long get() = sentBytes.get()

    /** Frames dropped while Live in the current session (excludes reconnect-window drops). */
    val sessionDroppedFrames: Long get() = (drops.get() - sessionDropBaseline).coerceAtLeast(0L)

    /** Non-blocking enqueue. If the queue is full, DROP THE NEW frame (drop-newest) — keeps
     *  broadcast latency low under downstream backpressure. Counts the drop for metrics.
     *
     *  After [stop] the queue is closed: a late producer (audio thread still draining a frame
     *  while teardown runs) gets `Closed` from [Channel.trySend]. That must be SILENT — no
     *  phantom Backpressure state and no drop-count bump — or the UI could see a stale
     *  Backpressure after the terminal Idle/Error, and the session's drop metric would count
     *  frames the transport never accepted. Same latch-and-suppress pattern as the service's
     *  mic-busy `shuttingDown` gate. */
    fun enqueue(frame: ByteArray) {
        // trySend() returns: Success (accepted), Failure/Closed (not accepted — either full or
        // stopped). The two rejection reasons MUST behave differently:
        //   - queue full   → drop-newest: count + surface Backpressure (the live product matters,
        //                     so a late frame is dropped rather than stalling the audio thread)
        //   - channel closed (stop() latched) → silent: a producer frame arriving during teardown
        //                     must not emit phantom Backpressure after the terminal Idle/Error, nor
        //                     pollute the session drop metric.
        // isClosed is the only reliable discriminator (ChannelResult.Closed is internal).
        val result = queue.trySend(frame)
        if (result.isClosed) return
        if (result.isFailure) onState(TransportState.Backpressure(drops.incrementAndGet()))
    }

    /** Drop pre-reconnect backlog so live speech resumes live, not ~5s stale. */
    private fun clearBacklog() {
        while (queue.tryReceive().isSuccess) { /* drop */ }
    }

    fun start() {
        job = scope.launch {
            var attempt = 0
            // Once any session went Live, a NAK is most likely transient — e.g. Icecast answers
            // 403 "Mountpoint in use" after a network blip until it reaps our old source — so it
            // gets the normal backoff/give-up treatment instead of ending the show.
            var everLive = false
            while (!stopped) {
                var liveAtNs = 0L
                try {
                    onState(if (attempt == 0) TransportState.Connecting else TransportState.Reconnecting(attempt))
                    connect()
                    if (stopped) break   // stop() raced the handshake; the client's close() owns the socket
                    clearBacklog()
                    sessionDropBaseline = drops.get()
                    liveAtNs = System.nanoTime()
                    everLive = true
                    onState(TransportState.Live)
                    for (f in queue) {
                        if (stopped) break
                        send(f)
                        sentBytes.addAndGet(f.size.toLong())
                    }
                    // for-loop ended: either stop() closed the channel, or producer side closed it.
                    if (stopped) break
                } catch (e: Throwable) {
                    if (stopped) break
                    if (isNonRetryable(e) && !everLive) {
                        onState(TransportState.Failed(e.message ?: "auth_failed"))
                        break
                    }
                    if (liveAtNs != 0L && (System.nanoTime() - liveAtNs) / 1_000_000L >= stableSessionMs) {
                        attempt = 0   // a real session ended: start the ladder over
                    }
                    attempt++
                    if (shouldGiveUp(attempt)) {
                        // Wrong password / unreachable host: terminate instead of looping forever.
                        onState(TransportState.Failed("gave_up after $attempt attempts"))
                        break
                    }
                    // Compute ONCE and sleep the same value we report, so the state the UI
                    // shows is exactly the delay being waited (single source of truth).
                    val backoff = backoffMs(attempt)
                    onState(TransportState.Backoff(attempt, backoff))
                    delay(backoff)
                }
            }
            // Loop only exits on stop() or give-up — both already emitted their terminal
            // state. No spurious Failed("stopped"): Stop is signaled by StreamService -> Idle.
        }
    }

    /**
     * Stop the transport. Cancelling [job] throws CancellationException out of any in-flight
     * [delay] (the backoff sleep), so the reconnect loop ends at once instead of waiting up
     * to 20s. The [stopped] flag + [queue.close] cover the producer side.
     */
    fun stop() {
        stopped = true
        queue.close()
        job?.cancel()
    }

    companion object {
        /**
         * Queue depth in encoded MP3 frames (1152 samples each): 5.2 s at 44.1 kHz, 4.8 s at
         * 48 kHz. 64 was ~1.5 s, so a 2 s mobile-data stall filled it and dropped live audio.
         * ~5 s rides out typical radio handoffs without turning a stall into a long catch-up burst
         * at the server (the DJ hears the stall as silence either way, but the server's own buffer
         * has to absorb the burst once the link returns). Depth is in frames, i.e. in bytes at a
         * fixed bitrate, so 22.05 kHz simply holds 10 s of them. Drop-newest and clearBacklog()
         * on reconnect are unchanged.
         */
        const val CAPACITY = 200
        const val STABLE_SESSION_MS = 10_000L
        fun shouldGiveUp(attempt: Int) = attempt >= 10

        /** Auth/handshake rejections on the FIRST connect are permanent — retrying hammers the
         *  server and delays feedback. (After a Live session they are retried; see [start].) */
        fun isNonRetryable(e: Throwable): Boolean = e is ProtocolException

        /**
         * Backoff ladder: 1s, 2s, 5s, 10s, then 20s cap — with ±20% uniform random jitter,
         * clamped to [500, 24_000] ms. Randomized (not attempt-seeded) so many clients that
         * fail together spread their retries instead of stampeding in lockstep.
         */
        fun nextBackoffMs(attempt: Int, random: Random = Random): Long {
            val raw = listOf(1_000L, 2_000L, 5_000L, 10_000L).getOrElse(attempt - 1) { 20_000L }
            val jitter = random.nextLong(-20L, 21L) * raw / 100
            return (raw + jitter).coerceIn(500L, 24_000L)
        }
    }
}

sealed interface TransportState {
    data object Connecting : TransportState
    data class Reconnecting(val attempt: Int) : TransportState
    data class Backoff(val attempt: Int, val ms: Long) : TransportState
    data object Live : TransportState
    data class Backpressure(val drops: Long) : TransportState
    data class Failed(val reason: String) : TransportState
}
