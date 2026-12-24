package tech.mmarca.openwatch.wear.ui.theme

import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.wear.MetricTile
import tech.mmarca.openwatch.wear.SleepStage

/** A colour that means something is visible on black and on a card. */
class WearColorContrastTest {

    @Test
    fun `sleep stages, heart rate zones and metrics clear 3 to 1`() {
        val colors = SleepStage.entries.map { "sleep ${it.name}" to it.color } +
            HeartZoneColors.mapIndexed { index, color -> "zone ${index + 1}" to color } +
            MetricTile.entries.map { "metric ${it.name}" to it.accentColor }
        val surfaces = listOf(WearColorScheme.background, WearColorScheme.surfaceContainer)

        for ((name, color) in colors) {
            for (surface in surfaces) {
                val ratio = (color.luminance() + 0.05f) / (surface.luminance() + 0.05f)
                assertTrue("$name is $ratio to 1 on $surface", ratio >= 3f)
            }
        }
    }
}
