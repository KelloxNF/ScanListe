package de.scanliste.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Multidata-QR-Code mit beliebiger Spaltenzahl und Prüfmodus. */
class MultiQrCheckTest {

    private fun list(n: Int, genexis: Boolean = true) =
        ScanList("t", "Test", MutableList(n) { "Spalte ${it + 1}" }, withTimestamp = false, genexis = genexis)

    @Test fun threeColumnsFillWholeRows() {
        val l = list(3)
        val r = l.addGroups(listOf("A1", "B1", "C1", "A2", "B2", "C2"))
        assertEquals(GroupResult.Added(0, 2, 0), r)
        assertEquals(listOf("A1", "B1", "C1"), l.rows[0].cells)
        assertEquals(listOf("A2", "B2", "C2"), l.rows[1].cells)
    }

    @Test fun countNotDivisibleIsRejected() {
        val l = list(3)
        val r = l.addGroups(listOf("A1", "B1", "C1", "A2"))
        assertTrue(r is GroupResult.Rejected && r.message.contains("nicht durch 3 teilbar"))
        assertTrue(l.rows.isEmpty())
    }

    @Test fun oneColumnTakesEveryValueAsRow() {
        val l = list(1)
        assertEquals(GroupResult.Added(0, 3, 0), l.addGroups(listOf("X1", "X2", "X3")))
        assertEquals(GroupResult.Added(3, 1, 0), l.addGroups(listOf("X4")))
        assertEquals(4, l.rows.size)
    }

    @Test fun duplicateCheckStaysOn() {
        val l = list(3)
        l.addGroups(listOf("A1", "B1", "C1"))
        // gleiche Zeile nochmal: übersprungen, nicht doppelt
        assertEquals(GroupResult.Added(1, 0, 1), l.addGroups(listOf("A1", "B1", "C1")))
        // Teil einer anderen Zeile: abgelehnt
        assertTrue(l.addGroups(listOf("A1", "B9", "C9")) is GroupResult.Rejected)
        assertEquals(1, l.rows.size)
    }

    @Test fun formatPerColumnIsApplied() {
        val l = list(2)
        l.rules[0] = ColumnRule(listOf("GNXS"))
        assertTrue(l.addGroups(listOf("XYZ1", "Z.1")) is GroupResult.Rejected)
        assertTrue(l.addGroups(listOf("GNXS1", "Z.1")) is GroupResult.Added)
    }

    @Test fun checkModeMarksRowsWithoutAdding() {
        val l = list(2)
        l.addGroups(listOf("A1", "B1", "A2", "B2", "A3", "B3"))
        l.checkMode = true

        val r1 = l.check(listOf("B2"))                 // Einzelwert aus Spalte 2
        assertEquals(listOf("B2" to 1), r1.found)
        assertEquals(1, l.checkedRows())

        val r2 = l.check(listOf("A1", "B1", "NEU"))    // Multidata-QR-Code mit unbekanntem Wert
        assertEquals(listOf("A1" to 0, "B1" to 0), r2.found)
        assertEquals(listOf("NEU"), r2.unknown)
        assertEquals(2, l.checkedRows())
        assertEquals(3, l.rows.size)                   // nichts eingetragen

        val r3 = l.check(listOf("B2"))
        assertEquals(listOf("B2"), r3.again)
        assertEquals(listOf(2), l.uncheckedRows())
        assertTrue(l.isRowChecked(l.rows[0]))
        assertFalse(l.isRowChecked(l.rows[2]))

        l.uncheck(listOf("A1", "B1"))
        assertEquals(listOf(0, 2), l.uncheckedRows())
        l.resetCheck()
        assertEquals(0, l.checkedRows())
    }

    @Test fun removingRowForgetsCheck() {
        val l = list(1)
        l.addGroups(listOf("A", "B"))
        l.check(listOf("B"))
        l.undoLast()
        assertTrue(l.checked.isEmpty())
    }

    @Test fun checkStateSurvivesSaving() {
        val l = list(2)
        l.addGroups(listOf("A1", "B1", "A2", "B2"))
        l.checkMode = true
        l.check(listOf("A2"))
        val r = ListStore.fromJson(ListStore.toJson(l))
        assertTrue(r.checkMode)
        assertEquals(setOf("A2"), r.checked.toSet())
        assertEquals(1, r.checkedRows())

        val plain = ListStore.fromJson(ListStore.toJson(list(2)))
        assertFalse(plain.checkMode)
        assertTrue(plain.checked.isEmpty())
    }
}
