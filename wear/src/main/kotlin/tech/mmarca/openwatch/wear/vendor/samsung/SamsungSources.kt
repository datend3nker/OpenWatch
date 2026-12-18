package tech.mmarca.openwatch.wear.vendor.samsung

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorManager
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import tech.mmarca.openwatch.wear.DebugProtocol
import tech.mmarca.openwatch.wear.MeasurementSource
import tech.mmarca.openwatch.wear.R
import tech.mmarca.openwatch.wear.SpotRules
import tech.mmarca.openwatch.wear.sources.HrvOption
import tech.mmarca.openwatch.wear.sources.SkinSource
import tech.mmarca.openwatch.wear.sources.SourceChoice
import tech.mmarca.openwatch.wear.sources.SourceChoices
import tech.mmarca.openwatch.wear.sources.VendorSources

/**
 * What a Samsung watch offers beyond the standard sensors, the package's one
 * entry: the raw PPG sensor's HRV windows and its research logger, the
 * bedtime setting, and, where the watch has the Samsung Health Platform, the
 * platform's heart rate, intervals, green PPG, SpO2, skin temperature, ECG
 * and body composition. One feed over one binding serves every platform
 * source. On another vendor's watch nothing here is available, and the
 * parts that need the platform are absent.
 */
internal object SamsungSources {

    fun build(context: Context, debug: DebugProtocol): VendorSources {
        // Whether the platform last refused this app. The first read loads its file: off the main thread.
        val access by lazy { SamsungPlatformAccess(context) }
        val feed = SamsungHeartRateFeed(context, debug) { access }
        val platform = feed.isAvailable
        return VendorSources(
            // The pulse-wave log's own instance: the night's and a spot's hold their windows' samples.
            pulseWave = PpgWindowSource(context, debug, windowEvent = "pulse_wave_window"),
            heartRate = if (platform) mapOf(MeasurementSource.SAMSUNG_PLATFORM to SamsungHeartRateSource(feed)) else emptyMap(),
            hrv = listOf(
                HrvOption(
                    MeasurementSource.RAW_SENSOR,
                    "ppg",
                    night = PpgWindowSource(context, debug),
                    // A spot HRV's own: the night's holds its window's samples, so the two never share one.
                    spot = PpgWindowSource(context, debug, minCleanBeats = SpotRules.HRV_MIN_CLEAN_BEATS, windowEvent = "spot_ppg_window"),
                ),
                HrvOption(
                    MeasurementSource.SAMSUNG_PLATFORM,
                    "samsung",
                    night = SamsungIbiSource(feed, debug),
                    // Over the same feed, waiting briefly for its last batch.
                    spot = SamsungIbiSource(
                        feed,
                        debug,
                        batchWaitMillis = SPOT_BATCH_WAIT_MILLIS,
                        minCleanBeats = SpotRules.HRV_MIN_CLEAN_BEATS,
                        windowEvent = "spot_samsung_window",
                    ),
                ),
                // The green PPG is analysed like the raw PPG, under a grant of the platform's own; no spot HRV reads it.
                HrvOption(MeasurementSource.SAMSUNG_PPG, "samsung_ppg", night = SamsungPpgSource(feed, debug), spot = null) {
                    SamsungPermissions.hasAdditionalHealthData(context)
                },
            ),
            skin = if (platform) SkinSource(SamsungSpotSource.skinTemperature(feed), holdLastMillis = 0L, isWatchSensor = false) else null,
            // The night's and a spot's each keep a sink of their own over the same feed.
            nightSpo2 = if (platform) SamsungSpotSource.spo2(feed) else null,
            spotSpo2 = if (platform) SamsungSpotSource.spo2(feed) else null,
            platformSpots = if (platform) SamsungPlatformSpots(context, feed) else null,
            sweatLoss = if (platform) SamsungSweatLossSource(feed, { SamsungTrackerTypes.read(context) }, debug) else null,
            bedtime = SamsungBedtimeSetting(context, debug),
            motion = if (platform) SamsungMotionSource(feed, debug) else null,
            choices = if (platform) choices { access } else null,
            statusNotes = {
                when (SamsungDiagnostics.consentOn(context.contentResolver)) {
                    true -> listOf(R.string.status_samsung_diagnostics_on)
                    false -> listOf(R.string.status_samsung_diagnostics_off)
                    null -> emptyList()
                }
            },
            debugCapture = PpgRawLogger(context),
            facts = {
                listOf(
                    "samsungPlatform" to SamsungHealthPlatform.isInstalled(context),
                    "samsungPlatformVersion" to SamsungHealthPlatform.versionCode(context),
                    "samsungHrRaw" to hasRawPpg(context),
                    "samsungBedtimeSetting" to SamsungBedtimeSetting.isPresent(context),
                    "samsungDiagnosticsSetting" to (SamsungDiagnostics.consentOn(context.contentResolver) != null),
                )
            },
        )
    }

    private fun choices(access: () -> SamsungPlatformAccess) = SourceChoices(
        heartRate = listOf(
            SourceChoice(MeasurementSource.RAW_SENSOR, R.string.settings_heart_rate_source_sensor),
            SourceChoice(MeasurementSource.SAMSUNG_PLATFORM, R.string.settings_heart_rate_source_samsung),
        ),
        hrv = listOf(
            SourceChoice(MeasurementSource.RAW_SENSOR, R.string.status_hrv_source_ppg),
            SourceChoice(MeasurementSource.SAMSUNG_PLATFORM, R.string.status_hrv_source_samsung),
            SourceChoice(MeasurementSource.SAMSUNG_PPG, R.string.status_hrv_source_samsung_ppg, SamsungPermissions.additionalHealthData),
        ),
        note = R.string.status_hrv_source_samsung_note,
        refused = flow { emitAll(access().refused) },
        refusedNote = R.string.settings_samsung_not_permitted,
    )

    private fun hasRawPpg(context: Context): Boolean =
        (context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager)?.getSensorList(Sensor.TYPE_ALL).orEmpty()
            .any { it.stringType == PpgRawLogger.SENSOR_TYPE }

    /** With the screen on the platform hands its points over soon; past this a spot HRV uses those in hand. */
    private const val SPOT_BATCH_WAIT_MILLIS = 20_000L
}
