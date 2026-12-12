package de.inventur.app

import de.scanportal.app.DataWedge
import de.scanportal.app.PortalActivity

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.appcompat.app.AppCompatDelegate
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Durchlauf auf einem echten Android (Emulator): Import der echten Bestandsübersicht,
 * alle Bildschirme öffnen, Scan simulieren, PDFs erzeugen. Screenshots landen in files/shots.
 */
@RunWith(AndroidJUnit4::class)
class SmokeTest {

    private val instr = InstrumentationRegistry.getInstrumentation()
    private val ctx = instr.targetContext
    private val shots = File(ctx.filesDir, "shots").apply { mkdirs() }

    private fun shot(name: String) {
        instr.waitForIdleSync()
        Thread.sleep(1200)
        val bmp = instr.uiAutomation.takeScreenshot() ?: return
        File(shots, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun renderPdf(file: File, prefix: String): Int {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                for (i in 0 until r.pageCount) {
                    r.openPage(i).use { p ->
                        val bmp = Bitmap.createBitmap(p.width * 2, p.height * 2, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                        File(shots, "${prefix}_${i + 1}.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    }
                }
                return r.pageCount
            }
        }
    }

    @Test
    fun fullFlow() {
        Settings.save(ctx, "Sehrlocka GmbH | Walter-White-Street 22 | 12345 Antartica", Settings.DEFAULT_ZONES)
        val bytes = instr.context.assets.open("bestand_testkunde.xlsx").use { it.readBytes() }
        val imp = Importer.read(bytes)
        assertEquals(23, imp.articles.size)

        val inv = Inventory(
            id = "smoke", customer = Customer("Testkunde"),
            stichtag = "2026-09-30", counter = "Holly Molly", writer = "Lucky Luke",
            place = "Hauptgebäude", timeFrom = "08:00", timeTo = "11:00", blind = false, closed = false,
            articles = imp.articles.toMutableList(), counts = mutableListOf(), estimated = mutableSetOf(),
            notes = mutableMapOf(), created = 1, updated = 1,
        )
        val counts = listOf(
            Triple("TST20002937Ref", "Versand", 17), Triple("TST20002937Ref", "Außenlager", 32),
            Triple("TST20003013", "Versand", 26),
            Triple("TST20003013Ref", "Versand", 62), Triple("TST20003013Ref", "Lager", 2), Triple("TST20003013Ref", "Außenlager", 50),
            Triple("TST20003096", "Versand", 34), Triple("TST20003096", "Lager", 4), Triple("TST20003096", "Außenlager", 395),
            Triple("TST20003062", "Versand", 103), Triple("TST20002966", "Versand", 320),
            Triple("TST000004", "Versand", 55), Triple("TST000002", "Versand", 938),
        )
        counts.forEachIndexed { i, (s, z, q) -> inv.addCount(CountEntry(s, z, q, i.toLong())) }
        inv.notes["TST20003096"] = "1 Karton beschädigt, Rest in Technik prüfen"
        inv.rename("TST20002966", "FRITZ!Fon X6 schwarz (umbenannt)")
        InventoryStore.save(ctx, inv)
        // Kurzinfos für die Übersicht: aus dem Zwischenspeicher, aber nach jedem Speichern aktuell
        val st1 = InventoryStore.stamp(ctx, inv.id)
        assertEquals(inv.summary(), InventoryStore.infos(ctx).single { it.id == inv.id }.summary)
        inv.counter = "Holly Molly"
        InventoryStore.save(ctx, inv)
        assertTrue(st1 != InventoryStore.stamp(ctx, inv.id))
        assertEquals("Testkunde", InventoryStore.infos(ctx).single { it.id == inv.id }.customer)

        // PDFs
        val stock = File(shots, "bestandsaufstellung.pdf")
        stock.outputStream().use { Documents.stockList(inv, it) }
        val sheet = File(shots, "zaehlliste.pdf")
        sheet.outputStream().use { Documents.countSheet(inv, Settings.zones(ctx), it) }
        assertTrue(renderPdf(stock, "pdf_bestandsaufstellung") >= 1)
        assertTrue(renderPdf(sheet, "pdf_zaehlliste") >= 1)
        // Option „Artikel mit Bestand 0 aufführen“
        inv.includeZero = true
        val stock0 = File(shots, "bestandsaufstellung_mit_0.pdf")
        stock0.outputStream().use { Documents.stockList(inv, it) }
        val sheet0 = File(shots, "zaehlliste_mit_0.pdf")
        sheet0.outputStream().use { Documents.countSheet(inv, Settings.zones(ctx), it) }
        assertTrue(renderPdf(stock0, "pdf_bestandsaufstellung_mit_0") >= 1)
        assertTrue(renderPdf(sheet0, "pdf_zaehlliste_mit_0") >= 1)
        // Sehr viele Zählbereiche: automatisch Querformat
        val sheetWide = File(shots, "zaehlliste_9_bereiche.pdf")
        sheetWide.outputStream().use { Documents.countSheet(inv, (1..9).map { "Bereich $it" }, it) }
        assertTrue(renderPdf(sheetWide, "pdf_zaehlliste_9_bereiche") >= 1)
        inv.includeZero = false

        // Bildschirme
        ActivityScenario.launch(PortalActivity::class.java).use { shot("0_portal") }
        // Lager: Packlisten-QR scannen, Platz eintippen (Gmail gibt es im Emulator nicht – nicht senden)
        de.lager.app.LagerStore.setEmail(ctx, "lager@example.com")
        de.lager.app.LagerStore.clear(ctx)
        ActivityScenario.launch(de.lager.app.LagerActivity::class.java).use { sc ->
            instr.waitForIdleSync(); Thread.sleep(400)
            val code = de.scanliste.app.PackCode.encode("Palette 7", listOf(listOf("GNXS0001", "Z.0001"), listOf("GNXS0002", "Z.0002"))).first()
            ctx.sendBroadcast(Intent(DataWedge.SCAN_ACTION).setPackage(ctx.packageName).putExtra(DataWedge.EXTRA_DATA, code))
            instr.waitForIdleSync(); Thread.sleep(600)
            sc.onActivity { a ->
                assertEquals("Palette 7", a.findViewById<android.widget.EditText>(de.scanportal.app.R.id.lager_pallet).text.toString())
                a.findViewById<android.widget.EditText>(de.scanportal.app.R.id.lager_place).setText("A-03-2")
            }
            instr.waitForIdleSync()
            shot("0e_lager")
        }
        // Sperrmodus: Einstell-Dialog (nicht einschalten – das Anheften würde den Testlauf blockieren)
        ActivityScenario.launch(PortalActivity::class.java).use { sc ->
            sc.onActivity { de.scanportal.app.Kiosk.showSettings(it) }
            shot("0i_sperrmodus")
        }
        assertFalse(de.scanportal.app.Kiosk.isOn(ctx))
        ActivityScenario.launch(de.scanliste.app.MainActivity::class.java).use { sc ->
            shot("0_scanliste")
            // Dialog „Neue Liste“: 3 Spalten → „Spalte 1…3“, Multidata-QR-Code nur hier wählbar
            sc.onActivity { a ->
                val d = a.showCreateDialog()
                d.findViewById<android.widget.EditText>(de.scanportal.app.R.id.input_column_count)!!.setText("3")
                d.findViewById<android.widget.CheckBox>(de.scanportal.app.R.id.check_genexis)!!.isChecked = true
            }
            shot("0a_neue_liste")
            sc.onActivity { a -> a.createDialog?.dismiss() }
        }

        // Multidata-QR-Code: ein QR-Code mit 3 Paaren landet in 3 Zeilen
        val gx = de.scanliste.app.ScanList(
            de.scanliste.app.ListStore.newId(), "Genexis Test", mutableListOf("Seriennummer", "PON-SN"),
            withTimestamp = true, genexis = true,
        )
        de.scanliste.app.ListStore.save(ctx, gx)
        val gxIntent = Intent(ctx, de.scanliste.app.ListActivity::class.java).putExtra(de.scanliste.app.ListActivity.EXTRA_ID, gx.id)
        ActivityScenario.launch<de.scanliste.app.ListActivity>(gxIntent).use {
            instr.waitForIdleSync(); Thread.sleep(400)
            ctx.sendBroadcast(Intent(DataWedge.SCAN_ACTION).setPackage(ctx.packageName)
                .putExtra(DataWedge.EXTRA_DATA, "GNXS05DFA614\nZ.0225460513\nGNXS05DFA61A\nZ.0225460516\nGNXS05DFA6EE\nZ.0225460580"))
            instr.waitForIdleSync(); Thread.sleep(600)
            // Einzelner Barcode im Multidata-Modus: Fehlermeldung, nichts übernehmen
            ctx.sendBroadcast(Intent(DataWedge.SCAN_ACTION).setPackage(ctx.packageName)
                .putExtra(DataWedge.EXTRA_DATA, "4006381333931"))
            instr.waitForIdleSync(); Thread.sleep(600)
            shot("0b_genexis")
            val saved = de.scanliste.app.ListStore.load(ctx, gx.id)!!
            assertEquals(3, saved.rows.size)
            assertEquals(6, saved.valueCount())
            assertEquals(listOf("GNXS05DFA61A", "Z.0225460516"), saved.rows[1].cells)
        }
        // Formatprüfung, Zielmenge, Soll-Liste: vertauschtes Paar wird erkannt, Status zeigt den Fortschritt
        de.scanliste.app.ListStore.load(ctx, gx.id)!!.let { l ->
            l.rules[0] = de.scanliste.app.ColumnRule(listOf("GNXS")); l.rules[1] = de.scanliste.app.ColumnRule(listOf("Z."))
            l.target = 5
            l.expected.addAll(listOf("GNXS05DFA614", "GNXS05DFA61A", "GNXS05DFA6EE", "GNXS05DFA6FE", "GNXS05DFA70A"))
            de.scanliste.app.ListStore.save(ctx, l)
        }
        ActivityScenario.launch<de.scanliste.app.ListActivity>(gxIntent).use {
            instr.waitForIdleSync(); Thread.sleep(400)
            ctx.sendBroadcast(Intent(DataWedge.SCAN_ACTION).setPackage(ctx.packageName)
                .putExtra(DataWedge.EXTRA_DATA, "Z.0225460588\nGNXS05DFA6FE"))
            instr.waitForIdleSync(); Thread.sleep(600)
            shot("0c_vertauscht")
            assertEquals(3, de.scanliste.app.ListStore.load(ctx, gx.id)!!.rows.size)
            ctx.sendBroadcast(Intent(DataWedge.SCAN_ACTION).setPackage(ctx.packageName)
                .putExtra(DataWedge.EXTRA_DATA, "GNXS05DFA6FE\nZ.0225460588\nGNXS05DFA70A\nZ.022546058E"))
            instr.waitForIdleSync(); Thread.sleep(600)
            shot("0d_ziel_erreicht")
            val l = de.scanliste.app.ListStore.load(ctx, gx.id)!!
            assertEquals(5, l.rows.size)
            assertTrue(l.targetReached())
            assertEquals(0, l.missing().size)
        }
        // Prüfmodus: Scans werden verglichen, nicht eingetragen – Einzelwert und Multidata-QR-Code
        ActivityScenario.launch<de.scanliste.app.ListActivity>(gxIntent).use { sc ->
            instr.waitForIdleSync(); Thread.sleep(400)
            sc.onActivity { it.findViewById<android.widget.CheckBox>(de.scanportal.app.R.id.check_mode).isChecked = true }
            instr.waitForIdleSync()
            ctx.sendBroadcast(Intent(DataWedge.SCAN_ACTION).setPackage(ctx.packageName)
                .putExtra(DataWedge.EXTRA_DATA, "Z.0225460516"))
            instr.waitForIdleSync(); Thread.sleep(600)
            ctx.sendBroadcast(Intent(DataWedge.SCAN_ACTION).setPackage(ctx.packageName)
                .putExtra(DataWedge.EXTRA_DATA, "GNXS05DFA6FE\nZ.0225460588\nGNXS0NICHTDA"))
            instr.waitForIdleSync(); Thread.sleep(600)
            shot("0d2_pruefmodus")
            val l = de.scanliste.app.ListStore.load(ctx, gx.id)!!
            assertEquals(5, l.rows.size)
            assertTrue(l.checkMode)
            assertEquals(2, l.checkedRows())
            assertEquals(listOf(0, 2, 4), l.uncheckedRows())
            sc.onActivity { it.findViewById<android.widget.CheckBox>(de.scanportal.app.R.id.check_mode).isChecked = false }
            instr.waitForIdleSync()
            assertFalse(de.scanliste.app.ListStore.load(ctx, gx.id)!!.checkMode)
        }
        // Bereich von–bis: erste und letzte Nummer scannen → alle dazwischen in der Liste
        val rg = de.scanliste.app.ScanList(id = "range-test", name = "Bereich Test", columns = mutableListOf("Seriennummer"), withTimestamp = false)
        rg.add("SN-0005")
        de.scanliste.app.ListStore.save(ctx, rg)
        val rgIntent = Intent(ctx, de.scanliste.app.ListActivity::class.java).putExtra(de.scanliste.app.ListActivity.EXTRA_ID, rg.id)
        ActivityScenario.launch<de.scanliste.app.ListActivity>(rgIntent).use { sc ->
            instr.waitForIdleSync(); Thread.sleep(400)
            sc.onActivity { it.findViewById<android.widget.CheckBox>(de.scanportal.app.R.id.range_mode).isChecked = true }
            instr.waitForIdleSync()
            ctx.sendBroadcast(Intent(DataWedge.SCAN_ACTION).setPackage(ctx.packageName).putExtra(DataWedge.EXTRA_DATA, "SN-0001"))
            instr.waitForIdleSync(); Thread.sleep(500)
            ctx.sendBroadcast(Intent(DataWedge.SCAN_ACTION).setPackage(ctx.packageName).putExtra(DataWedge.EXTRA_DATA, "SN-0012"))
            instr.waitForIdleSync(); Thread.sleep(600)
            shot("0d3_bereich")
            val l = de.scanliste.app.ListStore.load(ctx, rg.id)!!
            assertTrue(l.rangeMode)
            assertEquals(12, l.rows.size)                       // 0005 stand schon drin, 11 neu
            assertEquals("SN-0012", l.rows.last().cells[0])
            // dieselbe Option im Menü oben rechts (abhakbar)
            sc.onActivity { it.openOptionsMenu() }
            instr.waitForIdleSync(); Thread.sleep(600)
            shot("0d4_bereich_menue")
            instr.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
            instr.waitForIdleSync()
        }
        de.scanliste.app.ListStore.delete(ctx, rg.id)
        // Datensicherung: sichern, Liste löschen, einspielen → Liste ist wieder da
        val bak = File(ctx.cacheDir, "test-sicherung.zip")
        bak.outputStream().use { de.scanportal.app.Backup.write(ctx, it) }
        de.scanliste.app.ListStore.delete(ctx, gx.id)
        assertEquals(null, de.scanliste.app.ListStore.load(ctx, gx.id))
        val sum = bak.inputStream().use { de.scanportal.app.Backup.stage(ctx, it) }
        assertTrue(sum.lists >= 1)
        de.scanportal.app.Backup.apply(ctx)
        assertEquals(5, de.scanliste.app.ListStore.load(ctx, gx.id)!!.rows.size)

        // Doppelte Geräte über alle Listen: Wert aus „Genexis Test“ in neuer Liste → übernommen, aber Warnung
        val pal = de.scanliste.app.ScanList(de.scanliste.app.ListStore.newId(), "Palette 4", mutableListOf("Seriennummer"), withTimestamp = false)
        de.scanliste.app.ListStore.save(ctx, pal)
        val palIntent = Intent(ctx, de.scanliste.app.ListActivity::class.java).putExtra(de.scanliste.app.ListActivity.EXTRA_ID, pal.id)
        ActivityScenario.launch<de.scanliste.app.ListActivity>(palIntent).use {
            instr.waitForIdleSync(); Thread.sleep(1000)
            ctx.sendBroadcast(Intent(DataWedge.SCAN_ACTION).setPackage(ctx.packageName)
                .putExtra(DataWedge.EXTRA_DATA, "GNXS05DFA614"))
            instr.waitForIdleSync(); Thread.sleep(600)
            shot("0e_doppelt_andere_liste")
            assertEquals(1, de.scanliste.app.ListStore.load(ctx, pal.id)!!.rows.size)
        }
        // Kurzinfo der Übersicht (zwischengespeichert) folgt Änderungen an der Liste
        assertEquals(1, de.scanliste.app.ListStore.infos(ctx).single { it.id == pal.id }.count)
        de.scanliste.app.ListStore.load(ctx, pal.id)!!.let { it.name = "Palette 4 (umbenannt)"; de.scanliste.app.ListStore.save(ctx, it) }
        assertEquals("Palette 4 (umbenannt)", de.scanliste.app.ListStore.infos(ctx).single { it.id == pal.id }.name)
        de.scanliste.app.ListStore.load(ctx, pal.id)!!.let { it.name = "Palette 4"; de.scanliste.app.ListStore.save(ctx, it) }
        val idx = de.scanliste.app.OtherLists.load(ctx, pal.id)
        assertEquals("Genexis Test", idx["GNXS05DFA614"]?.listName)

        // Packliste (PDF): kurze Liste auf einer Seite, lange über mehrere Seiten
        val info = de.scanliste.app.PackInfo("Palette 3", "Testkunde GmbH", "Lieferschein 4711", Settings.sender(ctx))
        val pack = File(shots, "packliste.pdf")
        pack.outputStream().use { de.scanliste.app.PackList.write(de.scanliste.app.PackSheet.of(de.scanliste.app.ListStore.load(ctx, gx.id)!!), info, it) }
        assertEquals(2, renderPdf(pack, "pdf_packliste"))   // Packliste + Seite mit QR-Code
        val big2 = de.scanliste.app.ScanList("big", "Palette 9", mutableListOf("Seriennummer", "PON-SN"), withTimestamp = false)
        for (i in 1..90) { big2.add("GNXS05DF%04d".format(i)); big2.add("Z.02254%05d".format(i)) }
        big2.add("SEHR-LANGER-WERT-" + "X".repeat(120))   // wird in der Zelle mit „…“ gekürzt
        val packBig = File(shots, "packliste_lang.pdf")
        packBig.outputStream().use { de.scanliste.app.PackList.write(de.scanliste.app.PackSheet.of(big2), info.copy(note = ""), it) }
        val bigCodes = de.scanliste.app.PackCode.encode("Palette 9", de.scanliste.app.PackSheet.of(big2).rows).size
        assertEquals(de.scanliste.app.PackList.pageCount(91, bigCodes), renderPdf(packBig, "pdf_packliste_lang"))

        // Sammel-Packliste: Übersicht + je Liste eine Packliste
        val sammel = File(shots, "sammel_packliste.pdf")
        sammel.outputStream().use {
            de.scanliste.app.PackList.write(
                listOf(info to de.scanliste.app.PackSheet.of(de.scanliste.app.ListStore.load(ctx, gx.id)!!),
                    info.copy(title = "Palette 4") to de.scanliste.app.PackSheet.of(de.scanliste.app.ListStore.load(ctx, pal.id)!!)),
                info.copy(title = "Auftrag 4711"), it,
            )
        }
        assertTrue(renderPdf(sammel, "pdf_sammel") >= 5)

        // Wareneingang: QR-Code der Packliste scannen → Soll-Liste; danach Gerät scannen
        val we = de.scanliste.app.ScanList(de.scanliste.app.ListStore.newId(), "Wareneingang Palette 3", mutableListOf("Seriennummer", "PON-SN"),
            withTimestamp = true, genexis = true)
        de.scanliste.app.ListStore.save(ctx, we)
        val code = de.scanliste.app.PackCode.encode("Palette 3", de.scanliste.app.PackSheet.of(de.scanliste.app.ListStore.load(ctx, gx.id)!!).rows).single()
        val weIntent = Intent(ctx, de.scanliste.app.ListActivity::class.java).putExtra(de.scanliste.app.ListActivity.EXTRA_ID, we.id)
        ActivityScenario.launch<de.scanliste.app.ListActivity>(weIntent).use {
            instr.waitForIdleSync(); Thread.sleep(800)
            ctx.sendBroadcast(Intent(DataWedge.SCAN_ACTION).setPackage(ctx.packageName).putExtra(DataWedge.EXTRA_DATA, code))
            instr.waitForIdleSync(); Thread.sleep(600)
            shot("0f_wareneingang_soll")
            assertEquals(5, de.scanliste.app.ListStore.load(ctx, we.id)!!.expected.size)
            assertEquals(0, de.scanliste.app.ListStore.load(ctx, we.id)!!.rows.size)
            ctx.sendBroadcast(Intent(DataWedge.SCAN_ACTION).setPackage(ctx.packageName)
                .putExtra(DataWedge.EXTRA_DATA, "GNXS05DFA614\nZ.0225460513"))
            instr.waitForIdleSync(); Thread.sleep(600)
            assertEquals(1, de.scanliste.app.ListStore.load(ctx, we.id)!!.foundExpected())
        }

        // Liste abschließen: Scans werden abgelehnt
        de.scanliste.app.ListStore.load(ctx, pal.id)!!.let { it.closed = true; de.scanliste.app.ListStore.save(ctx, it) }
        ActivityScenario.launch<de.scanliste.app.ListActivity>(palIntent).use {
            instr.waitForIdleSync(); Thread.sleep(600)
            ctx.sendBroadcast(Intent(DataWedge.SCAN_ACTION).setPackage(ctx.packageName).putExtra(DataWedge.EXTRA_DATA, "NEU-123"))
            instr.waitForIdleSync(); Thread.sleep(600)
            shot("0g_abgeschlossen")
            assertEquals(1, de.scanliste.app.ListStore.load(ctx, pal.id)!!.rows.size)
        }

        // Packliste-Dialog: Kunde mit Vorschlägen (zuletzt benutzt + Kunden aus Inventuren)
        de.scanliste.app.CustomerPicker.remember(ctx, "Musterfirma GmbH")
        ActivityScenario.launch<de.scanliste.app.ListActivity>(gxIntent).use { sc ->
            instr.waitForIdleSync(); Thread.sleep(400)
            var dialog: androidx.appcompat.app.AlertDialog? = null
            sc.onActivity { dialog = it.tools.packList() }
            instr.waitForIdleSync(); Thread.sleep(800)
            sc.onActivity {
                // Feld suchen und Vorschläge aufklappen
                fun find(v: android.view.View): android.widget.AutoCompleteTextView? = when (v) {
                    is android.widget.AutoCompleteTextView -> v
                    is android.view.ViewGroup -> (0 until v.childCount).firstNotNullOfOrNull { find(v.getChildAt(it)) }
                    else -> null
                }
                dialog?.window?.decorView?.let(::find)?.let { f -> f.requestFocus(); f.showDropDown() }
            }
            instr.waitForIdleSync(); Thread.sleep(800)
            shot("0k_packliste_kunde")
        }
        assertEquals("Musterfirma GmbH", de.scanliste.app.CustomerPicker.recent(ctx).first())

        // Vorlage und Folgename
        val tpl = de.scanliste.app.ListTemplate.of(de.scanliste.app.ListStore.load(ctx, gx.id)!!, "Genexis-Palette 5")
        de.scanliste.app.TemplateStore.put(ctx, tpl)
        assertEquals("Genexis-Palette 5", de.scanliste.app.TemplateStore.all(ctx).single().name)
        ActivityScenario.launch(de.scanliste.app.MainActivity::class.java).use { shot("0h_listen_uebersicht") }

        // Tagesbericht von heute
        val day = de.scanliste.app.ListReports.day(java.time.LocalDate.now(),
            de.scanliste.app.ListStore.files(ctx).mapNotNull { de.scanliste.app.ListStore.loadFile(it) }, InventoryStore.all(ctx))
        assertTrue(day.devices >= 6)
        val dayPdf = File(shots, "tagesbericht.pdf")
        dayPdf.outputStream().use { de.scanliste.app.ListReports.dayPdf(day, Settings.sender(ctx), it) }
        assertEquals(1, renderPdf(dayPdf, "pdf_tagesbericht"))
        assertEquals(inv.id, InventoryStore.load(ctx, inv.id)!!.id)
        ActivityScenario.launch(MainActivity::class.java).use { shot("1_uebersicht") }
        ActivityScenario.launch(EditActivity::class.java).use { shot("2_neue_inventur") }

        val countIntent = Intent(ctx, CountActivity::class.java).putExtra(CountActivity.EXTRA_ID, inv.id)
        fun scan(code: String) {
            ctx.sendBroadcast(Intent(DataWedge.SCAN_ACTION).setPackage(ctx.packageName).putExtra(DataWedge.EXTRA_DATA, code))
            instr.waitForIdleSync(); Thread.sleep(400)
        }
        fun open(act: CountActivity, sku: String) = act.openArticle(InventoryStore.load(ctx, inv.id)!!.article(sku)!!)
        ActivityScenario.launch<CountActivity>(countIntent).use {
            shot("3_zaehlen")
            // Scan ohne geöffneten Artikel: nichts zählen, nur Hinweis
            scan("TST20002974")
            shot("4_scan_ohne_artikel")
            assertEquals(null, InventoryStore.load(ctx, inv.id)!!.counted("TST20002974"))
        }
        ActivityScenario.launch<CountActivity>(countIntent).use { sc ->
            // Feste Menge 20 je Scan, Artikel öffnen, zwei Scans, ein falscher Artikel
            sc.onActivity { act -> act.session.fixedOn = true; act.session.fixedN = 20; open(act, "TST20003013") }
            instr.waitForIdleSync(); Thread.sleep(500)
            scan("TST20003013"); scan("TST20003013")
            scan("TST20003096")   // falscher Artikel – darf nicht zählen
            shot("9_artikel_fenster")
            scan("TST20003013\nTST20003096")   // QR-Code mit mehreren Werten – darf nichts zählen
            val now = InventoryStore.load(ctx, inv.id)!!
            assertEquals(66, now.counted("TST20003013"))
            assertEquals(433, now.counted("TST20003096"))
        }
        ActivityScenario.launch<CountActivity>(countIntent).use { sc ->
            // Artikel-Bildschirm, dann „Mengen je Bereich korrigieren“
            sc.onActivity { act -> open(act, "TST20002974") }
            shot("8a_artikel_offen")
            sc.onActivity { act -> act.sheets.zones() }
            shot("8_korrigieren")
        }
        ActivityScenario.launch<CountActivity>(countIntent).use { sc ->
            // „Bestand stimmt“ bei bereits erfassten Mengen → Warnung
            sc.onActivity { act -> open(act, "TST20003096") }
            instr.waitForIdleSync(); Thread.sleep(500)
            sc.onActivity { act -> act.sheets.bestandStimmt() }
            shot("8b_bestand_stimmt_warnung")
        }
        ActivityScenario.launch<CountActivity>(countIntent).use { sc ->
            // Unbekannter Barcode bei geöffnetem Artikel → Zuordnen-Frage
            sc.onActivity { act -> open(act, "TST20002974") }
            scan("4006381333931")
            shot("5_barcode_zuordnen")
        }
        val resIntent = Intent(ctx, ResultActivity::class.java).putExtra(CountActivity.EXTRA_ID, inv.id)
        ActivityScenario.launch<ResultActivity>(resIntent).use { shot("6_ergebnis") }
        ActivityScenario.launch(SettingsActivity::class.java).use { shot("7_einstellungen") }

        // Dunkelmodus
        instr.runOnMainSync { AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES) }
        ActivityScenario.launch(PortalActivity::class.java).use { shot("n0_portal") }
        ActivityScenario.launch(MainActivity::class.java).use { shot("n1_uebersicht") }
        ActivityScenario.launch(EditActivity::class.java).use { shot("n2_neue_inventur") }
        ActivityScenario.launch<CountActivity>(countIntent).use { sc ->
            shot("n3_zaehlen")
            sc.onActivity { act -> open(act, "TST20003096") }
            instr.waitForIdleSync(); Thread.sleep(500)
            shot("n4_artikel_fenster")
        }
        ActivityScenario.launch<ResultActivity>(resIntent).use { shot("n6_ergebnis") }
        instr.runOnMainSync { AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM) }

        // Nachzählung der Differenzen
        ActivityScenario.launch<CountActivity>(countIntent).use { sc ->
            sc.onActivity { act ->
                val skus = act.session.startRecount()!!
                assertTrue(skus.isNotEmpty())
                act.overview.showRecount()
            }
            instr.waitForIdleSync(); Thread.sleep(400)
            shot("10_nachzaehlung")
            sc.onActivity { act -> open(act, "TST20003096") }
            instr.waitForIdleSync(); Thread.sleep(500)
            shot("11_nachzaehlung_artikel")
        }
        val after = InventoryStore.load(ctx, inv.id)!!
        assertEquals(433, after.firstCounts["TST20003096"])
        assertEquals(null, after.counted("TST20003096"))

        // Sperrmodus wirklich einschalten: App wird angeheftet (Ergebnis nur protokolliert – je nach
        // Android-Version fragt das System erst nach), danach wieder lösen und ausschalten
        de.scanportal.app.Kiosk.enable(ctx, "1234")
        de.scanportal.app.Kiosk.relockWanted = true
        assertTrue(de.scanportal.app.Kiosk.checkPin(ctx, "1234"))
        assertFalse(de.scanportal.app.Kiosk.checkPin(ctx, "4321"))
        ActivityScenario.launch(PortalActivity::class.java).use { sc ->
            instr.waitForIdleSync(); Thread.sleep(2000)
            shot("0j_angeheftet")
            File(shots, "kiosk.txt").writeText("pinned=" + de.scanportal.app.Kiosk.isPinned(ctx))
            sc.onActivity { runCatching { it.stopLockTask() } }
        }
        de.scanportal.app.Kiosk.disable(ctx)
    }
}
