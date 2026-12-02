package app.shiori.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The palette lives in [Sumi]; the reader's CSS and the Android resources repeat it, and must not drift. */
class TokensTest {
    private fun file(path: String) = File(path).takeIf { it.exists() } ?: File("app/$path")

    private fun hex(argb: Int) = "#%06X".format(argb and 0xFFFFFF)

    /** Declarations of the first `selector { ... }` block, name to value. */
    private fun block(css: String, selector: String): Map<String, String> {
        val start = css.indexOf("$selector {")
        assertTrue("no $selector block", start >= 0)
        val body = css.substring(css.indexOf('{', start) + 1, css.indexOf("\n}", start))
        return Regex("""--([a-z-]+)\s*:\s*([^;]+);""").findAll(body).associate { it.groupValues[1] to it.groupValues[2].trim() }
    }

    private fun roles(p: SumiPalette) = mapOf(
        "surface" to p.surface, "on-surface" to p.onSurface, "on-surface-variant" to p.onSurfaceVariant,
        "surface-container-low" to p.surfaceContainerLow, "surface-container" to p.surfaceContainer,
        "surface-container-high" to p.surfaceContainerHigh, "surface-container-highest" to p.surfaceContainerHighest,
        "outline" to p.outline, "outline-variant" to p.outlineVariant,
        "primary" to p.primary, "on-primary" to p.onPrimary,
        "primary-container" to p.primaryContainer, "on-primary-container" to p.onPrimaryContainer,
        "secondary-container" to p.secondaryContainer, "on-secondary-container" to p.onSecondaryContainer,
        "inverse-surface" to p.inverseSurface, "inverse-on-surface" to p.inverseOnSurface, "scrim" to p.scrim,
    )

    private fun checkCss(selector: String, p: SumiPalette, hlAlpha: String) {
        val css = file("src/main/assets/reader/reader.css").readText()
        val vars = block(css, selector)
        for ((name, color) in roles(p)) {
            val v = vars[name] ?: throw AssertionError("$selector lacks --$name")
            assertEquals("$selector --$name", hex(color), v.uppercase())
        }
        val hl = vars["hl"] ?: throw AssertionError("$selector lacks --hl")
        val rgb = Regex("""rgba\((\d+),\s*(\d+),\s*(\d+),\s*([\d.]+)\)""").matchEntire(hl) ?: throw AssertionError("--hl is $hl")
        val (r, g, b, a) = rgb.destructured
        assertEquals("$selector --hl colour", hex(p.primary), "#%02X%02X%02X".format(r.toInt(), g.toInt(), b.toInt()))
        assertEquals("$selector --hl alpha", hlAlpha.toDouble(), a.toDouble(), 0.001)
    }

    @Test fun readerCssDarkMatchesPalette() = checkCss(":root", Sumi.DARK, "0.32")

    @Test fun readerCssLightMatchesPalette() = checkCss("body.light", Sumi.LIGHT, "0.22")

    private fun surfaceColor(path: String): String {
        val xml = file(path).readText()
        return Regex("""<color name="sumi_surface">(#[0-9A-Fa-f]{6})</color>""").find(xml)?.groupValues?.get(1)?.uppercase()
            ?: throw AssertionError("no sumi_surface in $path")
    }

    @Test fun androidColorResourcesMatchPalette() {
        assertEquals(hex(Sumi.LIGHT.surface), surfaceColor("src/main/res/values/colors.xml"))
        assertEquals(hex(Sumi.DARK.surface), surfaceColor("src/main/res/values-night/colors.xml"))
    }
}
