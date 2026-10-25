package de.inventur.app

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Excel-Leser (SAX): gemeinsame Texte, Formatierungs-Läufe, Präfixe, mehrere Blätter. */
class XlsxReaderTest {
    private fun zip(vararg files: Pair<String, String>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z -> for ((n, c) in files) { z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray()); z.closeEntry() } }
        return bos.toByteArray()
    }

    @Test fun sharedStringsWithRunsButWithoutPhonetics() {
        val sst = """<?xml version="1.0" encoding="UTF-8"?><sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
            <si><t>Artikelnummer</t></si>
            <si><r><rPr><b/></rPr><t>FRITZ!</t></r><r><t xml:space="preserve">Box 7590</t></r></si>
            <si><t>Lager</t><rPh><t>LAGA</t></rPh></si>
            <si><t>Größe &amp; „Maß“</t></si></sst>"""
        assertEquals(listOf("Artikelnummer", "FRITZ!Box 7590", "Lager", "Größe & „Maß“"), Xlsx.sharedStrings(sst.toByteArray()))
    }

    @Test fun firstSheetFromWorkbookPrefixedTagsAndGaps() {
        val wb = """<workbook xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>
            <sheet name="Bestand" sheetId="2" r:id="rId7"/><sheet name="Alt" sheetId="1" r:id="rId1"/></sheets></workbook>"""
        val rels = """<Relationships><Relationship Id="rId1" Target="worksheets/sheet1.xml"/>
            <Relationship Id="rId7" Target="worksheets/sheet2.xml"/></Relationships>"""
        val sst = """<sst><si><t>Artikelnummer</t></si><si><t>Artikel</t></si><si><t>Bestand</t></si><si><t>Box</t></si></sst>"""
        val old = """<worksheet><sheetData><row><c><v>falsches Blatt</v></c></row></sheetData></worksheet>"""
        // Blatt mit Präfix „x:“, Lücke in Spalte B und Zellen ohne r-Angabe
        val sheet = """<x:worksheet xmlns:x="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><x:sheetData>
            <x:row r="1"><x:c r="A1" t="s"><x:v>0</x:v></x:c><x:c r="B1" t="s"><x:v>1</x:v></x:c><x:c r="C1" t="s"><x:v>2</x:v></x:c></x:row>
            <x:row r="2"><x:c r="A2" t="inlineStr"><x:is><x:r><x:t>TST</x:t></x:r><x:r><x:t>1</x:t></x:r></x:is></x:c><x:c r="C2"><x:v>12</x:v></x:c></x:row>
            <x:row r="3"><x:c t="str"><x:v>TST2</x:v></x:c><x:c t="s"><x:v>3</x:v></x:c><x:c><x:v>2.5</x:v></x:c></x:row>
            </x:sheetData></x:worksheet>"""
        val bytes = zip(
            "xl/worksheets/sheet1.xml" to old, "xl/worksheets/sheet2.xml" to sheet,
            "xl/workbook.xml" to wb, "xl/_rels/workbook.xml.rels" to rels, "xl/sharedStrings.xml" to sst,
        )
        val rows = Xlsx.firstSheet(bytes)
        assertEquals(listOf("Artikelnummer", "Artikel", "Bestand"), rows[0])
        assertEquals(listOf("TST1", "", "12"), rows[1])
        assertEquals(listOf("TST2", "Box", "2,5"), rows[2])
        val r = Importer.read(bytes)
        assertEquals(12, r.articles.first { it.sku == "TST1" }.soll)
        assertEquals("TST1", r.articles.first { it.sku == "TST1" }.name)   // leere Bezeichnung → Artikelnummer
        assertEquals(3, r.articles.first { it.sku == "TST2" }.soll)         // 2,5 gerundet
    }
}
