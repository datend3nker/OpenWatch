package tech.mmarca.openwatch.features.watches.huawei

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tech.mmarca.openwatch.core.performance.DispatcherProvider
import tech.mmarca.openwatch.core.performance.runSuspendCatching
import tech.mmarca.openwatch.devices.huawei.HuaweiMusicSend
import tech.mmarca.openwatch.devices.huawei.HuaweiMusicService
import tech.mmarca.openwatch.devices.huawei.HuaweiMusicTrack
import tech.mmarca.openwatch.navigation.DeviceDetail

/** The song on its way (from 1) of how many, and its percent sent. */
@Immutable
data class HuaweiMusicProgress(val song: Int, val of: Int, val percent: Int)

/** Sending songs to the watch: whether it takes them, the one on its way, how the last sending went ([unreadable] for a file not read). */
@Immutable
data class HuaweiMusicUiState(
    val available: Boolean = false,
    val sending: HuaweiMusicProgress? = null,
    val sent: HuaweiMusicSend? = null,
    val unreadable: Boolean = false,
    val unreachable: Boolean = false,
)

/** Songs the wearer picks, sent to a watch with music of its own. */
@HiltViewModel
class HuaweiMusicViewModel internal constructor(
    savedStateHandle: SavedStateHandle,
    private val dispatchers: DispatcherProvider,
    available: (String) -> Boolean,
    private val send: suspend (String, List<HuaweiMusicTrack>, (Int, Int) -> Unit) -> HuaweiMusicSend,
    private val readTrack: (Uri) -> HuaweiMusicTrack?,
) : ViewModel() {

    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        dispatchers: DispatcherProvider,
        service: HuaweiMusicService,
        @ApplicationContext context: Context,
    ) : this(savedStateHandle, dispatchers, service::available, service::send, { uri -> readTrack(context, uri) })

    private val deviceId: String = savedStateHandle.toRoute<DeviceDetail>().deviceId

    private val _state = MutableStateFlow(HuaweiMusicUiState(available = available(deviceId)))
    val state: StateFlow<HuaweiMusicUiState> = _state.asStateFlow()

    /** Reads the files at [uris] and sends their songs, all or none read. */
    fun send(uris: List<Uri>) {
        if (uris.isEmpty() || _state.value.sending != null) return
        _state.update { it.copy(sending = HuaweiMusicProgress(1, uris.size, 0), sent = null, unreadable = false, unreachable = false) }
        viewModelScope.launch(dispatchers.io) {
            val tracks = uris.mapNotNull(readTrack)
            if (tracks.size < uris.size) {
                _state.update { it.copy(sending = null, unreadable = true) }
                return@launch
            }
            runSuspendCatching {
                send(deviceId, tracks) { index, percent -> _state.update { it.copy(sending = HuaweiMusicProgress(index + 1, tracks.size, percent)) } }
            }
                .onSuccess { sent -> _state.update { it.copy(sending = null, sent = sent) } }
                .onFailure { _state.update { it.copy(sending = null, unreachable = true) } }
        }
    }

    private companion object {
        /** A song file larger than this is not read. */
        const val MAX_BYTES = 64 * 1024 * 1024
        const val BUFFER = 64 * 1024

        /** The file's name, its title and artist where it names them (the name less its extension otherwise), and its bytes. */
        fun readTrack(context: Context, uri: Uri): HuaweiMusicTrack? = runCatching {
            val resolver = context.contentResolver
            val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            } ?: return null
            val bytes = resolver.openInputStream(uri)?.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(BUFFER)
                while (out.size() <= MAX_BYTES) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    out.write(buffer, 0, read)
                }
                out.takeIf { it.size() <= MAX_BYTES }?.toByteArray()
            } ?: return null
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val title = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)?.takeIf(String::isNotBlank)
                val artist = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty()
                HuaweiMusicTrack(name, title ?: name.substringBeforeLast('.'), artist, bytes)
            } finally {
                retriever.release()
            }
        }.getOrNull()
    }
}
