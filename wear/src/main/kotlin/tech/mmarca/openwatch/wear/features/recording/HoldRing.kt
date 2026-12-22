package tech.mmarca.openwatch.wear.features.recording

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import kotlinx.coroutines.delay
import tech.mmarca.openwatch.wear.LowerButtonMachine
import tech.mmarca.openwatch.wear.R
import tech.mmarca.openwatch.wear.haptics.HapticCue
import tech.mmarca.openwatch.wear.haptics.Haptics
import tech.mmarca.openwatch.wear.ui.theme.Emphasis
import tech.mmarca.openwatch.wear.ui.theme.WorkoutColor

private val RingStroke = 6.dp
private val RingInset = 3.dp
private val FlashIcon = 48.dp
private val LabelBottom = 28.dp
private const val TickEveryMillis = 250L
private const val FlashMillis = 700
private const val FlashFromScale = 0.6f

/** Whether the system's animations are on (its animation scale is not zero): a reduced-motion setting turns them off. */
internal fun animationsOn(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f

/**
 * What the lower button's hold looks like, over the workout's screens: the ring along the screen's edge
 * that fills while the button is held, with the words for what the hold does and a tick of the watch's
 * motor as it fills ([HoldEffect] drives both, and runs only while a hold is on its way), and, after a
 * pause or a resume, the symbol of the new state, which grows in and fades ([paused], once the recorder
 * reports it; none at all with the system's animations off). When nothing is held, it draws and
 * computes nothing.
 */
@Composable
internal fun HoldOverlay(buttons: WorkoutButtons, paused: Boolean?) {
    val hold = buttons.hold
    HoldEffect(buttons, hold)
    Box(Modifier.fillMaxSize()) {
        if (hold != null) HoldRing(hold)
        if (paused != null) PauseFlash(paused)
    }
}

/** Fires the hold's action at its deadline, and ticks while the ring fills. */
@Composable
private fun HoldEffect(buttons: WorkoutButtons, hold: LowerButtonMachine.Hold?) {
    val context = LocalContext.current
    LaunchedEffect(hold) {
        val current = hold ?: return@LaunchedEffect
        var now = android.os.SystemClock.uptimeMillis()
        // The ring starts after its delay; the ticks start with it.
        while (now < current.deadlineMillis) {
            if (now >= current.ringFromMillis) Haptics.play(context, HapticCue.TICK)
            val next = if (now < current.ringFromMillis) current.ringFromMillis else now + TickEveryMillis
            delay((minOf(next, current.deadlineMillis) - now).coerceAtLeast(1L))
            now = android.os.SystemClock.uptimeMillis()
        }
        buttons.fireDue()
    }
}

@Composable
private fun HoldRing(hold: LowerButtonMachine.Hold) {
    var progress by remember(hold) { mutableFloatStateOf(0f) }
    var shown by remember(hold) { mutableStateOf(false) }
    // One frame at a time, only while the hold is on its way; reading the state in the draw scope only.
    LaunchedEffect(hold) {
        delay((hold.ringFromMillis - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L))
        shown = true
        while (progress < 1f) {
            androidx.compose.runtime.withFrameMillis {
                progress = hold.progress(android.os.SystemClock.uptimeMillis())
            }
        }
    }
    if (!shown) return
    val colour = if (hold.action == LowerButtonMachine.Action.END) MaterialTheme.colorScheme.error else WorkoutColor
    Canvas(Modifier.fillMaxSize()) {
        val stroke = RingStroke.toPx()
        val inset = RingInset.toPx() + stroke / 2
        val arc = Size(size.width - inset * 2, size.height - inset * 2)
        drawArc(
            color = colour.copy(alpha = Emphasis.subtle),
            startAngle = -90f,
            sweepAngle = 360f,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arc,
            style = Stroke(width = stroke),
        )
        drawArc(
            color = colour,
            startAngle = -90f,
            sweepAngle = 360f * progress,
            useCenter = false,
            topLeft = Offset(inset, inset),
            size = arc,
            style = Stroke(width = stroke, cap = StrokeCap.Round),
        )
    }
    val words = when (hold.action) {
        LowerButtonMachine.Action.END -> R.string.hold_to_end
        LowerButtonMachine.Action.SKIP_RECOVERY -> R.string.hold_to_skip
        else -> R.string.hold_to_pause
    }
    Box(Modifier.fillMaxSize().padding(bottom = LabelBottom), contentAlignment = Alignment.BottomCenter) {
        Text(stringResource(words), style = MaterialTheme.typography.labelMedium, color = colour, textAlign = TextAlign.Center)
    }
}

/** The new state's symbol, grown in and faded out once, when the pause state changes (not when the screen first shows). */
@Composable
private fun PauseFlash(paused: Boolean) {
    val context = LocalContext.current
    val amount = remember { Animatable(0f) }
    val first = remember { booleanArrayOf(true) }
    LaunchedEffect(paused) {
        if (first[0]) {
            first[0] = false
            return@LaunchedEffect
        }
        if (!animationsOn(context)) return@LaunchedEffect
        amount.snapTo(0f)
        amount.animateTo(1f, tween(FlashMillis))
        amount.snapTo(0f)
    }
    val value = amount.value
    if (value == 0f) return
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Icon(
            imageVector = if (paused) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
            contentDescription = null,
            tint = WorkoutColor,
            modifier = Modifier
                .size(FlashIcon)
                .scale(FlashFromScale + (1f - FlashFromScale) * minOf(1f, value * 2f))
                .alpha(1f - value),
        )
    }
}
