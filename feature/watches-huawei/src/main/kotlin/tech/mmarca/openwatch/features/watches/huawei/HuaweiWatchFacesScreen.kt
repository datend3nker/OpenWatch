package tech.mmarca.openwatch.features.watches.huawei

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tech.mmarca.openwatch.devices.huawei.HuaweiWatchFace
import tech.mmarca.openwatch.ui.components.OpenWatchCard
import tech.mmarca.openwatch.ui.components.OpenWatchOutlinedButton
import tech.mmarca.openwatch.ui.components.ScreenColumn
import tech.mmarca.openwatch.ui.theme.Spacing

@Composable
fun HuaweiWatchFacesRoute(viewModel: HuaweiWatchFacesViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    // A face file has no type of its own: any file is offered, and one that is not a face is said so.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? -> uri?.let(viewModel::install) }
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? -> uri?.let(viewModel::setPhoto) }
    HuaweiWatchFacesScreen(
        state = state,
        onActivate = viewModel::activate,
        onDelete = viewModel::delete,
        onInstall = { picker.launch(arrayOf("*/*")) },
        onRetry = viewModel::reload,
        onSetPhoto = { photoPicker.launch(arrayOf("image/*")) },
    )
}

/** The band's faces: the one it shows marked, any other made current, one not of the band's own deleted, a file installed. */
@Composable
fun HuaweiWatchFacesScreen(
    state: HuaweiWatchFacesUiState,
    onActivate: (HuaweiWatchFace) -> Unit,
    onDelete: (HuaweiWatchFace) -> Unit,
    onInstall: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    onSetPhoto: () -> Unit = {},
) {
    if (state.loading) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    ScreenColumn(modifier = modifier, verticalArrangement = Arrangement.spacedBy(Spacing.sm), verticalPadding = Spacing.lg) {
        if (state.readFailed) {
            Text(stringResource(R.string.huawei_faces_read_failed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            OpenWatchOutlinedButton(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.huawei_alarms_retry)) }
            return@ScreenColumn
        }
        Text(stringResource(R.string.huawei_faces_intro), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        state.faces.forEach { face -> FaceRow(face, enabled = !state.busy, onActivate = { onActivate(face) }, onDelete = { onDelete(face) }) }
        OpenWatchOutlinedButton(onClick = onInstall, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
            Icon(imageVector = Icons.Outlined.FileOpen, contentDescription = null, modifier = Modifier.size(IconSize))
            Spacer(modifier = Modifier.width(Spacing.sm))
            Text(stringResource(R.string.huawei_faces_install))
        }
        if (state.hasPhotoFace) {
            OpenWatchOutlinedButton(onClick = onSetPhoto, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                Icon(imageVector = Icons.Outlined.Image, contentDescription = null, modifier = Modifier.size(IconSize))
                Spacer(modifier = Modifier.width(Spacing.sm))
                Text(stringResource(R.string.huawei_faces_photo))
            }
        }
        state.installing?.let { percent ->
            Text(stringResource(R.string.huawei_faces_installing, percent), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
        }
        state.note?.let { note ->
            Text(
                text = stringResource(note.text()),
                style = MaterialTheme.typography.bodySmall,
                color = if (note == HuaweiFacesNote.INSTALLED || note == HuaweiFacesNote.PHOTO_SET) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun FaceRow(face: HuaweiWatchFace, enabled: Boolean, onActivate: () -> Unit, onDelete: () -> Unit) {
    OpenWatchCard {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = Spacing.lg, end = Spacing.sm, top = Spacing.sm, bottom = Spacing.sm),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(face.title ?: face.fileName, style = MaterialTheme.typography.titleMedium)
                if (face.current) {
                    Text(stringResource(R.string.huawei_faces_current), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
            if (!face.current) TextButton(onClick = onActivate, enabled = enabled) { Text(stringResource(R.string.huawei_faces_use)) }
            if (!face.factory && !face.current) {
                TextButton(onClick = onDelete, enabled = enabled) {
                    Text(stringResource(R.string.huawei_faces_delete), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

private fun HuaweiFacesNote.text(): Int = when (this) {
    HuaweiFacesNote.INSTALLED -> R.string.huawei_faces_installed
    HuaweiFacesNote.NOT_A_FACE -> R.string.huawei_faces_not_a_face
    HuaweiFacesNote.WRONG_SCREEN -> R.string.huawei_faces_wrong_screen
    HuaweiFacesNote.REFUSED -> R.string.huawei_faces_refused
    HuaweiFacesNote.PHOTO_SET -> R.string.huawei_faces_photo_set
    HuaweiFacesNote.NOT_A_PICTURE -> R.string.huawei_faces_not_a_picture
    HuaweiFacesNote.NO_PHOTO_FACE -> R.string.huawei_faces_no_photo_face
    HuaweiFacesNote.FAILED -> R.string.huawei_faces_failed
}

private val IconSize = 18.dp
