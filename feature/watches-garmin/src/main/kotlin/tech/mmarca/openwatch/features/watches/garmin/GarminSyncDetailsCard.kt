package tech.mmarca.openwatch.features.watches.garmin

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import tech.mmarca.openwatch.ui.components.OpenWatchCard
import tech.mmarca.openwatch.ui.theme.Spacing

/**
 * What the watch's syncs and its held link did, read only on a tap. A release build writes no
 * log, so this is what a wearer has to send when a sync leaves something out. The text is
 * shown whole before anything leaves the phone, and it leaves only by the wearer's own Copy
 * or Share.
 */
@Composable
internal fun GarminSyncDetailsCard(
    details: List<String>?,
    appVersion: String,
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
                text = stringResource(R.string.settings_watch_sync_details_body),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.lg),
            )
            TextButton(onClick = onShow, modifier = Modifier.padding(horizontal = Spacing.sm)) {
                Text(stringResource(R.string.settings_watch_sync_details_show))
            }
        }
    }
    if (details != null) SyncDetailsDialog(details, appVersion, onDismiss)
}

@Composable
private fun SyncDetailsDialog(details: List<String>, appVersion: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val title = stringResource(R.string.settings_watch_sync_details_title)
    val report = remember(details, appVersion) { syncDetailsReport(details, appVersion, Build.VERSION.SDK_INT) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Text(
                text = report ?: stringResource(R.string.settings_watch_sync_details_none),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = if (report != null) FontFamily.Monospace else null,
                modifier = Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()),
            )
        },
        confirmButton = {
            if (report != null) {
                TextButton(onClick = { share(context, title, report) }) {
                    Text(stringResource(R.string.settings_watch_sync_details_share))
                }
            }
        },
        dismissButton = {
            if (report != null) {
                TextButton(onClick = { copy(context, title, report) }) {
                    Text(stringResource(R.string.settings_watch_sync_details_copy))
                }
            }
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_watch_sync_details_close)) }
        },
    )
}

/** The text that is copied: the app's version and the Android level, then the steps. Null with no step to show. */
internal fun syncDetailsReport(details: List<String>, appVersion: String, sdk: Int): String? {
    if (details.isEmpty()) return null
    return (listOf("OpenWatch $appVersion, Android API $sdk, Garmin sync details") + details).joinToString("\n")
}

/** Puts [text] on the clipboard, which the wearer pastes where they report the sync. */
private fun copy(context: Context, label: String, text: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
}

/** Hands [text] to the app the wearer picks. */
private fun share(context: Context, title: String, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, title).putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, title))
}
