package de.oejendorferdamm.dammapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.oejendorferdamm.dammapp.daten.Einstellungen
import de.oejendorferdamm.dammapp.daten.Kern
import de.oejendorferdamm.dammapp.kern.Flurfunk
import de.oejendorferdamm.dammapp.kern.Matrix
import de.oejendorferdamm.dammapp.kern.Zeit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.format.DateTimeFormatter

/** Experimentell: Flurfunk-Chat für den Vertretungsplan – Hinweise von heute und die Auswertung der letzten Wochen */
object FlurfunkStand {
    var heute by mutableStateOf<List<Flurfunk.Hinweis>>(emptyList())
    var auswertung by mutableStateOf<Flurfunk.Auswertung?>(null)
    var fehler by mutableStateOf("")
    var laedt by mutableStateOf(false)

    private fun ich(e: Einstellungen): Triple<List<String>, List<String>, List<String>> {
        val teile = { s: String -> s.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() } }
        return Triple(listOf(e.kuerzel, e.untisKuerzel).filter { it.isNotEmpty() }, teile(e.ichName).filter { it.length >= 3 }, e.klassenListe)
    }

    /** Raum-ID merken (je Name), damit nicht jedes Mal gesucht wird */
    private fun raum(m: Matrix, name: String): String {
        val p = Kern.app.getSharedPreferences("flurfunk", android.content.Context.MODE_PRIVATE)
        val k = "raum|" + name.lowercase()
        p.getString(k, null)?.let { return it }
        val id = Flurfunk.raumSuchen(m, name) ?: throw Exception("Kein Chat „$name“ gefunden")
        p.edit().putString(k, id).apply()
        return id
    }

    private suspend fun laden(f: (Matrix) -> Unit) {
        if (laedt) return
        laedt = true
        try {
            val m = Chat.anmelden() ?: run { fehler = Chat.fehler; return }
            withContext(Dispatchers.IO) { f(m) }
            fehler = ""
        } catch (e: kotlinx.coroutines.CancellationException) { throw e
        } catch (e: Exception) { fehler = e.message ?: "Flurfunk nicht erreichbar" } finally { laedt = false }
    }

    /** Nachrichten von heute ab 6 Uhr */
    suspend fun heuteLaden() {
        val e = Kern.einstellungen
        if (!e.flurfunk) return
        laden { m ->
            val r = Flurfunk.verlauf(m, raum(m, e.flurfunkRaum), Flurfunk.tagBeginn(), 5)
            val (k, n, kl) = ich(e)
            heute = Flurfunk.hinweise(r, false, k, n, kl)
        }
    }

    /** Mo–Fr 7:30–9:30 der letzten [wochen] Wochen auswerten */
    suspend fun auswerten(wochen: Long = 9) {
        val e = Kern.einstellungen
        laden { m ->
            val r = Flurfunk.verlauf(m, raum(m, e.flurfunkRaum), Flurfunk.tagBeginn(Zeit.heute().minusWeeks(wochen), 0), 200)
            val (k, n, kl) = ich(e)
            auswertung = Flurfunk.auswerten(Flurfunk.hinweise(r, true, k, n, kl), r.nachrichten.count { Flurfunk.imFenster(it.zeit) })
        }
    }
}

/** Eine Zeile: Art, Uhrzeit, wer, Text, Klassen/Stunden; „betrifft dich“ rot */
@Composable
fun FlurfunkZeile(h: Flurfunk.Hinweis, datum: Boolean = false, planung: Boolean = false) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(h.art.symbol)
            Text(h.art.titel, style = MaterialTheme.typography.titleSmall)
            if (planung) Text("Planung", Modifier.clip(RoundedCornerShape(50)).background(Color(0xFF7B1FA2)).padding(horizontal = 6.dp, vertical = 1.dp),
                color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            if (h.meins) Text("betrifft dich", Modifier.clip(RoundedCornerShape(50)).background(Color(0xFFD93025)).padding(horizontal = 6.dp, vertical = 1.dp),
                color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            Text(Instant.ofEpochMilli(h.zeit).atZone(Zeit.zone).format(DateTimeFormatter.ofPattern(if (datum) "EE dd.MM. HH:mm" else "HH:mm", java.util.Locale.GERMAN)),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (h.text.isNotEmpty()) Text(h.text, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
        if (h.bild.isNotEmpty()) Box(Modifier.fillMaxWidth().height(160.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .clickable { scope.launch { Chat.oeffnen(c, Matrix.Anhang("bild", h.bild, "Vertretungsplan.jpg")) } }) { MatrixBild(h.bild, 600, Modifier.matchParentSize()) }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(h.wer, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            h.klassen.forEach { Text(it.uppercase(), Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 6.dp, vertical = 1.dp), style = MaterialTheme.typography.labelSmall) }
            if (h.stunden.isNotEmpty()) Text(h.stunden.joinToString("/") { "$it." } + " Std", Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.tertiaryContainer).padding(horizontal = 6.dp, vertical = 1.dp), style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** Karte im Vertretungsplan: was heute im Flurfunk stand (was mich betrifft zuerst) */
@Composable
fun FlurfunkHeuteKarte() {
    LaunchedEffect(Unit) { FlurfunkStand.heuteLaden() }
    val f = FlurfunkStand
    Karte(Icons.Rounded.Forum, Color(0xFF7B1FA2), "Flurfunk – ganzer Verlauf heute") {
        if (f.laedt && f.heute.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (f.fehler.isNotEmpty()) Text(f.fehler, color = MaterialTheme.colorScheme.error)
        if (!f.laedt && f.fehler.isEmpty() && f.heute.isEmpty()) Text("Heute noch nichts Wichtiges im Flurfunk.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        f.heute.sortedWith(compareByDescending<Flurfunk.Hinweis> { it.meins }.thenByDescending { it.zeit }).forEach { FlurfunkZeile(it) }
        Text("Aus dem Chat „${Kern.einstellungen.flurfunkRaum}“ nach einfachen Regeln sortiert – kann sich irren. Der Vertretungsplan bleibt verbindlich.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Auswertung der letzten Wochen (in den Einstellungen): Überblick + Beispiele */
@Composable
fun FlurfunkAuswertung() {
    val scope = rememberCoroutineScope()
    val f = FlurfunkStand
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FilledTonalButton({ scope.launch { f.auswerten() } }, enabled = !f.laedt) {
            Icon(Icons.Rounded.AutoAwesome, null); Spacer(Modifier.width(8.dp)); Text(if (f.laedt) "Wird ausgewertet …" else "Letzte 4 Wochen auswerten")
        }
        if (f.fehler.isNotEmpty()) Text(f.fehler, color = MaterialTheme.colorScheme.error)
        f.auswertung?.let { a ->
            @Composable fun zeile(t: String, w: String) = Row { Text(t, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Text(w, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold) }
            zeile("Schultage", "${a.tage}")
            zeile("Nachrichten im Zeitfenster", "${a.nachrichten}")
            Flurfunk.Art.values().forEach { art -> a.jeArt[art]?.let { zeile("${art.symbol} ${art.titel}", "$it") } }
            a.planUm?.let { zeile("Plan-Foto kommt meist um", it) }
            a.krankUm?.let { zeile("Erste Krankmeldung meist um", it) }
            if (a.nachtraege > 0) zeile("Tage mit Plan-Nachtrag", "${a.nachtraege}")
            if (a.klassen.isNotEmpty()) zeile("Oft genannt", a.klassen.joinToString(", ") { "${it.first.uppercase()} (${it.second})" })
            if (a.stunden.isNotEmpty()) zeile("Oft betroffen", a.stunden.joinToString(", ") { "${it.first}. Std (${it.second})" })
            zeile("Betraf dich", "${a.meins}×")
            if (a.beispiele.isNotEmpty()) { Text("Beispiele", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)); a.beispiele.forEach { FlurfunkZeile(it, datum = true) } }
        }
    }
}

private fun uhr(ms: Long) = Instant.ofEpochMilli(ms).atZone(Zeit.zone).format(DateTimeFormatter.ofPattern("HH:mm"))
private fun planer() = Flurfunk.planer(Kern.einstellungen.flurfunkPlaner)
private fun neuesHeute() = Flurfunk.neues(FlurfunkStand.heute, Kern.vertretung?.fehlen ?: emptyList(), Kern.einstellungen.kollegium, planer())

/** „Neues aus dem Flurfunk“ – kurz auf der Startseite: wer sich nach dem Plan krankgemeldet hat, was sich geändert hat */
@Composable
fun FlurfunkKurz() {
    LaunchedEffect(Unit) { FlurfunkStand.heuteLaden() }
    val n = neuesHeute()
    if (n.nachtraeglich.isEmpty() && n.aenderungen.isEmpty()) return
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0x1AE8710A)).padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("📡 Neues aus dem Flurfunk", style = MaterialTheme.typography.labelLarge, color = Color(0xFFE8710A), fontWeight = FontWeight.SemiBold)
        n.nachtraeglich.forEach { k ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("🤒"); Text(de.oejendorferdamm.dammapp.kern.Kuerzel.ersetzt(k.person, Kern.einstellungen.kollegium), fontWeight = FontWeight.SemiBold)
                Text("krank · ${uhr(k.zeit)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        n.aenderungen.takeLast(3).forEach { h ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(h.art.symbol); Text(h.text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(uhr(h.zeit), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Im Vertretungsplan: aufgeräumte Übersicht über dem ganzen Verlauf */
@Composable
fun FlurfunkNeuesKarte() {
    val n = neuesHeute()
    if (n.leer) return
    Karte(Icons.Rounded.Forum, Color(0xFFE8710A), "Neues aus dem Flurfunk") {
        n.krank.forEach { k ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("🤒")
                Column(Modifier.weight(1f)) {
                    Text(de.oejendorferdamm.dammapp.kern.Kuerzel.ersetzt(k.person, Kern.einstellungen.kollegium), fontWeight = FontWeight.SemiBold)
                    Text("${uhr(k.zeit)} · ${k.wer}" + (if (k.vonPlanung) " · Vertretungsplanung" else "") + (if (k.sicher) "" else " · unsicher"),
                        style = MaterialTheme.typography.bodySmall, color = if (k.sicher) MaterialTheme.colorScheme.onSurfaceVariant else Color(0xFFE8710A))
                }
                Text(if (k.imPlan) "steht im Plan" else "nach dem Plan", Modifier.clip(RoundedCornerShape(50))
                    .background(if (k.imPlan) MaterialTheme.colorScheme.surfaceContainerHighest else Color(0xFFE8710A)).padding(horizontal = 8.dp, vertical = 2.dp),
                    color = if (k.imPlan) MaterialTheme.colorScheme.onSurfaceVariant else Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            }
        }
        n.aenderungen.forEach { FlurfunkZeile(it, planung = Flurfunk.istPlanung(it.wer, planer())) }
        if (n.wiederDa.isNotEmpty()) Text("✅ Wieder da: " + n.wiederDa.joinToString(", "), color = Color(0xFF188038))
        n.plan?.let { FlurfunkZeile(it) }
        Text("„Nach dem Plan“: im Flurfunk krankgemeldet, steht aber (noch) nicht im Vertretungsplan.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
