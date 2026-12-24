package tech.mmarca.openwatch.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The contrast the theme promises, measured, so a colour changed here cannot lose it unseen. */
class ThemeContrastTest {

    @Test
    fun `an accent clears 3 to 1 on the page and on a card`() {
        forEachScheme { name, scheme ->
            Accents.forEach { (accent, color) ->
                assertContrast("$name $accent on the page", color, scheme.surface, GraphicFloor)
                assertContrast("$name $accent on a card", color, scheme.surfaceContainer, GraphicFloor)
            }
        }
    }

    @Test
    fun `text clears 4_5 to 1 on the page and on a card`() {
        forEachScheme { name, scheme ->
            listOf(scheme.surface, scheme.surfaceContainer).forEach { surface ->
                assertContrast("$name onSurface", scheme.onSurface, surface, TextFloor)
                assertContrast("$name onSurfaceVariant", scheme.onSurfaceVariant, surface, TextFloor)
                assertContrast("$name primary", scheme.primary, surface, TextFloor)
            }
        }
    }

    /** A role left out of a scheme falls back to Material's purple-grey, and nothing says so. */
    @Test
    fun `a snackbar inverts the scheme's own text and page`() {
        forEachScheme { name, scheme ->
            assertEquals("$name inverseSurface", scheme.onSurface, scheme.inverseSurface)
            assertContrast("$name text on a snackbar", scheme.inverseOnSurface, scheme.inverseSurface, TextFloor)
            assertContrast("$name action on a snackbar", scheme.inversePrimary, scheme.inverseSurface, TextFloor)
        }
    }

    private fun forEachScheme(check: (String, ColorScheme) -> Unit) {
        check("light", LightColorScheme)
        check("dark", DarkColorScheme)
    }

    private fun assertContrast(what: String, a: Color, b: Color, floor: Float) {
        val ratio = (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)
        assertTrue("$what is $ratio to 1, floor $floor", ratio >= floor)
    }

    private companion object {
        const val GraphicFloor = 3f
        const val TextFloor = 4.5f

        val Accents = mapOf(
            "steps" to StepsColor,
            "distance" to DistanceColor,
            "sleep" to SleepColor,
            "floors" to FloorsColor,
            "cycle" to CycleColor,
        )
    }
}
