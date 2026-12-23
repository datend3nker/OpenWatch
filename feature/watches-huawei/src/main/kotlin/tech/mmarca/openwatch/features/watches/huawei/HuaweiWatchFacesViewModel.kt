package tech.mmarca.openwatch.features.watches.huawei

import android.content.Context
import android.net.Uri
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
import tech.mmarca.openwatch.devices.huawei.HuaweiFaceInstall
import tech.mmarca.openwatch.devices.huawei.HuaweiPhotoSet
import tech.mmarca.openwatch.devices.huawei.HuaweiWatchFace
import tech.mmarca.openwatch.devices.huawei.HuaweiWatchFaceActions
import tech.mmarca.openwatch.devices.huawei.HuaweiWatchFacePackage
import tech.mmarca.openwatch.devices.huawei.HuaweiWatchFacesService
import tech.mmarca.openwatch.navigation.HuaweiBandFaces

/** What the last action on the faces came to. */
enum class HuaweiFacesNote { INSTALLED, NOT_A_FACE, WRONG_SCREEN, REFUSED, FAILED, PHOTO_SET, NOT_A_PICTURE, NO_PHOTO_FACE }

@Immutable
data class HuaweiWatchFacesUiState(
    val loading: Boolean = true,
    /** The band could not be read: nothing is shown as if it had no faces. */
    val readFailed: Boolean = false,
    val faces: List<HuaweiWatchFace> = emptyList(),
    /** An action on the band is under way. */
    val busy: Boolean = false,
    /** The percent of a face file sent, while one is. */
    val installing: Int? = null,
    val note: HuaweiFacesNote? = null,
) {
    /** Whether the band has a photo face, whose picture the phone can set. */
    val hasPhotoFace: Boolean get() = faces.any { it.photo }
}

/** The band's watch faces: read when the screen opens, one made current or deleted, one installed from a file. */
@HiltViewModel
class HuaweiWatchFacesViewModel internal constructor(
    savedStateHandle: SavedStateHandle,
    private val dispatchers: DispatcherProvider,
    private val faces: HuaweiWatchFaceActions,
    private val readFile: (Uri) -> ByteArray?,
) : ViewModel() {

    @Inject
    constructor(
        savedStateHandle: SavedStateHandle,
        dispatchers: DispatcherProvider,
        service: HuaweiWatchFacesService,
        @ApplicationContext context: Context,
    ) : this(savedStateHandle, dispatchers, service, { uri -> readCapped(context, uri) })

    private val deviceId: String = savedStateHandle.toRoute<HuaweiBandFaces>().deviceId

    private val _state = MutableStateFlow(HuaweiWatchFacesUiState())
    val state: StateFlow<HuaweiWatchFacesUiState> = _state.asStateFlow()

    init {
        reload()
    }

    fun reload() {
        _state.update { it.copy(loading = true, readFailed = false) }
        viewModelScope.launch(dispatchers.io) { read() }
    }

    fun activate(face: HuaweiWatchFace) = act { faces.activate(deviceId, face) }

    fun delete(face: HuaweiWatchFace) = act { faces.delete(deviceId, face) }

    /** Installs the face file at [uri]: read, checked against the band's screen, sent, and made current. */
    fun install(uri: Uri) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, installing = 0, note = null) }
        viewModelScope.launch(dispatchers.io) {
            val bytes = readFile(uri)
            val outcome = if (bytes == null) {
                HuaweiFaceInstall.NOT_A_FACE
            } else {
                runSuspendCatching { faces.install(deviceId, bytes) { percent -> _state.update { it.copy(installing = percent) } } }
                    .getOrDefault(HuaweiFaceInstall.REFUSED)
            }
            _state.update { it.copy(busy = false, installing = null, note = outcome.note()) }
            if (outcome == HuaweiFaceInstall.INSTALLED) read()
        }
    }

    /** Sets the picture at [uri] as the photo face's background, fitted to the band's screen, and makes the face current. */
    fun setPhoto(uri: Uri) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, installing = 0, note = null) }
        viewModelScope.launch(dispatchers.io) {
            val bytes = readFile(uri)
            val outcome = if (bytes == null) {
                HuaweiPhotoSet.NOT_A_PICTURE
            } else {
                runSuspendCatching { faces.setPhoto(deviceId, bytes) { percent -> _state.update { it.copy(installing = percent) } } }
                    .getOrDefault(HuaweiPhotoSet.REFUSED)
            }
            _state.update { it.copy(busy = false, installing = null, note = outcome.note()) }
            if (outcome == HuaweiPhotoSet.SET) read()
        }
    }

    private fun act(action: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, note = null) }
        viewModelScope.launch(dispatchers.io) {
            val done = runSuspendCatching { action() }.isSuccess
            _state.update { it.copy(busy = false, note = if (done) null else HuaweiFacesNote.FAILED) }
            if (done) read()
        }
    }

    private suspend fun read() {
        runSuspendCatching { faces.shelf(deviceId) }
            .onSuccess { shelf -> _state.update { it.copy(loading = false, readFailed = false, faces = shelf.faces) } }
            .onFailure { _state.update { it.copy(loading = false, readFailed = true) } }
    }

    private companion object {
        fun HuaweiFaceInstall.note(): HuaweiFacesNote = when (this) {
            HuaweiFaceInstall.INSTALLED -> HuaweiFacesNote.INSTALLED
            HuaweiFaceInstall.NOT_A_FACE -> HuaweiFacesNote.NOT_A_FACE
            HuaweiFaceInstall.WRONG_SCREEN -> HuaweiFacesNote.WRONG_SCREEN
            HuaweiFaceInstall.REFUSED -> HuaweiFacesNote.REFUSED
        }

        fun HuaweiPhotoSet.note(): HuaweiFacesNote = when (this) {
            HuaweiPhotoSet.SET -> HuaweiFacesNote.PHOTO_SET
            HuaweiPhotoSet.NOT_A_PICTURE -> HuaweiFacesNote.NOT_A_PICTURE
            HuaweiPhotoSet.NO_PHOTO_FACE -> HuaweiFacesNote.NO_PHOTO_FACE
            HuaweiPhotoSet.REFUSED -> HuaweiFacesNote.REFUSED
        }

        /** The file's bytes, or null for one unreadable or larger than any face. */
        fun readCapped(context: Context, uri: Uri): ByteArray? = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                val bytes = input.readNBytesCompat(HuaweiWatchFacePackage.MAX_ENTRY + 1)
                bytes.takeIf { it.size <= HuaweiWatchFacePackage.MAX_ENTRY }
            }
        }.getOrNull()

        private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(BUFFER)
            while (out.size() < limit) {
                val read = read(buffer, 0, minOf(buffer.size, limit - out.size()))
                if (read < 0) break
                out.write(buffer, 0, read)
            }
            return out.toByteArray()
        }

        const val BUFFER = 8192
    }
}
