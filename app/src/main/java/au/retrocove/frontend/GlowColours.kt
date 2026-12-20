package au.retrocove.frontend

import android.content.Context
import android.graphics.Color

/**
 * Ember's own background and accent colours, chosen in General settings as Winhanced's are: a background from a
 * set of plain and blended colours, and an accent from the same 48 colours Windows offers. Until one is chosen,
 * the theme's own colours stand (Winhanced's default: pale grey with a blue accent).
 */
internal object GlowColours {
    const val BACKGROUND_KEY = "glowBackground"
    const val ACCENT_KEY = "glowAccent"

    /** A background: one colour, or two blended corner to corner. */
    class Swatch(val name: String, val first: Int, val second: Int = first) {
        val blended get() = first != second
    }

    private fun rgb(hex: Long) = (0xFF000000 or hex).toInt()

    val backgrounds = listOf(
        Swatch("Silver", rgb(0xd9d9d9)), Swatch("Blush", rgb(0xf8bbd0)), Swatch("Lavender", rgb(0xcfc8f5)),
        Swatch("Sky", rgb(0xb3d9f2)), Swatch("Mint", rgb(0xbde8d2)), Swatch("Pastel", rgb(0xf6cfe2), rgb(0xc6e2f5)),
        Swatch("Charcoal", rgb(0x202020)), Swatch("Navy", rgb(0x14213d)),
        Swatch("Teal", rgb(0x0b6e6e)), Swatch("Forest", rgb(0x0e4429)), Swatch("Violet", rgb(0x560591)),
        Swatch("Wine", rgb(0x7a0a24)), Swatch("Tangerine", rgb(0xe04e0b)), Swatch("Gold", rgb(0xdda300)),
        Swatch("Aurora", rgb(0x5432a7), rgb(0x0b8a90)), Swatch("Sunset", rgb(0xa3146b), rgb(0xe4550d)))

    val accents: List<Pair<String, Int>> = listOf(
        "Gold" to 0xffb900, "Orange" to 0xff8c00, "Bright Orange" to 0xf7630c, "Dark Orange" to 0xca5010,
        "Rust" to 0xda3b01, "Pale Red" to 0xef6950, "Red" to 0xd13438, "Bright Red" to 0xff4343,
        "Rose" to 0xe74856, "Crimson" to 0xe81123, "Raspberry" to 0xea005e, "Dark Raspberry" to 0xc30052,
        "Pink" to 0xe3008c, "Plum" to 0xbf0077, "Orchid" to 0xc239b3, "Purple" to 0x9a0089,
        "Blue" to 0x0078d7, "Dark Blue" to 0x0063b1, "Periwinkle" to 0x8e8cd8, "Indigo" to 0x6b69d6,
        "Lilac" to 0x8764b8, "Violet" to 0x744da9, "Magenta" to 0xb146c2, "Dark Purple" to 0x881798,
        "Ocean" to 0x0099bc, "Steel Blue" to 0x2d7d9a, "Turquoise" to 0x00b7c3, "Dark Teal" to 0x038387,
        "Sea Green" to 0x00b294, "Pine" to 0x018574, "Green" to 0x00cc6a, "Dark Green" to 0x10893e,
        "Taupe" to 0x7a7574, "Stone" to 0x5d5a58, "Slate Blue" to 0x68768a, "Slate" to 0x515c6b,
        "Sage" to 0x567c73, "Dark Sage" to 0x486860, "Moss" to 0x498205, "Grass" to 0x107c10,
        "Grey" to 0x767676, "Charcoal" to 0x4c4a48, "Storm" to 0x69797e, "Dark Storm" to 0x4a5459,
        "Olive Grey" to 0x647c64, "Dark Olive" to 0x525e54, "Bronze" to 0x847545, "Driftwood" to 0x7e735f
    ).map { (name, hex) -> name to rgb(hex.toLong()) }

    fun background(context: Context) = backgrounds.getOrNull(UserDataStore.int(context, BACKGROUND_KEY, -1))
    fun accent(context: Context) = accents.getOrNull(UserDataStore.int(context, ACCENT_KEY, -1))

    /** What the setting shows: the theme's own colours, or the ones chosen. */
    fun summary(context: Context): String {
        val background = background(context); val accent = accent(context)
        if (background == null && accent == null) return "Theme defaults"
        return listOf("Custom", background?.name ?: "Default", accent?.first ?: "Default accent").joinToString(" · ")
    }

    fun choose(context: Context, background: Int?, accent: Int?) {
        UserDataStore.put(context, "settings", BACKGROUND_KEY, background)
        UserDataStore.put(context, "settings", ACCENT_KEY, accent)
        OrbitThemes.recolour(context)
    }

    /** A glow theme in the chosen colours; any other theme, or one with none chosen, as it is. */
    fun dress(context: Context, theme: OrbitThemes.Theme): OrbitThemes.Theme {
        if (!DeckStyle.glow(theme)) return theme
        val background = runCatching { background(context) }.getOrNull()
        val accent = runCatching { accent(context) }.getOrNull()
        if (background == null && accent == null) return theme
        var dressed = theme
        if (background != null) {
            val light = Color.luminance(background.first) > 0.5f
            dressed = dressed.copy(background = background.first,
                // The second colour of a blend glows from the lower corner; a plain colour glows a little lighter.
                surface = if (background.blended) background.second else lift(background.first, if (light) 0.25f else 0.18f),
                text = if (light) Color.rgb(27, 27, 27) else Color.WHITE,
                muted = if (light) Color.rgb(95, 102, 112) else Color.rgb(185, 190, 198))
        }
        if (accent != null) dressed = dressed.copy(accent = accent.second)
        return dressed
    }

    /** [color] moved [amount] of the way towards white. */
    private fun lift(color: Int, amount: Float) = Color.rgb(
        (Color.red(color) + (255 - Color.red(color)) * amount).toInt(),
        (Color.green(color) + (255 - Color.green(color)) * amount).toInt(),
        (Color.blue(color) + (255 - Color.blue(color)) * amount).toInt())
}
