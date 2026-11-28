package de.oejendorferdamm.dammapp.ui

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Share
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import de.oejendorferdamm.dammapp.kern.FussballPlan
import de.oejendorferdamm.dammapp.kern.Zeit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import de.oejendorferdamm.dammapp.daten.Kern
import de.oejendorferdamm.dammapp.kern.JSON
import de.oejendorferdamm.dammapp.kern.Nextcloud
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Fußballplatz: Pausenbelegung als Tabelle (heute + Woche) aus dem Fußball-Kalender der Schule, sonst nach Aushang.
 * Antippen öffnet die PDF-Pläne (zum Teilen, Speichern, Drucken).
 */
@Composable
fun FussballSeite(zurueck: () -> Unit) {
    var pdf by remember { mutableStateOf(false) }
    BackHandler(pdf) { pdf = false }
    if (pdf) { FussballPdfSeite { pdf = false }; return }
    val heute = Kern.schulTag
    val montag = heute.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
    Seite("Fußballplatz", zurueck, untertitel = Kern.schulTagName.replaceFirstChar { it.uppercase() }, aktionen = {
        IconButton({ pdf = true }) { Icon(Icons.Rounded.PictureAsPdf, "PDF-Plan") }
    }) {
        item {
            Card(onClick = { pdf = true }, shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(Kern.schulTagName.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    FussballTabelle(Kern.fussballHeute, gross = true)
                }
            }
        }
        item { Text("Diese Woche", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(start = 8.dp, top = 8.dp)) }
        items((0L until 5L).map { montag.plusDays(it) }) { d ->
            Card(onClick = { pdf = true }, shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(Zeit.wochentag(d) + ", " + d.dayOfMonth + "." + d.monthValue + ".", style = MaterialTheme.typography.titleSmall,
                        color = if (d == heute) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                    FussballTabelle(FussballPlan.tag(d, Kern.fussballTage[d.toString()]))
                }
            }
        }
        item {
            Text(if (Kern.fussballTage.isEmpty()) "ℹ️ Nach dem Aushang (ab November 2026) – den Fußball-Kalender kannst du in den Einstellungen → Schule eintragen."
                 else "ℹ️ Aus dem Fußball-Kalender der Schule; Tage ohne Eintrag nach dem Aushang.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Tabelle Pause × Platz: Turnhalle (blau) und Haus 1 (bunt), je Zelle Jahrgänge und ggf. Mädchenfußball */
@Composable
fun FussballTabelle(belegung: List<FussballPlan.Belegung>, gross: Boolean = false) {
    if (belegung.isEmpty()) { Text("Kein Fußball", color = MaterialTheme.colorScheme.onSurfaceVariant); return }
    val blau = Color(0xFF1A73E8); val bunt = Color(0xFFF29900)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Spacer(Modifier.width(if (gross) 72.dp else 60.dp))
            listOf("⚽ Turnhalle" to blau, "⚽ Haus 1 · bunt" to bunt).forEach { (t, f) ->
                Text(t, Modifier.weight(1f), style = if (gross) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium, color = f, fontWeight = FontWeight.Bold)
            }
        }
        for (p in 1..2) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("$p. Pause", Modifier.width(if (gross) 72.dp else 60.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            listOf("blau" to blau, "bunt" to bunt).forEach { (platz, f) ->
                val b = belegung.filter { it.pause == p && it.platz == platz }
                Column(Modifier.weight(1f).heightIn(min = if (gross) 56.dp else 40.dp).clip(RoundedCornerShape(14.dp)).background(f.copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
                    if (b.isEmpty()) Text("–", color = MaterialTheme.colorScheme.outline)
                    b.forEach { x ->
                        Text(x.klassen, style = if (gross) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
                        if (x.maedchen) Text("♀ Mädchen", Modifier.clip(RoundedCornerShape(50)).background(Color(0xFFD81B60)).padding(horizontal = 8.dp, vertical = 1.dp),
                            color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

/**
 * Fußballplatz-Pläne aus der Nextcloud der Schule (Ordner „DammAPP“): alle PDFs, zwischengespeichert, nur bei Änderung
 * neu geladen (ETag), offline der letzte Stand. Angezeigt mit Androids eingebautem PdfRenderer (keine Bibliothek);
 * Teilen/Öffnen gibt die Datei weiter (speichern, drucken, verschicken).
 */
@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun FussballPdfSeite(zurueck: () -> Unit) {
    val c = LocalContext.current
    val ordner = remember { File(c.cacheDir, "fussball").apply { mkdirs() } }
    val prefs = remember { c.getSharedPreferences("fussball", android.content.Context.MODE_PRIVATE) }
    var dateien by remember { mutableStateOf(runCatching { JSON.decodeFromString<List<Nextcloud.Datei>>(File(ordner, "liste.json").readText()) }.getOrDefault(emptyList())) }
    var wahl by remember { mutableStateOf(prefs.getString("wahl", "") ?: "") }
    var seiten by remember { mutableStateOf<List<ImageBitmap>>(emptyList()) }
    var fehler by remember { mutableStateOf("") }
    val e = Kern.einstellungen
    val zugang = if (Kern.nextcloudBereit) Nextcloud(e.nextcloudServer, e.nextcloudBenutzer, Kern.geheim.nextcloud) else null

    suspend fun zeigen(name: String) {
        val d = dateien.firstOrNull { it.name == name } ?: run { seiten = emptyList(); return }
        seiten = withContext(Dispatchers.IO) {
            val datei = File(ordner, d.name); val etag = File(ordner, d.name + ".etag")
            // nur bei Änderung neu laden
            if ((!datei.exists() || runCatching { etag.readText() }.getOrDefault("") != d.etag) && zugang != null)
                runCatching { zugang.laden(Nextcloud.PLAN_ORDNER + "/" + d.name) }.onSuccess { datei.writeBytes(it); etag.writeText(d.etag) }
            if (!datei.exists()) emptyList() else runCatching {
                PdfRenderer(ParcelFileDescriptor.open(datei, ParcelFileDescriptor.MODE_READ_ONLY)).use { r ->
                    (0 until r.pageCount).map { i -> r.openPage(i).use { p ->
                        // so breit wie ein großes Display, Seitenverhältnis bleibt
                        val b = Bitmap.createBitmap(1600, (1600f * p.height / p.width).toInt(), Bitmap.Config.ARGB_8888)
                        b.eraseColor(android.graphics.Color.WHITE)
                        p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY); b.asImageBitmap()
                    } }
                }
            }.getOrDefault(emptyList())
        }
    }

    suspend fun laden() {
        if (zugang == null) { fehler = "Die Nextcloud der Schule ist noch nicht eingerichtet (Einstellungen → Schule)."; zeigen(wahl); return }
        runCatching { withContext(Dispatchers.IO) { zugang.liste(Nextcloud.PLAN_ORDNER) }.filter { !it.ordner && it.name.endsWith(".pdf", true) }.sortedBy { it.name } }
            .onSuccess { dateien = it; fehler = ""; withContext(Dispatchers.IO) { File(ordner, "liste.json").writeText(JSON.encodeToString(kotlinx.serialization.builtins.ListSerializer(Nextcloud.Datei.serializer()), it)) } }
            .onFailure { fehler = it.message ?: "Nextcloud nicht erreichbar" }
        if (dateien.none { it.name == wahl }) wahl = dateien.firstOrNull()?.name ?: ""
        zeigen(wahl)
    }

    LaunchedEffect(Unit) { laden() }
    LaunchedEffect(wahl) { prefs.edit().putString("wahl", wahl).apply(); zeigen(wahl) }

    fun weitergeben(aktion: String) {
        val f = File(ordner, wahl).takeIf { wahl.isNotEmpty() && it.exists() } ?: return
        val u = androidx.core.content.FileProvider.getUriForFile(c, "${c.packageName}.fileprovider", f)
        val i = if (aktion == android.content.Intent.ACTION_SEND) android.content.Intent(aktion).setType("application/pdf").putExtra(android.content.Intent.EXTRA_STREAM, u)
                else android.content.Intent(aktion).setDataAndType(u, "application/pdf")
        runCatching { c.startActivity(android.content.Intent.createChooser(i.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION), if (aktion == android.content.Intent.ACTION_SEND) "Plan teilen" else "Plan öffnen")) }
    }

    Seite("Fußballplatz-Plan", zurueck, aktualisieren = { laden() }, aktionen = {
        IconButton({ weitergeben(android.content.Intent.ACTION_VIEW) }, enabled = seiten.isNotEmpty()) { Icon(Icons.Rounded.OpenInNew, "Öffnen (drucken, speichern)") }
        IconButton({ weitergeben(android.content.Intent.ACTION_SEND) }, enabled = seiten.isNotEmpty()) { Icon(Icons.Rounded.Share, "Teilen") }
    }) {
        if (dateien.size > 1) item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                dateien.forEachIndexed { i, d ->
                    SegmentedButton(wahl == d.name, { wahl = d.name }, SegmentedButtonDefaults.itemShape(i, dateien.size)) { Text(Nextcloud.planName(d.name)) }
                }
            }
        }
        if (fehler.isNotEmpty()) item { FehlerText(fehler) }
        if (seiten.isEmpty() && fehler.isEmpty()) item { Text("Noch kein Plan.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        items(seiten) { b -> Image(b, null, Modifier.fillMaxWidth().background(Color.White), contentScale = ContentScale.FillWidth) }
    }
}
