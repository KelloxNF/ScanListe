package de.lager.app

import de.scanliste.app.PackCode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Mail-Text und Verlauf des Bereichs „Lager“. */
class LagerTest {

    @Test fun plainQrBecomesSubjectAndBody() {
        val e = Einlagerung("PAL-000123", "A-03-2", 0)
        assertEquals("Einlagerung: PAL-000123 → Platz A-03-2", LagerMail.subject(e))
        val b = LagerMail.body(e)
        assertTrue(b.contains("Palette: PAL-000123"))
        assertTrue(b.contains("Lagerplatz: A-03-2"))
        assertFalse(b.contains("Inhalt"))
    }

    @Test fun multiLineQrListsAllValues() {
        val e = Einlagerung("GNXS01\nGNXS02\nGNXS03", "B-1", 0)
        assertEquals("GNXS01 (+2)", LagerMail.label(e.pallet))
        val b = LagerMail.body(e)
        assertTrue(b.contains("Inhalt des QR-Codes:\nGNXS01\nGNXS02\nGNXS03"))
    }

    @Test fun packListCodeShowsNameAndDevices() {
        val code = PackCode.encode("Palette 3", listOf(listOf("GNXS01", "Z.01"), listOf("GNXS02", "Z.02"))).first()
        val e = Einlagerung(code, "C-7", 0)
        assertEquals("Palette 3", LagerMail.label(code))
        assertEquals("Einlagerung: Palette 3 → Platz C-7", LagerMail.subject(e))
        val b = LagerMail.body(e)
        assertTrue(b.contains("Inhalt laut Packliste (2 Geräte):"))
        assertTrue(b.contains("1. GNXS01 · Z.01"))
        assertTrue(b.contains("2. GNXS02 · Z.02"))
    }

    @Test fun historyRoundTripAndPlaces() {
        val list = listOf(Einlagerung("P2", "A-1", 2), Einlagerung("P1", "A-1", 1), Einlagerung("P0", "B-2", 0))
        assertEquals(list, LagerStore.fromJson(LagerStore.toJson(list)))
        assertEquals(listOf("A-1", "B-2"), LagerStore.recentPlaces(list))
        assertTrue(LagerStore.fromJson("kaputt").isEmpty())
        assertTrue(LagerStore.csv(list).startsWith("Zeit;Palette;Lagerplatz"))
    }

    @Test fun emailCheck() {
        assertTrue(LagerStore.validEmail("lager@firma.de"))
        assertTrue(LagerStore.validEmail("  a.b-c@sub.firma.de "))
        assertFalse(LagerStore.validEmail(""))
        assertFalse(LagerStore.validEmail("lager@firma"))
        assertFalse(LagerStore.validEmail("lager firma.de"))
    }
}
