package de.scanliste.app

/** Eine Zeile der Tabelle: ein Wert pro Spalte, plus Zeitpunkt der Erfassung. */
data class ScanRow(val cells: MutableList<String>, var time: Long)

/**
 * Formatprüfung einer Spalte: Der Wert muss mit einem der [prefixes] beginnen (Groß-/Kleinschreibung egal)
 * und – falls angegeben – genau [length] Zeichen lang sein. Leere Regel = alles erlaubt.
 */
data class ColumnRule(val prefixes: List<String> = emptyList(), val length: Int? = null) {
    val isEmpty get() = prefixes.isEmpty() && length == null

    fun accepts(v: String) =
        (prefixes.isEmpty() || prefixes.any { v.startsWith(it, ignoreCase = true) }) && (length == null || v.length == length)

    /** z. B. „beginnt mit GNXS, 12 Zeichen“. */
    fun describe(): String = listOfNotNull(
        prefixes.takeIf { it.isNotEmpty() }?.let { "beginnt mit ${it.joinToString(" oder ")}" },
        length?.let { "$it Zeichen" },
    ).joinToString(", ")

    companion object {
        /** Aus den Eingaben im Dialog: Präfixe mit Komma getrennt, Länge als Zahl (leer = egal). */
        fun parse(prefixes: String, length: String): ColumnRule? {
            val r = ColumnRule(
                prefixes.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() },
                length.trim().toIntOrNull()?.takeIf { it > 0 },
            )
            return r.takeIf { !it.isEmpty }
        }
    }
}

/** Ergebnis eines Multidata-QR-Codes (QR-Code mit mehreren Werten, je Zeile so viele wie Spalten). */
sealed class GroupResult {
    /** [rows] neue Zeilen ab [firstRow]; [skipped] Zeilen standen schon vollständig in der Liste. */
    data class Added(val firstRow: Int, val rows: Int, val skipped: Int) : GroupResult()
    /** Nichts übernommen; [message] erklärt warum, [row] zeigt ggf. auf die betroffene Zeile. */
    data class Rejected(val message: String, val row: Int? = null) : GroupResult()
}

/** Ergebnis eines Scans im Prüfmodus. */
data class CheckResult(
    /** Werte, die in der Liste stehen und jetzt zum ersten Mal geprüft wurden, mit Zeile. */
    val found: List<Pair<String, Int>>,
    /** Werte, die schon vorher geprüft waren. */
    val again: List<String>,
    /** Werte, die nicht in der Liste stehen. */
    val unknown: List<String>,
)

/** Was „Letzten Scan rückgängig“ entfernt hat. */
sealed class Undone {
    data class Rows(val count: Int) : Undone()
    data class Value(val value: String) : Undone()
    /** Von–bis-Bereich: so viele Einzelwerte wurden entfernt. */
    data class Values(val count: Int) : Undone()
}

/** Ergebnis einer Von–bis-Erfassung. */
data class RangeResult(
    val added: Int,
    /** Schon in der Liste – übersprungen. */
    val skipped: Int,
    /** Durch Formatprüfung, Soll-Liste oder Zielmenge nicht übernommen. */
    val rejected: Int,
    /** Erste Meldung einer Ablehnung, z. B. „Zielmenge erreicht …“. */
    val firstProblem: String?,
    /** Zeile des zuletzt eingetragenen Werts. */
    val lastRow: Int?,
)

sealed class AddResult {
    object Empty : AddResult()
    data class Duplicate(val row: Int, val col: Int) : AddResult()
    data class Added(val row: Int, val col: Int) : AddResult()
    /** Abgelehnt durch Formatprüfung, Soll-Liste oder Zielmenge – nichts übernommen. */
    data class Rejected(val message: String) : AddResult()
}

/**
 * Eine Scan-Liste mit frei benannten Spalten.
 *
 * Scans füllen die Tabelle zeilenweise nach unten: Bei einer Spalte erzeugt jeder Scan
 * eine neue Zeile. Bei mehreren Spalten wird die aktuelle Zeile von links nach rechts
 * gefüllt, danach geht es in der nächsten Zeile weiter.
 *
 * Ein Wert darf in der ganzen Liste nur einmal vorkommen (über alle Spalten hinweg).
 */
class ScanList(
    val id: String,
    var name: String,
    val columns: MutableList<String>,
    val withTimestamp: Boolean,
    val rows: MutableList<ScanRow> = mutableListOf(),
    val created: Long = System.currentTimeMillis(),
    var updated: Long = created,
    /**
     * Multidata-QR-Code (nur beim Anlegen wählbar): Ein QR-Code mit mehreren Werten wird in Gruppen zu
     * so vielen Werten zerlegt, wie die Liste Spalten hat; jede Gruppe kommt in eine eigene Zeile.
     */
    var genexis: Boolean = false,
    /** Formatprüfung je Spalte (Index = Spalte), null = keine Prüfung. */
    val rules: MutableList<ColumnRule?> = MutableList(columns.size) { null },
    /** Soll-Liste: erwartete Werte in Spalte [expectedColumn]; leer = kein Abgleich. */
    val expected: LinkedHashSet<String> = LinkedHashSet(),
    var expectedColumn: Int = 0,
    /** Zielmenge in Zeilen (z. B. 40 Geräte je Palette); null = unbegrenzt. */
    var target: Int? = null,
    /** Abgeschlossen (z. B. Palette verpackt): nimmt keine Scans mehr an, bis sie wieder geöffnet wird. */
    var closed: Boolean = false,
    /** Prüfmodus an: Scans werden nicht eingetragen, sondern mit den Werten der Liste verglichen. */
    var checkMode: Boolean = false,
    /** Von–bis-Erfassung: je zwei Scans bilden einen Bereich (Häkchen in der Liste). */
    var rangeMode: Boolean = false,
    /** Im Prüfmodus schon gescannte (bestätigte) Werte, in der Reihenfolge der Prüfung. */
    val checked: LinkedHashSet<String> = LinkedHashSet(),
) {
    companion object {
        const val CLOSED = "Liste ist abgeschlossen – nicht übernommen. Zum Weiterscannen ⋮ → „Liste wieder öffnen“."

        /** Teilt den Inhalt eines Scans in einzelne Werte (eine Zeile je Wert). */
        fun splitValues(raw: String): List<String> =
            raw.split('\n', '\r').map { it.trim() }.filter { it.isNotEmpty() }
    }

    init {
        while (rules.size < columns.size) rules.add(null)
    }

    /** Alle vorhandenen Werte, für eine sofortige Duplikatprüfung auch bei sehr großen Listen. */
    private val values: HashSet<String> = HashSet<String>().also { set ->
        rows.forEach { row -> row.cells.forEach { if (it.isNotEmpty()) set.add(it) } }
    }

    /** Liefert die Position eines vorhandenen Werts oder null. */
    fun find(value: String): Pair<Int, Int>? {
        rows.forEachIndexed { r, row ->
            val c = row.cells.indexOf(value)
            if (c >= 0) return r to c
        }
        return null
    }

    /** Position (Zeile, Spalte), in die der nächste Scan geschrieben wird. */
    fun nextSlot(): Pair<Int, Int> {
        val last = rows.lastOrNull()
        if (last != null) {
            val free = last.cells.indexOfFirst { it.isEmpty() }
            if (free >= 0) return rows.size - 1 to free
        }
        return rows.size to 0
    }

    // ------------------------------------------------------------ Prüfungen

    /** Zeilen, die vollständig gefüllt sind. */
    fun completeRows(): Int = rows.count { r -> r.cells.none { it.isEmpty() } }

    /** Zielmenge erreicht: so viele Zeilen wie gewünscht, alle vollständig. */
    fun targetReached(): Boolean = target?.let { completeRows() >= it } ?: false

    /** Soll-Werte, die noch nicht gescannt sind, in der Reihenfolge der Soll-Liste. */
    fun missing(): List<String> = expected.filter { it !in values }

    /** Wie viele Soll-Werte schon gescannt sind. */
    fun foundExpected(): Int = expected.count { it in values }

    /** Grund, warum [v] nicht in Spalte [col] darf – oder null, wenn alles passt. */
    private fun problem(v: String, col: Int): String? {
        rules.getOrNull(col)?.let { r ->
            if (!r.accepts(v)) return "\"$v\" passt nicht zu ${columns[col]} (${r.describe()})"
        }
        if (expected.isNotEmpty() && col == expectedColumn && v !in expected) {
            return "\"$v\" steht nicht in der Soll-Liste"
        }
        return null
    }

    // ------------------------------------------------------------ Erfassen

    fun add(raw: String): AddResult {
        val value = raw.trim()
        if (value.isEmpty()) return AddResult.Empty
        if (closed) return AddResult.Rejected(CLOSED)
        if (value in values) {
            val (r, c) = find(value) ?: (0 to 0)
            return AddResult.Duplicate(r, c)
        }
        val (r, c) = nextSlot()
        target?.let { t ->
            if (r >= t) return AddResult.Rejected("Zielmenge erreicht ($t von $t). Nicht übernommen.")
        }
        problem(value, c)?.let { return AddResult.Rejected("$it. Nicht übernommen.") }

        val now = System.currentTimeMillis()
        if (r == rows.size) {
            rows.add(ScanRow(MutableList(columns.size) { "" }, now))
        }
        rows[r].cells[c] = value
        values.add(value)
        updated = now
        return AddResult.Added(r, c)
    }

    /**
     * Von–bis-Erfassung: trägt [values] nacheinander ein wie einzelne Scans. Schon vorhandene Werte werden
     * übersprungen; Ablehnungen (Format, Soll-Liste) werden gezählt, bei erreichter Zielmenge ist Schluss.
     */
    fun addRange(values: List<String>): RangeResult {
        if (closed) return RangeResult(0, 0, values.size, CLOSED, null)
        var added = 0; var skipped = 0; var rejected = 0
        var problem: String? = null
        var last: Int? = null
        for ((i, v) in values.withIndex()) {
            when (val r = add(v)) {
                is AddResult.Added -> { added++; last = r.row }
                is AddResult.Duplicate -> skipped++
                is AddResult.Rejected -> {
                    if (problem == null) problem = r.message
                    if (targetReached()) { rejected += values.size - i; break }
                    rejected++
                }
                AddResult.Empty -> {}
            }
        }
        return RangeResult(added, skipped, rejected, problem, last)
    }

    /** Werte je Zeile beim Multidata-QR-Code: so viele, wie die Liste Spalten hat. */
    val groupSize: Int get() = columns.size

    /**
     * Multidata-QR-Code: übernimmt [values] in Gruppen zu [groupSize] Werten, jede Gruppe in eine neue
     * Zeile (1. Wert → Spalte 1, 2. Wert → Spalte 2 …). Alles oder nichts – bei einem Problem wird kein
     * einziger Wert übernommen, damit keine Gruppe auseinandergerissen wird. Gruppen, die schon
     * vollständig in derselben Zeile stehen, werden übersprungen.
     */
    fun addGroups(values: List<String>): GroupResult {
        if (closed) return GroupResult.Rejected(CLOSED)
        val n = groupSize
        if (n < 1) return GroupResult.Rejected("Die Liste hat keine Spalten.")
        if (values.isEmpty()) return GroupResult.Rejected("Der QR-Code enthält keine Werte.")
        if (values.size % n != 0) {
            return GroupResult.Rejected(
                "${values.size} Werte im QR-Code – nicht durch $n teilbar (je Zeile $n Werte), eine Zeile wäre unvollständig. Nichts übernommen.",
            )
        }
        values.groupingBy { it }.eachCount().entries.firstOrNull { it.value > 1 }?.let {
            return GroupResult.Rejected("\"${it.key}\" steht mehrfach im QR-Code. Nichts übernommen.")
        }
        val last = rows.lastOrNull()
        if (last != null && last.cells.any { it.isNotEmpty() } && last.cells.any { it.isEmpty() }) {
            return GroupResult.Rejected(
                "Zeile ${rows.size} ist unvollständig – erst den fehlenden Wert scannen oder rückgängig machen. Nichts übernommen.",
                rows.size - 1,
            )
        }
        val fresh = ArrayList<List<String>>()
        var skipped = 0
        for (g in values.chunked(n)) {
            val present = g.filter { it in this.values }
            when {
                present.size == n && find(g[0])?.let { (r, _) -> rows[r].cells == g } == true -> skipped++
                present.isNotEmpty() -> {
                    val v = present.first()
                    val r = find(v)?.first
                    return GroupResult.Rejected(
                        if (n == 1) "\"$v\" steht schon in Zeile ${(r ?: 0) + 1}. Nichts übernommen."
                        else "\"$v\" steht schon in Zeile ${(r ?: 0) + 1}, aber nicht mit denselben anderen Werten. Nichts übernommen.",
                        r,
                    )
                }
                else -> {
                    groupProblem(g)?.let { return GroupResult.Rejected("$it Nichts übernommen.") }
                    fresh.add(g)
                }
            }
        }
        target?.let { t ->
            val free = t - rows.size
            if (fresh.size > free) {
                return GroupResult.Rejected(
                    if (free <= 0) "Zielmenge erreicht ($t von $t). Nichts übernommen."
                    else "Nur noch $free von $t frei, der QR-Code hat ${fresh.size} neue Zeilen. Nichts übernommen.",
                )
            }
        }
        val first = rows.size
        val now = System.currentTimeMillis()
        for (g in fresh) {
            rows.add(ScanRow(g.toMutableList(), now))
            this.values.addAll(g)
        }
        if (fresh.isNotEmpty()) updated = now
        return GroupResult.Added(first, fresh.size, skipped)
    }

    /** Formatprüfung und Soll-Liste für eine Gruppe; erkennt bei 2 Spalten eine vertauschte Reihenfolge. */
    private fun groupProblem(g: List<String>): String? {
        val problems = g.mapIndexed { c, v -> problem(v, c) }
        val first = problems.firstOrNull { it != null } ?: return null
        if (g.size == 2) {
            val (a, b) = g
            val r0 = rules.getOrNull(0)
            val r1 = rules.getOrNull(1)
            if ((r0 != null || r1 != null) && r0?.accepts(b) != false && r1?.accepts(a) != false &&
                (r0?.accepts(a) == false || r1?.accepts(b) == false)
            ) return "Reihenfolge im QR-Code vertauscht: \"$a\" / \"$b\"."
        }
        return "$first."
    }

    // ------------------------------------------------------------ Prüfmodus

    /**
     * Prüfmodus: vergleicht die Werte eines Scans (Einzelwert oder Multidata-QR-Code) mit der Liste,
     * ohne etwas einzutragen. Gefundene Werte gelten als geprüft; funktioniert auch in abgeschlossenen Listen.
     */
    fun check(scanned: List<String>): CheckResult {
        val found = ArrayList<Pair<String, Int>>()
        val again = ArrayList<String>()
        val unknown = ArrayList<String>()
        for (v in scanned.distinct()) {
            when {
                v !in values -> unknown += v
                v in checked -> again += v
                else -> { checked += v; found += v to (find(v)?.first ?: 0) }
            }
        }
        if (found.isNotEmpty()) updated = System.currentTimeMillis()
        return CheckResult(found, again, unknown)
    }

    /** Nimmt die zuletzt geprüften Werte wieder zurück (Rückgängig im Prüfmodus). */
    fun uncheck(values: Collection<String>) {
        if (checked.removeAll(values.toSet())) updated = System.currentTimeMillis()
    }

    /** Eine Zeile gilt als geprüft, sobald einer ihrer Werte gescannt wurde (z. B. nur die Seriennummer). */
    fun isRowChecked(row: ScanRow): Boolean = row.cells.any { it.isNotEmpty() && it in checked }

    /** Zeilen mit mindestens einem Wert. */
    fun filledRows(): List<ScanRow> = rows.filter { r -> r.cells.any { it.isNotEmpty() } }

    fun checkedRows(): Int = filledRows().count { isRowChecked(it) }

    /** Indizes der Zeilen, die im Prüfmodus noch nicht gescannt wurden. */
    fun uncheckedRows(): List<Int> =
        rows.indices.filter { i -> rows[i].cells.any { it.isNotEmpty() } && !isRowChecked(rows[i]) }

    /** Prüfung von vorn beginnen. */
    fun resetCheck() {
        if (checked.isNotEmpty()) { checked.clear(); updated = System.currentTimeMillis() }
    }

    // ------------------------------------------------------------ Zurücknehmen

    /** Entfernt die letzten [count] Zeilen (für „Rückgängig“ nach einem Multidata-QR-Code). */
    fun removeLastRows(count: Int): Int {
        var n = 0
        while (n < count && rows.isNotEmpty()) {
            rows.removeAt(rows.size - 1).cells.forEach { values.remove(it); checked.remove(it) }
            n++
        }
        if (n > 0) updated = System.currentTimeMillis()
        return n
    }

    /**
     * „Letzten Scan rückgängig“. [lastScanRows] = Zeilen des zuletzt gemerkten Scans
     * (0 = ein Einzelwert, > 0 = ein Multidata-QR-Code, < 0 = so viele Werte eines Von–bis-Bereichs,
     * null = nichts gemerkt, z. B. nach Neustart).
     * Im Multidata-Modus werden immer ganze Zeilen entfernt – nie eine halbe Zeile.
     * null = Liste war leer.
     */
    fun undoScan(lastScanRows: Int?): Undone? {
        if (lastScanRows != null && lastScanRows < 0) {
            // Von–bis-Bereich: so viele Einzelwerte zurücknehmen
            var n = 0
            while (n < -lastScanRows && undoLast() != null) n++
            return if (n > 0) Undone.Values(n) else null
        }
        val rowsToRemove = when {
            lastScanRows != null && lastScanRows > 0 -> lastScanRows
            genexis -> 1
            else -> 0
        }
        if (rowsToRemove > 0) return removeLastRows(rowsToRemove).takeIf { it > 0 }?.let { Undone.Rows(it) }
        return undoLast()?.let { Undone.Value(it) }
    }

    /** Entfernt den zuletzt erfassten Wert. Gibt ihn zurück oder null, wenn die Liste leer ist. */
    fun undoLast(): String? {
        val last = rows.lastOrNull() ?: return null
        val i = last.cells.indexOfLast { it.isNotEmpty() }
        if (i < 0) {
            rows.removeAt(rows.size - 1)
            return undoLast()
        }
        val value = last.cells[i]
        last.cells[i] = ""
        values.remove(value)
        checked.remove(value)
        if (last.cells.all { it.isEmpty() }) rows.removeAt(rows.size - 1)
        updated = System.currentTimeMillis()
        return value
    }

    fun removeRow(index: Int) {
        if (index in rows.indices) {
            rows[index].cells.forEach { values.remove(it); checked.remove(it) }
            rows.removeAt(index)
            updated = System.currentTimeMillis()
        }
    }

    fun valueCount(): Int = values.size
}
