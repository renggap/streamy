package com.streamy.app.service

import java.util.Locale

/**
 * Coarse UI-facing stream state. Mirrors the meaningful slices of
 * [com.streamy.app.net.TransportState].
 *
 * [Live] carries [Live.droppedFrames] — the transport's drop-newest counter since the last
 * reconnect — so a DJ can SEE that audio is being dropped under backpressure instead of it
 * being invisible (the pre-fix behavior: Backpressure states were mapped to null).
 */
sealed interface StreamState {
    data object Idle : StreamState
    data object Connecting : StreamState
    data class Live(val droppedFrames: Long = 0L) : StreamState
    data class Reconnecting(val attempt: Int) : StreamState
    data class Error(val reason: String) : StreamState
}

/**
 * Live transfer telemetry for the current broadcast session (updated ~1 Hz by [StreamService]).
 * Kept separate from [StreamState] so a 1 Hz tick does not recompose navigation or badges.
 */
data class StreamStats(
    val bytesPerSec: Long = 0L,
    val totalBytes: Long = 0L,
)

/** Format an upload rate in binary KB/s or MB/s (locale-independent decimal dot). */
fun formatTransferSpeed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0.0 KB/s"
    val kb = bytesPerSec / 1024.0
    return if (kb < 1024.0) {
        String.format(Locale.US, "%.1f KB/s", kb)
    } else {
        String.format(Locale.US, "%.2f MB/s", kb / 1024.0)
    }
}

/** Format cumulative streamed bytes as B, KB, MB, or GB (locale-independent decimal dot). */
fun formatDataQuota(totalBytes: Long): String {
    val safe = totalBytes.coerceAtLeast(0L)
    return when {
        safe < 1024L -> "$safe B"
        safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
        safe < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.2f MB", safe / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
    }
}

/**
 * Result of one Now-playing push. [ok] is the SOURCE protocol's real answer — the Weblet's
 * `Title Updated`, an accepted `/admin/metadata`, or a clean in-stream write — never assumed.
 * [id] is a monotonic sequence so the UI toasts once per push (StateFlows replay on rebind).
 */
data class TitleAck(val id: Long, val title: String, val ok: Boolean)
