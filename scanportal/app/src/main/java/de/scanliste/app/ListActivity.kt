package de.scanliste.app

import de.scanportal.app.R
import de.scanportal.app.DataWedge
import de.scanportal.app.Share
import de.scanportal.app.Tones
import de.scanportal.app.dp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** Eine Liste als Tabelle; hier wird gescannt. */
class ListActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ID = "list_id"
        private const val STATE_PACK = "pending_pack"
        private const val STATE_RANGE = "range_start"
    }

    internal lateinit var list: ScanList
    private lateinit var adapter: RowAdapter
    private lateinit var recycler: RecyclerView
    private lateinit var statusText: TextView
    private lateinit var feedbackText: TextView
    private lateinit var input: EditText
    private lateinit var addButton: Button
    private lateinit var checkBox: android.widget.CheckBox
    private lateinit var rangeBox: android.widget.CheckBox

    /** Von–bis-Erfassung: erste Nummer des Bereichs, wartet auf die zweite. */
    private var rangeStart: String? = null
    internal lateinit var tones: Tones
    private var receiverRegistered = false

    /**
     * Was „Letzten Scan rückgängig“ zurücknimmt, jüngster Scan zuletzt:
     * 0 = ein einzelner Wert, n > 0 = n Zeilen aus einem Multidata-QR-Code. Gilt für diese Sitzung.
     */
    private val undoStack = ArrayDeque<Int>()

    /** Prüfmodus: je Scan die dabei neu geprüften Werte, für „Rückgängig“. */
    private val checkUndo = ArrayDeque<List<String>>()

    /** Liste wurde gespeichert, die Kurzinfo für die Übersicht aber noch nicht. */
    private var infoDirty = false

    private val scanReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val data = intent.getStringExtra(DataWedge.EXTRA_DATA) ?: return
            handleValue(data, DataWedge.prettyType(intent.getStringExtra(DataWedge.EXTRA_LABEL_TYPE)))
        }
    }

    internal val tools = ListTools(this)

    private val expectedLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) tools.loadExpected(uri) }

    /** Werte aller anderen Listen (für die Warnung „steht auch in Liste …“), im Hintergrund geladen. */
    @Volatile private var others: Map<String, Seen> = emptyMap()

    /** Kopfdaten der Packliste, bis der Speicherort gewählt ist. */
    private var pendingPack: PackInfo? = null

    private val packLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
            val info = pendingPack
            pendingPack = null
            if (uri != null && info != null) writePack(uri, info)
        }

    private val exportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
            if (uri != null) exportTo(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val loaded = intent.getStringExtra(EXTRA_ID)?.let { ListStore.load(this, it) }
        if (loaded == null) {
            finish()
            return
        }
        list = loaded

        setContentView(R.layout.activity_list)
        title = list.name
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        statusText = findViewById(R.id.status)
        feedbackText = findViewById(R.id.feedback)
        recycler = findViewById(R.id.recycler)
        input = findViewById(R.id.input_manual)

        Table.fillHeader(findViewById(R.id.header), list)
        adapter = RowAdapter(list) { pos -> confirmDeleteRow(pos) }
        recycler.layoutManager = LinearLayoutManager(this)
        recycler.adapter = adapter

        addButton = findViewById(R.id.button_add)
        addButton.setOnClickListener { submitManual() }
        input.setOnEditorActionListener { _, actionId, event ->
            when {
                actionId == EditorInfo.IME_ACTION_DONE -> { submitManual(); true }
                event != null && event.keyCode == KeyEvent.KEYCODE_ENTER -> {
                    if (event.action == KeyEvent.ACTION_DOWN) submitManual()
                    true
                }
                else -> false
            }
        }

        checkBox = findViewById(R.id.check_mode)
        checkBox.isChecked = list.checkMode
        checkBox.setOnCheckedChangeListener { _, on -> setCheckMode(on) }
        rangeBox = findViewById(R.id.range_mode)
        // Multidata-QR-Code verteilt ganze Zeilen – ein Bereich einzelner Nummern passt dort nicht
        rangeBox.visibility = if (list.genexis) View.GONE else View.VISIBLE
        rangeBox.isChecked = list.rangeMode && !list.genexis
        rangeBox.setOnCheckedChangeListener { _, on -> setRangeMode(on) }
        rangeStart = savedInstanceState?.getString(STATE_RANGE)

        tones = Tones(this)
        updateStatus()
        scrollToEnd()

        savedInstanceState?.getStringArray(STATE_PACK)?.let { pendingPack = PackInfo(it[0], it[1], it[2], it[3]) }
        val id = list.id
        Thread {
            val index = runCatching { OtherLists.load(applicationContext, id) }.getOrDefault(emptyMap())
            others = index
        }.start()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingPack?.let { outState.putStringArray(STATE_PACK, arrayOf(it.title, it.customer, it.note, it.sender)) }
        rangeStart?.let { outState.putString(STATE_RANGE, it) }
    }

    override fun onResume() {
        super.onResume()
        ContextCompat.registerReceiver(
            this, scanReceiver, IntentFilter(DataWedge.SCAN_ACTION), ContextCompat.RECEIVER_EXPORTED,
        )
        receiverRegistered = true
    }

    override fun onPause() {
        super.onPause()
        if (infoDirty) { ListStore.saveInfo(this, list); infoDirty = false }
        if (receiverRegistered) {
            unregisterReceiver(scanReceiver)
            receiverRegistered = false
        }
    }

    override fun onDestroy() {
        if (::tones.isInitialized) tones.release()
        super.onDestroy()
    }

    // ---------- Scannen ----------

    private fun submitManual() {
        val text = input.text.toString()
        if (text.isBlank()) return
        val added = handleValue(text, null)
        if (added) input.text.clear() else input.selectAll()
    }

    /** Gibt true zurück, wenn der Wert übernommen wurde. */
    private fun handleValue(raw: String, type: String?): Boolean {
        // QR-Code einer Packliste: wird zur Soll-Liste (Wareneingang), nie selbst ein Wert
        if (PackCode.isPackCode(raw)) return tools.applyPackCode(raw)
        if (list.checkMode) return handleCheck(raw)
        if (list.closed) {
            showFeedback("✗ ${ScanList.CLOSED}", error = true)
            tones.error()
            return false
        }
        val before = list.targetReached()
        if (list.rangeMode && !list.genexis) return handleRange(raw, before)
        if (list.genexis) {
            val parts = ScanList.splitValues(raw)
            if (parts.isEmpty()) return false
            // Bei einer Spalte ist jeder Wert eine eigene Zeile – auch ein einzelner Barcode passt
            if (parts.size > 1 || list.groupSize == 1) return handleGroups(parts, before)
            // Bei mehreren Spalten nimmt der Multidata-QR-Code nur QR-Codes mit mehreren Werten –
            // ein Einzelwert würde eine Zeile zerreißen
            showFeedback("✗ Kein Multidata-QR-Code: \"${short(raw)}\" ist nur ein einzelner Wert. Nicht übernommen.", error = true)
            tones.error()
            return false
        }
        return when (val result = list.add(raw)) {
            is AddResult.Empty -> false
            is AddResult.Rejected -> {
                showFeedback("✗ ${result.message}", error = true)
                tones.error()
                false
            }
            is AddResult.Duplicate -> {
                showFeedback(
                    "✗ Doppelt – \"${short(raw)}\" steht schon in Zeile ${result.row + 1}" +
                        colSuffix(result.col),
                    error = true,
                )
                tones.error()
                recycler.scrollToPosition(result.row)
                false
            }
            is AddResult.Added -> {
                if (!persist()) {
                    // Nicht gespeichert: Wert wieder herausnehmen, damit Anzeige und Datei übereinstimmen.
                    list.undoLast()
                    adapter.notifyDataSetChanged()
                    updateStatus()
                    return false
                }
                pushUndo(0)
                adapter.notifyDataSetChanged()
                val typeInfo = if (type != null) " ($type)" else ""
                val many = ScanList.splitValues(raw).size
                val hint = if (many > 1) " · QR-Code mit $many Werten in einer Zelle – zum Verteilen auf Spalten eine neue Liste mit „Multidata-QR-Code“ anlegen" else ""
                val warn = otherWarning(listOf(list.rows[result.row].cells[result.col]))
                if (warn != null) {
                    showFeedback("$warn${targetNote()}", error = false, warn = true)
                    tones.error()
                } else {
                    showFeedback("✓ ${short(raw)}$typeInfo$hint${targetNote()}", error = false)
                    signalOk()
                }
                scrollToEnd()
                updateStatus()
                offerNext(before)
                true
            }
        }
    }

    /** Multidata-QR-Code: QR-Code mit mehreren Werten in Gruppen (so viele wie Spalten) auf Zeilen verteilen. */
    private fun handleGroups(parts: List<String>, before: Boolean): Boolean {
        return when (val r = list.addGroups(parts)) {
            is GroupResult.Rejected -> {
                showFeedback("✗ ${r.message}", error = true)
                tones.error()
                r.row?.let { recycler.scrollToPosition(it) }
                return false
            }
            is GroupResult.Added -> {
                if (r.rows == 0) {
                    showFeedback("✗ Alle ${r.skipped} ${rowsWord(r.skipped)} dieses QR-Codes sind schon erfasst.", error = true)
                    tones.error()
                    return false
                }
                if (!persist()) {
                    list.removeLastRows(r.rows)
                    adapter.notifyDataSetChanged()
                    updateStatus()
                    return false
                }
                pushUndo(r.rows)
                adapter.notifyDataSetChanged()
                val range = if (r.rows == 1) "Zeile ${r.firstRow + 1}" else "Zeilen ${r.firstRow + 1}–${r.firstRow + r.rows}"
                val skip = if (r.skipped > 0) " · ${r.skipped} schon erfasste übersprungen" else ""
                val added = (r.firstRow until r.firstRow + r.rows).flatMap { list.rows[it].cells }
                val warn = otherWarning(added)
                if (warn != null) {
                    showFeedback("${r.rows} ${rowsWord(r.rows)} → $range$skip · $warn${targetNote()}", error = false, warn = true)
                    tones.error()
                } else {
                    showFeedback("✓ ${r.rows} ${rowsWord(r.rows)} → $range$skip${targetNote()}", error = false)
                    signalOk()
                }
                scrollToEnd()
                updateStatus()
                offerNext(before)
                return true
            }
        }
    }

    private fun rowsWord(n: Int) = if (n == 1) "Zeile" else "Zeilen"

    // ---------- Bereich von–bis ----------

    private fun setRangeMode(on: Boolean) {
        if (on == list.rangeMode) return
        if (on && list.checkMode) { checkBox.isChecked = false }   // schaltet den Prüfmodus aus
        list.rangeMode = on
        if (!persist()) { list.rangeMode = !on; rangeBox.isChecked = !on; return }
        rangeStart = null
        invalidateOptionsMenu()
        updateStatus()
        showFeedback(
            if (on) "Bereich von–bis an: erste Nummer scannen, dann die letzte – alle Nummern dazwischen werden eingetragen."
            else "Bereich von–bis aus: jeder Scan wird wieder einzeln eingetragen.",
            error = false,
        )
    }

    /** Von–bis: erster Scan merkt die Startnummer, zweiter trägt den Bereich ein. true = etwas eingetragen. */
    private fun handleRange(raw: String, before: Boolean): Boolean {
        val value = raw.trim()
        if (value.isEmpty()) return false
        val start = rangeStart
        if (start == null) {
            if (!SerialRange.hasNumber(value)) {
                showFeedback("✗ „${short(value)}“ endet nicht auf Ziffern – kann kein Bereichsanfang sein.", error = true)
                tones.error()
                return false
            }
            rangeStart = value
            updateStatus()
            showFeedback("Von: ${short(value)} – jetzt die letzte Nummer scannen (Rückgängig verwirft den Anfang)", error = false)
            tones.ok()
            return false
        }
        val values = when (val r = SerialRange.expand(start, value)) {
            is SerialRange.Result.Error -> {
                showFeedback("✗ ${r.message} Von bleibt: ${short(start)}", error = true)
                tones.error()
                return false
            }
            is SerialRange.Result.Ok -> r.values
        }
        val res = list.addRange(values)
        if (res.added > 0 && !persist()) {
            repeat(res.added) { list.undoLast() }
            adapter.notifyDataSetChanged()
            updateStatus()
            return false
        }
        rangeStart = null
        adapter.notifyDataSetChanged()
        updateStatus()
        val span = "${short(values.first())} – ${short(values.last())}"
        val extra = buildList {
            if (res.skipped > 0) add("${res.skipped} schon vorhanden")
            if (res.rejected > 0) add("${res.rejected} nicht übernommen: ${res.firstProblem?.removeSuffix(" Nicht übernommen.")}")
        }.joinToString(" · ").let { if (it.isEmpty()) "" else " · $it" }
        if (res.added == 0) {
            showFeedback("✗ Bereich $span: nichts eingetragen$extra", error = true)
            tones.error()
            return false
        }
        pushUndo(-res.added)
        val warn = otherWarning(values)
        val text = "✓ ${res.added} ${if (res.added == 1) "Nummer" else "Nummern"} eingetragen: $span$extra${targetNote()}"
        if (warn != null || res.rejected > 0 || res.skipped > 0) {
            showFeedback(if (warn != null) "$text\n$warn" else text, error = false, warn = true)
            tones.error()
        } else {
            showFeedback(text, error = false)
            signalOk()
        }
        res.lastRow?.let { recycler.scrollToPosition(it) }
        offerNext(before)
        return true
    }

    // ---------- Prüfmodus ----------

    private fun setCheckMode(on: Boolean) {
        if (on == list.checkMode) return
        if (on && list.rangeMode) { list.rangeMode = false; rangeStart = null; rangeBox.isChecked = false }
        list.checkMode = on
        if (!persist()) { list.checkMode = !on; checkBox.isChecked = !on; return }
        checkUndo.clear()
        invalidateOptionsMenu()
        updateStatus()
        adapter.notifyDataSetChanged()
        showFeedback(
            if (on) "Prüfmodus an: Scans werden mit der Liste verglichen, nichts wird eingetragen. Einzelne Barcodes und Multidata-QR-Codes gehen beide."
            else "Prüfmodus aus: Scans werden wieder eingetragen.",
            error = false,
        )
    }

    /** Prüfmodus: Werte des Scans mit der Liste vergleichen. true = mindestens ein Wert neu geprüft. */
    private fun handleCheck(raw: String): Boolean {
        val parts = ScanList.splitValues(raw)
        if (parts.isEmpty()) return false
        val r = list.check(parts)
        val newly = r.found.map { it.first }
        if (newly.isNotEmpty()) {
            if (!persist()) { list.uncheck(newly); return false }
            checkUndo.addLast(newly)
            if (checkUndo.size > 500) checkUndo.removeFirst()
        }
        adapter.notifyDataSetChanged()
        updateStatus()
        val total = list.filledRows().size
        val done = list.checkedRows()
        val progress = "$done von $total geprüft"
        val rowsFound = r.found.map { it.second + 1 }.distinct().sorted()
        val where = when (rowsFound.size) {
            0 -> ""
            1 -> "Zeile ${rowsFound[0]}"
            else -> "Zeilen ${rowsFound.take(5).joinToString(", ")}${if (rowsFound.size > 5) " …" else ""}"
        }
        when {
            r.unknown.isNotEmpty() -> {
                val names = r.unknown.take(3).joinToString(", ") { "\"${it.take(40)}\"" } + if (r.unknown.size > 3) " …" else ""
                val ok = if (newly.isNotEmpty()) "${newly.size} geprüft ($where), aber " else ""
                showFeedback("✗ ${ok}nicht in der Liste: $names · $progress", error = true)
                tones.error()
            }
            newly.isEmpty() -> {
                val rows = r.again.mapNotNull { list.find(it)?.first?.plus(1) }.distinct().sorted()
                showFeedback("Schon geprüft: ${if (rows.size == 1) "Zeile ${rows[0]}" else "Zeilen ${rows.take(5).joinToString(", ")}"} · $progress", error = false, warn = true)
                tones.error()
            }
            else -> {
                val all = done == total
                showFeedback("✓ Geprüft: $where · $progress${if (all) " · ALLES GEPRÜFT" else ""}", error = false)
                if (all) tones.done() else tones.ok()
            }
        }
        r.found.firstOrNull()?.let { recycler.scrollToPosition(it.second) }
        return newly.isNotEmpty()
    }

    /** „Rückgängig“ im Prüfmodus: die zuletzt geprüften Werte wieder als ungeprüft markieren. */
    private fun undoCheck() {
        val last = checkUndo.removeLastOrNull()
        if (last == null) { Toast.makeText(this, "Nichts zurückzunehmen", Toast.LENGTH_SHORT).show(); return }
        list.uncheck(last)
        adapter.notifyDataSetChanged()
        updateStatus()
        if (persist()) showFeedback("↶ Prüfung zurückgenommen: ${last.size} ${if (last.size == 1) "Wert" else "Werte"}", error = false)
    }

    internal fun afterCheckReset() {
        checkUndo.clear()
        adapter.notifyDataSetChanged()
        updateStatus()
        invalidateOptionsMenu()
    }

    /**
     * Kurzfassung eines Werts für die Rückmeldeleiste: Ein QR-Code mit vielen Zeilen würde die
     * Leiste sonst über den halben Bildschirm aufziehen.
     */
    private fun short(raw: String): String {
        val parts = ScanList.splitValues(raw)
        val first = parts.firstOrNull() ?: raw.trim()
        val head = if (first.length > 60) first.take(57) + "…" else first
        return if (parts.size > 1) "$head … (${parts.size} Werte)" else head
    }

    /**
     * Warnung „steht auch in Liste …“ – aber nicht für Werte der Soll-Liste: die gehören ausdrücklich
     * hierher (z. B. Wareneingang gegen die Packliste einer anderen Liste).
     */
    private fun otherWarning(values: List<String>): String? =
        OtherLists.warning(others, if (list.expected.isEmpty()) values else values.filter { it !in list.expected })

    /** Zielmenge gerade erreicht → nächste Palette anbieten (nur beim Übergang, nicht bei jedem Scan). */
    private fun offerNext(before: Boolean) {
        if (!before && list.targetReached()) recycler.post { if (!isFinishing) tools.nextPalette(auto = true) }
    }

    private fun pushUndo(entry: Int) {
        undoStack.addLast(entry)
        if (undoStack.size > 500) undoStack.removeFirst()
    }

    /** Erfolgston – bei erreichter Zielmenge der auffällige Doppelton. */
    private fun signalOk() = if (list.targetReached()) tones.done() else tones.ok()

    private fun targetNote(): String = if (list.targetReached()) " · ZIEL ERREICHT (${list.target} von ${list.target})" else ""

    /** Speichert die Liste. Bei einem Fehler (z. B. Speicher voll) Meldung statt Absturz. */
    internal fun persist(): Boolean = try {
        ListStore.save(this, list, withInfo = false)
        infoDirty = true
        true
    } catch (e: Exception) {
        showFeedback("✗ Nicht gespeichert – ist der Gerätespeicher voll?", error = true)
        tones.error()
        false
    }

    private fun colSuffix(col: Int) = if (list.columns.size > 1) ", Spalte \"${list.columns[col]}\"" else ""

    internal fun updateStatus() {
        val (r, c) = list.nextSlot()
        val next = if (list.columns.size > 1) "Zeile ${r + 1} → ${list.columns[c]}" else "Zeile ${r + 1}"
        val parts = mutableListOf<String>()
        if (list.checkMode) {
            parts += "PRÜFMODUS"
            parts += "Geprüft: ${list.checkedRows()} von ${list.filledRows().size} Zeilen"
            if (list.closed) parts += "abgeschlossen"
            statusText.text = parts.joinToString(" · ")
            input.isEnabled = true
            addButton.isEnabled = true
            addButton.text = "Prüfen"
            return
        }
        addButton.text = "Hinzufügen"
        if (list.rangeMode && !list.genexis) parts += rangeStart?.let { "BEREICH · von ${short(it)} → letzte Nummer scannen" } ?: "BEREICH · erste Nummer scannen"
        if (list.checked.isNotEmpty()) parts += "Geprüft: ${list.checkedRows()} von ${list.filledRows().size}"
        if (list.closed) parts += "ABGESCHLOSSEN"
        if (list.genexis) parts += "Multidata-QR-Code"
        list.target?.let { parts += "Ziel: ${list.completeRows()} von $it" }
        if (list.expected.isNotEmpty()) parts += "Soll-Liste: ${list.foundExpected()} von ${list.expected.size}"
        if (list.rules.any { it != null }) parts += "Formatprüfung"
        parts += "${list.valueCount()} Einträge"
        if (!list.targetReached() && !list.closed) parts += "Nächster Scan: $next"
        statusText.text = parts.joinToString(" · ")
        input.isEnabled = !list.closed
        addButton.isEnabled = !list.closed
    }

    /** Rückmeldeleiste: rot = abgelehnt, orange = übernommen mit Warnung, grün = übernommen. */
    internal fun showFeedback(text: String, error: Boolean, warn: Boolean = false) {
        feedbackText.text = text
        val color = when {
            error -> R.color.feedback_error
            warn -> R.color.feedback_warn
            else -> R.color.feedback_ok
        }
        feedbackText.setBackgroundColor(ContextCompat.getColor(this, color))
    }

    private fun scrollToEnd() {
        if (list.rows.isNotEmpty()) recycler.scrollToPosition(list.rows.size - 1)
    }


    // ---------- Bearbeiten ----------

    /** Abgeschlossene Liste: nichts ändern, Hinweis zeigen. */
    private fun blockedByClose(): Boolean {
        if (list.closed) Toast.makeText(this, "Liste ist abgeschlossen – ⋮ → „Liste wieder öffnen“", Toast.LENGTH_SHORT).show()
        return list.closed
    }

    private fun confirmDeleteRow(pos: Int) {
        if (pos !in list.rows.indices || blockedByClose()) return
        if (list.checkMode) { Toast.makeText(this, "Im Prüfmodus wird nichts gelöscht – Prüfmodus erst ausschalten", Toast.LENGTH_SHORT).show(); return }
        val values = list.rows[pos].cells.filter { it.isNotEmpty() }.joinToString(", ")
        AlertDialog.Builder(this)
            .setTitle("Zeile ${pos + 1} löschen?")
            .setMessage(values)
            .setPositiveButton("Löschen") { _, _ ->
                list.removeRow(pos)
                undoStack.clear()   // Zeilennummern haben sich verschoben
                persist()
                adapter.notifyDataSetChanged()
                updateStatus()
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun undo() {
        if (list.checkMode) { undoCheck(); return }
        if (rangeStart != null) {
            rangeStart = null
            updateStatus()
            showFeedback("↶ Bereichsanfang verworfen – erste Nummer neu scannen", error = false)
            return
        }
        if (blockedByClose()) return
        val message = when (val u = list.undoScan(undoStack.removeLastOrNull())) {
            null -> { Toast.makeText(this, "Liste ist leer", Toast.LENGTH_SHORT).show(); return }
            is Undone.Rows -> "↶ Entfernt: ${u.count} ${if (u.count == 1) "Zeile" else "Zeilen"}"
            is Undone.Value -> "↶ Entfernt: ${short(u.value)}"
            is Undone.Values -> "↶ Bereich entfernt: ${u.count} ${if (u.count == 1) "Nummer" else "Nummern"}"
        }
        adapter.notifyDataSetChanged()
        updateStatus()
        if (persist()) showFeedback(message, error = false)
    }

    // ---------- Export ----------

    private fun exportTo(uri: Uri) {
        try {
            contentResolver.openOutputStream(uri, "wt")?.use { Csv.write(it, list) }
            Toast.makeText(this, "CSV gespeichert", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Speichern fehlgeschlagen: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    /** Packliste: Speicherort wählen lassen ([ListTools.packList] fragt vorher die Kopfdaten ab). */
    internal fun savePack(info: PackInfo) {
        pendingPack = info
        packLauncher.launch(ListTools.packFileName(info.title))
    }

    private fun writePack(uri: Uri, info: PackInfo) {
        val copy = PackSheet.of(list)
        Thread {
            val result = runCatching {
                contentResolver.openOutputStream(uri, "wt")?.use { PackList.write(copy, info, it) } ?: error("Datei nicht beschreibbar")
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { Toast.makeText(this, "Packliste gespeichert", Toast.LENGTH_SHORT).show() }
                    .onFailure { Toast.makeText(this, "Speichern fehlgeschlagen: ${it.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun share() {
        try {
            Share.send(this, Csv.fileName(list), "text/csv", list.name) { Csv.write(it, list) }
        } catch (e: Exception) {
            Toast.makeText(this, "Teilen fehlgeschlagen: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    // ---------- Menü ----------

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.list_menu, menu)
        menu.findItem(R.id.action_range)?.apply {
            isVisible = !list.genexis     // wie das Häkchen: nicht in Multidata-Listen
            isChecked = list.rangeMode
        }
        val checking = list.checkMode || list.checked.isNotEmpty()
        menu.findItem(R.id.action_check_missing)?.isVisible = checking
        menu.findItem(R.id.action_check_reset)?.isVisible = list.checked.isNotEmpty()
        menu.findItem(R.id.action_close)?.title = if (list.closed) "Liste wieder öffnen" else "Liste abschließen"
        val hasExpected = list.expected.isNotEmpty()
        menu.findItem(R.id.action_expected_missing)?.isVisible = hasExpected
        menu.findItem(R.id.action_expected_clear)?.isVisible = hasExpected
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        android.R.id.home -> { finish(); true }
        R.id.action_undo -> { undo(); true }
        R.id.action_export -> { exportLauncher.launch(Csv.fileName(list)); true }
        R.id.action_share -> { share(); true }
        R.id.action_packlist -> { tools.packList(); true }
        R.id.action_close -> { tools.toggleClosed(); true }
        R.id.action_next -> { tools.nextPalette(auto = false); true }
        R.id.action_template -> { tools.saveTemplate(); true }
        R.id.action_range -> { rangeBox.isChecked = !list.rangeMode; true }   // Häkchen schaltet über setRangeMode
        R.id.action_check_missing -> { tools.showUnchecked(); true }
        R.id.action_check_reset -> { tools.resetCheck(); true }
        R.id.action_rules -> { tools.editRules(); true }
        R.id.action_target -> { tools.editTarget(); true }
        R.id.action_expected_load -> { expectedLauncher.launch(arrayOf("*/*")); true }
        R.id.action_expected_missing -> { tools.showMissing(); true }
        R.id.action_expected_clear -> { tools.clearExpected(); true }
        R.id.action_manual -> {
            input.requestFocus()
            getSystemService(InputMethodManager::class.java)?.showSoftInput(input, 0)
            true
        }
        else -> super.onOptionsItemSelected(item)
    }
}

/** Baut die Tabellenzeilen (feste Spaltenbreiten, damit Kopf und Zeilen übereinanderliegen). */
object Table {
    private const val NR_WIDTH = 52
    private const val CELL_WIDTH = 190
    private const val TIME_WIDTH = 160

    private fun cell(ctx: Context, widthDp: Int, bold: Boolean = false, alignEnd: Boolean = false) =
        TextView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(ctx.dp(widthDp), ViewGroup.LayoutParams.WRAP_CONTENT)
            setPadding(ctx.dp(8), ctx.dp(10), ctx.dp(8), ctx.dp(10))
            textSize = 15f
            if (bold) setTypeface(typeface, Typeface.BOLD)
            if (alignEnd) gravity = Gravity.END
            setTextIsSelectable(false)
        }

    fun makeRow(ctx: Context, list: ScanList): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = RecyclerView.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        addView(cell(ctx, NR_WIDTH, alignEnd = true))
        list.columns.forEach { _ -> addView(cell(ctx, CELL_WIDTH)) }
        if (list.withTimestamp) addView(cell(ctx, TIME_WIDTH))
    }

    fun fillHeader(header: LinearLayout, list: ScanList) {
        val ctx = header.context
        header.removeAllViews()
        header.addView(cell(ctx, NR_WIDTH, bold = true, alignEnd = true).apply { text = "Nr" })
        list.columns.forEach { name -> header.addView(cell(ctx, CELL_WIDTH, bold = true).apply { text = name }) }
        if (list.withTimestamp) header.addView(cell(ctx, TIME_WIDTH, bold = true).apply { text = "Zeit" })
    }
}

private class RowAdapter(
    private val list: ScanList,
    private val onLongClick: (Int) -> Unit,
) : RecyclerView.Adapter<RowAdapter.VH>() {

    class VH(val row: LinearLayout) : RecyclerView.ViewHolder(row)

    override fun getItemCount() = list.rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = VH(Table.makeRow(parent.context, list))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val ctx = holder.row.context
        val row = list.rows[position]
        val (nextRow, nextCol) = list.nextSlot()
        val stripe = ContextCompat.getColor(ctx, R.color.row_stripe)
        val highlight = ContextCompat.getColor(ctx, R.color.next_cell)
        val checkedColor = ContextCompat.getColor(ctx, R.color.row_checked)
        val checking = list.checkMode || list.checked.isNotEmpty()

        holder.row.setBackgroundColor(
            when {
                checking && list.isRowChecked(row) -> checkedColor   // im Prüfmodus gescannt
                position % 2 == 1 -> stripe
                else -> Color.TRANSPARENT
            },
        )
        (holder.row.getChildAt(0) as TextView).text = (position + 1).toString()
        row.cells.forEachIndexed { i, value ->
            val tv = holder.row.getChildAt(1 + i) as TextView
            tv.text = value
            tv.setBackgroundColor(if (!list.checkMode && position == nextRow && i == nextCol) highlight else Color.TRANSPARENT)
        }
        if (list.withTimestamp) {
            (holder.row.getChildAt(1 + list.columns.size) as TextView).text = Csv.formatTime(row.time)
        }
        holder.row.setOnLongClickListener {
            onLongClick(holder.bindingAdapterPosition)
            true
        }
    }
}
