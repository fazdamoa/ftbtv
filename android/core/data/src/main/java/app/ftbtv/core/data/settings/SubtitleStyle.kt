package app.ftbtv.core.data.settings

/*
 * How text subtitles (SRT/ASS/WebVTT/side-loaded) are drawn. Bitmap subtitles (PGS/VobSub) are images and can't be
 * restyled. The mapping to Media3's CaptionStyleCompat lives in :core:ui (SubtitleStyles).
 */

enum class SubtitleSize(val label: String) { Small("Small"), Medium("Medium"), Large("Large"), ExtraLarge("Extra large") }

enum class SubtitleColor(val label: String) { White("White"), Yellow("Yellow"), LightGrey("Light grey") }

enum class SubtitleBackground(val label: String) { None("None"), SemiTransparent("Semi-transparent"), Black("Black") }

enum class SubtitleEdge(val label: String) { Outline("Outline"), DropShadow("Drop shadow"), None("None") }

/** How far subtitles sit above the bottom of the picture. */
enum class SubtitlePosition(val label: String) { Low("Low"), Normal("Normal"), High("High") }

/** Default: white text with a black outline, no background box, medium size, normal position, regular weight. */
data class SubtitleStyle(
    val size: SubtitleSize = SubtitleSize.Medium,
    val color: SubtitleColor = SubtitleColor.White,
    val background: SubtitleBackground = SubtitleBackground.None,
    val edge: SubtitleEdge = SubtitleEdge.Outline,
    val position: SubtitlePosition = SubtitlePosition.Normal,
    val bold: Boolean = false,
) {
    /** "Medium · White · Outline" for a settings row. */
    val summary: String
        get() = listOfNotNull(
            size.label, color.label,
            if (background == SubtitleBackground.None) edge.label.takeIf { edge != SubtitleEdge.None } ?: "No edge" else "${background.label} box",
            if (bold) "Bold" else null,
        ).joinToString(" · ")
}

/** Parses a stored enum name, falling back to [default] for unknown/missing values. */
internal inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
    name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: default
