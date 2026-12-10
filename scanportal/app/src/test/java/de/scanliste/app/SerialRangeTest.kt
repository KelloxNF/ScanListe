package de.scanliste.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Von–bis-Erfassung: Nummern zwischen zwei Seriennummern. */
class SerialRangeTest {

    private fun ok(a: String, b: String) = (SerialRange.expand(a, b) as SerialRange.Result.Ok).values
    private fun err(a: String, b: String) = (SerialRange.expand(a, b) as SerialRange.Result.Error).message

    @Test fun countsTrailingDigitsWithLeadingZeros() {
        val v = ok("GNXS05DFA001", "GNXS05DFA115")
        assertEquals(115, v.size)
        assertEquals("GNXS05DFA001", v.first())
        assertEquals("GNXS05DFA002", v[1])
        assertEquals("GNXS05DFA099", v[98])
        assertEquals("GNXS05DFA115", v.last())
    }

    @Test fun reverseOrderStillAscending() {
        assertEquals(listOf("A08", "A09", "A10"), ok("A10", "A08"))
    }

    @Test fun sameNumberIsOneValue() {
        assertEquals(listOf("SN0042"), ok("SN0042", "SN0042"))
    }

    @Test fun differentLengthWithoutLeadingZeros() {
        assertEquals(listOf("AB9", "AB10", "AB11"), ok("AB9", "AB11"))
        assertTrue(err("AB09", "AB100").startsWith("Stellenzahl"))
    }

    @Test fun longNumbersAndPunctuation() {
        assertEquals(listOf("Z.0225460516", "Z.0225460517"), ok("Z.0225460516", "Z.0225460517"))
        assertEquals(3, ok("1234567890123456789001", "1234567890123456789003").size)
    }

    @Test fun rejectsMismatchesAndHugeRanges() {
        assertTrue(err("GNXS001", "GNXT005").startsWith("Anfang passt nicht"))
        assertTrue(err("GNXS00A", "GNXS005").contains("endet nicht auf Ziffern"))
        assertTrue(err("X000001", "X900001").startsWith("Bereich zu groß"))
        assertEquals(SerialRange.MAX, ok("X00001", "X0" + SerialRange.MAX.toString().padStart(4, '0')).size)
        assertFalse(SerialRange.hasNumber("ABC"))
        assertTrue(SerialRange.hasNumber(" ABC7 "))
    }

    @Test fun addRangeSkipsExistingAndUndoesAsOne() {
        val l = ScanList("t", "Test", mutableListOf("Seriennummer"), withTimestamp = false)
        l.add("SN005")
        val r = l.addRange(ok("SN001", "SN010"))
        assertEquals(9, r.added)
        assertEquals(1, r.skipped)
        assertEquals(10, l.rows.size)
        assertEquals(Undone.Values(9), l.undoScan(-9))
        assertEquals(listOf("SN005"), l.rows.map { it.cells[0] })
    }

    @Test fun addRangeStopsAtTarget() {
        val l = ScanList("t", "Test", mutableListOf("Seriennummer"), withTimestamp = false, target = 4)
        val r = l.addRange(ok("SN001", "SN010"))
        assertEquals(4, r.added)
        assertEquals(6, r.rejected)
        assertTrue(r.firstProblem!!.startsWith("Zielmenge erreicht"))
    }

    @Test fun rangeModeIsSaved() {
        val l = ScanList("t", "Test", mutableListOf("A"), withTimestamp = false, rangeMode = true)
        assertTrue(ListStore.fromJson(ListStore.toJson(l)).rangeMode)
        assertFalse(ListStore.fromJson(ListStore.toJson(ScanList("u", "U", mutableListOf("A"), withTimestamp = false))).rangeMode)
    }
}
