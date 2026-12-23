package tech.mmarca.openwatch.wear.features.fasting

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.CompactButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ProgressIndicatorDefaults
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import java.util.Calendar
import java.util.Date
import kotlinx.coroutines.delay
import tech.mmarca.openwatch.wear.FastingState
import tech.mmarca.openwatch.wear.FastingTimer
import tech.mmarca.openwatch.wear.FastingView
import tech.mmarca.openwatch.wear.R
import tech.mmarca.openwatch.wear.ui.preview.WearPreviews
import tech.mmarca.openwatch.wear.ui.theme.OpenWatchWearTheme
import tech.mmarca.openwatch.wearlink.WearLinkFasting

/** The time, again at each new minute while the screen is shown: the figures count minutes. */
@Composable
private fun rememberNow(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(1_000)
            }
        }
    }
    return now
}

/** Hours and minutes left, a begun minute counted whole: `16:00`, `0:01`. */
internal fun timeLeft(millis: Long): String {
    val minutes = (millis.coerceAtLeast(0) + DateUtils.MINUTE_IN_MILLIS - 1) / DateUtils.MINUTE_IN_MILLIS
    return "%d:%02d".format(minutes / 60, minutes % 60)
}

/** A clock time as the watch writes it, with the weekday when it is not today. */
@Composable
private fun clock(millis: Long, now: Long): String {
    val context = LocalContext.current
    val time = DateFormat.getTimeFormat(context).format(Date(millis))
    val calendar = Calendar.getInstance().apply { timeInMillis = now }
    val today = calendar.get(Calendar.DAY_OF_YEAR)
    calendar.timeInMillis = millis
    return if (calendar.get(Calendar.DAY_OF_YEAR) == today) time else "${DateFormat.format("EEE", millis)} $time"
}

/** The dashboard's way to the timer, with where it stands. */
@Composable
internal fun FastingButton(
    state: FastingState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val now = rememberNow()
    val status = when (val view = FastingTimer.view(state, now)) {
        is FastingView.Fasting -> stringResource(R.string.fasting_left, timeLeft(view.window.endMillis - now))
        is FastingView.Eating -> view.nextStart?.let { stringResource(R.string.fasting_next_in, timeLeft(it - now)) }
        is FastingView.Stopped -> stringResource(R.string.fasting_off)
        FastingView.NoPlan -> null
    }
    Button(
        onClick = onClick,
        label = { Text(stringResource(R.string.fasting_title)) },
        secondaryLabel = status?.let { { Text(it) } },
        icon = { Icon(Icons.Outlined.Timer, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary) },
        colors = ButtonDefaults.filledTonalButtonColors(),
        modifier = modifier,
        transformation = transformation,
    )
}

/**
 * The fasting timer: a ring of how far the fast, or the time to the next one, has run, the time
 * left, and the taps that change it. Ending a fast and turning the timer off ask first.
 */
@Composable
internal fun FastingScreen(state: FastingState, act: (WearLinkFasting.Action) -> Unit, now: Long = rememberNow()) {
    // The fast the end question was asked about, by its start: a plan arriving meanwhile must not end another.
    var endAsked by rememberSaveable { mutableStateOf<Long?>(null) }
    var offAsked by rememberSaveable { mutableStateOf(false) }
    val view = FastingTimer.view(state, now)
    val running = (view as? FastingView.Fasting)?.window?.startMillis
    ScreenScaffold {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Ring(view, now)
            Column(
                Modifier.fillMaxSize().padding(horizontal = 22.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Figures(view, state.plan.label, now)
                Taps(view, onStart = { act(WearLinkFasting.Action.START) }, onEnd = { endAsked = running }, onOff = { offAsked = true })
            }
        }
    }
    ConfirmDialog(
        visible = endAsked != null && endAsked == running,
        title = R.string.fasting_end_question,
        onDismiss = { endAsked = null },
        onConfirm = { act(WearLinkFasting.Action.BREAK) },
    )
    ConfirmDialog(
        visible = offAsked,
        title = R.string.fasting_off_question,
        text = R.string.fasting_off_hint,
        onDismiss = { offAsked = false },
        onConfirm = { act(WearLinkFasting.Action.STOP) },
    )
}

@Composable
private fun Ring(view: FastingView, now: Long) {
    val progress = when (view) {
        is FastingView.Fasting -> (now - view.window.startMillis).toFloat() / view.window.lengthMillis
        is FastingView.Eating -> {
            val since = view.since
            val next = view.nextStart
            if (since == null || next == null) 0f else (now - since).toFloat() / (next - since)
        }
        else -> 0f
    }
    val color = if (view is FastingView.Fasting) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary
    // The indicator watches its lambda's reads: a plain value would leave the arc as first drawn.
    val shown by rememberUpdatedState(progress.coerceIn(0f, 1f))
    // A gap at the top, where the scaffold draws the time.
    CircularProgressIndicator(
        progress = { shown },
        modifier = Modifier.fillMaxSize().padding(3.dp),
        startAngle = 295f,
        endAngle = 245f,
        strokeWidth = 8.dp,
        colors = ProgressIndicatorDefaults.colors(indicatorColor = color),
    )
}

/** What it is, the time left, and until when. */
@Composable
private fun Figures(view: FastingView, label: String, now: Long) {
    val title = when (view) {
        is FastingView.Fasting -> if (label.isEmpty()) stringResource(R.string.fasting_now) else label
        is FastingView.Eating -> stringResource(R.string.fasting_eating)
        is FastingView.Stopped, FastingView.NoPlan -> stringResource(R.string.fasting_title)
    }
    Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    val figure = when (view) {
        is FastingView.Fasting -> timeLeft(view.window.endMillis - now)
        is FastingView.Eating -> view.nextStart?.let { timeLeft(it - now) }
        else -> null
    }
    if (figure != null) Text(figure, style = MaterialTheme.typography.displayMedium, maxLines = 1)
    val line = when (view) {
        is FastingView.Fasting -> stringResource(R.string.fasting_until, clock(view.window.endMillis, now))
        is FastingView.Eating -> view.nextStart?.let { stringResource(R.string.fasting_next_at, clock(it, now)) }
            ?: stringResource(R.string.fasting_none_planned)
        is FastingView.Stopped -> stringResource(R.string.fasting_off)
        FastingView.NoPlan -> stringResource(R.string.fasting_no_plan)
    }
    Text(
        line,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        maxLines = 3,
    )
}

@Composable
private fun Taps(view: FastingView, onStart: () -> Unit, onEnd: () -> Unit, onOff: () -> Unit) {
    val canStart = (view is FastingView.Eating && view.canStart) || (view is FastingView.Stopped && view.canStart)
    val canEnd = view is FastingView.Fasting
    val canTurnOff = view is FastingView.Fasting || view is FastingView.Eating
    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (canStart || canEnd) {
            CompactButton(
                onClick = if (canEnd) onEnd else onStart,
                colors = if (canEnd) ButtonDefaults.filledTonalButtonColors() else ButtonDefaults.buttonColors(),
                label = { Text(stringResource(if (canEnd) R.string.fasting_end else R.string.fasting_start), maxLines = 1) },
            )
        }
        if (canTurnOff) {
            Spacer(Modifier.width(4.dp))
            CompactButton(
                onClick = onOff,
                colors = ButtonDefaults.filledTonalButtonColors(),
                icon = {
                    Icon(
                        Icons.Outlined.PowerSettingsNew,
                        contentDescription = stringResource(R.string.fasting_turn_off),
                        modifier = Modifier.size(20.dp),
                    )
                },
            )
        }
    }
}

@Composable
private fun ConfirmDialog(visible: Boolean, title: Int, onDismiss: () -> Unit, onConfirm: () -> Unit, text: Int? = null) {
    AlertDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        confirmButton = {
            AlertDialogDefaults.ConfirmButton(
                onClick = {
                    onConfirm()
                    onDismiss()
                },
            )
        },
        dismissButton = { AlertDialogDefaults.DismissButton(onClick = onDismiss) },
        title = { Text(stringResource(title), textAlign = TextAlign.Center) },
        text = text?.let { { Text(stringResource(it), textAlign = TextAlign.Center) } },
    )
}

@WearPreviews
@Composable
private fun FastingScreenPreview() {
    val now = 1_700_000_000_000L
    val window = WearLinkFasting.Window(now - 12 * DateUtils.HOUR_IN_MILLIS, now + 4 * DateUtils.HOUR_IN_MILLIS)
    OpenWatchWearTheme {
        AppScaffold {
            FastingScreen(FastingState(WearLinkFasting.Plan(listOf(window), "16:8"), lengthMillis = window.lengthMillis), {}, now)
        }
    }
}
