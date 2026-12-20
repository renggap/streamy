package com.streamy.app.ui

import android.os.SystemClock
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.streamy.app.R
import com.streamy.app.audio.LevelSnapshot
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sign

/*
 * Broadcast-ready signal indicator for the Home Signal card:
 *   1. Status badge + dB readout (immediately tells you whether voice is broadcast-ready).
 *   2. 24-segment LED VU bar with peak-hold decay and marked -24..-6 dB target zone.
 *   3. Perceptually boosted live waveform scope with translucent fill + afterglow trail.
 * No per-frame allocations in the draw lambda beyond the reused [Path]s.
 */

private const val GRID_COLS = 6
private const val DB_FLOOR = -60f
private const val LED_SEGMENTS = 24
private const val PEAK_HOLD_MS = 700L
private const val PEAK_DECAY_PER_MS = 0.00055f // ~1.8 s full-scale decay after hold
private val SCALE_LABELS = listOf("-48", "-24", "-12", "-6", "0 dB")

internal enum class BroadcastLevel { IDLE, SILENCE, QUIET, GOOD, LOUD, CLIP }

internal fun classifyBroadcastLevel(db: Float?, clipping: Boolean): BroadcastLevel = when {
    db == null -> BroadcastLevel.IDLE
    clipping || db > -1.5f -> BroadcastLevel.CLIP
    db >= -6f -> BroadcastLevel.LOUD
    db >= -28f -> BroadcastLevel.GOOD
    db >= -48f -> BroadcastLevel.QUIET
    else -> BroadcastLevel.SILENCE
}

/** Linear map from [-60 dBFS, 0 dBFS] to [0f, 1f]. NaN or floor maps to 0f. */
internal fun dbToMeterFraction(db: Float): Float {
    if (db.isNaN() || db <= DB_FLOOR) return 0f
    return ((db - DB_FLOOR) / -DB_FLOOR).coerceIn(0f, 1f)
}

/** Perceptual gamma boost so normal speech (-24..-12 dBFS) fills the scope clearly while
 *  silence stays flat. */
internal fun boostWaveSample(sample: Float): Float {
    val clamped = sample.coerceIn(-1f, 1f)
    if (clamped == 0f || clamped.isNaN()) return 0f
    return sign(clamped) * abs(clamped).pow(0.55f)
}

@Composable
fun VuMeter(levelsFlow: StateFlow<LevelSnapshot?>, modifier: Modifier = Modifier) {
    val snapshot by levelsFlow.collectAsStateWithLifecycle()
    val outline = MaterialTheme.colorScheme.outline
    val outlineVariant = MaterialTheme.colorScheme.outlineVariant
    val canvasBg = MaterialTheme.colorScheme.surfaceVariant
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryColor = MaterialTheme.colorScheme.primary
    val goodColor = MaterialTheme.colorScheme.secondary
    val warnColor = MaterialTheme.colorScheme.tertiary
    val errorColor = MaterialTheme.colorScheme.error

    val db = snapshot?.rmsDb
    val clipping = snapshot?.clip == true
    val level = classifyBroadcastLevel(db, clipping)

    val statusColor = when (level) {
        BroadcastLevel.IDLE, BroadcastLevel.SILENCE -> outlineVariant
        BroadcastLevel.QUIET, BroadcastLevel.LOUD -> warnColor
        BroadcastLevel.GOOD -> goodColor
        BroadcastLevel.CLIP -> errorColor
    }
    val statusTextColor = when (level) {
        BroadcastLevel.IDLE, BroadcastLevel.SILENCE -> onSurfaceVariant
        BroadcastLevel.QUIET, BroadcastLevel.LOUD -> MaterialTheme.colorScheme.onTertiaryContainer
        BroadcastLevel.GOOD -> MaterialTheme.colorScheme.onSecondaryContainer
        BroadcastLevel.CLIP -> MaterialTheme.colorScheme.onErrorContainer
    }
    val statusLabel = stringResource(
        when (level) {
            BroadcastLevel.IDLE -> R.string.vu_status_no_signal
            BroadcastLevel.SILENCE -> R.string.vu_status_silence
            BroadcastLevel.QUIET -> R.string.vu_status_quiet
            BroadcastLevel.GOOD -> R.string.vu_status_good
            BroadcastLevel.LOUD -> R.string.vu_status_loud
            BroadcastLevel.CLIP -> R.string.vu_status_clip
        }
    )

    val traceColor = when (level) {
        BroadcastLevel.GOOD -> goodColor
        BroadcastLevel.LOUD -> warnColor
        BroadcastLevel.CLIP -> errorColor
        else -> primaryColor
    }
    val gridColor = outline.copy(alpha = 0.35f)
    val axisColor = outline.copy(alpha = 0.6f)
    val fillColor = traceColor.copy(alpha = 0.20f)
    val glowColor = traceColor.copy(alpha = 0.25f)
    val afterColor = traceColor.copy(alpha = 0.16f)
    val inactiveSegColor = outline.copy(alpha = 0.45f)

    val traceStrokePx = with(LocalDensity.current) { 2.2.dp.toPx() }
    val glowStrokePx = with(LocalDensity.current) { 4.2.dp.toPx() }
    val traceStroke = remember(traceStrokePx) { Stroke(width = traceStrokePx, cap = StrokeCap.Round) }
    val glowStroke = remember(glowStrokePx) { Stroke(width = glowStrokePx, cap = StrokeCap.Round) }

    val glow = remember { AfterglowHolder() }
    val peakHold = remember { PeakHoldHolder() }
    val tracePath = remember { Path() }
    val fillPath = remember { Path() }
    val afterPath = remember { Path() }

    val meterFraction = if (db == null) 0f else dbToMeterFraction(db)
    val activeSegments = (meterFraction * LED_SEGMENTS).roundToInt().coerceIn(0, LED_SEGMENTS)
    val heldPeakFraction = peakHold.update(if (db == null) null else meterFraction, SystemClock.elapsedRealtime())
    val peakSegment = if (heldPeakFraction > 0f) {
        ((heldPeakFraction * LED_SEGMENTS).roundToInt() - 1).coerceIn(0, LED_SEGMENTS - 1)
    } else -1

    val a11y = when {
        db == null -> stringResource(R.string.vu_cd_no_signal)
        clipping -> stringResource(R.string.vu_cd_level, dbValue(db)) + ", " + statusLabel + ", " + stringResource(R.string.vu_cd_clip)
        else -> stringResource(R.string.vu_cd_level, dbValue(db)) + ", " + statusLabel
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .clearAndSetSemantics { contentDescription = a11y },
    ) {
        // 1 · Clear broadcast-readiness status + dB readout.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(statusColor.copy(alpha = 0.14f))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Box(
                    Modifier
                        .size(8.dp)
                        .background(statusColor, CircleShape),
                )
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = statusTextColor,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (clipping) {
                    Text(
                        text = stringResource(R.string.vu_clip),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = errorColor,
                    )
                }
                Text(
                    text = if (db == null) stringResource(R.string.vu_no_signal) else stringResource(R.string.vu_db, dbValue(db)),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (db == null) onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        // 2 · 24-segment broadcast LED bar meter with peak hold and scale ticks.
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(18.dp),
            ) {
                val gap = 3.dp.toPx()
                val segW = (size.width - gap * (LED_SEGMENTS - 1)) / LED_SEGMENTS
                val radius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                for (i in 0 until LED_SEGMENTS) {
                    val lit = i < activeSegments
                    val isPeak = i == peakSegment && peakSegment >= 0
                    val zoneColor = when {
                        i <= 12 -> primaryColor.copy(alpha = 0.70f)
                        i <= 20 -> goodColor
                        i <= 22 -> warnColor
                        else -> errorColor
                    }
                    val color = when {
                        lit -> zoneColor
                        isPeak -> zoneColor.copy(alpha = 0.85f)
                        else -> inactiveSegColor
                    }
                    val x = i * (segW + gap)
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(x, 0f),
                        size = Size(segW, size.height),
                        cornerRadius = radius,
                    )
                }
            }
            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                SCALE_LABELS.forEach { tick ->
                    Text(
                        text = tick,
                        style = MaterialTheme.typography.labelSmall,
                        color = onSurfaceVariant,
                    )
                }
            }
        }

        // 3 · Perceptually boosted live waveform scope with translucent fill + afterglow.
        Box(
            Modifier
                .fillMaxWidth()
                .height(76.dp)
                .background(canvasBg, RoundedCornerShape(8.dp)),
        ) {
            Canvas(
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                val w = size.width
                val h = size.height
                val center = h / 2f
                val half = h / 2f

                var i = 1
                while (i < GRID_COLS) {
                    val x = w * i / GRID_COLS
                    drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
                    i++
                }
                drawLine(axisColor, Offset(0f, center), Offset(w, center), strokeWidth = 1f)

                val samples = snapshot?.samples
                val prev = glow.advance(samples)
                if (prev != null && prev.size > 1) {
                    val n = prev.size
                    afterPath.reset()
                    afterPath.moveTo(0f, center - boostWaveSample(prev[0]) * half)
                    var j = 1
                    while (j < n) {
                        afterPath.lineTo(w * j / (n - 1), center - boostWaveSample(prev[j]) * half)
                        j++
                    }
                    drawPath(afterPath, color = afterColor, style = glowStroke)
                }

                if (samples != null && samples.size > 1) {
                    val n = samples.size
                    tracePath.reset()
                    fillPath.reset()
                    val y0 = center - boostWaveSample(samples[0]) * half
                    tracePath.moveTo(0f, y0)
                    fillPath.moveTo(0f, center)
                    fillPath.lineTo(0f, y0)
                    var k = 1
                    while (k < n) {
                        val x = w * k / (n - 1)
                        val y = center - boostWaveSample(samples[k]) * half
                        tracePath.lineTo(x, y)
                        fillPath.lineTo(x, y)
                        k++
                    }
                    fillPath.lineTo(w, center)
                    fillPath.close()
                    drawPath(fillPath, color = fillColor)
                    drawPath(tracePath, color = glowColor, style = glowStroke)
                    drawPath(tracePath, color = traceColor, style = traceStroke)
                } else {
                    drawLine(outlineVariant, Offset(0f, center), Offset(w, center), strokeWidth = 1.5f)
                }
            }
        }
    }
}

/** Whole dB, clamped to the floor. NaN (silent/empty buffer) reads as the floor instead of throwing in roundToInt. */
private fun dbValue(db: Float): Int =
    if (db.isNaN() || db <= DB_FLOOR) DB_FLOOR.roundToInt() else db.roundToInt()

/**
 * Remembers the last two distinct sample arrays seen by the draw pass. [advance] returns the
 * one before [current]; a null (stream stopped) clears both so no stale ghost lingers.
 */
private class AfterglowHolder {
    private var last: FloatArray? = null
    private var prev: FloatArray? = null

    fun advance(current: FloatArray?): FloatArray? {
        if (current == null) {
            last = null
            prev = null
        } else if (current !== last) {
            prev = last
            last = current
        }
        return prev
    }
}

/** Holds the recent meter peak for [PEAK_HOLD_MS], then decays smoothly between words. */
private class PeakHoldHolder {
    private var peak = 0f
    private var peakAtMs = 0L
    private var lastMs = 0L

    fun update(current: Float?, nowMs: Long): Float {
        if (current == null) {
            peak = 0f
            peakAtMs = 0L
            lastMs = nowMs
            return 0f
        }
        val dt = (nowMs - lastMs).coerceAtLeast(0L)
        lastMs = nowMs
        if (current >= peak) {
            peak = current
            peakAtMs = nowMs
        } else if (nowMs - peakAtMs > PEAK_HOLD_MS) {
            peak = (peak - dt * PEAK_DECAY_PER_MS).coerceAtLeast(current)
        }
        return peak
    }
}
