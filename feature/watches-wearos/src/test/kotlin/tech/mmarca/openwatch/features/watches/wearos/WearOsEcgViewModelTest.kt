package tech.mmarca.openwatch.features.watches.wearos

import android.app.Application
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import tech.mmarca.healthcalculations.signal.EcgHeartRate
import tech.mmarca.openwatch.data.repository.contract.WearOsEcgRepository
import tech.mmarca.openwatch.navigation.DeviceDetail
import tech.mmarca.openwatch.navigation.routeHandle
import tech.mmarca.openwatch.util.MainDispatcherRule
import tech.mmarca.openwatch.wearlink.WearLinkEcgChunk
import tech.mmarca.openwatch.wearlink.WearLinkEcgRecording

/** The Wear OS panel's ECGs: this watch's, newest first as stored, one opened with its trace at a time. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class WearOsEcgViewModelTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val recordings = MutableStateFlow(listOf(recording(2_000L), recording(1_000L)))
    private val asked = mutableListOf<String>()
    private val repository = object : WearOsEcgRepository {
        override suspend fun storeRecordings(deviceId: String, recordings: List<WearLinkEcgRecording>) = Unit
        override suspend fun storeChunks(deviceId: String, chunks: List<WearLinkEcgChunk>) = Unit
        override fun observe(deviceId: String): Flow<List<WearLinkEcgRecording>> = recordings.also { asked += deviceId }
        override suspend fun trace(deviceId: String, recording: WearLinkEcgRecording) = floatArrayOf(recording.epochMillis / 1_000f, Float.NaN)
    }

    private fun recording(at: Long) = WearLinkEcgRecording(at, 500, 2, 61, EcgHeartRate.Rhythm.REGULAR, 40, false)

    @Test
    fun `this watch's recordings are listed, and a tap opens one with its trace and a second closes it`() = runTest {
        val vm = WearOsEcgViewModel(routeHandle(DeviceDetail(WATCH)), repository, mainDispatcherRule.dispatcherProvider)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }

        assertEquals(listOf(WATCH), asked)
        assertEquals(listOf(2_000L, 1_000L), vm.uiState.value.recordings.map { it.epochMillis })
        assertNull(vm.uiState.value.openMillis)

        vm.toggle(1_000L)
        assertEquals(1_000L, vm.uiState.value.openMillis)
        assertArrayEquals(floatArrayOf(1f, Float.NaN), vm.uiState.value.trace, 0f)

        vm.toggle(2_000L)
        assertEquals(2_000L, vm.uiState.value.openMillis)
        assertArrayEquals(floatArrayOf(2f, Float.NaN), vm.uiState.value.trace, 0f)

        vm.toggle(2_000L)
        assertNull(vm.uiState.value.openMillis)
    }

    private companion object {
        const val WATCH = "wearos-1"
    }
}
