package app.ftbtv.core.player

import android.app.Activity
import android.view.Display
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import kotlin.math.abs
import kotlin.math.roundToInt

/** A display mode, decoupled from [Display.Mode] so the choice is unit-testable. */
data class DisplayModeInfo(val id: Int, val width: Int, val height: Int, val refreshRate: Float)

object DisplayModePicker {
    /**
     * The mode to switch to for video at [fps], or null to stay on [current]. Only modes with the current
     * resolution are considered (no resolution switching). A mode fits when its refresh rate is a whole multiple
     * of the frame rate (23.976 → 23.976/47.95/119.88 Hz; 25 → 50 Hz; 29.97 → 59.94 Hz). Preference: the lowest
     * fitting rate of at least 47 Hz for 25/30 fps content (smoother menus than 25/30 Hz), otherwise the lowest
     * fitting rate (24p films get 24 Hz). If nothing fits exactly, a near fit within 0.1 % per frame is accepted
     * (24 Hz for 23.976 fps) only when the current mode is no fit at all.
     */
    fun pick(modes: List<DisplayModeInfo>, current: DisplayModeInfo, fps: Float): DisplayModeInfo? {
        if (fps !in 10f..121f) return null
        val sameRes = modes.filter { it.width == current.width && it.height == current.height }
        fun multiple(rate: Float, tolerance: Float): Boolean {
            val k = (rate / fps).roundToInt()
            return k >= 1 && abs(rate - k * fps) <= tolerance * k
        }
        val exact = 0.012f // 23.976 vs 23.976025 etc.
        if (multiple(current.refreshRate, exact) && current.refreshRate >= preferredFloor(fps)) return null
        val fits = sameRes.filter { multiple(it.refreshRate, exact) }.sortedBy { it.refreshRate }
        val best = fits.firstOrNull { it.refreshRate >= preferredFloor(fps) } ?: fits.firstOrNull()
        if (best != null) return best.takeIf { it.id != current.id }
        val nearTolerance = fps * 0.001f + exact
        if (multiple(current.refreshRate, nearTolerance)) return null
        val near = sameRes.filter { multiple(it.refreshRate, nearTolerance) }.minByOrNull { it.refreshRate }
        return near?.takeIf { it.id != current.id }
    }

    /** 25/30 fps content prefers 50/60 Hz over 25/30 Hz; 24p prefers 24 Hz. */
    private fun preferredFloor(fps: Float): Float = if (fps in 24.5f..31f) 47f else 0f
}

/**
 * Switches the TV to the video's frame rate while playing (Settings → Match frame rate) and restores the
 * previous preference afterwards. HDMI usually blanks for 1–3 s on a switch.
 */
@OptIn(UnstableApi::class)
class FrameRateMatcher(private val activity: Activity) {
    private var originalPreferred: Int? = null
    private var appliedFps: Float? = null

    /** Frame rate of the selected video track, if the container says (MKV DefaultDuration, MP4 timing). */
    fun selectedFrameRate(player: Player): Float? =
        player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
            .firstNotNullOfOrNull { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it) } }
            ?.frameRate?.takeIf { it != Format.NO_VALUE.toFloat() && it > 0f }

    /** Returns true if it asked the display to switch (the caller may pause briefly). */
    fun match(fps: Float): Boolean {
        if (appliedFps == fps) return false
        val display = display() ?: return false
        val current = display.mode.toInfo()
        val target = DisplayModePicker.pick(display.supportedModes.map { it.toInfo() }, current, fps)
        appliedFps = fps
        if (target == null) return false
        val window = activity.window
        if (originalPreferred == null) originalPreferred = window.attributes.preferredDisplayModeId
        window.attributes = window.attributes.also { it.preferredDisplayModeId = target.id }
        return true
    }

    fun restore() {
        val original = originalPreferred ?: return
        activity.window.attributes = activity.window.attributes.also { it.preferredDisplayModeId = original }
        originalPreferred = null
        appliedFps = null
    }

    @Suppress("DEPRECATION")
    private fun display(): Display? = runCatching { activity.windowManager.defaultDisplay }.getOrNull()

    private fun Display.Mode.toInfo() = DisplayModeInfo(modeId, physicalWidth, physicalHeight, refreshRate)
}
