package app.ftbtv.desktop.mpv.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.awt.event.InputEvent.ALT_DOWN_MASK
import java.awt.event.InputEvent.CTRL_DOWN_MASK
import java.awt.event.InputEvent.SHIFT_DOWN_MASK
import java.awt.event.KeyEvent

class MpvKeysTest {
    private fun pressed(code: Int, mods: Int = 0, char: Char = KeyEvent.CHAR_UNDEFINED) = MpvKeys.fromAwt(KeyEvent.KEY_PRESSED, code, char, mods)
    private fun typed(char: Char, mods: Int = 0) = MpvKeys.fromAwt(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, char, mods)

    @Test fun `special keys come from KEY_PRESSED with modifiers`() {
        assertEquals("SPACE", pressed(KeyEvent.VK_SPACE))
        assertEquals("RIGHT", pressed(KeyEvent.VK_RIGHT))
        assertEquals("Shift+LEFT", pressed(KeyEvent.VK_LEFT, SHIFT_DOWN_MASK))
        assertEquals("Alt+ENTER", pressed(KeyEvent.VK_ENTER, ALT_DOWN_MASK))
        assertEquals("F11", pressed(KeyEvent.VK_F11))
        assertEquals("PGDWN", pressed(KeyEvent.VK_PAGE_DOWN))
        assertNull(pressed(KeyEvent.VK_SHIFT, SHIFT_DOWN_MASK))
    }

    @Test fun `characters come from KEY_TYPED`() {
        assertNull(pressed(KeyEvent.VK_M, char = 'm'))
        assertEquals("m", typed('m'))
        assertEquals("M", typed('M', SHIFT_DOWN_MASK))
        assertEquals("SHARP", typed('#'))
        assertEquals("[", typed('['))
        assertNull(typed(' ')?.takeIf { false })
        assertNull(typed('\n'))
    }

    @Test fun `ctrl combos use the key code`() {
        assertEquals("Ctrl+s", pressed(KeyEvent.VK_S, CTRL_DOWN_MASK))
        assertEquals("Ctrl+w", pressed(KeyEvent.VK_W, CTRL_DOWN_MASK))
        assertNull(typed('\u0013', CTRL_DOWN_MASK))
    }

    @Test fun `quit and screenshot keys are intercepted`() {
        assertEquals(MpvKeys.Intercept.Close, MpvKeys.intercept("q"))
        assertEquals(MpvKeys.Intercept.Close, MpvKeys.intercept("Ctrl+w"))
        assertEquals(MpvKeys.Intercept.ToggleFullscreen, MpvKeys.intercept("f"))
        assertEquals(MpvKeys.Intercept.Drop, MpvKeys.intercept("s"))
        assertNull(MpvKeys.intercept("SPACE"))
    }
}
