package de.oejendorferdamm.dammapp.ui

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import de.oejendorferdamm.dammapp.daten.Kern
import de.oejendorferdamm.dammapp.daten.Melder
import de.oejendorferdamm.dammapp.kern.Aufgaben
import de.oejendorferdamm.dammapp.kern.Matrix
import de.oejendorferdamm.dammapp.kern.Zeit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.format.DateTimeFormatter

/** Zustand des Chats (Matrix/Element der Schule): angemeldet mit den IServ-Zugangsdaten, aktuell per Long-Poll, solange der Chat offen ist */
object Chat {
    var raeume by mutableStateOf<List<Matrix.Raum>>(emptyList())
    var fehler by mutableStateOf("")
    var laedt by mutableStateOf(false)
    /** Person → Direktchats („m.direct“, wie Element) */
    var direkt by mutableStateOf<Map<String, List<String>>>(emptyMap())
    /** Profile, die der Raum nicht mitliefert (Profilbilder einzelner Personen) */
    val profile = mutableStateMapOf<String, Matrix.Person>()
    private val gefragt = HashSet<String>()
    private var matrix by mutableStateOf<Matrix?>(null)
    /** mxc → warum das Bild nicht kam (für die Diagnose) */
    val bildFehler = mutableStateMapOf<String, String>()
    /** Von Hand gesetzte Profilbilder (nur auf diesem Gerät): Person → Stand (Zeitstempel, damit der Bildspeicher das neue Bild nimmt) */
    val eigeneBilder = mutableStateMapOf<String, Long>()
    private var eigeneGeladen = false
    private fun eigeneDatei(id: String) = java.io.File(java.io.File(Kern.app.filesDir, "chat-bilder").apply { mkdirs() }, id.replace(Regex("[^A-Za-z0-9]"), "_") + ".jpg")
    private fun eigeneLaden() {
        if (eigeneGeladen) return
        eigeneGeladen = true
        Kern.ablage.text("chatEigeneBilder")?.lines()?.forEach { z -> z.split("\t").takeIf { it.size == 2 }?.let { (id, t) -> t.toLongOrNull()?.let { eigeneBilder[id] = it } } }
    }
    private fun eigeneMerken() = Kern.ablage.text("chatEigeneBilder", eigeneBilder.entries.joinToString("\n") { it.key + "\t" + it.value })
    /** Pseudo-Adresse für ein von Hand gesetztes Bild – läuft durch dieselben Ansichten wie mxc-Bilder */
    fun eigenesBild(id: String): String? { eigeneLaden(); return eigeneBilder[id]?.let { "eigen://$it/$id" } }
    /** Foto (verkleinert auf 512 px) als Profilbild dieser Person merken */
    suspend fun setzeEigenesBild(c: android.content.Context, id: String, uri: android.net.Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val roh = c.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
            // Handyfotos (12+ MP) erst grob verkleinert einlesen – voll dekodiert wären es um die 50 MB
            val masse = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { android.graphics.BitmapFactory.decodeByteArray(roh, 0, roh.size, it) }
            var stufe = 1; while (maxOf(masse.outWidth, masse.outHeight) / (stufe * 2) >= 512) stufe *= 2
            val b = android.graphics.BitmapFactory.decodeByteArray(roh, 0, roh.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = stufe })!!
            val f = minOf(1f, 512f / maxOf(b.width, b.height))
            val klein = android.graphics.Bitmap.createScaledBitmap(b, (b.width * f).toInt().coerceAtLeast(1), (b.height * f).toInt().coerceAtLeast(1), true)
            eigeneDatei(id).outputStream().use { klein.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }
        }.fold({ withContext(Dispatchers.Main) { eigeneLaden(); eigeneBilder[id] = System.currentTimeMillis(); eigeneMerken() }; true },
            { withContext(Dispatchers.Main) { fehler = "Das Foto ließ sich nicht übernehmen: " + it.message }; false })
    }
    fun entferneEigenesBild(id: String) { eigeneDatei(id).delete(); eigeneBilder.remove(id); eigeneMerken() }
    val matrixJetzt get() = matrix
    private var weiter = ""
    private var getipptAm = 0L
    private var gesichertAm = 0L
    private val ordner get() = java.io.File(Kern.app.cacheDir, "chatstand").apply { mkdirs() }

    /** Letzten Stand sofort zeigen (bevor der Server antwortet); danach holt /sync nur das Neue */
    private suspend fun ausSpeicher(ich: String) {
        if (raeume.isNotEmpty()) return
        val s = withContext(Dispatchers.IO) { runCatching { de.oejendorferdamm.dammapp.kern.JSON.decodeFromString<de.oejendorferdamm.dammapp.kern.ChatSpeicher>(java.io.File(ordner, "raeume.json").readText()) }.getOrNull() } ?: return
        if (!s.gilt(ich) || raeume.isNotEmpty()) return
        raeume = Matrix.sortiert(s.raeume); weiter = s.weiter; direkt = s.direkt
        s.profile.forEach { (k, v) -> if (k !in profile) profile[k] = v }
        gefragt.addAll(s.profile.keys)
    }

    /** Höchstens alle 10 Sekunden (oder [sofort]) auf die Platte */
    suspend fun sichern(sofort: Boolean = false) {
        val m = matrix ?: return
        if (weiter.isEmpty() || (!sofort && System.currentTimeMillis() - gesichertAm < 10_000)) return
        gesichertAm = System.currentTimeMillis()
        val s = de.oejendorferdamm.dammapp.kern.ChatSpeicher.aus(m.ich, weiter, direkt, raeume, profile.toMap())
        withContext(Dispatchers.IO) { runCatching {
            val f = java.io.File(ordner, "raeume.json.neu")
            f.writeText(de.oejendorferdamm.dammapp.kern.JSON.encodeToString(de.oejendorferdamm.dammapp.kern.ChatSpeicher.serializer(), s))
            f.renameTo(java.io.File(ordner, "raeume.json"))
        } }
    }
    val ich get() = matrix?.ich ?: ""
    val angemeldet get() = matrix != null

    /** Gemerktes Token oder neu anmelden; null = IServ fehlt (Fehler steht dann in [fehler]) */
    suspend fun anmelden(): Matrix? {
        if (matrix == null) Kern.geheim.matrix.split("\t").takeIf { it.size == 2 }?.let { matrix = Matrix(it[1], it[0]) }
        matrix?.let { return it }
        val b = Kern.einstellungen.iservBenutzer; val p = Kern.geheim.iserv
        if (b.isEmpty() || p.isEmpty()) { fehler = "Bitte zuerst IServ in den Einstellungen einrichten – der Chat nutzt dieselbe Anmeldung."; return null }
        laedt = true
        val m = withContext(Dispatchers.IO) { Matrix.anmelden(b, p) }
        matrix = m; Kern.aendereGeheim { it.copy(matrix = m.ich + "\t" + m.token) }
        return m
    }

    /** läuft, bis der Aufrufer (LaunchedEffect) beendet wird */
    suspend fun schleife() {
        while (kotlin.coroutines.coroutineContext.isActive) {
            try {
                val m = anmelden() ?: return
                ausSpeicher(m.ich)
                laedt = raeume.isEmpty()
                val j = kotlinx.coroutines.runInterruptible(Dispatchers.IO) { m.sync(weiter, if (weiter.isEmpty()) 0 else 25_000) }
                Matrix.direkt(j)?.let { direkt = it }
                val (r, w) = Matrix.einarbeiten(j, raeume, m.ich, direkt)
                raeume = r; weiter = w; fehler = ""; laedt = false
                // schon im offenen Chat gesehen – nicht später noch einmal als Mitteilung
                if (Kern.vordergrund) Kern.ablage.text("chatWeiter", w)
                profileNachladen(m)
                sichern()
            } catch (e: Matrix.AnmeldeFehler) {
                if (matrix == null) { fehler = e.message ?: ""; laedt = false; return }
                // Token abgelaufen → neu anmelden; das alte Merkzeichen gilt dann nicht mehr
                matrix = null; weiter = ""; Kern.aendereGeheim { it.copy(matrix = "") }; java.io.File(ordner, "raeume.json").delete()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) {
                kotlin.coroutines.coroutineContext.ensureActive()
                fehler = de.oejendorferdamm.dammapp.kern.Netz.fehlerText(e, "Chat nicht erreichbar"); laedt = false; delay(10_000)
            }
        }
    }

    /** Profilbild/Name für Personen holen, die der Raum ohne Bild liefert (Direktchats, Absender in Gruppen) */
    private suspend fun profileNachladen(m: Matrix) {
        val ids = HashSet<String>()
        for (r in raeume) {
            if (r.gegenueber.isNotEmpty()) ids.add(r.gegenueber)
            if (r.einlader.isNotEmpty()) ids.add(r.einlader)
            r.nachrichten.takeLast(40).forEach { if (it.absender != m.ich) ids.add(it.absender) }
        }
        val fehlen = ids.filter { id -> id !in gefragt && raeume.none { it.bilder[id].orEmpty().isNotEmpty() } }.take(60)
        gefragt.addAll(fehlen)
        for (id in fehlen) withContext(Dispatchers.IO) { m.profil(id) }?.let { profile[id] = it }
    }

    fun bild(von: String, r: Matrix.Raum) = eigenesBild(von) ?: r.bilder[von].orEmpty().ifEmpty { profile[von]?.bild.orEmpty() }
    fun name(von: String, r: Matrix.Raum) = r.namen[von] ?: profile[von]?.name ?: Matrix.lokal(von)
    fun listenName(r: Matrix.Raum) = if (r.titel.isEmpty() && r.gegenueber.isNotEmpty()) name(r.gegenueber, r) else r.name
    fun listenBild(r: Matrix.Raum): String = r.gegenueber.takeIf { it.isNotEmpty() }?.let { eigenesBild(it) } ?: r.avatar.ifEmpty { r.gegenueber.ifEmpty { r.einlader }.let { if (it.isEmpty()) "" else bild(it, r) } }

    // nach Speicherbedarf begrenzt (KB), nicht nach Anzahl: einzelne Fotos sind hundertmal so groß wie ein Profilbild
    private val bilder = object : android.util.LruCache<String, ImageBitmap>((Runtime.getRuntime().maxMemory() / 8 / 1024).toInt()) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height / 256 + 1
    }

    /** Liefert der Server keine Vorschau, kommt das ganze Foto – dann verkleinert einlesen (12 MP wären sonst ~50 MB) */
    private fun dekodiere(d: ByteArray, groesse: Int): android.graphics.Bitmap? {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(d, 0, d.size, o)
        val ziel = if (groesse > 0) groesse else 2048
        var stufe = 1; while (maxOf(o.outWidth, o.outHeight) / (stufe * 2) >= ziel) stufe *= 2
        return android.graphics.BitmapFactory.decodeByteArray(d, 0, d.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = stufe })
    }

    /** Profil-/Vorschaubild (angemeldet geladen, im Speicher gemerkt) */
    suspend fun bild(mxc: String, groesse: Int): ImageBitmap? {
        val k = "$mxc|$groesse"
        bilder.get(k)?.let { return it }
        if (mxc.startsWith("eigen://")) {
            val datei = eigeneDatei(mxc.removePrefix("eigen://").substringAfter("/"))
            return withContext(Dispatchers.IO) { runCatching { android.graphics.BitmapFactory.decodeFile(datei.path)?.asImageBitmap() }.getOrNull() }?.also { bilder.put(k, it) }
        }
        // Vorschaubilder (Profilbilder, Fotos im Verlauf) auch auf der Platte – mxc-Inhalte ändern sich nie
        val datei = java.io.File(ordner, "b-" + mxc.substringAfterLast("/").replace(Regex("[^A-Za-z0-9_-]"), "_") + "-$groesse.bin")
        if (!(groesse > 0 && datei.exists()) && matrix == null) return null
        val r = withContext(Dispatchers.IO) { runCatching {
            val d = if (groesse > 0 && datei.exists()) datei.readBytes() else matrix!!.medien(mxc, groesse).also { if (groesse > 0) datei.writeBytes(it) }
            dekodiere(d, groesse)?.asImageBitmap() ?: throw Exception("kein lesbares Bild (${d.size} Bytes)")
        } }
        val b = r.getOrElse { bildFehler[mxc] = it.message ?: "Fehler"; return null }
        bildFehler.remove(mxc)
        bilder.put(k, b); return b
    }

    /** Anhang ganz laden und mit passender App öffnen (Galerie, PDF-Anzeige …) */
    suspend fun oeffnen(c: android.content.Context, a: Matrix.Anhang) {
        val m = matrix ?: return
        runCatching {
            val f = withContext(Dispatchers.IO) {
                java.io.File(c.cacheDir, "chat").apply { mkdirs() }.resolve(a.name.replace("/", "-").ifEmpty { "Anhang" }).apply { writeBytes(m.medien(a.mxc)) }
            }
            val u = androidx.core.content.FileProvider.getUriForFile(c, "${c.packageName}.fileprovider", f)
            val typ = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: when (a.art) { "bild" -> "image/*"; "video" -> "video/*"; "audio" -> "audio/*"; else -> "*/*" }
            c.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(u, typ).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { fehler = it.message ?: "Anhang lässt sich nicht öffnen" }
    }

    private suspend fun versuch(f: (Matrix) -> Unit) {
        val m = matrix ?: return
        runCatching { withContext(Dispatchers.IO) { f(m) } }.onFailure { fehler = de.oejendorferdamm.dammapp.kern.Netz.fehlerText(it) }
    }

    suspend fun senden(raum: String, text: String, antwortAuf: String = "") = versuch { it.senden(raum, text, antwortAuf) }
    suspend fun bearbeiten(raum: String, n: Matrix.Nachricht, text: String) = versuch { it.bearbeiten(raum, n.id, text) }
    suspend fun loeschen(raum: String, n: Matrix.Nachricht) = versuch { it.loeschen(raum, n.id) }

    /** Reaktion an/aus (eigene gleiche Reaktion wird zurückgenommen) */
    suspend fun reagieren(raum: String, n: Matrix.Nachricht, emoji: String) {
        val alt = n.reaktionen.firstOrNull { it.absender == ich && it.emoji == emoji }
        versuch { if (alt != null) it.loeschen(raum, alt.id) else it.reagieren(raum, n.id, emoji) }
    }

    /** „tippt …“ höchstens alle 4 Sekunden senden */
    suspend fun tippt(raum: String, an: Boolean) {
        val m = matrix ?: return
        if (an && System.currentTimeMillis() - getipptAm < 4000) return
        getipptAm = if (an) System.currentTimeMillis() else 0
        withContext(Dispatchers.IO) { m.tippt(raum, an) }
    }

    /** Foto/Video/Datei vom Gerät senden */
    suspend fun anhangSenden(c: android.content.Context, raum: String, uri: Uri) {
        val cr = c.contentResolver
        val name = runCatching { cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull() ?: "Anhang"
        val typ = cr.getType(uri) ?: "application/octet-stream"
        versuch { m ->
            val d = cr.openInputStream(uri)?.use { it.readBytes() } ?: throw Exception("Datei nicht lesbar")
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            if (typ.startsWith("image/")) android.graphics.BitmapFactory.decodeByteArray(d, 0, d.size, o)
            m.anhangSenden(raum, d, name, typ, o.outWidth.coerceAtLeast(0), o.outHeight.coerceAtLeast(0))
        }
    }

    /** Ältere Nachrichten vorne anhängen */
    suspend fun aelterLaden(raum: String) {
        val m = matrix ?: return
        val r = raeume.firstOrNull { it.id == raum } ?: return
        if (r.vorher.isEmpty()) return
        runCatching { withContext(Dispatchers.IO) { m.aelter(raum, r.vorher) } }
            .onSuccess { j -> raeume = raeume.map { if (it.id == raum) Matrix.aelterEinarbeiten(j, it) else it } }
            .onFailure { fehler = de.oejendorferdamm.dammapp.kern.Netz.fehlerText(it) }
    }

    suspend fun annehmen(r: Matrix.Raum) = versuch { it.beitreten(r.id) }
    suspend fun ablehnen(r: Matrix.Raum) { versuch { it.verlassen(r.id) }; raeume = raeume.filter { it.id != r.id } }

    /** Alle aus den eigenen Chats (Flurfunk, Gruppen …) – einmal je Sitzung geholt */
    private var bekannte: List<Matrix.Person>? = null

    /**
     * Personen suchen: zuerst unter den Mitgliedern der eigenen Chats (das klappt immer), dazu das Verzeichnis des
     * Chat-Servers (IServ zeigt dort oft nur einen selbst). Ich selbst nie.
     */
    suspend fun personen(text: String): List<Matrix.Person> {
        val m = matrix ?: return emptyList()
        val alle = bekannte ?: withContext(Dispatchers.IO) {
            // alle Chats gleichzeitig – nacheinander dauerte das bei vielen Chats mehrere Sekunden
            kotlinx.coroutines.coroutineScope { raeume.filter { !it.einladung }.map { r -> async { runCatching { m.mitglieder(r.id) }.getOrDefault(emptyList()) } }.awaitAll().flatten() }.distinctBy { it.id }
        }.also { if (it.isNotEmpty()) bekannte = it }
        val lokal = alle.filter { Matrix.passt(it, text) }
        val server = runCatching { withContext(Dispatchers.IO) {
            var s = m.personen(text)
            // wie Element: findet der Server den ganzen Namen nicht, die Namensteile einzeln suchen und wieder filtern
            val woerter = text.split(Regex("\\s+")).filter { it.length >= 3 }
            if (s.isEmpty() && woerter.size > 1) s = woerter.flatMap { w -> runCatching { m.personen(w) }.getOrDefault(emptyList()).filter { Matrix.passt(it, text) } }
            // Kennung direkt (Nummer oder @name:server): Profil holen – findet auch, wen das Verzeichnis verschweigt
            Matrix.kennung(text, m.ich)?.takeIf { id -> s.none { it.id == id } }?.let { id -> m.profil(id)?.let { s = listOf(it) + s } }
            s
        } }
            .onSuccess { fehler = "" }
            .onFailure { if (lokal.isEmpty()) fehler = de.oejendorferdamm.dammapp.kern.Netz.fehlerText(it) }
            .getOrDefault(emptyList())
        lokal.forEach { if (it.bild.isNotEmpty() && it.id !in profile) profile[it.id] = it }
        return (lokal + server).distinctBy { it.id }.filter { !Matrix.gleich(it.id, m.ich) }.sortedBy { it.name.lowercase() }
    }

    /** Direktchat mit [p] öffnen: vorhandenen nehmen, sonst neu anlegen; liefert die Raum-ID */
    suspend fun chatMit(p: Matrix.Person): String? {
        direkt[p.id].orEmpty().firstOrNull { id -> raeume.any { it.id == id && !it.einladung } }?.let { return it }
        raeume.firstOrNull { it.gegenueber == p.id && !it.einladung }?.let { return it.id }
        val m = matrix ?: return null
        return runCatching { withContext(Dispatchers.IO) { m.direktChat(p.id, direkt) } }.onFailure { fehler = de.oejendorferdamm.dammapp.kern.Netz.fehlerText(it) }.getOrNull()?.also { id ->
            direkt = direkt + (p.id to (direkt[p.id].orEmpty() + id))
            profile[p.id] = p
            if (raeume.none { it.id == id }) raeume = listOf(Matrix.Raum(id, partner = p.id, namen = mapOf(p.id to p.name), bilder = mapOf(p.id to p.bild))) + raeume
        }
    }

    /** Anpinnen sofort zeigen, dann an den Server; bei Fehler zurück */
    suspend fun anpinnen(r: Matrix.Raum) {
        val m = matrix ?: return; val an = !r.angepinnt
        fun setze(w: Boolean) { raeume = Matrix.sortiert(raeume.map { if (it.id == r.id) it.copy(angepinnt = w) else it }) }
        setze(an)
        runCatching { withContext(Dispatchers.IO) { m.anpinnen(r.id, an) } }.onFailure { fehler = de.oejendorferdamm.dammapp.kern.Netz.fehlerText(it); setze(!an) }
    }

    suspend fun gelesen(r: Matrix.Raum) {
        val m = matrix ?: return; val letzte = r.nachrichten.lastOrNull() ?: return
        if (r.ungelesen == 0 || r.einladung) return
        raeume = raeume.map { if (it.id == r.id) it.copy(ungelesen = 0) else it }
        withContext(Dispatchers.IO) { m.gelesen(r.id, letzte.id) }
    }
}

private fun zeitKurz(ms: Long): String {
    val z = Instant.ofEpochMilli(ms).atZone(Zeit.zone)
    return when (z.toLocalDate()) {
        Zeit.heute() -> z.format(DateTimeFormatter.ofPattern("HH:mm"))
        Zeit.heute().minusDays(1) -> "Gestern"
        else -> z.format(DateTimeFormatter.ofPattern("dd.MM.yy"))
    }
}

/** Profilbild; ohne Foto Initialen im Kreis (Containerfarbe oder Farbe der Person) */
@Composable
internal fun ChatBild(name: String, groesse: Int = 44, mxc: String = "", farbe: Color? = null) {
    val gross = groesse > 60
    val i = name.split(" ").filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1) }.uppercase()
    Box(Modifier.size(groesse.dp).clip(CircleShape).background(farbe ?: MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
        Text(i.ifEmpty { "?" }, color = if (farbe != null) Color.White else MaterialTheme.colorScheme.onPrimaryContainer, style = if (gross) MaterialTheme.typography.headlineSmall else if (groesse > 32) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelSmall)
        if (mxc.isNotEmpty()) MatrixBild(mxc, if (gross) 256 else 96, Modifier.matchParentSize())
    }
}

/** Bild vom Chat-Server; solange es lädt: nichts */
@Composable
internal fun MatrixBild(mxc: String, groesse: Int, modifier: Modifier = Modifier) {
    // nach der Anmeldung noch einmal versuchen (aus dem Speicher gezeigt, bevor der Server da war)
    val b by produceState<ImageBitmap?>(null, mxc, Chat.angemeldet) { value = Chat.bild(mxc, groesse) }
    b?.let { Image(it, null, modifier, contentScale = ContentScale.Crop) }
}

/** Liste der Chats; ein Chat öffnet sich auf derselben Seite (Zurück führt zur Liste) */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatSeite(zurueck: () -> Unit) {
    var offen by remember { mutableStateOf<String?>(null) }
    var neu by remember { mutableStateOf(false) }
    var suche by remember { mutableStateOf("") }
    var menue by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val leben = androidx.compose.ui.platform.LocalLifecycleOwner.current
    LaunchedEffect(Unit) {
        var beendet = false // gibt die Schleife selbst auf (Anmeldung abgelehnt), nicht bei jedem Zurückkommen neu anmelden – Kontosperre
        leben.repeatOnLifecycle(Lifecycle.State.STARTED) { // im Hintergrund kein Dauerabruf (Akku)
            Melder.chatGelesen(Kern.ablage)
            if (!beendet) try { Chat.schleife(); beendet = true } finally { withContext(kotlinx.coroutines.NonCancellable) { Chat.sichern(sofort = true) } }
        }
    }
    BackHandler(offen != null || neu) { if (offen != null) offen = null else neu = false }
    offen?.let { id -> ChatRaum(id, wechseln = { offen = it }) { offen = null }; return }
    if (neu) { NeuerChat({ neu = false }) { neu = false; offen = it }; return }
    Seite("Chat", zurueck, aktualisieren = null, aktionen = {
        IconButton({ neu = true }, enabled = Chat.angemeldet) { Icon(Icons.Rounded.Edit, "Neuer Chat") }
    }, knopf = {
        // wie WhatsApp: grüner Stift unten rechts
        if (Chat.angemeldet) FloatingActionButton({ neu = true }, containerColor = androidx.compose.ui.graphics.Color(0xFF25D366), contentColor = androidx.compose.ui.graphics.Color(0xFF0B3D1F)) {
            Icon(Icons.Rounded.Edit, "Neuer Chat")
        }
    }) {
        item {
            OutlinedTextField(suche, { suche = it }, Modifier.fillMaxWidth(), placeholder = { Text("Chats durchsuchen") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                trailingIcon = { if (suche.isNotEmpty()) IconButton({ suche = "" }) { Icon(Icons.Rounded.Close, "Leeren") } }, singleLine = true, shape = RoundedCornerShape(28.dp))
        }
        if (Chat.fehler.isNotEmpty()) item { Text(Chat.fehler, color = MaterialTheme.colorScheme.error) }
        val einladungen = Chat.raeume.filter { it.einladung }
        if (einladungen.isNotEmpty()) item { Text("Einladungen", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 8.dp, top = 4.dp)) }
        items(einladungen, key = { "e" + it.id }) { r ->
            ListItem(
                modifier = Modifier.clip(RoundedCornerShape(20.dp)),
                leadingContent = { ChatBild(Chat.listenName(r), mxc = Chat.listenBild(r)) },
                headlineContent = { Text(Chat.listenName(r), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold) },
                supportingContent = { Text(r.nachrichten.lastOrNull()?.text ?: "Einladung", maxLines = 2) },
                trailingContent = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        FilledTonalIconButton({ scope.launch { Chat.ablehnen(r) } }) { Icon(Icons.Rounded.Close, "Ablehnen") }
                        FilledIconButton({ scope.launch { Chat.annehmen(r) } }) { Icon(Icons.Rounded.Check, "Annehmen") }
                    }
                },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer))
        }
        if (Chat.laedt && Chat.raeume.isEmpty()) item { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        else if (Chat.raeume.isEmpty() && Chat.fehler.isEmpty()) item {
            Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.Forum, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant); Text("Keine Chats", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // wie in Nachrichten (iOS): angepinnte Chats als große Kreise oben, drei je Reihe (beim Suchen alle in der Liste)
        val angepinnt = if (suche.isBlank()) Chat.raeume.filter { it.angepinnt && !it.einladung } else emptyList()
        angepinnt.chunked(3).forEachIndexed { i, reihe ->
            item(key = "pin$i") {
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    reihe.forEach { r -> Box(Modifier.weight(1f)) { AngepinnterChat(r, { offen = r.id }) { scope.launch { Chat.anpinnen(r) } } } }
                    repeat(3 - reihe.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        items(Matrix.suchen(Chat.raeume.filter { !it.einladung && (suche.isNotBlank() || !it.angepinnt) }, suche), key = { it.id }) { r ->
            val l = r.nachrichten.lastOrNull()
            ListItem(
                modifier = Modifier.animateItem().clip(RoundedCornerShape(20.dp)).combinedClickable(onLongClick = { menue = r.id }) { offen = r.id },
                leadingContent = { ChatBild(Chat.listenName(r), mxc = Chat.listenBild(r)) },
                headlineContent = { Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(Chat.listenName(r), Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (r.ungelesen > 0) FontWeight.Bold else null)
                    if (r.angepinnt) { Spacer(Modifier.width(6.dp)); Icon(Icons.Rounded.PushPin, "Angepinnt", Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary) }
                    DropdownMenu(menue == r.id, { menue = null }) {
                        DropdownMenuItem({ Text(if (r.angepinnt) "Loslösen" else "Anpinnen") }, { menue = null; scope.launch { Chat.anpinnen(r) } },
                            leadingIcon = { Icon(Icons.Rounded.PushPin, null) })
                    }
                } },
                supportingContent = {
                    if (r.tippen.isNotEmpty()) Text("tippt …", fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.primary)
                    else l?.let { Text((if (r.gruppe) Chat.name(it.absender, r).substringBefore(" ") + ": " else "") + it.text, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                },
                trailingContent = {
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        l?.let { Text(zeitKurz(it.zeit), style = MaterialTheme.typography.labelMedium, color = if (r.ungelesen > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (r.ungelesen > 0) Badge { Text("${r.ungelesen}") }
                    }
                },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow))
        }
    }
}

/** Angepinnter Chat: großes rundes Bild, darunter der Name; Ungelesenes als blauer Punkt; lange drücken = loslösen */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AngepinnterChat(r: Matrix.Raum, oeffnen: () -> Unit, loesen: () -> Unit) {
    var menue by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).combinedClickable(onLongClick = { menue = true }, onClick = oeffnen).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Box {
            ChatBild(Chat.listenName(r), 84, Chat.listenBild(r))
            if (r.ungelesen > 0) Box(Modifier.align(Alignment.TopStart).size(18.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface).padding(3.dp).clip(CircleShape).background(Color(0xFF0A84FF)))
            if (r.tippen.isNotEmpty()) Text("…", Modifier.align(Alignment.TopEnd).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 8.dp), fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(6.dp))
        Text(Chat.listenName(r), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            color = if (r.ungelesen > 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
        DropdownMenu(menue, { menue = false }) {
            DropdownMenuItem({ Text("Loslösen") }, { menue = false; loesen() }, leadingIcon = { Icon(Icons.Rounded.PushPin, null) })
        }
    }
}

/** Neuer Chat: Kollegium oder Eltern im Verzeichnis des Chat-Servers suchen – wie in IServ „Direktnachricht“ bzw. „Eltern von …“ */
@Composable
private fun NeuerChat(zurueck: () -> Unit, geoeffnet: (String) -> Unit) {
    var eltern by remember { mutableStateOf(false) }
    var suche by remember { mutableStateOf("") }
    var treffer by remember { mutableStateOf<List<Matrix.Person>>(emptyList()) }
    var sucht by remember { mutableStateOf(false) }
    var oeffnet by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    // Eltern-Konten heißen in IServ „Eltern von <Kind>“ → in beiden Schreibweisen suchen und Eltern bzw. Kollegium trennen
    LaunchedEffect(eltern, suche) {
        val t = suche.trim()
        if (t.length < 2) { treffer = emptyList(); return@LaunchedEffect }
        delay(350)
        sucht = true
        val alle = (Chat.personen(t) + if (eltern) Chat.personen("Eltern von $t") else emptyList()).distinctBy { it.id }
        fun istEltern(p: Matrix.Person) = p.name.contains("eltern", true) || p.id.contains("eltern", true)
        val passend = alle.filter { if (eltern) istEltern(it) else !istEltern(it) }
        // shortcut: unbekannt, wie IServ Eltern-Konten benennt – findet die Trennung nichts, alle zeigen
        treffer = passend.ifEmpty { alle }
        sucht = false
    }
    Seite("Neuer Chat", zurueck, aktualisieren = null) {
        item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(!eltern, { eltern = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text("Kollegium") }
                SegmentedButton(eltern, { eltern = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text("Eltern") }
            }
        }
        item {
            OutlinedTextField(suche, { suche = it }, Modifier.fillMaxWidth(), placeholder = { Text(if (eltern) "Name des Kindes" else "Name oder Kürzel") },
                leadingIcon = { Icon(Icons.Rounded.Search, null) }, singleLine = true, shape = RoundedCornerShape(28.dp))
        }
        if (sucht) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (!sucht && treffer.isEmpty() && suche.trim().length >= 2) item {
            Text(if (eltern) "Niemand gefunden. Tipp den Namen des Kindes ein – so wie in IServ bei „Eltern von …“." else "Niemand gefunden.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (Chat.fehler.isNotEmpty()) item { Text(Chat.fehler, color = MaterialTheme.colorScheme.error) }
        items(treffer, key = { it.id }) { p ->
            ListItem(
                modifier = Modifier.clip(RoundedCornerShape(20.dp)).clickable(enabled = oeffnet == null) {
                    oeffnet = p.id
                    scope.launch { Chat.chatMit(p)?.let(geoeffnet); oeffnet = null }
                },
                leadingContent = { ChatBild(p.name, mxc = p.bild) },
                headlineContent = { Text(p.name) },
                supportingContent = Matrix.lesbareKennung(p.id)?.let { k -> { Text(k) } },
                trailingContent = { if (oeffnet == p.id) CircularProgressIndicator(Modifier.size(24.dp)) },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow))
        }
    }
}

private val TAPBACKS = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

/** Ein Gespräch: eigene Blasen in der Primärfarbe rechts, andere links; lange drücken = Reaktion, Antworten, Bearbeiten, Löschen */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun ChatRaum(id: String, wechseln: (String) -> Unit = {}, zurueck: () -> Unit) {
    val r = Chat.raeume.firstOrNull { it.id == id } ?: run { LaunchedEffect(Unit) { zurueck() }; return }
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var antwort by remember { mutableStateOf<Matrix.Nachricht?>(null) }
    var bearbeite by remember { mutableStateOf<Matrix.Nachricht?>(null) }
    var aktion by remember { mutableStateOf<Matrix.Nachricht?>(null) }
    var weg by remember { mutableStateOf<Matrix.Nachricht?>(null) }
    var anhangMenue by remember { mutableStateOf(false) }
    var sendet by remember { mutableStateOf(false) }
    var laedtAelter by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    val liste = rememberLazyListState()
    val l = r.nachrichten.asReversed()
    val c = LocalContext.current
    val ablage = LocalClipboardManager.current
    val dunkel = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val farben = if (Kern.einstellungen.chatFarben) Kern.farbenPersonen else null
    fun senden(uris: List<Uri>) { if (uris.isEmpty()) return; sendet = true; scope.launch { uris.forEach { Chat.anhangSenden(c, id, it) }; sendet = false } }
    val fotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { senden(it) }
    val dateien = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { senden(it) }
    LaunchedEffect(r.nachrichten.lastOrNull()?.id) { liste.animateScrollToItem(0); Chat.gelesen(r) }
    LaunchedEffect(text.isEmpty()) { Chat.tippt(id, text.isNotEmpty()) }
    Scaffold(
        topBar = {
            TopAppBar(title = { Row(Modifier.clip(RoundedCornerShape(20.dp)).clickable { info = true }, verticalAlignment = Alignment.CenterVertically) { ChatBild(Chat.listenName(r), 36, Chat.listenBild(r)); Spacer(Modifier.width(12.dp)); Text(Chat.listenName(r), maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                navigationIcon = { IconButton(zurueck) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Zurück") } })
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (r.einladung) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            OutlinedButton({ scope.launch { Chat.ablehnen(r); zurueck() } }, Modifier.weight(1f)) { Text("Ablehnen") }
                            Button({ scope.launch { Chat.annehmen(r) } }, Modifier.weight(1f)) { Text("Annehmen") }
                        }
                        return@Column
                    }
                    (antwort ?: bearbeite)?.let { n ->
                        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(16.dp)) {
                            Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(if (bearbeite != null) Icons.Rounded.Edit else Icons.AutoMirrored.Rounded.Reply, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                                Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 6.dp)) {
                                    Text(if (bearbeite != null) "Bearbeiten" else "Antwort an ${Chat.name(n.absender, r)}", style = MaterialTheme.typography.labelMedium)
                                    Text(n.text, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                }
                                IconButton({ if (bearbeite != null) text = ""; antwort = null; bearbeite = null }) { Icon(Icons.Rounded.Close, "Abbrechen") }
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.Bottom) {
                        Box {
                            FilledTonalIconButton({ anhangMenue = true }, Modifier.size(56.dp), enabled = !r.verschluesselt && !sendet) {
                                if (sendet) CircularProgressIndicator(Modifier.size(22.dp)) else Icon(Icons.Rounded.Add, "Anhang")
                            }
                            DropdownMenu(anhangMenue, { anhangMenue = false }) {
                                DropdownMenuItem({ Text("Fotos & Videos") }, { anhangMenue = false; fotos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }, leadingIcon = { Icon(Icons.Rounded.PhotoLibrary, null) })
                                DropdownMenuItem({ Text("Datei") }, { anhangMenue = false; dateien.launch(arrayOf("*/*")) }, leadingIcon = { Icon(Icons.Rounded.AttachFile, null) })
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        OutlinedTextField(text, { text = it }, Modifier.weight(1f), enabled = !r.verschluesselt, maxLines = 5, shape = RoundedCornerShape(28.dp),
                            placeholder = { Text(if (r.verschluesselt) "Verschlüsselter Chat – nur in Element" else "Nachricht") })
                        Spacer(Modifier.width(8.dp))
                        FilledIconButton({
                            val t = text.trim(); val a = antwort; val b = bearbeite
                            text = ""; antwort = null; bearbeite = null
                            scope.launch { if (b != null) Chat.bearbeiten(id, b, t) else Chat.senden(id, t, a?.id.orEmpty()) }
                        }, Modifier.size(56.dp), enabled = text.isNotBlank()) {
                            Icon(if (bearbeite != null) Icons.Rounded.Check else Icons.AutoMirrored.Rounded.Send, if (bearbeite != null) "Speichern" else "Senden")
                        }
                    }
                }
            }
        }) { rand ->
        LazyColumn(Modifier.fillMaxSize().padding(rand), state = liste, reverseLayout = true, contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (r.tippen.isNotEmpty()) item(key = "tippen") {
                Text(r.tippen.joinToString(", ") { Chat.name(it, r).substringBefore(" ") } + " tippt …", Modifier.padding(top = 6.dp).clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.bodySmall, fontStyle = FontStyle.Italic, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(l.size, key = { l[it].id }) { i ->
                val n = l[i]; val aelter = l.getOrNull(i + 1); val neuer = l.getOrNull(i - 1)
                val eigen = n.absender == Chat.ich
                val erste = aelter?.absender != n.absender; val letzte = neuer?.absender != n.absender
                val name = Chat.name(n.absender, r)
                val farbe = if (eigen) null else farben?.let { Aufgaben.farbeFuer(name, it) }?.let(::hexFarbe)
                val hinten = if (eigen) MaterialTheme.colorScheme.primary else farbe?.let { if (dunkel) it.copy(alpha = 0.5f) else it } ?: MaterialTheme.colorScheme.surfaceContainerHighest
                val vorne = if (eigen) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
                val form = RoundedCornerShape(20.dp, 20.dp, if (eigen || !letzte) 20.dp else 4.dp, if (!eigen || !letzte) 20.dp else 4.dp)
                val druecken = Modifier.combinedClickable(onLongClick = { aktion = n }) { n.anhang?.let { a -> scope.launch { Chat.oeffnen(c, a) } } }
                Column {
                    if (aelter == null || n.zeit - aelter.zeit > 3_600_000) Text(zeitKurz(n.zeit), Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Row(Modifier.fillMaxWidth().padding(top = if (erste) 6.dp else 0.dp), horizontalArrangement = if (eigen) Arrangement.End else Arrangement.Start, verticalAlignment = Alignment.Bottom) {
                        if (!eigen && r.gruppe) { Box(Modifier.size(28.dp)) { if (letzte) ChatBild(name, 28, Chat.bild(n.absender, r), farbe) }; Spacer(Modifier.width(6.dp)) }
                        Column(Modifier.widthIn(max = 300.dp), horizontalAlignment = if (eigen) Alignment.End else Alignment.Start, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (!eigen && r.gruppe && erste) Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 12.dp, bottom = 2.dp))
                            if (n.antwortAuf.isNotEmpty()) {
                                val z = r.nachrichten.firstOrNull { it.id == n.antwortAuf }
                                Row(Modifier.height(IntrinsicSize.Min).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(end = 10.dp)) {
                                    Box(Modifier.width(4.dp).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                                    Column(Modifier.padding(start = 8.dp, top = 4.dp, bottom = 4.dp)) {
                                        Text(z?.let { Chat.name(it.absender, r) } ?: "Antwort", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                        Text(z?.text ?: "Ältere Nachricht", style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            n.anhang?.let { a ->
                                val bild = if (a.art == "bild") a.mxc else a.vorschau
                                if (bild.isNotEmpty()) {
                                    val seiten = if (a.breite > 0 && a.hoehe > 0) a.breite.toFloat() / a.hoehe else 4f / 3
                                    Box(Modifier.width(if (seiten >= 1) 240.dp else 240.dp * seiten).aspectRatio(seiten).clip(form).background(MaterialTheme.colorScheme.surfaceContainerHighest).then(druecken), contentAlignment = Alignment.Center) {
                                        MatrixBild(bild, 800, Modifier.matchParentSize())
                                        if (a.art == "video") Icon(Icons.Rounded.PlayCircle, "Video abspielen", Modifier.size(48.dp), tint = Color.White)
                                    }
                                } else Surface(color = hinten, shape = form, modifier = Modifier.clip(form).then(druecken)) {
                                    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Icon(if (a.art == "audio") Icons.Rounded.GraphicEq else Icons.Rounded.Description, null, tint = vorne)
                                        Text(a.name.ifEmpty { a.text }, color = vorne, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                            if (n.anhang == null || n.anhang.beschriftung.isNotEmpty()) Surface(color = hinten, shape = form, modifier = Modifier.clip(form).then(druecken)) {
                                Text(n.text, Modifier.padding(horizontal = 14.dp, vertical = 9.dp), style = MaterialTheme.typography.bodyLarge,
                                    fontStyle = if (n.verschluesselt) FontStyle.Italic else null, color = vorne)
                            }
                            if (n.reaktionen.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                n.reaktionenGruppiert.forEach { (emoji, wer) ->
                                    val meine = Chat.ich in wer
                                    Text(if (wer.size > 1) "$emoji ${wer.size}" else emoji, Modifier.clip(CircleShape)
                                        .background(if (meine) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
                                        .then(if (meine) Modifier.border(1.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier)
                                        .clickable { scope.launch { Chat.reagieren(id, n, emoji) } }.padding(horizontal = 8.dp, vertical = 3.dp),
                                        style = MaterialTheme.typography.labelLarge)
                                }
                            }
                            if (n.bearbeitet) Text("Bearbeitet", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 8.dp))
                        }
                    }
                }
            }
            if (r.vorher.isNotEmpty() && !r.einladung) item(key = "aelter") {
                LaunchedEffect(r.vorher) { if (!laedtAelter) { laedtAelter = true; Chat.aelterLaden(id); laedtAelter = false } }
                Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(24.dp)) }
            }
        }
    }
    aktion?.let { n ->
        val eigen = n.absender == Chat.ich
        ModalBottomSheet({ aktion = null }) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                TAPBACKS.forEach { e ->
                    val meine = n.reaktionen.any { it.absender == Chat.ich && it.emoji == e }
                    Text(e, Modifier.clip(CircleShape).background(if (meine) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                        .clickable { aktion = null; scope.launch { Chat.reagieren(id, n, e) } }.padding(10.dp), style = MaterialTheme.typography.headlineSmall)
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            ListItem({ Text("Antworten") }, Modifier.clickable { aktion = null; bearbeite = null; antwort = n }, leadingContent = { Icon(Icons.AutoMirrored.Rounded.Reply, null) })
            if (n.anhang == null) ListItem({ Text("Kopieren") }, Modifier.clickable { aktion = null; ablage.setText(AnnotatedString(n.text)) }, leadingContent = { Icon(Icons.Rounded.ContentCopy, null) })
            if (eigen && n.anhang == null && !n.verschluesselt) ListItem({ Text("Bearbeiten") }, Modifier.clickable { aktion = null; antwort = null; bearbeite = n; text = n.text }, leadingContent = { Icon(Icons.Rounded.Edit, null) })
            if (eigen) ListItem({ Text("Löschen", color = MaterialTheme.colorScheme.error) }, Modifier.clickable { aktion = null; weg = n }, leadingContent = { Icon(Icons.Rounded.Delete, null, tint = MaterialTheme.colorScheme.error) })
            Spacer(Modifier.height(24.dp))
        }
    }
    if (info) ModalBottomSheet({ info = false }) { ChatInfo(r) { neu -> info = false; if (neu != r.id) wechseln(neu) } }
    weg?.let { n ->
        AlertDialog({ weg = null }, confirmButton = { TextButton({ weg = null; scope.launch { Chat.loeschen(id, n) } }) { Text("Löschen") } },
            dismissButton = { TextButton({ weg = null }) { Text("Abbrechen") } }, title = { Text("Nachricht für alle löschen?") })
    }
}

/** „Christian Normann-Admin“ → ("Christian Normann", true) – IServ hängt Admin-Konten „-Admin“ an */
internal fun ohneAdmin(name: String): Pair<String, Boolean> {
    val m = Regex("""^(.*?)[\s-]+admin$""", RegexOption.IGNORE_CASE).find(name.trim())
    return if (m != null && m.groupValues[1].isNotBlank()) m.groupValues[1].trim() to true else name to false
}

/**
 * Mitglieder eines Chats: alle vom Chat-Server (nicht nur, wer zuletzt geschrieben hat), alphabetisch, mit Bild und Suche.
 * Antippen öffnet den Direktchat. Die technischen Angaben (Kennung, Bild-Adressen) stehen eingeklappt unten – für die Fehlersuche.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatInfo(r: Matrix.Raum, oeffne: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var mitglieder by remember(r.id) { mutableStateOf<List<Matrix.Person>?>(null) }
    var suche by remember { mutableStateOf("") }
    var technik by remember { mutableStateOf(false) }
    var oeffnet by remember { mutableStateOf<String?>(null) }
    val geprueft = remember { mutableStateMapOf<String, Pair<Matrix.Person?, String>>() }
    val kontext = androidx.compose.ui.platform.LocalContext.current
    var bildFuer by remember { mutableStateOf<String?>(null) }
    var bildMenue by remember { mutableStateOf<String?>(null) }
    val fotoWahl = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val id = bildFuer; bildFuer = null
        if (uri != null && id != null) scope.launch { Chat.setzeEigenesBild(kontext, id, uri) }
    }
    fun bildWaehlen(id: String) { bildFuer = id; fotoWahl.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    LaunchedEffect(r.id) {
        val m = Chat.matrixJetzt ?: return@LaunchedEffect
        // alle Mitglieder; klappt das nicht, wenigstens die aus dem Raum bekannten
        mitglieder = withContext(Dispatchers.IO) { runCatching { m.mitglieder(r.id) }.getOrNull() }
            ?: (listOf(r.gegenueber, r.einlader) + r.helden + r.nachrichten.map { it.absender }).filter { it.isNotEmpty() && it != Chat.ich }.distinct()
                .map { Matrix.Person(it, Chat.name(it, r), Chat.bild(it, r)) }
    }
    val alle = (mitglieder ?: emptyList()).filter { !Matrix.gleich(it.id, Chat.ich) }
        .map { p -> p.copy(name = p.name.ifEmpty { Chat.name(p.id, r) }, bild = Chat.eigenesBild(p.id) ?: p.bild.ifEmpty { Chat.bild(p.id, r) }) }
        .sortedBy { ohneAdmin(it.name).first.lowercase() }
    val liste = if (suche.isBlank()) alle else alle.filter { Matrix.passt(it, suche) }
    LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item {
            Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ChatBild(Chat.listenName(r), 72, Chat.listenBild(r))
                Text(Chat.listenName(r), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                Text(when { mitglieder == null -> "Mitglieder laden …"; r.gruppe -> "${alle.size + 1} Mitglieder"; else -> "Direktchat" },
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (r.gegenueber.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton({ bildWaehlen(r.gegenueber) }) { Text("Profilbild wählen …") }
                    if (Chat.eigenesBild(r.gegenueber) != null) TextButton({ Chat.entferneEigenesBild(r.gegenueber) }) { Text("Eigenes entfernen") }
                }
            }
        }
        if (alle.size > 8) item {
            OutlinedTextField(suche, { suche = it }, Modifier.fillMaxWidth(), placeholder = { Text("Mitglied suchen") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                singleLine = true, shape = RoundedCornerShape(28.dp))
        }
        if (mitglieder == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        items(liste, key = { it.id }) { p ->
            val (name, admin) = ohneAdmin(p.name)
            ListItem(
                modifier = Modifier.clip(RoundedCornerShape(16.dp)).combinedClickable(enabled = oeffnet == null, onLongClick = { bildMenue = p.id }, onLongClickLabel = "Eigenes Profilbild wählen") {
                    oeffnet = p.id
                    scope.launch { Chat.chatMit(p)?.let(oeffne); oeffnet = null }
                },
                leadingContent = { ChatBild(name, 44, p.bild) },
                headlineContent = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                supportingContent = Matrix.lesbareKennung(p.id)?.let { k -> { Text(k, maxLines = 1) } },
                trailingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (admin) Text("Admin", Modifier.clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.secondaryContainer).padding(horizontal = 8.dp, vertical = 2.dp),
                            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                        DropdownMenu(bildMenue == p.id, { bildMenue = null }) {
                            DropdownMenuItem({ Text("Eigenes Profilbild wählen …") }, { bildMenue = null; bildWaehlen(p.id) })
                            if (Chat.eigenesBild(p.id) != null) DropdownMenuItem({ Text("Eigenes Profilbild entfernen") }, { bildMenue = null; Chat.entferneEigenesBild(p.id) })
                        }
                        if (oeffnet == p.id) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Rounded.ChatBubbleOutline, "Nachricht an $name", tint = MaterialTheme.colorScheme.primary)
                    }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent))
        }
        if (mitglieder != null && liste.isEmpty()) item { Text(if (suche.isBlank()) "Keine weiteren Mitglieder." else "Niemand gefunden.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (Chat.fehler.isNotEmpty()) item { Text(Chat.fehler, color = MaterialTheme.colorScheme.error) }
        // Fehlersuche (Profilbilder): eingeklappt
        item {
            TextButton({ technik = !technik; if (technik) scope.launch { val m = Chat.matrixJetzt ?: return@launch; liste.take(30).forEach { p -> geprueft[p.id] = withContext(Dispatchers.IO) { m.profilMitFehler(p.id) } } } }) {
                Text(if (technik) "Technische Details ausblenden" else "Technische Details")
            }
        }
        if (technik) items(liste.take(30), key = { "t" + it.id }) { p ->
            val klein = MaterialTheme.typography.labelSmall
            val farbe = MaterialTheme.colorScheme.onSurfaceVariant
            Column(Modifier.padding(vertical = 4.dp)) {
                Text(ohneAdmin(p.name).first, style = MaterialTheme.typography.labelLarge)
                Text(p.id, style = klein, color = farbe)
                Text("Im Raum: " + r.bilder[p.id].orEmpty().ifEmpty { "kein Bild" }, style = klein, color = farbe)
                geprueft[p.id]?.let { (x, f) -> Text("Profil: " + (x?.let { it.bild.ifEmpty { "kein Bild hinterlegt" } } ?: "Fehler – $f"), style = klein, color = farbe) }
                if (p.bild.isNotEmpty()) Chat.bildFehler[p.bild]?.let { Text("Laden: $it", style = klein, color = MaterialTheme.colorScheme.error) }
            }
        }
        item { Spacer(Modifier.height(32.dp)) }
    }
}
