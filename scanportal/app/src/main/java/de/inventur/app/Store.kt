package de.inventur.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Kurzinfo einer Inventur für Übersicht und Gesamtübersicht – ohne die ganze Inventur im Speicher. */
data class InventoryInfo(val id: String, val customer: String, val stichtag: String, val closed: Boolean, val summary: Summary) {
    fun title(): String = "$customer – ${Dates.display(stichtag)}"
}

/** Speichert jede Inventur als JSON-Datei im privaten App-Speicher (inventuren/<id>.json). */
object InventoryStore {

    private fun dir(ctx: Context): File = File(ctx.filesDir, "inventuren").apply { mkdirs() }
    private fun file(ctx: Context, id: String) = File(dir(ctx), "$id.json")

    fun newId(): String = UUID.randomUUID().toString()

    private fun jsonFiles(ctx: Context): Array<File> = dir(ctx).listFiles { f -> f.isFile && f.extension == "json" } ?: emptyArray()

    /** Alle Inventuren vollständig geladen (z. B. für den Tagesbericht). Für die Übersicht reicht [infos]. */
    fun all(ctx: Context): List<Inventory> =
        jsonFiles(ctx)
            .mapNotNull { f -> runCatching { fromJson(JSONObject(f.readText())) }.getOrNull() }
            .sortedWith(compareByDescending<Inventory> { it.stichtag }.thenBy { it.customer.name.lowercase() })

    fun load(ctx: Context, id: String): Inventory? {
        val f = file(ctx, id)
        if (!f.exists()) return null
        return runCatching { fromJson(JSONObject(f.readText())) }.getOrNull()
    }

    /** Wird bei jedem Speichern/Löschen in dieser App erhöht – Teil von [stamp]. */
    private val versions = HashMap<String, Int>()

    private fun bump(id: String) = synchronized(versions) { versions[id] = (versions[id] ?: 0) + 1 }

    /**
     * Kennzeichen des gespeicherten Stands: ändert sich bei jedem Speichern (auch durch andere Bildschirme)
     * und wenn die Datei von außen ersetzt wurde (Datensicherung eingespielt). So muss ein Bildschirm die
     * Inventur nur neu laden, wenn sich wirklich etwas geändert hat.
     */
    fun stamp(ctx: Context, id: String): String {
        val f = file(ctx, id)
        return "${synchronized(versions) { versions[id] ?: 0 }}:${f.lastModified()}:${f.length()}"
    }

    /** Wirft eine Exception, wenn nicht gespeichert werden konnte (z. B. Speicher voll). */
    fun save(ctx: Context, inv: Inventory) {
        inv.updated = System.currentTimeMillis()
        writeAtomic(file(ctx, inv.id), toJson(inv).toString())
        bump(inv.id)
    }

    fun delete(ctx: Context, id: String) {
        file(ctx, id).delete()
        bump(id)
    }

    /**
     * Je Inventur-Datei die Kurzinfo für die Übersicht und den Kunden – unveränderte Dateien werden nicht
     * erneut eingelesen. Früher wurden bei jeder Rückkehr zur Übersicht alle Inventuren komplett geladen.
     */
    private class Entry(val stamp: String, val info: InventoryInfo, val updated: Long)
    private val cache = HashMap<String, Entry>()

    private fun entries(ctx: Context): List<Entry> = synchronized(cache) {
        val files = jsonFiles(ctx)
        val out = files.mapNotNull { f ->
            val id = f.nameWithoutExtension
            val st = stamp(ctx, id)
            cache[id]?.takeIf { it.stamp == st }
                ?: runCatching { fromJson(JSONObject(f.readText())) }.getOrNull()?.let { inv ->
                    Entry(st, InventoryInfo(inv.id, inv.customer.name, inv.stichtag, inv.closed, inv.summary()), inv.updated)
                        .also { cache[id] = it }
                }
        }
        cache.keys.retainAll(files.map { it.nameWithoutExtension }.toSet())
        out
    }

    /** Kurzinfos aller Inventuren, neuester Stichtag zuerst (wie [all]). */
    fun infos(ctx: Context): List<InventoryInfo> =
        entries(ctx).map { it.info }.sortedWith(compareByDescending<InventoryInfo> { it.stichtag }.thenBy { it.customer.lowercase() })

    /** Bekannte Kunden aus früheren Inventuren (je Name einmal), für Kunden-Felder mit Vorschlägen. */
    fun customers(ctx: Context): List<Customer> =
        entries(ctx).sortedByDescending { it.updated }
            .distinctBy { it.info.customer.trim().lowercase() }
            .map { Customer(it.info.customer) }
            .filter { it.name.isNotBlank() }
            .sortedBy { it.name.lowercase() }

    fun writeAtomic(target: File, text: String) = de.scanportal.app.SafeFile.write(target, text)

    fun toJson(inv: Inventory): JSONObject = JSONObject().apply {
        put("id", inv.id)
        put("customer", JSONObject().apply { put("name", inv.customer.name) })
        put("stichtag", inv.stichtag)
        put("counter", inv.counter)
        put("writer", inv.writer)
        put("place", inv.place)
        put("timeFrom", inv.timeFrom)
        put("timeTo", inv.timeTo)
        put("blind", inv.blind)
        put("closed", inv.closed)
        put("includeZero", inv.includeZero)
        if (inv.firstCounts.isNotEmpty()) put("firstCounts", JSONObject(inv.firstCounts as Map<*, *>))
        if (inv.sollChanges.isNotEmpty()) put("sollChanges", JSONObject(inv.sollChanges as Map<*, *>))
        put("created", inv.created)
        put("updated", inv.updated)
        put("articles", JSONArray().apply {
            inv.articles.forEach { a ->
                put(JSONObject().apply {
                    put("sku", a.sku); put("name", a.name); put("soll", a.soll); put("technik", a.technik)
                })
            }
        })
        put("counts", JSONArray().apply {
            inv.counts.forEach { c ->
                put(JSONObject().apply {
                    put("sku", c.sku); put("zone", c.zone); put("qty", c.qty); put("time", c.time)
                })
            }
        })
        put("estimated", JSONArray(inv.estimated.toList()))
        put("notes", JSONObject(inv.notes as Map<*, *>))
    }

    fun fromJson(o: JSONObject): Inventory {
        val c = o.getJSONObject("customer")
        val arts = o.getJSONArray("articles")
        val cnts = o.getJSONArray("counts")
        val est = o.optJSONArray("estimated") ?: JSONArray()
        val notesJson = o.optJSONObject("notes") ?: JSONObject()
        val notes = mutableMapOf<String, String>()
        notesJson.keys().forEach { k -> notes[k] = notesJson.optString(k) }
        return Inventory(
            id = o.getString("id"),
            customer = Customer(c.optString("name")),
            stichtag = o.optString("stichtag"),
            counter = o.optString("counter"),
            writer = o.optString("writer"),
            place = o.optString("place"),
            timeFrom = o.optString("timeFrom"),
            timeTo = o.optString("timeTo"),
            blind = o.optBoolean("blind"),
            closed = o.optBoolean("closed"),
            articles = MutableList(arts.length()) { i ->
                val a = arts.getJSONObject(i)
                Article(a.getString("sku"), a.optString("name"), a.optInt("soll"), a.optInt("technik"))
            },
            counts = MutableList(cnts.length()) { i ->
                val x = cnts.getJSONObject(i)
                CountEntry(x.getString("sku"), x.optString("zone"), x.optInt("qty"), x.optLong("time"))
            },
            estimated = MutableList(est.length()) { est.getString(it) }.toMutableSet(),
            notes = notes,
            created = o.optLong("created"),
            updated = o.optLong("updated"),
            includeZero = o.optBoolean("includeZero"),
            firstCounts = mutableMapOf<String, Int>().apply {
                o.optJSONObject("firstCounts")?.let { f -> f.keys().forEach { k -> put(k, f.optInt(k)) } }
            },
            sollChanges = mutableMapOf<String, Int>().apply {
                o.optJSONObject("sollChanges")?.let { f -> f.keys().forEach { k -> put(k, f.optInt(k)) } }
            },
        )
    }
}

/**
 * Merkt sich je Kunde, welcher Barcode zu welchen Artikelnummern gehört.
 * Ein Barcode kann mehreren Artikeln gehören (z. B. Neu- und Refware mit gleicher EAN).
 */
object BarcodeStore {

    private fun file(ctx: Context) = File(ctx.filesDir, "barcodes.json")

    /** Im Speicher gehalten, damit nicht bei jedem Scan die Datei gelesen wird. */
    private var cache: JSONObject? = null

    private fun read(ctx: Context): JSONObject = cache
        ?: runCatching { JSONObject(file(ctx).readText()) }.getOrDefault(JSONObject()).also { cache = it }

    /**
     * Speichert und liefert false, wenn das nicht ging (z. B. Speicher voll). Dann wird der
     * Zwischenspeicher verworfen, damit er wieder genau dem Stand in der Datei entspricht.
     */
    private fun write(ctx: Context, root: JSONObject): Boolean = try {
        InventoryStore.writeAtomic(file(ctx), root.toString())
        cache = root
        true
    } catch (e: Exception) {
        cache = null
        false
    }

    private fun key(customer: String) = customer.trim().lowercase()

    /** Zwischenspeicher verwerfen, z. B. nach dem Einspielen einer Datensicherung. */
    fun invalidate() { cache = null }

    /** Zuordnungen mitnehmen, wenn ein Kunde umbenannt wird. */
    fun renameCustomer(ctx: Context, from: String, to: String): Boolean {
        if (key(from) == key(to)) return true
        val root = read(ctx)
        val old = root.optJSONObject(key(from)) ?: return true
        if (root.has(key(to))) return true
        root.put(key(to), old); root.remove(key(from))
        return write(ctx, root)
    }

    fun lookup(ctx: Context, customer: String, barcode: String): List<String> {
        val c = read(ctx).optJSONObject(key(customer)) ?: return emptyList()
        val a = c.optJSONArray(barcode.trim()) ?: return emptyList()
        return List(a.length()) { a.getString(it) }
    }

    /** false = nicht gespeichert (Speicher voll). */
    fun assign(ctx: Context, customer: String, barcode: String, skus: List<String>): Boolean {
        val root = read(ctx)
        val c = root.optJSONObject(key(customer)) ?: JSONObject().also { root.put(key(customer), it) }
        if (skus.isEmpty()) c.remove(barcode.trim()) else c.put(barcode.trim(), JSONArray(skus))
        return write(ctx, root)
    }

    /** false = nicht gespeichert (Speicher voll). */
    fun clear(ctx: Context, customer: String): Boolean {
        val root = read(ctx)
        root.remove(key(customer))
        return write(ctx, root)
    }

    fun count(ctx: Context, customer: String): Int = read(ctx).optJSONObject(key(customer))?.length() ?: 0
}

/**
 * Eigene Artikelbezeichnungen je Kunde (Artikelnummer → Bezeichnung).
 * Werden bei jedem neuen Import dieses Kunden automatisch wieder angewendet.
 */
object NameStore {

    private fun file(ctx: Context) = File(ctx.filesDir, "namen.json")

    private fun read(ctx: Context): JSONObject =
        runCatching { JSONObject(file(ctx).readText()) }.getOrDefault(JSONObject())

    private fun key(customer: String) = customer.trim().lowercase()

    fun all(ctx: Context, customer: String): Map<String, String> {
        val c = read(ctx).optJSONObject(key(customer)) ?: return emptyMap()
        val out = HashMap<String, String>()
        c.keys().forEach { k -> out[k] = c.optString(k) }
        return out
    }

    private fun write(ctx: Context, root: JSONObject): Boolean =
        runCatching { InventoryStore.writeAtomic(file(ctx), root.toString()) }.isSuccess

    /** false = nicht gespeichert (Speicher voll). */
    fun put(ctx: Context, customer: String, sku: String, name: String?): Boolean {
        val root = read(ctx)
        val c = root.optJSONObject(key(customer)) ?: JSONObject().also { root.put(key(customer), it) }
        if (name.isNullOrBlank()) c.remove(sku) else c.put(sku, name.trim())
        return write(ctx, root)
    }

    /** Eigene Bezeichnungen mitnehmen, wenn ein Kunde umbenannt wird. */
    fun renameCustomer(ctx: Context, from: String, to: String): Boolean {
        if (key(from) == key(to)) return true
        val root = read(ctx)
        val old = root.optJSONObject(key(from)) ?: return true
        if (root.has(key(to))) return true
        root.put(key(to), old); root.remove(key(from))
        return write(ctx, root)
    }

    /** Wendet gespeicherte Bezeichnungen auf importierte Artikel an. */
    fun apply(ctx: Context, customer: String, articles: List<Article>): List<Article> {
        val names = all(ctx, customer)
        if (names.isEmpty()) return articles
        return articles.map { a -> names[a.sku]?.takeIf { it.isNotBlank() }?.let { a.copy(name = it) } ?: a }
    }
}

/** Feste Angaben: Absenderzeile (Packliste, Tagesbericht) und Zählbereiche. */
object Settings {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun sender(ctx: Context): String = prefs(ctx).getString("sender", "") ?: ""
    const val DEFAULT_ZONES = "Versand,Lager,Außenlager"

    fun zones(ctx: Context): List<String> =
        (prefs(ctx).getString("zones", DEFAULT_ZONES) ?: DEFAULT_ZONES)
            .split(",").map { it.trim() }.filter { it.isNotEmpty() }.distinct().ifEmpty { listOf("A") }

    /**
     * Einmalige Umstellung der alten Bereichsnamen A/B/C auf Versand/Lager/Außenlager –
     * in den Einstellungen und in bereits gespeicherten Zählungen.
     */
    fun migrateZones(ctx: Context) {
        val p = prefs(ctx)
        if (p.getBoolean("zones_migrated_v2", false)) return
        val current = p.getString("zones", null)
        if (current == null || current.replace(" ", "") == "A,B,C") {
            val map = mapOf("A" to "Versand", "B" to "Lager", "C" to "Außenlager")
            p.edit().putString("zones", DEFAULT_ZONES).apply()
            for (inv in InventoryStore.all(ctx)) {
                if (inv.counts.none { it.zone in map }) continue
                val renamed = inv.counts.map { c -> map[c.zone]?.let { c.copy(zone = it) } ?: c }
                inv.replaceCounts(renamed)
                runCatching { InventoryStore.save(ctx, inv) }
            }
        }
        p.edit().putBoolean("zones_migrated_v2", true).apply()
    }

    fun save(ctx: Context, sender: String, zones: String) {
        prefs(ctx).edit()
            .putString("sender", sender.trim())
            .remove("footer")   // früher fürs Anschreiben
            .remove("ceo")
            .putString("zones", zones)
            .apply()
    }
}
