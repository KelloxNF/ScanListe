package de.inventur.app

import de.scanportal.app.dp

import android.os.Bundle
import android.view.MenuItem
import android.widget.ScrollView
import androidx.appcompat.app.AppCompatActivity

/** Feste Angaben: Absenderzeile (Packliste, Tagesbericht) und Zählbereiche. */
class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Colors.init(this)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        title = "Einstellungen"

        val form = vbox(16)
        form.addView(label("Absenderzeile (auf Packliste und Tagesbericht)"))
        val sender = field("Firma GmbH | Straße 1 | 12345 Ort").apply { setText(Settings.sender(this@SettingsActivity)) }
        form.addView(sender)

        form.addView(label("Zählbereiche (mit Komma getrennt)"))
        val zones = field(Settings.DEFAULT_ZONES).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setText(Settings.zones(this@SettingsActivity).joinToString(","))
        }
        form.addView(zones)
        form.addView(text("Standard: Versand,Lager,Außenlager – z. B. auch Halle 1,Halle 2,Technik", 12f, color = Colors.grey))

        form.addView(button("Speichern") {
            Settings.save(this, sender.text.toString(), zones.text.toString())
            toast("Gespeichert")
            finish()
        }.apply { minHeight = dp(56) })

        setContentView(ScrollView(this).apply { addView(form) })
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }
}
