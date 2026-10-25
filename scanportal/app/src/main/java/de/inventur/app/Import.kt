package de.inventur.app

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParser
import javax.xml.parsers.SAXParserFactory
import kotlin.math.roundToInt

/** Ergebnis des Imports: die Artikel und ein Hinweistext für den Benutzer. */
data class ImportResult(val articles: List<Article>, val info: String)

/**
 * Liest den Systembestand aus einer Excel-Datei (.xlsx) oder CSV-Datei.
 * Erwartete Spalten (Kopfzeile, Reihenfolge egal): Artikelnummer, Artikel, Bestand, Bestand in Technik.
 * Ohne erkennbare Kopfzeile gilt: Spalte A = Artikelnummer, B = Artikel, C = Bestand, D = Technik.
 */
object Importer {

    fun read(bytes: ByteArray): ImportResult = toArticles(readRows(bytes))

    /** Zeilen einer Excel- (.xlsx, erstes Blatt) oder CSV-Datei, je Zeile die Zellen als Text. */
    fun readRows(bytes: ByteArray): List<List<String>> =
        if (bytes.size > 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) {
            Xlsx.firstSheet(bytes)
        } else {
            CsvReader.parse(decode(bytes))
        }

    fun toArticles(rows: List<List<String>>): ImportResult {
        val nonEmpty = rows.filter { r -> r.any { it.isNotBlank() } }
        if (nonEmpty.isEmpty()) throw IllegalArgumentException("Die Datei ist leer.")

        var headerIdx = -1
        var cSku = -1; var cName = -1; var cSoll = -1; var cTech = -1
        for ((i, r) in nonEmpty.take(15).withIndex()) {
            val h = r.map { norm(it) }
            val sku = h.indexOfFirst { it.contains("artikelnummer") || it.contains("artikelnr") || it == "artnr" || it.contains("art-nr") || it == "sku" || it.contains("materialnummer") }
            if (sku >= 0) {
                headerIdx = i
                cSku = sku
                cTech = h.indexOfFirst { it.contains("technik") }
                cSoll = h.indices.firstOrNull { j -> j != cTech && (h[j].contains("bestand") || h[j] == "menge" || h[j].contains("lagerbestand")) } ?: -1
                cName = h.indices.firstOrNull { j -> j != cSku && (h[j] == "artikel" || h[j].contains("bezeichnung") || h[j].contains("artikelname") || h[j] == "modell" || h[j] == "name") } ?: -1
                break
            }
        }
        val data: List<List<String>>
        if (headerIdx < 0) {
            cSku = 0; cName = 1; cSoll = 2; cTech = 3
            data = nonEmpty
        } else {
            if (cName < 0) cName = if (cSku + 1 != cSoll && cSku + 1 != cTech) cSku + 1 else -1
            if (cSoll < 0) throw IllegalArgumentException("Keine Spalte „Bestand“ gefunden.")
            data = nonEmpty.drop(headerIdx + 1)
        }

        val out = ArrayList<Article>()
        val pos = HashMap<String, Int>()
        var skipped = 0
        var merged = 0
        for (r in data) {
            val sku = r.getOrNull(cSku)?.trim().orEmpty()
            if (sku.isEmpty()) { skipped++; continue }
            val name = (if (cName >= 0) r.getOrNull(cName) else null)?.trim().orEmpty().ifEmpty { sku }
            val soll = number(r.getOrNull(cSoll))
            val tech = if (cTech >= 0) number(r.getOrNull(cTech)) else 0
            if (soll == null && headerIdx < 0 && out.isEmpty()) { skipped++; continue } // vermutlich Kopfzeile
            // Gleiche Artikelnummer mehrfach (z. B. je Lagerplatz eine Zeile): Mengen addieren
            val i = pos[sku]
            if (i != null) {
                val a = out[i]
                out[i] = a.copy(soll = a.soll + (soll ?: 0), technik = a.technik + (tech ?: 0))
                merged++
                continue
            }
            pos[sku] = out.size
            out.add(Article(sku, name, soll ?: 0, tech ?: 0))
        }
        if (out.isEmpty()) throw IllegalArgumentException("Keine Artikel gefunden.")
        val withStock = out.count { it.soll > 0 }
        val info = buildString {
            append("${out.size} Artikel importiert, davon $withStock mit Bestand")
            if (merged > 0) append(", $merged Zeilen mit gleicher Artikelnummer zusammengezählt")
            if (skipped > 0) append(" ($skipped Zeilen übersprungen)")
            if (headerIdx < 0) append(". Keine Kopfzeile erkannt – Spalten A–D verwendet")
            append(".")
        }
        return ImportResult(out, info)
    }

    private fun norm(s: String) = s.trim().lowercase().replace(".", "").replace(" ", "").replace("_", "")

    /** Tausenderpunkte wie „1.234“ oder „12.345,5“ – einmal anlegen statt bei jeder Zelle neu. */
    private val thousands = Regex("^-?\\d{1,3}(\\.\\d{3})+(,\\d+)?$")

    /** "1.234" → 1234, "12,0" → 12, "49" → 49, "" → null. */
    fun number(raw: String?): Int? {
        var s = raw?.trim()?.replace(" ", "")?.replace(" ", "") ?: return null
        if (s.isEmpty()) return null
        if (thousands.matches(s)) s = s.replace(".", "")
        s = s.replace(",", ".")
        return s.toDoubleOrNull()?.roundToInt()
    }

    private fun decode(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        val utf8 = String(bytes, Charsets.UTF_8)
        return if (utf8.contains('�')) String(bytes, Charset.forName("windows-1252")) else utf8
    }
}

/** Einfacher CSV-Leser: erkennt Semikolon, Komma oder Tab und Anführungszeichen. */
object CsvReader {
    fun parse(text: String): List<List<String>> {
        val firstLine = text.lineSequence().firstOrNull { it.isNotBlank() } ?: return emptyList()
        val sep = listOf(';', '\t', ',').maxByOrNull { c -> firstLine.count { it == c } } ?: ';'
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (quoted) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { cell.append('"'); i++ } else quoted = false
                } else cell.append(ch)
            } else when (ch) {
                '"' -> quoted = true
                sep -> { row.add(cell.toString()); cell.clear() }
                '\r' -> {}
                '\n' -> { row.add(cell.toString()); cell.clear(); rows.add(row); row = ArrayList() }
                else -> cell.append(ch)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) { row.add(cell.toString()); rows.add(row) }
        return rows
    }
}

/**
 * Minimaler .xlsx-Leser (erstes Tabellenblatt, nur Werte) ohne externe Bibliothek.
 *
 * Liest per SAX (Ereignis für Ereignis) statt als DOM-Baum: Ein DOM einer großen Tabelle braucht ein
 * Vielfaches der Dateigröße an Speicher und konnte bei großen WMS-Exporten den Speicher sprengen.
 * Außerdem wird nur das benötigte Tabellenblatt entpackt, nicht alle.
 */
object Xlsx {
    private const val WORKBOOK = "xl/workbook.xml"
    private const val RELS = "xl/_rels/workbook.xml.rels"
    private const val SHARED = "xl/sharedStrings.xml"
    private const val SHEETS = "xl/worksheets/sheet"

    /** Ruft [use] für jeden Eintrag der Zip-Datei auf; [use] liest den Inhalt nur bei Bedarf. */
    private fun entries(bytes: ByteArray, use: (name: String, read: () -> ByteArray) -> Unit) {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (!e.isDirectory) use(e.name.trimStart('/')) { zip.readBytes() }
            }
        }
    }

    fun firstSheet(bytes: ByteArray): List<List<String>> {
        // 1. Durchgang: Verzeichnisdaten und gemeinsame Texte, Namen der Blätter
        val meta = HashMap<String, ByteArray>()
        val sheets = ArrayList<String>()
        entries(bytes) { n, read ->
            when {
                n == WORKBOOK || n == RELS || n == SHARED -> meta[n] = read()
                n.startsWith(SHEETS) && n.endsWith(".xml") -> sheets += n
            }
        }
        val path = firstSheetPath(meta)?.takeIf { it in sheets }
            ?: sheets.minOrNull()
            ?: throw IllegalArgumentException("Kein Tabellenblatt in der Excel-Datei gefunden.")
        val shared = meta[SHARED]?.let { sharedStrings(it) } ?: emptyList()
        // 2. Durchgang: nur das erste Blatt entpacken und lesen
        var rows: List<List<String>>? = null
        entries(bytes) { n, read -> if (n == path && rows == null) rows = readSheet(read(), shared) }
        return rows ?: emptyList()
    }

    private fun parse(b: ByteArray, handler: DefaultHandler) {
        newParser().parse(ByteArrayInputStream(b), handler)
    }

    /**
     * SAX-Leser ohne DTD und ohne externe Entitäten – eine Excel-Datei braucht das nie (Schutz vor XXE).
     * Kennt ein Leser (z. B. der von Android) eine dieser Einstellungen nicht, wird ohne sie gelesen.
     */
    private fun newParser(): SAXParser {
        fun plain() = SAXParserFactory.newInstance().apply { isNamespaceAware = false }
        val f = plain()
        runCatching { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { f.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { f.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        return runCatching { f.newSAXParser() }.getOrElse { plain().newSAXParser() }
    }

    /** Elementname ohne Namensraum-Präfix („x:row“ → „row“). */
    private fun local(qName: String?, localName: String?): String =
        (localName?.takeIf { it.isNotEmpty() } ?: qName ?: "").substringAfter(':')

    /** Attribut ohne Namensraum-Präfix („r:id“ → „id“); xmlns-Angaben zählen nicht. */
    private fun attr(a: Attributes, name: String): String? {
        for (i in 0 until a.length) {
            val q = a.getQName(i) ?: continue
            if (!q.startsWith("xmlns") && q.substringAfter(':') == name) return a.getValue(i)
        }
        return null
    }

    private fun firstSheetPath(meta: Map<String, ByteArray>): String? {
        val wb = meta[WORKBOOK] ?: return null
        val relsXml = meta[RELS] ?: return null
        var rid: String? = null
        parse(wb, object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String?, a: Attributes) {
                if (rid == null && local(qName, localName) == "sheet") rid = attr(a, "id")
            }
        })
        val id = rid ?: return null
        var target: String? = null
        parse(relsXml, object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String?, a: Attributes) {
                if (target == null && local(qName, localName) == "Relationship" && attr(a, "Id") == id) target = attr(a, "Target")
            }
        })
        val t = target ?: return null
        return if (t.startsWith("/")) t.trimStart('/') else "xl/" + t.removePrefix("./")
    }

    /** Gemeinsame Texte: <si> mit <t> direkt oder in Formatierungs-Läufen <r><t>, ohne Lautschrift <rPh>. */
    internal fun sharedStrings(b: ByteArray): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        val stack = ArrayList<String>()
        var take = false
        parse(b, object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String?, a: Attributes) {
                val n = local(qName, localName)
                if (n == "si") sb.setLength(0)
                val parent = stack.lastOrNull()
                take = n == "t" && (parent == "si" || parent == "r") && "rPh" !in stack
                stack += n
            }
            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (take) sb.append(ch, start, length)
            }
            override fun endElement(uri: String?, localName: String?, qName: String?) {
                if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                take = false
                if (local(qName, localName) == "si") out += sb.toString()
            }
        })
        return out
    }

    private fun colIndex(ref: String): Int {
        var n = 0
        for (ch in ref) {
            if (ch.isLetter()) n = n * 26 + (ch.uppercaseChar() - 'A' + 1) else break
        }
        return n - 1
    }

    /** Zellwert je nach Typ als Text (Kommazahlen mit deutschem Komma). */
    private fun cellText(type: String, raw: String, inline: String, shared: List<String>): String = when (type) {
        "s" -> raw.trim().toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
        "inlineStr" -> inline
        "str" -> raw
        "b" -> if (raw == "1") "WAHR" else "FALSCH"
        "e" -> ""
        else -> raw.toDoubleOrNull()?.let { d ->
            // Ganze Zahlen ohne „.0“; Kommazahlen mit deutschem Komma, damit z. B. 1.234 (eins Komma …)
            // später nicht als Tausenderpunkt (1234) gelesen wird
            if (d == Math.floor(d) && !d.isInfinite() && Math.abs(d) < 1e15) d.toLong().toString()
            else if (!raw.contains('E') && !raw.contains('e')) raw.replace('.', ',') else raw
        } ?: raw
    }

    internal fun readSheet(b: ByteArray, shared: List<String>): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var cells = HashMap<Int, String>()
        var next = 0
        var col = 0
        var type = ""
        val v = StringBuilder()       // <v>…</v>
        val inline = StringBuilder()  // <is><t>…</t></is> bzw. <is><r><t>…</t></r></is>
        var inC = false
        var inV = false
        var inIs = false
        var inT = false
        parse(b, object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String?, a: Attributes) {
                when (local(qName, localName)) {
                    "row" -> { cells = HashMap(); next = 0 }
                    "c" -> {
                        inC = true
                        col = attr(a, "r")?.let { colIndex(it) }?.takeIf { it >= 0 } ?: next
                        next = col + 1
                        type = attr(a, "t") ?: ""
                        v.setLength(0); inline.setLength(0)
                    }
                    "v" -> if (inC) inV = true
                    "is" -> if (inC) inIs = true
                    "t" -> if (inIs) inT = true
                    "rPh" -> inT = false
                }
            }
            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (inV) v.append(ch, start, length) else if (inT) inline.append(ch, start, length)
            }
            override fun endElement(uri: String?, localName: String?, qName: String?) {
                when (local(qName, localName)) {
                    "v" -> inV = false
                    "t" -> inT = false
                    "is" -> inIs = false
                    "c" -> {
                        if (inC) cells[col] = cellText(type, v.toString(), inline.toString(), shared)
                        inC = false
                    }
                    "row" -> {
                        val c = cells
                        val max = c.keys.maxOrNull() ?: -1
                        rows.add(List(max + 1) { c[it] ?: "" })
                    }
                }
            }
        })
        return rows
    }
}
