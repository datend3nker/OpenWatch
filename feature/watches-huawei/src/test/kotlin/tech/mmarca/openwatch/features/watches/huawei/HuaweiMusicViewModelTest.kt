package tech.mmarca.openwatch.features.watches.huawei

import android.app.Application
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tech.mmarca.openwatch.devices.huawei.HuaweiMusicSend
import tech.mmarca.openwatch.devices.huawei.HuaweiMusicTrack
import tech.mmarca.openwatch.navigation.DeviceDetail
import tech.mmarca.openwatch.navigation.routeHandle
import tech.mmarca.openwatch.util.MainDispatcherRule

/** Picked songs sent to the watch, and what the panel says of them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class HuaweiMusicViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val sent = mutableListOf<List<String>>()
    private var unreadable = setOf<String>()

    private fun viewModel() = HuaweiMusicViewModel(
        routeHandle(DeviceDetail("band")),
        mainDispatcherRule.dispatcherProvider,
        available = { true },
        send = { _, tracks, onProgress ->
            sent += tracks.map { it.fileName }
            onProgress(1, 40)
            HuaweiMusicSend.SENT
        },
        readTrack = { uri ->
            val name = uri.lastPathSegment!!
            if (name in unreadable) null else HuaweiMusicTrack(name, name, "", ByteArray(4))
        },
    )

    @Test
    fun `the picked songs are read and sent together, the progress said song by song`() {
        val viewModel = viewModel()
        assertTrue(viewModel.state.value.available)

        viewModel.send(listOf(Uri.parse("content://music/one.mp3"), Uri.parse("content://music/two.mp3")))

        assertEquals(listOf(listOf("one.mp3", "two.mp3")), sent)
        assertEquals(HuaweiMusicSend.SENT, viewModel.state.value.sent)
        assertNull(viewModel.state.value.sending)
    }

    @Test
    fun `a file that does not read sends none of them`() {
        unreadable = setOf("two.mp3")
        val viewModel = viewModel()

        viewModel.send(listOf(Uri.parse("content://music/one.mp3"), Uri.parse("content://music/two.mp3")))

        assertTrue(sent.isEmpty())
        assertTrue(viewModel.state.value.unreadable)
    }
}
