package de.lager.app

import android.content.Context
import de.scanliste.app.PackCode
import de.scanportal.app.SafeFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Eine Einlagerung: welche Palette (Inhalt des QR-Codes) auf welchen Platz, wann. */
data class Einlagerung(val pallet: String, val place: String, val time: Long)

/** Betreff und Text der Einlagerungs-Mail. Reine Funktionen (testbar). */
object LagerMail {
    private fun stamp(t: Long) = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY).format(Date(t))

    /** Zeilen des gescannten QR-Codes ohne Leerzeilen. */
    private fun lines(raw: String) = raw.split('\n', '\r').map { it.trim() }.filter { it.isNotEmpty() }

    /** Kurzname der Palette: bei einem Packlisten-Code deren Bezeichnung, sonst die erste Zeile. */
    fun label(raw: String): String {
        PackCode.decode(raw)?.let { p ->
            val name = p.title.ifBlank { "Packliste" }
            return if (p.parts > 1) "$name (Teil ${p.part}/${p.parts})" else name
        }
        val first = lines(raw).firstOrNull() ?: ""
        val more = lines(raw).size - 1
        return (if (first.length > 60) first.take(57) + "…" else first) + if (more > 0) " (+$more)" else ""
    }

    fun subject(e: Einlagerung) = "Einlagerung: ${label(e.pallet)} → Platz ${e.place}"

    fun body(e: Einlagerung): String = buildString {
        append("Palette: ${label(e.pallet)}\n")
        append("Lagerplatz: ${e.place}\n")
        append("Eingelagert: ${stamp(e.time)}\n")
        val pack = PackCode.decode(e.pallet)
        if (pack != null) {
            append("\nInhalt laut Packliste (${pack.rows.size} Geräte")
            if (pack.parts > 1) append(", Teil ${pack.part} von ${pack.parts}, gesamt ${pack.total}")
            append("):\n")
            pack.rows.forEachIndexed { i, r -> append("${i + 1}. ${r.filter { it.isNotEmpty() }.joinToString(" · ")}\n") }
        } else {
            val l = lines(e.pallet)
            if (l.size > 1) {
                append("\nInhalt des QR-Codes:\n")
                l.forEach { append("$it\n") }
            }
        }
        append("\n— gesendet mit Scan-Portal")
    }
}

/** Empfänger-Adresse (in den gemeinsamen Einstellungen, damit sie in der Datensicherung steckt) und Verlauf. */
object LagerStore {
    private const val PREFS = "settings"
    private const val KEY_MAIL = "lager_email"
    const val FILE = "lager.json"
    private const val MAX = 300

    fun email(ctx: Context): String = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MAIL, "") ?: ""
    fun setEmail(ctx: Context, v: String) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_MAIL, v.trim()).commit()

    /** Einfache Prüfung der Adresse (ohne Android-Klassen, damit testbar). */
    fun validEmail(v: String) = Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$").matches(v.trim())

    fun toJson(list: List<Einlagerung>): String = JSONArray().apply {
        list.forEach { put(JSONObject().put("pallet", it.pallet).put("place", it.place).put("time", it.time)) }
    }.toString()

    fun fromJson(text: String): List<Einlagerung> = runCatching {
        val a = JSONArray(text)
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            Einlagerung(o.optString("pallet"), o.optString("place"), o.optLong("time"))
        }
    }.getOrDefault(emptyList())

    private fun file(ctx: Context) = File(ctx.filesDir, FILE)

    /** Neueste zuerst. */
    fun load(ctx: Context): List<Einlagerung> = file(ctx).takeIf { it.isFile }?.let { fromJson(it.readText()) } ?: emptyList()

    /** Fügt vorne an und kürzt auf die letzten [MAX]. Wirft bei Speicherfehler. */
    fun add(ctx: Context, e: Einlagerung): List<Einlagerung> {
        val list = (listOf(e) + load(ctx)).take(MAX)
        SafeFile.write(file(ctx), toJson(list))
        return list
    }

    fun clear(ctx: Context) { file(ctx).delete() }

    /** Zuletzt benutzte Plätze für die Vorschlagsliste, ohne Dubletten. */
    fun recentPlaces(list: List<Einlagerung>, n: Int = 50) = list.map { it.place }.filter { it.isNotBlank() }.distinct().take(n)

    fun csv(list: List<Einlagerung>): String = buildString {
        append(de.scanportal.app.ExcelCsv.line(listOf("Zeit", "Palette", "Lagerplatz")))
        val f = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY)
        list.forEach { append(de.scanportal.app.ExcelCsv.line(listOf(f.format(Date(it.time)), LagerMail.label(it.pallet), it.place))) }
    }
}
