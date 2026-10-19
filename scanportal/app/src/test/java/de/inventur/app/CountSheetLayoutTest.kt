package de.inventur.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Zählliste: Hochformat, solange die Bereiche passen – sonst automatisch quer. */
class CountSheetLayoutTest {
    @Test fun portraitUntilTooManyZones() {
        assertTrue(Documents.countSheetFitsPortrait(3, recount = false))
        assertTrue(Documents.countSheetFitsPortrait(7, recount = false))
        assertFalse(Documents.countSheetFitsPortrait(8, recount = false))
        assertTrue(Documents.countSheetFitsPortrait(6, recount = true))
        assertFalse(Documents.countSheetFitsPortrait(7, recount = true))
    }
}
