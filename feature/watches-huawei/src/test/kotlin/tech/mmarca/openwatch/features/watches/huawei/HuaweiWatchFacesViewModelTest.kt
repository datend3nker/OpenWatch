package tech.mmarca.openwatch.features.watches.huawei

import android.app.Application
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tech.mmarca.openwatch.devices.huawei.HuaweiFaceInstall
import tech.mmarca.openwatch.devices.huawei.HuaweiPhotoSet
import tech.mmarca.openwatch.devices.huawei.HuaweiScreen
import tech.mmarca.openwatch.devices.huawei.HuaweiWatchFace
import tech.mmarca.openwatch.devices.huawei.HuaweiWatchFaceActions
import tech.mmarca.openwatch.devices.huawei.HuaweiWatchFaceShelf
import tech.mmarca.openwatch.navigation.HuaweiBandFaces
import tech.mmarca.openwatch.navigation.routeHandle
import tech.mmarca.openwatch.util.MainDispatcherRule

/** The band's faces: read, switched, deleted, and installed from a file. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HuaweiWatchFacesViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val faces = mutableListOf(
        HuaweiWatchFace("1001", "1.0", current = true, factory = true, title = "Classic"),
        HuaweiWatchFace("1002", "1.0", current = false, factory = false, title = "Sport"),
    )
    private var reachable = true
    private var installAs = HuaweiFaceInstall.INSTALLED
    private var photoAs = HuaweiPhotoSet.SET

    private val band = object : HuaweiWatchFaceActions {
        override suspend fun shelf(deviceId: String) = if (reachable) HuaweiWatchFaceShelf(faces.toList(), HuaweiScreen(194, 368, "2.1")) else error("away")
        override suspend fun activate(deviceId: String, face: HuaweiWatchFace) {
            if (!reachable) error("away")
            faces.replaceAll { it.copy(current = it.fileName == face.fileName) }
        }
        override suspend fun delete(deviceId: String, face: HuaweiWatchFace) {
            faces.removeAll { it.fileName == face.fileName }
        }
        override suspend fun setPhoto(deviceId: String, image: ByteArray, onProgress: (Int) -> Unit): HuaweiPhotoSet {
            onProgress(30)
            if (photoAs == HuaweiPhotoSet.SET) faces.replaceAll { it.copy(current = it.photo) }
            return photoAs
        }

        override suspend fun install(deviceId: String, bytes: ByteArray, onProgress: (Int) -> Unit): HuaweiFaceInstall {
            onProgress(50)
            if (installAs == HuaweiFaceInstall.INSTALLED) faces += HuaweiWatchFace("2001", "1.0.0", current = true, factory = false, title = "New")
            return installAs
        }
    }

    private fun viewModel(file: ByteArray? = ByteArray(10)) =
        HuaweiWatchFacesViewModel(routeHandle(HuaweiBandFaces("band")), mainDispatcherRule.dispatcherProvider, band) { file }

    @Test
    fun `the faces are read, one made current and the other deleted, each read again after`() {
        val viewModel = viewModel()
        assertEquals(listOf("Classic", "Sport"), viewModel.state.value.faces.map { it.title })

        viewModel.activate(faces[1])
        assertTrue(viewModel.state.value.faces.single { it.fileName == "1002" }.current)
        viewModel.delete(viewModel.state.value.faces.single { it.fileName == "1001" })
        assertEquals(listOf("1002"), viewModel.state.value.faces.map { it.fileName })

        reachable = false
        viewModel.activate(faces[0])
        assertEquals(HuaweiFacesNote.FAILED, viewModel.state.value.note)
    }

    @Test
    fun `a face file is installed and shown, and one that is no face or the wrong screen is said so`() {
        val viewModel = viewModel()
        viewModel.install(Uri.parse("content://faces/new.hwt"))
        assertEquals(HuaweiFacesNote.INSTALLED, viewModel.state.value.note)
        assertNull(viewModel.state.value.installing)
        assertFalse(viewModel.state.value.busy)
        assertTrue(viewModel.state.value.faces.any { it.title == "New" })

        installAs = HuaweiFaceInstall.WRONG_SCREEN
        viewModel.install(Uri.parse("content://faces/other.hwt"))
        assertEquals(HuaweiFacesNote.WRONG_SCREEN, viewModel.state.value.note)

        val unreadable = viewModel(file = null)
        unreadable.install(Uri.parse("content://faces/gone.hwt"))
        assertEquals(HuaweiFacesNote.NOT_A_FACE, unreadable.state.value.note)
    }

    @Test
    fun `a picture is set on the photo face, which then shows as current, and a refusal is said`() {
        faces += HuaweiWatchFace("3001", "1.0", current = false, factory = true, title = "Gallery", photo = true)
        val viewModel = viewModel()
        assertTrue(viewModel.state.value.hasPhotoFace)

        viewModel.setPhoto(Uri.parse("content://pictures/beach.jpg"))
        assertEquals(HuaweiFacesNote.PHOTO_SET, viewModel.state.value.note)
        assertTrue(viewModel.state.value.faces.single { it.photo }.current)

        photoAs = HuaweiPhotoSet.REFUSED
        viewModel.setPhoto(Uri.parse("content://pictures/beach.jpg"))
        assertEquals(HuaweiFacesNote.REFUSED, viewModel.state.value.note)
    }
}
