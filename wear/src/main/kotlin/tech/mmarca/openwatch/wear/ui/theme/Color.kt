package tech.mmarca.openwatch.wear.ui.theme

import androidx.compose.ui.graphics.Color
import tech.mmarca.openwatch.wear.SleepStage

// The same values as OpenVitals' ui/theme/Color.kt, so a metric and a sleep stage
// have one colour on the phone and on the wrist. A colour changed there has to be
// changed here too.

// Primary brand
val Blue80 = Color(0xFF82D2F2)
val BlueGrey80 = Color(0xFFC6C7D0)
val Teal80 = Color(0xFF80D7BE)

/** Metric accent colours, each at 3:1 or more on black and on a card. Data only, never interactive chrome. */
val StepsColor = Color(0xFF3F9A63)
val DistanceColor = Color(0xFF3B7DD8)
val HeartColor = Color(0xFFD2497B)
val VitalsColor = Color(0xFFCB4B43)
val WorkoutColor = Color(0xFF1F999A)
val FloorsColor = Color(0xFFA6861D)
val ActiveCaloriesColor = Color(0xFFDB6936)
val ElevationColor = Color(0xFF6E9440)
val SleepColor = Color(0xFF7364DF)
val WeightColor = Color(0xFFBE7A2C)
val HydrationColor = Color(0xFF2993C5)
val MindfulnessColor = Color(0xFF8A6E9C)
val SkinTemperatureColor = Color(0xFFD98A4E)

/** Heart rate zones 1 to 5, light to hard. Not in the phone app yet. */
val HeartZoneColors = listOf(
    Color(0xFF7FA7C9),
    Color(0xFF3F9A63),
    Color(0xFFD9B23A),
    Color(0xFFDE6C39),
    VitalsColor,
)

/** Sleep stages, as OpenVitals' sleep screen draws them. */
val SleepAwakeColor = Color(0xFFCC6B8D)
val SleepRemColor = Color(0xFF2F97A8)
val SleepLightColor = Color(0xFF638BCC)
val SleepDeepColor = Color(0xFF8E63CE)

/** A sleep stage's color in the charts. */
val SleepStage.color: Color
    get() = when (this) {
        SleepStage.AWAKE -> SleepAwakeColor
        SleepStage.REM -> SleepRemColor
        SleepStage.LIGHT -> SleepLightColor
        SleepStage.DEEP -> SleepDeepColor
    }

// Surface variants
val SurfaceDark = Color(0xFF1A1C1E)
val SurfaceContainerDark = Color(0xFF2B2D30)

object Emphasis {
    const val subtle = 0.22f
    const val disabled = 0.38f
    const val fill = 0.55f
}
