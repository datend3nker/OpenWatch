package tech.mmarca.openwatch.features.watches

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import tech.mmarca.openwatch.features.device.R
import tech.mmarca.openwatch.ui.components.OpenWatchCard
import tech.mmarca.openwatch.ui.theme.Spacing

/**
 * What a watch's syncs and links did, read only on a tap: [body] says what the lines hold, and
 * [details] are the lines, null while they are not shown. A release build writes no log, so this
 * is what a wearer has to send when a sync leaves something out. The text is shown whole before
 * anything leaves the phone, and it leaves only by the wearer's own Copy or Share.
 */
@Composable
fun SyncDetailsCard(
    body: String,
    subject: String,
    appVersion: String,
    details: List<String>?,
    onShow: () -> Unit,
    onDismiss: () -> Unit,
) {
    OpenWatchCard {
        Column(modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.sm)) {
            Text(
                text = stringResource(R.string.settings_watch_sync_details_title),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(horizontal = Spacing.lg),
            )
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.lg),
            )
            TextButton(onClick = onShow, modifier = Modifier.padding(horizontal = Spacing.sm)) {
                Text(stringResource(R.string.settings_watch_sync_details_show))
            }
        }
    }
    if (details != null) {
        val report = remember(details, appVersion, subject) { syncDetailsReport(subject, appVersion, details) }
        SyncDetailsDialog(stringResource(R.string.settings_watch_sync_details_title), report, onDismiss)
    }
}

/**
 * [report] whole, a line a row, over the whole screen with the newest line in view, and its Copy
 * and Share; with no report, a word that there is nothing yet. A long report reads better at the
 * size of the screen than in a small dialog.
 */
@Composable
fun SyncDetailsDialog(title: String, report: String?, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val lines = remember(report) { report?.lines().orEmpty() }
    val listState = rememberLazyListState()
    LaunchedEffect(lines) { if (lines.isNotEmpty()) listState.scrollToItem(lines.lastIndex) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxSize().padding(Spacing.md),
        ) {
            Column(modifier = Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                if (report == null) {
                    Text(
                        text = stringResource(R.string.settings_watch_sync_details_none),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth()) {
                        items(lines) { line ->
                            Text(line, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (report != null) {
                        TextButton(onClick = { copy(context, title, report) }) {
                            Text(stringResource(R.string.settings_watch_sync_details_copy))
                        }
                        TextButton(onClick = { share(context, title, report) }) {
                            Text(stringResource(R.string.settings_watch_sync_details_share))
                        }
                    }
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_watch_sync_details_close)) }
                }
            }
        }
    }
}

/**
 * The text a wearer copies: a first line with the app's version, the Android level and [subject],
 * then [lines], oldest first; null with no line. Copy and Share hand the text over in one message,
 * which Android caps, so only the newest lines that fit in [maxChars] are kept, and a line says
 * how many older ones were left out.
 */
fun syncDetailsReport(
    subject: String,
    appVersion: String,
    lines: List<String>,
    sdk: Int = Build.VERSION.SDK_INT,
    maxChars: Int = REPORT_MAX_CHARS,
): String? {
    if (lines.isEmpty()) return null
    val header = "OpenWatch $appVersion, Android API $sdk, $subject"
    var length = header.length
    var kept = 0
    for (line in lines.asReversed()) {
        length += line.length + 1
        if (length > maxChars) break
        kept++
    }
    val leftOut = lines.size - kept
    val note = if (leftOut > 0) listOf("($leftOut older line(s) left out)") else emptyList()
    return (listOf(header) + note + lines.takeLast(kept)).joinToString("\n")
}

/** About 2,000 lines of a sync's log: a share's text well under what one of Android's messages carries. */
const val REPORT_MAX_CHARS: Int = 120_000

/** Puts [text] on the clipboard, which the wearer pastes where they report the sync. */
private fun copy(context: Context, label: String, text: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
}

/** Hands [text] to the app the wearer picks. */
private fun share(context: Context, title: String, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, title))
}
