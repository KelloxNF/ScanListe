package de.scanliste.app

import de.scanportal.app.R
import de.scanportal.app.DataWedge
import de.scanportal.app.ScanHint
import de.scanportal.app.dp

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.floatingactionbutton.FloatingActionButton
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Übersicht aller Listen. */
class MainActivity : AppCompatActivity() {

    private companion object {
        const val MAX_COLUMNS = 10
        const val MENU_EXPORT = 1
        const val MENU_DAY = 2
        const val MENU_TEMPLATES = 3
    }

    private lateinit var adapter: ListsAdapter
    private val tools = OverviewTools(this)
    private lateinit var emptyView: TextView

    /** Scans in der Übersicht landen nirgends, darauf weisen wir deutlich hin. */
    private val scanHint = ScanHint(this) { "Scan nicht gespeichert – bitte zuerst eine Liste öffnen" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        DataWedge.ensureProfile(this)

        emptyView = findViewById(R.id.empty)
        val recycler = findViewById<RecyclerView>(R.id.recycler)
        adapter = ListsAdapter(
            onClick = { open(it.id) },
            onLongClick = { showListMenu(it) },
        )
        recycler.layoutManager = LinearLayoutManager(this)
        recycler.addItemDecoration(DividerItemDecoration(this, DividerItemDecoration.VERTICAL))
        recycler.adapter = adapter

        findViewById<FloatingActionButton>(R.id.fab).setOnClickListener { tools.newList { showCreateDialog() } }
    }

    override fun onCreateOptionsMenu(menu: android.view.Menu): Boolean {
        menu.add(0, MENU_EXPORT, 0, "Sammelexport …")
        menu.add(0, MENU_DAY, 1, "Tagesbericht …")
        menu.add(0, MENU_TEMPLATES, 2, "Vorlagen …")
        return true
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean = when (item.itemId) {
        android.R.id.home -> { finish(); true }
        MENU_EXPORT -> { tools.combinedExport(); true }
        MENU_DAY -> { tools.dailyReport(); true }
        MENU_TEMPLATES -> { tools.manageTemplates(); true }
        else -> super.onOptionsItemSelected(item)
    }

    override fun onResume() {
        super.onResume()
        scanHint.register()
        reload()
    }

    override fun onPause() {
        super.onPause()
        scanHint.unregister()
    }

    private fun reload() {
        val lists = ListStore.infos(this)
        adapter.submit(lists)
        emptyView.visibility = if (lists.isEmpty()) View.VISIBLE else View.GONE
    }

    internal fun open(id: String) {
        startActivity(Intent(this, ListActivity::class.java).putExtra(ListActivity.EXTRA_ID, id))
    }

    internal fun trySave(list: ScanList): Boolean = try {
        ListStore.save(this, list)
        true
    } catch (e: Exception) {
        Toast.makeText(this, "Speichern fehlgeschlagen – ist der Gerätespeicher voll?", Toast.LENGTH_LONG).show()
        false
    }

    /**
     * „Neue Liste“: Name, Spaltenanzahl (Spalten heißen vorgegeben „Spalte 1 … n“, änderbar),
     * je Spalte optional eine Formatierung (beginnt mit / Länge – leer = Werte so übernehmen),
     * Zeitstempel und Multidata-QR-Code. Multidata-QR-Code ist nur hier wählbar.
     */
    /** Offener Dialog „Neue Liste“ (für Tests). */
    internal var createDialog: AlertDialog? = null
        private set

    internal fun showCreateDialog(): AlertDialog {
        val pad = dp(24)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, dp(8), pad, dp(8)) }
        fun label(t: String, top: Int = 12, size: Float = 14f) = TextView(this).apply {
            text = t; textSize = size; setPadding(0, dp(top), 0, 0)
        }
        fun field(hint: String, value: String = "", number: Boolean = false, caps: Boolean = false) = EditText(this).apply {
            this.hint = hint
            setText(value)
            maxLines = 1
            inputType = when {
                number -> InputType.TYPE_CLASS_NUMBER
                caps -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            }
        }

        box.addView(label("Name", 0))
        val nameInput = field("Name der Liste", "Liste " + SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY).format(Date()))
            .apply { id = R.id.input_name; selectAll() }
        box.addView(nameInput)

        box.addView(label("Spaltenanzahl (1–$MAX_COLUMNS)"))
        val countInput = field("1", "1", number = true).apply { id = R.id.input_column_count }
        box.addView(countInput)

        class Col(val name: EditText, val prefixes: EditText, val length: EditText)
        val cols = ArrayList<Col>()
        val colBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(colBox)
        box.addView(label("Formatierung ist freiwillig: „beginnt mit“ (mehrere mit Komma) und/oder Länge. Leer = Werte werden so übernommen. Die Dublettenprüfung gilt immer.", 6, 12f))

        fun rebuild(n: Int) {
            while (cols.size < n) {
                val i = cols.size + 1
                val c = Col(
                    field("Name", "Spalte $i"),
                    field("beginnt mit (leer = egal)", caps = true),
                    field("Länge", number = true),
                )
                c.name.tag = "column_name_$i"
                val fmt = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                fmt.addView(c.prefixes, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f))
                fmt.addView(c.length, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val block = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                block.addView(label("Spalte $i", 12, 15f).apply { setTypeface(typeface, android.graphics.Typeface.BOLD) })
                block.addView(c.name)
                block.addView(fmt)
                colBox.addView(block)
                cols += c
            }
            while (cols.size > n) { cols.removeAt(cols.size - 1); colBox.removeViewAt(colBox.childCount - 1) }
        }
        rebuild(1)
        countInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                val n = s?.toString()?.trim()?.toIntOrNull() ?: return
                rebuild(n.coerceIn(1, MAX_COLUMNS))
            }
        })

        val timestamp = CheckBox(this).apply { id = R.id.check_timestamp; text = "Zeitstempel je Zeile"; textSize = 15f }
        box.addView(timestamp, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        val genexis = CheckBox(this).apply { id = R.id.check_genexis; text = "Multidata-QR-Code"; textSize = 15f }
        box.addView(genexis)
        box.addView(label("Ein QR-Code mit mehreren Werten füllt ganze Zeilen: je Zeile so viele Werte wie Spalten, in Spaltenreihenfolge. Nur beim Anlegen wählbar.", 0, 12f))

        val dialog = AlertDialog.Builder(this)
            .setTitle("Neue Liste")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Anlegen", null)
            .setNegativeButton("Abbrechen", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val n = countInput.text.toString().trim().toIntOrNull()
                if (n == null || n !in 1..MAX_COLUMNS) {
                    countInput.error = "1 bis $MAX_COLUMNS"
                    return@setOnClickListener
                }
                rebuild(n)
                val names = cols.mapIndexed { i, c -> c.name.text.toString().trim().ifEmpty { "Spalte ${i + 1}" } }
                val list = ScanList(
                    id = ListStore.newId(),
                    name = nameInput.text.toString().trim().ifEmpty { "Neue Liste" },
                    columns = names.toMutableList(),
                    withTimestamp = timestamp.isChecked,
                    genexis = genexis.isChecked,
                )
                cols.forEachIndexed { i, c -> list.rules[i] = ColumnRule.parse(c.prefixes.text.toString(), c.length.text.toString()) }
                dialog.dismiss()
                if (trySave(list)) open(list.id)
            }
        }
        dialog.setOnDismissListener { if (createDialog === dialog) createDialog = null }
        createDialog = dialog
        dialog.show()
        return dialog
    }

    private fun showListMenu(list: ListInfo) {
        AlertDialog.Builder(this)
            .setTitle(list.name)
            .setItems(arrayOf("Umbenennen", if (list.closed) "Wieder öffnen" else "Abschließen", "Löschen")) { _, which ->
                when (which) {
                    0 -> showRenameDialog(list)
                    1 -> ListStore.load(this, list.id)?.let { l ->
                        l.closed = !l.closed
                        trySave(l)
                        reload()
                    }
                    2 -> confirmDelete(list)
                }
            }
            .show()
    }

    private fun showRenameDialog(info: ListInfo) {
        val input = EditText(this).apply {
            imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            setText(info.name)
            selectAll()
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val container = android.widget.FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle("Umbenennen")
            .setView(container)
            .setPositiveButton("OK") { _, _ ->
                val name = input.text.toString().trim()
                val list = ListStore.load(this, info.id)
                if (name.isNotEmpty() && list != null) {
                    list.name = name
                    trySave(list)
                    reload()
                }
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun confirmDelete(list: ListInfo) {
        AlertDialog.Builder(this)
            .setTitle("Liste löschen?")
            .setMessage("\"${list.name}\" mit ${list.count} Einträgen wird endgültig gelöscht.")
            .setPositiveButton("Löschen") { _, _ ->
                ListStore.delete(this, list.id)
                reload()
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }
}

private class ListsAdapter(
    private val onClick: (ListInfo) -> Unit,
    private val onLongClick: (ListInfo) -> Unit,
) : RecyclerView.Adapter<ListsAdapter.VH>() {

    private var items: List<ListInfo> = emptyList()

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val title: TextView = view.findViewById(R.id.title)
        val subtitle: TextView = view.findViewById(R.id.subtitle)
    }

    fun submit(lists: List<ListInfo>) {
        items = lists
        notifyDataSetChanged()
    }

    override fun getItemCount() = items.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(LayoutInflater.from(parent.context).inflate(R.layout.item_list, parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val list = items[position]
        holder.title.text = if (list.closed) "✓ ${list.name}" else list.name
        holder.subtitle.text = "${list.count} Einträge · Spalten: ${list.columns.joinToString(", ")} · " +
            "geändert ${Csv.formatTime(list.updated)}" + if (list.closed) " · abgeschlossen" else ""
        holder.itemView.setOnClickListener { onClick(list) }
        holder.itemView.setOnLongClickListener { onLongClick(list); true }
    }
}
