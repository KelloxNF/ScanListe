package de.lager.app

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.Menu
import android.view.MenuItem
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import de.scanportal.app.DataWedge
import de.scanportal.app.R
import de.scanportal.app.Kiosk
import de.scanportal.app.Share
import de.scanportal.app.Tones
import de.scanportal.app.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lager: Palette scannen (QR-Code), Lagerplatz von Hand eingeben, Mail über Gmail an die
 * eingestellte Adresse. Die App selbst bleibt offline – sie übergibt die fertige Mail an die Gmail-App.
 */
class LagerActivity : AppCompatActivity() {

    private lateinit var palletInput: EditText
    private lateinit var placeInput: AutoCompleteTextView
    private lateinit var sendButton: Button
    private lateinit var feedback: TextView
    private lateinit var recipient: TextView
    private lateinit var historyBox: LinearLayout
    private lateinit var tones: Tones

    /** Roher Inhalt des zuletzt gescannten QR-Codes; null = Palette wurde von Hand eingegeben. */
    private var scannedRaw: String? = null
    private var settingText = false
    private var history: List<Einlagerung> = emptyList()
    private var receiverRegistered = false

    private val scanReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val raw = intent.getStringExtra(DataWedge.EXTRA_DATA)?.trim().orEmpty()
            if (raw.isNotEmpty()) onPalletScanned(raw)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Lager"
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        tones = Tones(this)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(16))
        }
        fun add(v: android.view.View, top: Int = 10) = body.addView(v,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) })
        fun step(t: String) = TextView(this).apply { text = t; textSize = 15f; setTypeface(typeface, Typeface.BOLD) }

        recipient = TextView(this).apply { textSize = 13f; setTextColor(Color.GRAY) }
        add(recipient, 0)

        add(step("1  Palette scannen"))
        palletInput = EditText(this).apply {
            id = R.id.lager_pallet
            hint = "QR-Code der Palette scannen (oder eintippen)"
            textSize = 18f
            maxLines = 1
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            imeOptions = EditorInfo.IME_ACTION_NEXT
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { if (!settingText) scannedRaw = null }   // von Hand geändert
            })
        }
        add(palletInput, 4)

        add(step("2  Lagerplatz eingeben"), 14)
        placeInput = AutoCompleteTextView(this).apply {
            id = R.id.lager_place
            hint = "z. B. A-03-2"
            textSize = 22f
            maxLines = 1
            threshold = 1
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, action, event ->
                val enter = action == EditorInfo.IME_ACTION_SEND || action == EditorInfo.IME_ACTION_DONE ||
                    (event?.keyCode == KeyEvent.KEYCODE_ENTER && event.action == KeyEvent.ACTION_DOWN)
                if (enter) send()
                enter
            }
        }
        add(placeInput, 4)

        sendButton = Button(this).apply {
            text = "Per Gmail senden"
            textSize = 18f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(GREEN) }
            setOnClickListener { send() }
        }
        body.addView(sendButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)).apply { topMargin = dp(14) })

        feedback = TextView(this).apply {
            textSize = 15f
            minHeight = dp(44)
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        add(feedback, 12)
        say("Bereit – Palette scannen", BAR_IDLE)

        add(step("Zuletzt eingelagert"), 18)
        historyBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        add(historyBox, 4)

        setContentView(ScrollView(this).apply { addView(body) })
        reloadHistory()
    }

    override fun onResume() {
        super.onResume()
        ContextCompat.registerReceiver(this, scanReceiver, IntentFilter(DataWedge.SCAN_ACTION), ContextCompat.RECEIVER_EXPORTED)
        receiverRegistered = true
        renderRecipient()
    }

    override fun onPause() {
        super.onPause()
        if (receiverRegistered) { unregisterReceiver(scanReceiver); receiverRegistered = false }
    }

    override fun onDestroy() {
        super.onDestroy()
        tones.release()
    }

    // ------------------------------------------------------------ Ablauf

    private fun onPalletScanned(raw: String) {
        val replaced = palletInput.text.isNotBlank()
        settingText = true
        palletInput.setText(LagerMail.label(raw))
        settingText = false
        scannedRaw = raw
        tones.ok()
        say((if (replaced) "Palette ersetzt: " else "✓ Palette: ") + LagerMail.label(raw) + " – jetzt Lagerplatz eingeben", BAR_OK)
        placeInput.requestFocus()
        placeInput.post {
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                ?.showSoftInput(placeInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun send() {
        val pallet = scannedRaw ?: palletInput.text.toString().trim()
        val place = placeInput.text.toString().trim()
        when {
            pallet.isEmpty() -> { fail("Erst die Palette scannen."); palletInput.requestFocus(); return }
            place.isEmpty() -> { fail("Lagerplatz eingeben."); placeInput.requestFocus(); return }
        }
        val to = LagerStore.email(this)
        if (!LagerStore.validEmail(to)) {
            fail("Keine Empfänger-Adresse eingestellt.")
            askEmail { send() }
            return
        }
        val e = Einlagerung(pallet, place, System.currentTimeMillis())
        if (!openMail(to, e)) return
        try {
            history = LagerStore.add(this, e)
        } catch (ex: Exception) {
            Toast.makeText(this, "Mail übergeben, aber Verlauf nicht gespeichert – Speicher voll?", Toast.LENGTH_LONG).show()
        }
        renderHistory()
        settingText = true
        palletInput.setText("")
        settingText = false
        scannedRaw = null
        placeInput.setText("")
        palletInput.requestFocus()
        say("✓ An Gmail übergeben: ${LagerMail.label(pallet)} → $place. In Gmail auf „Senden“ tippen.", BAR_OK)
    }

    /** Öffnet die fertige Mail in Gmail; ohne Gmail die Auswahl der Mail-Apps. false = keine Mail-App. */
    private fun openMail(to: String, e: Einlagerung): Boolean {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
            .putExtra(Intent.EXTRA_EMAIL, arrayOf(to))
            .putExtra(Intent.EXTRA_SUBJECT, LagerMail.subject(e))
            .putExtra(Intent.EXTRA_TEXT, LagerMail.body(e))
        Kiosk.beforeExternal(this)   // im Sperrmodus kurz lösen, sonst blockiert Android Gmail
        return try {
            startActivity(Intent(intent).setPackage(GMAIL))
            true
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent.createChooser(intent, "Mail senden mit"))
                true
            } catch (_: ActivityNotFoundException) {
                fail("Keine Mail-App gefunden – bitte Gmail installieren.")
                false
            }
        }
    }

    private fun resend(e: Einlagerung) {
        val to = LagerStore.email(this)
        if (!LagerStore.validEmail(to)) { askEmail { resend(e) }; return }
        AlertDialog.Builder(this)
            .setTitle("Erneut senden?")
            .setMessage("${LagerMail.label(e.pallet)} → Platz ${e.place}\n(${stamp(e.time)})\n\nan $to")
            .setPositiveButton("Senden") { _, _ -> if (openMail(to, e)) say("✓ Erneut an Gmail übergeben", BAR_OK) }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    // ------------------------------------------------------------ Einstellungen

    private fun askEmail(then: (() -> Unit)? = null) {
        Kiosk.requirePin(this, "Empfänger-Adresse") {
            val f = EditText(this).apply {
                hint = "name@firma.de"
                setText(LagerStore.email(this@LagerActivity))
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                maxLines = 1
            }
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(24), dp(8), dp(24), 0)
                addView(f)
                addView(TextView(context).apply {
                    text = "An diese Adresse geht jede Einlagerung. Gesendet wird über die Gmail-App des Geräts – dort einmal mit dem Firmenkonto anmelden."
                    textSize = 13f
                    setTextColor(Color.GRAY)
                    setPadding(0, dp(6), 0, 0)
                })
            }
            val d = AlertDialog.Builder(this)
                .setTitle("Empfänger-Adresse (Lager)")
                .setView(box)
                .setPositiveButton("Speichern", null)
                .setNegativeButton("Abbrechen", null)
                .create()
            d.setOnShowListener {
                d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val v = f.text.toString().trim()
                    if (!LagerStore.validEmail(v)) { f.error = "Keine gültige E-Mail-Adresse"; return@setOnClickListener }
                    if (!LagerStore.setEmail(this, v)) { f.error = "Nicht gespeichert – Speicher voll?"; return@setOnClickListener }
                    d.dismiss()
                    renderRecipient()
                    then?.invoke()
                }
            }
            d.show()
        }
    }

    private fun renderRecipient() {
        val to = LagerStore.email(this)
        recipient.text = if (to.isBlank()) "Empfänger: noch nicht eingestellt (⋮ → Empfänger-Adresse)" else "Empfänger: $to"
    }

    // ------------------------------------------------------------ Verlauf

    private fun reloadHistory() {
        Thread {
            val h = LagerStore.load(this)
            runOnUiThread { if (!isFinishing) { history = h; renderHistory() } }
        }.start()
    }

    private fun renderHistory() {
        placeInput.setAdapter(ArrayAdapter(this, android.R.layout.simple_dropdown_item_1line, LagerStore.recentPlaces(history)))
        historyBox.removeAllViews()
        if (history.isEmpty()) {
            historyBox.addView(TextView(this).apply { text = "Noch nichts eingelagert."; setTextColor(Color.GRAY) })
            return
        }
        history.take(30).forEach { e ->
            historyBox.addView(TextView(this).apply {
                text = "${stamp(e.time)}   ${LagerMail.label(e.pallet)}  →  ${e.place}"
                textSize = 14f
                setPadding(dp(4), dp(10), dp(4), dp(10))
                isClickable = true
                val ta = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
                background = ta.getDrawable(0); ta.recycle()
                setOnClickListener { resend(e) }
            })
        }
        if (history.size > 30) historyBox.addView(TextView(this).apply {
            text = "… und ${history.size - 30} weitere (⋮ → Verlauf als CSV teilen)"; setTextColor(Color.GRAY)
        })
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, "Empfänger-Adresse …")
        menu.add(0, 2, 0, "Verlauf als CSV teilen …")
        menu.add(0, 3, 0, "Verlauf leeren …")
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> finish()
            1 -> askEmail()
            2 -> if (history.isEmpty()) Toast.makeText(this, "Noch nichts eingelagert.", Toast.LENGTH_SHORT).show()
                else runCatching {
                    val name = "Einlagerungen_" + SimpleDateFormat("yyyy-MM-dd", Locale.GERMANY).format(Date()) + ".csv"
                    Share.send(this, name, "text/csv", "Einlagerungen") { de.scanportal.app.ExcelCsv.write(it, LagerStore.csv(history)) }
                }.onFailure { Toast.makeText(this, "Teilen fehlgeschlagen: ${it.message}", Toast.LENGTH_LONG).show() }
            3 -> Kiosk.requirePin(this, "Verlauf leeren") {
                AlertDialog.Builder(this)
                    .setTitle("Verlauf leeren?")
                    .setMessage("Alle ${history.size} Einträge werden vom Gerät gelöscht. Die gesendeten Mails bleiben davon unberührt.")
                    .setPositiveButton("Leeren") { _, _ -> LagerStore.clear(this); history = emptyList(); renderHistory() }
                    .setNegativeButton("Abbrechen", null)
                    .show()
            }
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    // ------------------------------------------------------------ Hilfen

    private fun say(text: String, color: Int) {
        feedback.text = text
        feedback.setTextColor(if (color == BAR_IDLE) Color.DKGRAY else Color.WHITE)
        feedback.background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(color) }
    }

    private fun fail(text: String) { say("✗ $text", BAR_ERR); tones.error() }

    private fun stamp(t: Long) = SimpleDateFormat("dd.MM. HH:mm", Locale.GERMANY).format(Date(t))

    companion object {
        const val GMAIL = "com.google.android.gm"
        val GREEN = Color.rgb(46, 107, 79)
        val BAR_IDLE = Color.rgb(230, 233, 237)
        val BAR_OK = Color.rgb(46, 125, 50)
        val BAR_ERR = Color.rgb(198, 40, 40)
    }
}
