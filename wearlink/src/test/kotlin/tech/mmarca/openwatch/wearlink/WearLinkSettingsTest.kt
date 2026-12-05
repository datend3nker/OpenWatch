package tech.mmarca.openwatch.wearlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.openwatch.wearlink.WearLinkSettings.Control
import tech.mmarca.openwatch.wearlink.WearLinkSettings.Option
import tech.mmarca.openwatch.wearlink.WearLinkSettings.Setting

class WearLinkSettingsTest {
    private val settings = listOf(
        Setting("hr_day", "Recording", "Power save", "10", Control.Switch("600", "10"), info = "Every 10 minutes. ".repeat(40)),
        Setting("units", "Display", "Units", "metric", Control.Choice(listOf(Option("metric", "Metric"), Option("imperial", "Imperial (°F)")))),
        Setting("goal_steps", "Goals", "Steps", "0", Control.Number(100, 100_000, Option("0", "No goal")), note = "Allow on the watch"),
    )

    @Test
    fun `the settings come back as they were sent, each line within the link's limit`() {
        val lines = WearLinkSettings.lines(settings)
        assertTrue(lines.all { it.toByteArray(Charsets.UTF_8).size <= WearLinkProtocol.MAX_LINE_LENGTH })
        assertEquals(settings, WearLinkSettings.parse(lines.dropLast(1)))
    }

    @Test
    fun `a kind or attribute this side does not know is skipped, the rest kept`() {
        val lines = WearLinkSettings.lines(settings).dropLast(1) + listOf(
            "SETS later K slider",
            "SETS later T TGF0ZXI",
            "SETS later V 1",
            "SETS units X anything",
            "SETS bad V",
        )
        assertEquals(settings, WearLinkSettings.parse(lines))
    }

    @Test
    fun `GET_SETS travels over the link`() {
        val request = WearLinkProtocol.Request.GetSettings
        assertEquals(request, WearLinkProtocol.parseRequest(WearLinkProtocol.formatRequest(request)))
    }
}
