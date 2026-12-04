package de.oejendorferdamm.dammapp.ui

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import de.oejendorferdamm.dammapp.daten.Kern
import de.oejendorferdamm.dammapp.kern.Vertretung
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Vertretungsplan: Original öffnen (passende App) oder als PDF – die Tabelle selbst gezeichnet, geht für .docx und .odt gleich */
object PlanPdf {
    private const val BREITE = 842; private const val HOEHE = 595; private const val RAND = 24f

    /** Tabellen des Plans (Word-Form) als PDF, A4 quer, Zellbreiten wie im Original */
    fun zeichnen(xml: String, titel: String, ziel: File) {
        val doc = PdfDocument()
        val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 8.5f }
        val kopf = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13f; isFakeBoldText = true }
        val linie = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 0.6f; color = 0xFF888888.toInt() }
        var nr = 0
        var seite: PdfDocument.Page? = null
        var y = 0f
        fun neueSeite() {
            seite?.let(doc::finishPage)
            seite = doc.startPage(PdfDocument.PageInfo.Builder(BREITE, HOEHE, ++nr).create())
            y = RAND
            if (nr == 1) { seite!!.canvas.drawText(titel, RAND, y + 13f, kopf); y += 24f }
        }
        neueSeite()
        for (tbl in Vertretung.treffer("""<w:tbl[ >][\s\S]*?</w:tbl>""", xml, 0)) {
            val zeilen = Vertretung.zeilen(tbl)
            val grenzen = zeilen.flatMap { z -> z.flatMap { listOf(it.von, it.bis) } }.toSortedSet().toList()
            val gesamt = ((grenzen.lastOrNull() ?: 1) - (grenzen.firstOrNull() ?: 0)).coerceAtLeast(1)
            val faktor = (BREITE - 2 * RAND) / gesamt
            for (z in zeilen) {
                // ohne Breiten (selten): gleich breite Spalten
                val zellen = if (grenzen.size < 2) z.mapIndexed { i, c -> Triple(c, i.toFloat() / z.size * (BREITE - 2 * RAND), (BREITE - 2 * RAND) / z.size) }
                    else z.filter { it.bis > it.von }.map { Triple(it, (it.von - grenzen.first()) * faktor, (it.bis - it.von) * faktor) }
                val satz = zellen.map { (c, _, w) ->
                    val t = Vertretung.treffer("""<w:p[ >][\s\S]*?</w:p>""", c.xml, 0).map(Vertretung::text).filter { it.isNotEmpty() }.joinToString("\n")
                    StaticLayout.Builder.obtain(t, 0, t.length, text, (w - 6).toInt().coerceAtLeast(10)).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
                }
                val h = (satz.maxOfOrNull { it.height } ?: 0) + 6f
                if (y + h > HOEHE - RAND) neueSeite()
                val cv = seite!!.canvas
                zellen.forEachIndexed { i, (_, x, w) ->
                    cv.drawRect(RAND + x, y, RAND + x + w, y + h, linie)
                    cv.save(); cv.translate(RAND + x + 3, y + 3); satz[i].draw(cv); cv.restore()
                }
                y += h
            }
            y += 12f
        }
        seite?.let(doc::finishPage)
        ziel.outputStream().use(doc::writeTo)
        doc.close()
    }

    /** Original laden und öffnen bzw. als PDF zeigen; Fehler als Meldung */
    suspend fun oeffnen(c: Context, name: String, pdf: Boolean) {
        runCatching {
            val f = withContext(Dispatchers.IO) {
                val d = Vertretung.originalLaden(Kern.einstellungen.vertretungLink, Kern.geheim.freigabe, name)
                val ordner = File(c.cacheDir, "plan").apply { mkdirs() }
                if (!pdf) File(ordner, name.replace("/", "-")).apply { writeBytes(d) }
                else {
                    val xml = Vertretung.dokument(d) ?: throw java.io.IOException("Die Datei ließ sich nicht lesen.")
                    val titel = name.replace(Regex("(?i)\\.(docx|odt)$"), "")
                    File(ordner, "$titel.pdf").also { zeichnen(xml, "Vertretungsplan – $titel", it) }
                }
            }
            val u = FileProvider.getUriForFile(c, "${c.packageName}.fileprovider", f)
            val typ = if (pdf) "application/pdf" else android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"
            c.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW).setDataAndType(u, typ).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), if (pdf) "PDF öffnen" else "Vertretungsplan öffnen")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { Kern.meldung = "Vertretungsplan nicht geöffnet: " + (it.message ?: "Fehler") }
    }
}
