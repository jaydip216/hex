package ly.anoma.hex.overlay

import ly.anoma.hex.speech.SpeechPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FloatingDictationTest {
    @Test fun splicesIntoEmptyAndHintFieldsWithoutExtraSpaces() {
        assertEquals(
            FloatingTextInserter.SplicedText("Hello world", 11),
            FloatingTextInserter.splice("", showingHintText = false, 0, 0, "Hello world"),
        )
        assertEquals(
            FloatingTextInserter.SplicedText("Hello world", 11),
            FloatingTextInserter.splice("Search...", showingHintText = true, 0, 9, "Hello world"),
        )
    }

    @Test fun appendsWithSingleSpaceWhenSelectionIsMissingOrAtEnd() {
        assertEquals(
            FloatingTextInserter.SplicedText("First sentence. Second.", 23),
            FloatingTextInserter.splice("First sentence.", false, -1, -1, "Second."),
        )
        assertEquals(
            FloatingTextInserter.SplicedText("First sentence. Second.", 23),
            FloatingTextInserter.splice("First sentence. ", false, 16, 16, "Second."),
        )
    }

    @Test fun splicesInMiddleAndReplacesSelection() {
        assertEquals(
            FloatingTextInserter.SplicedText("Hello brave world", 11),
            FloatingTextInserter.splice("Hello world", false, 5, 5, "brave"),
        )
        assertEquals(
            FloatingTextInserter.SplicedText("Hello universe!", 14),
            FloatingTextInserter.splice("Hello world!", false, 6, 11, "universe"),
        )
    }

    @Test fun respectsOpeningAndClosingPunctuationWithoutExtraSpaces() {
        assertEquals(
            FloatingTextInserter.SplicedText("(hello)", 6),
            FloatingTextInserter.splice("()", false, 1, 1, "hello"),
        )
        assertEquals(
            FloatingTextInserter.SplicedText("Hello, world", 6),
            FloatingTextInserter.splice("Hello world", false, 5, 5, ","),
        )
    }

    @Test fun overlayShowsOnlyWhenKeyboardOrEditableNonPasswordFieldIsActive() {
        // Lab off: never shown.
        assertFalse(
            FloatingDictation.shouldShowOverlay(
                labEnabled = false,
                hexImeVisible = false,
                imeWindowVisible = true,
                hasEditableFocus = true,
                isPasswordFocused = false,
                phase = SpeechPhase.Idle,
            ),
        )
        // Hex keyboard visible: hidden so we don't show two Hex buttons.
        assertFalse(
            FloatingDictation.shouldShowOverlay(
                labEnabled = true,
                hexImeVisible = true,
                imeWindowVisible = true,
                hasEditableFocus = true,
                isPasswordFocused = false,
                phase = SpeechPhase.Idle,
            ),
        )
        // Password field focused: hidden.
        assertFalse(
            FloatingDictation.shouldShowOverlay(
                labEnabled = true,
                hexImeVisible = false,
                imeWindowVisible = true,
                hasEditableFocus = true,
                isPasswordFocused = true,
                phase = SpeechPhase.Idle,
            ),
        )
        // Another keyboard visible: shown.
        assertTrue(
            FloatingDictation.shouldShowOverlay(
                labEnabled = true,
                hexImeVisible = false,
                imeWindowVisible = true,
                hasEditableFocus = false,
                isPasswordFocused = false,
                phase = SpeechPhase.Idle,
            ),
        )
        // Editable field focused (e.g. hardware keyboard or before IME opens): shown.
        assertTrue(
            FloatingDictation.shouldShowOverlay(
                labEnabled = true,
                hexImeVisible = false,
                imeWindowVisible = false,
                hasEditableFocus = true,
                isPasswordFocused = false,
                phase = SpeechPhase.Idle,
            ),
        )
        // Dictation in flight stays visible even if focus/keyboard flickers.
        assertTrue(
            FloatingDictation.shouldShowOverlay(
                labEnabled = true,
                hexImeVisible = false,
                imeWindowVisible = false,
                hasEditableFocus = false,
                isPasswordFocused = false,
                phase = SpeechPhase.Listening,
            ),
        )
    }
}
