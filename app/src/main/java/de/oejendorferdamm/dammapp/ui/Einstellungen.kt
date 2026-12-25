package de.oejendorferdamm.dammapp.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import de.oejendorferdamm.dammapp.BuildConfig
import de.oejendorferdamm.dammapp.daten.Einstellungen
import de.oejendorferdamm.dammapp.daten.Geheimnisse
import de.oejendorferdamm.dammapp.daten.Kern
import de.oejendorferdamm.dammapp.kern.IServ
import de.oejendorferdamm.dammapp.kern.Startseite
import de.oejendorferdamm.dammapp.kern.Vertretung
import de.oejendorferdamm.dammapp.update.Update
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Unterseite(val titel: String, val symbol: ImageVector, val farbe: Color) {
    // Reihenfolge wie in der iOS-App
    AUSSEHEN("Aussehen und Startseite", Icons.Rounded.Palette, Color(0xFFD81B60)),
    NACHT("Wetter", Icons.Rounded.WbSunny, Color(0xFFE8710A)),
    SCHULE("Schule", Icons.Rounded.School, Color(0xFF1A73E8)),
    KUERZEL("Kürzel-Tabelle", Icons.Rounded.Badge, Color(0xFF7B1FA2)),
    ISERV("IServ und Edupool", Icons.Rounded.Groups, Color(0xFF00897B)),
    MITTEILUNGEN("Mitteilungen", Icons.Rounded.NotificationsActive, Color(0xFFD93025)),
    WEITERES("Kalender und Region", Icons.Rounded.CalendarMonth, Color(0xFF5F6368)),
    UEBER("Über DammAPP", Icons.Rounded.Info, Color(0xFF3949AB)),
}

/** Einstellungen wie auf dem Gerät: Übersicht mit farbigen Symbolen, darunter je eine Unterseite */
@Composable
fun EinstellungenSeite(zurueck: () -> Unit) {
    var seite by remember { mutableStateOf<Unterseite?>(null) }
    BackHandler(seite != null) { seite = null }
    val s = seite
    if (s == null) {
        Seite("Einstellungen", zurueck, aktualisieren = null) {
            item {
                ElevatedCard(colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Unterseite.entries.forEach { u ->
                        ListItem(headlineContent = { Text(u.titel) }, supportingContent = { Text(zusammenfassung(u), maxLines = 1) },
                            leadingContent = { FarbSymbol(u.symbol, u.farbe, 34) }, trailingContent = { Icon(Icons.Rounded.ChevronRight, null) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent), modifier = Modifier.clickable { seite = u })
                    }
                }
            }
            item {
                FilledTonalButton({ Kern.assistentOffen = true }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.AutoFixHigh, null); Spacer(Modifier.width(8.dp)); Text("Einrichtungs-Assistent starten")
                }
            }
        }
    } else Seite(s.titel, { seite = null }, aktualisieren = null) {
        when (s) {
            Unterseite.AUSSEHEN -> aussehen()
            Unterseite.NACHT -> wetter()
            Unterseite.SCHULE -> { schule(); essen(); dashboard() }
            Unterseite.KUERZEL -> kuerzelTabelle()
            Unterseite.ISERV -> iserv()
            Unterseite.MITTEILUNGEN -> mitteilungen()
            Unterseite.WEITERES -> weiteres()
            Unterseite.UEBER -> ueber()
        }
    }
}

private fun zusammenfassung(u: Unterseite): String {
    val e = Kern.einstellungen
    fun an(b: Boolean) = if (b) "an" else "aus"
    return when (u) {
        Unterseite.AUSSEHEN -> "Material You ${an(e.dynamischeFarben)} · ${Startseite.ordnung(e.kachelReihenfolge, e.kachelAus, true).size} Kacheln"
        Unterseite.NACHT -> e.ortName.ifEmpty { "kein Ort" }
        Unterseite.SCHULE -> listOf(e.kuerzel.ifEmpty { "kein Kürzel" }, "WebUntis ${an(e.untisAn)}", "Mensa ${an(e.mensa)}", "Obst ${an(e.obst)}").plus(if (e.dashboard) listOf("Dashboard an") else emptyList()).joinToString(" · ")
        Unterseite.KUERZEL -> if (e.kollegium.isEmpty()) "leer" else "${e.kollegium.size} Namen"
        Unterseite.ISERV -> "Abwesenheiten ${an(e.abwesenheiten)} · Störungen ${an(e.stoerungen)} · Edupool ${an(e.aufgaben)}"
        Unterseite.MITTEILUNGEN -> "Störungen und Aufgaben ${an(e.mitteilungen)}"
        Unterseite.WEITERES -> "Kalender ${an(e.termine)} · ${e.bundesland}"
        Unterseite.UEBER -> "Version ${BuildConfig.VERSION_NAME}"
    }
}

// MARK: Bausteine

private fun androidx.compose.foundation.lazy.LazyListScope.gruppe(titel: String, hinweis: String? = null, inhalt: @Composable ColumnScope.() -> Unit) {
    item {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(titel, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 4.dp, top = 8.dp))
            ElevatedCard(colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp), content = inhalt)
            }
            hinweis?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp)) }
        }
    }
}

@Composable private fun Schalter(titel: String, an: Boolean, text: String? = null, f: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(titel, style = MaterialTheme.typography.bodyLarge); text?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
        Switch(an, f)
    }
}

/** Textfeld, das erst beim Verlassen bzw. Tippen speichert */
@Composable private fun Feld(titel: String, wert: String, geheim: Boolean = false, mehrzeilig: Boolean = false, tastatur: KeyboardType = KeyboardType.Text, f: (String) -> Unit) {
    var t by remember(wert) { mutableStateOf(wert) }
    OutlinedTextField(t, { t = it; f(it) }, Modifier.fillMaxWidth().zugangsFeld(titel, geheim) { t = it; f(it) }, label = { Text(titel) }, singleLine = !mehrzeilig, minLines = if (mehrzeilig) 3 else 1,
        visualTransformation = if (geheim) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (geheim) KeyboardType.Password else tastatur))
}

private fun e(f: (Einstellungen) -> Einstellungen) = Kern.aendere(f)
private fun g(f: (Geheimnisse) -> Geheimnisse) = Kern.aendereGeheim(f)

// MARK: Seiten

/** Kürzel-Tabelle: Kürzel → Name, angezeigt als **STA**ke – liegt in der Nextcloud der Schule und gilt auf allen Geräten */
private fun androidx.compose.foundation.lazy.LazyListScope.kuerzelTabelle() {
    gruppe("Neues Kürzel", "Steht das Kürzel im Vertretungs- oder Aufteilungsplan, zeigt die App es fett mit dem Rest des Namens: „STA“ + „Stake“ → STAke. Die Tabelle liegt in der Nextcloud der Schule und gilt für alle – auf jedem Android-Gerät und iPhone.") {
        var k by remember { mutableStateOf("") }
        var n by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) { Kern.kuerzelAbgleichen() }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(k, { k = it }, Modifier.width(96.dp), label = { Text("Kürzel") }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Characters))
            OutlinedTextField(n, { n = it }, Modifier.weight(1f), label = { Text("Name") }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Words))
        }
        if (k.isNotBlank() && n.isNotBlank()) Text(de.oejendorferdamm.dammapp.kern.Kuerzel.fett(k.trim(), mapOf(k.trim() to n.trim())), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button({ val (a, b) = k to n; k = ""; n = ""; scope.launch { Kern.kuerzelAendern(a, b) } }, enabled = k.isNotBlank() && n.isNotBlank()) { Text("Hinzufügen") }
    }
    val t = Kern.einstellungen.kollegium
    gruppe(if (t.isEmpty()) "Noch keine Kürzel" else "${t.size} Kürzel") {
        val scope = rememberCoroutineScope()
        t.keys.sortedBy { it.lowercase() }.forEach { k ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(de.oejendorferdamm.dammapp.kern.Kuerzel.fett(k, t), Modifier.weight(1f))
                Text(t[k].orEmpty(), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                IconButton({ scope.launch { Kern.kuerzelAendern(k, null) } }) { Icon(Icons.Rounded.Delete, "„$k“ löschen") }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.aussehen() {
    gruppe("Farben", "Material You übernimmt die Farben deines Hintergrundbilds (ab Android 12). Aus: DammAPP-Blau.") {
        Schalter("Material You", Kern.einstellungen.dynamischeFarben) { an -> e { it.copy(dynamischeFarben = an) } }
    }
    gruppe("Startseite", "Schalter: Kachel zeigen oder ausblenden. Pfeile: verschieben. Ohne eigene Reihenfolge steht in der Schulzeit die Schule oben, sonst die Termine.") {
        val namen = mapOf("schule" to "Schule (Stunden und Vertretung)", "mensa" to "Mensa", "zahlen" to "Fehlen · Störungen · Aufgaben", "schultermine" to "Schultermine", "fussball" to "Fußballplatz", "wetter" to "Wetter", "termine" to "Termine")
        val r = Startseite.vollstaendig(Kern.einstellungen.kachelReihenfolge, Kern.inDerSchule)
        r.forEachIndexed { i, k ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(namen[k] ?: k, Modifier.weight(1f))
                IconButton({ if (i > 0) e { it.copy(kachelReihenfolge = r.toMutableList().apply { add(i - 1, removeAt(i)) }) } }, enabled = i > 0) { Icon(Icons.Rounded.KeyboardArrowUp, "nach oben") }
                IconButton({ if (i < r.lastIndex) e { it.copy(kachelReihenfolge = r.toMutableList().apply { add(i + 1, removeAt(i)) }) } }, enabled = i < r.lastIndex) { Icon(Icons.Rounded.KeyboardArrowDown, "nach unten") }
                Switch(k !in Kern.einstellungen.kachelAus, { an -> e { x -> x.copy(kachelAus = if (an) x.kachelAus - k else x.kachelAus + k) } })
            }
        }
        TextButton({ e { it.copy(kachelReihenfolge = emptyList(), kachelAus = emptyList()) } }) { Text("Automatisch anordnen") }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.schule() {
    val x = Kern.einstellungen
    gruppe("Vertretungsplan", "Cloud-Ordner mit den Word-Dateien des Vertretungsplans. Gelesen wird nur, was für dein Kürzel drinsteht. Häuser je Zeile, z. B. „Haus 1: 1a, 1b, 2a“.") {
        Schalter("Vertretungsplan zeigen", x.vertretung) { an -> e { it.copy(vertretung = an) } }
        Feld("Dein Kürzel im Vertretungsplan", x.kuerzel) { v -> e { it.copy(kuerzel = v.trim()) } }
        Feld("Kürzel in Untis, falls anders", x.untisKuerzel) { v -> e { it.copy(untisKuerzel = v.trim()) } }
        Feld("Freigabe-Link des Ordners", x.vertretungLink, tastatur = KeyboardType.Uri) { v -> e { it.copy(vertretungLink = v.trim()) } }
        Feld("Passwort der Freigabe (falls nötig)", Kern.geheim.freigabe, geheim = true) { v -> g { it.copy(freigabe = v) } }
        Feld("Häuser", Vertretung.text(x.haeuser), mehrzeilig = true) { v -> e { it.copy(haeuser = Vertretung.haeuser(v)) } }
        Schalter("Mitteilung, sobald der neue Plan da ist", x.vertretungDa) { an -> e { it.copy(vertretungDa = an) } }
        Schalter("Mitteilung, wenn mich der Plan betrifft", x.vertretungMelden) { an -> e { it.copy(vertretungMelden = an) } }
        if (x.vertretungDa || x.vertretungMelden) Schalter("Als dringend melden", x.vertretungDringend, "mit Ton, auch bei „Bitte nicht stören“-Ausnahmen") { an -> e { it.copy(vertretungDringend = an) } }
    }
    gruppe("Schultag", "Die dauerhafte Benachrichtigung zeigt, was gerade läuft und was danach kommt – wie die Live-Aktivität auf dem iPhone.") {
        Schalter("Schultag als Benachrichtigung", x.schulBenachrichtigung) { an -> e { it.copy(schulBenachrichtigung = an) } }
        Schalter("5 Minuten vor der Hofaufsicht erinnern", x.aufsichtErinnern) { an -> e { it.copy(aufsichtErinnern = an) } }
        Schalter("„Mitnehmen“ (Sportzeug, Regenjacke …)", x.mitnehmen) { an -> e { it.copy(mitnehmen = an) } }
    }
    gruppe("Nextcloud der Schule", "Kommt mit dem Schul-Code im Einrichtungs-Assistenten von selbst. Ohne eigenen Untis-Zugang holt die App deinen Stundenplan aus der Untis-Sicherung dort – eine Übergangslösung, die später abgeschaltet wird; ein eigener Untis-Zugang wird empfohlen und hat immer Vorrang.") {
        Feld("Server (https://…)", x.nextcloudServer, tastatur = KeyboardType.Uri) { v -> e { it.copy(nextcloudServer = v.trim()) } }
        Feld("Benutzer", x.nextcloudBenutzer) { v -> e { it.copy(nextcloudBenutzer = v.trim()) } }
        Feld("App-Passwort", Kern.geheim.nextcloud, geheim = true) { v -> g { it.copy(nextcloud = v.trim()) } }
    }
    gruppe("WebUntis", "In WebUntis auf deinen Namen → Freigaben → „Zugriff über Untis Mobile“ → Anzeigen. Url, Schule, Benutzer und Schlüssel abtippen – damit klappt es auch mit zweitem Faktor, ohne Passwort. Von Hand Eingetragenes bleibt – Untis füllt nur freie Stunden. Fällt WebUntis aus, nimmt die App die tägliche Untis-Sicherung aus dem Schul-Ordner.") {
        Schalter("WebUntis verbinden", x.untisAn) { an -> e { it.copy(untisAn = an) } }
        if (x.untisAn) {
            Feld("Url (z. B. hh5586.webuntis.com)", x.untisLink, tastatur = KeyboardType.Uri) { v -> e { it.copy(untisLink = v.trim()) } }
            Feld("Schule (z. B. hh5586)", x.untisSchule) { v -> e { it.copy(untisSchule = v.trim()) } }
            Feld("Benutzer", x.untisBenutzer) { v -> e { it.copy(untisBenutzer = v.trim()) } }
            Feld("Schlüssel (aus Untis Mobile)", Kern.geheim.untisSchluessel, geheim = true) { v -> g { it.copy(untisSchluessel = v) } }
            Feld("… oder Passwort (ohne zweiten Faktor)", Kern.geheim.untisPasswort, geheim = true) { v -> g { it.copy(untisPasswort = v) } }
            Schalter("Grundwoche als meinen Stundenplan übernehmen", x.untisUebernehmen) { an -> e { it.copy(untisUebernehmen = an) } }
            Feld("Schul-Ordner-Passwort (Untis-Sicherung)", Kern.geheim.schulOrdner, geheim = true) { v -> g { it.copy(schulOrdner = v) } }
            val scope = rememberCoroutineScope()
            FilledTonalButton({ scope.launch { withContext(Dispatchers.IO) { Kern.untisLaden(true) }; Kern.meldung = Kern.untisFehler.ifEmpty { "WebUntis geladen: ${Kern.einstellungen.unterricht.size} Stunden" } } }) { Text("Jetzt laden") }
            FehlerText(Kern.untisFehler)
        }
    }
}

/** Optional: DammDashboard (Statistik der Boards) – erst nach Eingabe des Schulcodes */
private fun androidx.compose.foundation.lazy.LazyListScope.dashboard() {
    val x = Kern.einstellungen
    gruppe("DammDashboard", "Statistik und App-Sperren der Boards. Angemeldet wird im Dashboard selbst – mit Benutzer und Passwort oder Passkey.") {
        if (x.dashboard) {
            val c = LocalContext.current
            Schalter("Dashboard in der App", true, "Symbol unten auf der Startseite") { an -> e { it.copy(dashboard = an) } }
            FilledTonalButton({ Dashboard.oeffnen(c) }) { Text("Dashboard öffnen") }
        } else {
            var code by remember { mutableStateOf("") }
            OutlinedTextField(code, { code = it.filter(Char::isDigit).take(8) }, Modifier.fillMaxWidth(), label = { Text("Schulcode") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
            FilledTonalButton({
                if (Dashboard.codeStimmt(code)) e { it.copy(dashboard = true) } else Kern.meldung = "Falscher Schulcode"
            }, enabled = code.isNotEmpty()) { Text("Freischalten") }
        }
    }
}

object Dashboard {
    const val ADRESSE = "https://dashboard.sonnenfleckenentferner.de"
    // shortcut: Code steht im öffentlichen Quelltext – nur ein Sichtschutz, die Anmeldung im Dashboard schützt die Daten
    /** 5586 = Schulnummer; 5568 so ursprünglich diktiert – beide gelten */
    fun codeStimmt(code: String) = code.filter(Char::isDigit) in setOf("5568", "5586")
    /** Custom Tab statt WebView: dort funktionieren Passkeys */
    fun oeffnen(c: android.content.Context) { runCatching { CustomTabsIntent.Builder().build().launchUrl(c, Uri.parse(ADRESSE)) } }
}

private fun androidx.compose.foundation.lazy.LazyListScope.essen() {
    val x = Kern.einstellungen
    gruppe("Mensa", "Speiseplan aus dem Kantinen-Portal (PCA) – dieselben Zugangsdaten wie im Browser. Bestellte Gerichte stehen vorne.") {
        Schalter("Speiseplan zeigen", x.mensa) { an -> e { it.copy(mensa = an) } }
        if (x.mensa) {
            Feld("Adresse des Portals (https://…)", x.mensaAdresse, tastatur = KeyboardType.Uri) { v -> e { it.copy(mensaAdresse = v.trim()) } }
            Feld("Benutzer", x.mensaBenutzer) { v -> e { it.copy(mensaBenutzer = v.trim()) } }
            Feld("Passwort", Kern.geheim.mensa, geheim = true) { v -> g { it.copy(mensa = v) }; Kern.ablage.text("mensaAbgelehnt", null) }
            Feld("Lieblingsessen (Stichwörter, z. B. Pizza, Nudeln)", x.favoriten) { v -> e { it.copy(favoriten = v) } }
            Feld("Meiden (z. B. Schwein, Fisch)", x.meiden) { v -> e { it.copy(meiden = v) } }
        }
    }
    gruppe("Schulobst", "Öffentlicher IServ-Kalender mit den Liefertagen (Kalender → Teilen → öffentlicher Link).") {
        Schalter("Schulobst zeigen", x.obst) { an -> e { it.copy(obst = an) } }
        if (x.obst) Feld("Kalender-Link (ICS)", x.obstKalender, tastatur = KeyboardType.Uri) { v -> e { it.copy(obstKalender = v.trim()) } }
    }
    gruppe("Schultermine", "Öffentlicher Kalender der Schule (z. B. aus IServ „Abonnieren“). Leer = aus.") {
        Feld("Kalender-Link (ICS oder webcal)", x.schulKalender, tastatur = KeyboardType.Uri) { v -> e { it.copy(schulKalender = v.trim()) } }
    }
    gruppe("Fußballplatz", "Termine wie „2. Pause Jahrgang 4 bunt Mädchen“ oder „Fußball fällt aus“. Ohne Kalender (oder an Tagen ohne Eintrag) gilt der Aushang.") {
        Feld("Fußball-Kalender (ICS)", x.fussballKalender, tastatur = KeyboardType.Uri) { v -> e { it.copy(fussballKalender = v.trim()) } }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.iserv() {
    val x = Kern.einstellungen
    gruppe("IServ", "Mit 2FA-Schlüssel (Text unter dem QR-Code beim Einrichten der Zwei-Faktor-Anmeldung) erzeugt die App die Codes selbst – sonst fragt sie danach. Passwörter liegen verschlüsselt auf dem Gerät. Abwesenheiten werden nur angezeigt.") {
        Feld("Adresse (z. B. schule.de)", x.iservServer, tastatur = KeyboardType.Uri) { v -> if (IServ.bereinige(v) != x.iservServer) Kern.iservNeu(); e { it.copy(iservServer = IServ.bereinige(v)) } }
        Feld("Benutzer", x.iservBenutzer) { v -> if (v.trim() != x.iservBenutzer) Kern.iservNeu(); e { it.copy(iservBenutzer = v.trim()) } }
        Feld("Passwort", Kern.geheim.iserv, geheim = true) { v -> if (v != Kern.geheim.iserv) Kern.iservNeu(); g { it.copy(iserv = v) } }
        Feld("2FA-Schlüssel (optional)", Kern.geheim.totp, geheim = true) { v -> g { it.copy(totp = v.replace(" ", "")) } }
        Feld("Ich bin (Name in Kommentaren, leer = automatisch)", x.ichName) { v -> e { it.copy(ichName = v.trim()) } }
        Schalter("Abwesenheiten", x.abwesenheiten) { an -> e { it.copy(abwesenheiten = an) } }
        if (x.abwesenheiten) {
            Feld("Nur diese Klassen (z. B. 2a, 2b) – leer = alle", x.abwesendKlassen) { v -> e { it.copy(abwesendKlassen = v) } }
            Schalter("Sichtschutz im Widget (nur Vorname)", x.sichtschutz) { an -> e { it.copy(sichtschutz = an) } }
        }
        Schalter("Störungsmeldungen", x.stoerungen) { an -> e { it.copy(stoerungen = an) } }
        val scope = rememberCoroutineScope()
        TextButton({ e { it.copy(abwesendQuelle = null, stoerungQuelle = null) }; scope.launch { Kern.moduleLaden(true) } }) { Text("Neu suchen (Module erkunden)") }
        var test by remember { mutableStateOf<String?>(null) }
        var zeigen by remember { mutableStateOf(false) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton({ test = "Melde an …"; scope.launch { test = Kern.iservTesten() } }, enabled = test != "Melde an …") { Text("Anmeldung testen") }
            if (Kern.iservProtokoll.isNotEmpty()) TextButton({ zeigen = !zeigen }) { Text(if (zeigen) "Schritte ausblenden" else "Schritte zeigen") }
        }
        test?.let { Text(it, fontWeight = FontWeight.SemiBold) }
        if (zeigen) Text(Kern.iservProtokoll, style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    gruppe("Edupool-Aufgaben", "Verbinden öffnet die Freigabeseite von Edupool Boards, der Code ist schon eingetragen: anmelden, „Lesen“ anhaken – zum Antworten auf Karten auch „erstellen, ändern“ –, Laufzeit wählen (bis 90 Tage), bestätigen und zurück in die App. Dein Passwort sieht die App nie.") {
        val c = LocalContext.current
        val scope = rememberCoroutineScope()
        fun zeigen(u: String) = runCatching { CustomTabsIntent.Builder().build().launchUrl(c, Uri.parse(u)) }
        val code = Kern.edupoolCode
        when {
            code != null -> {
                Text("Warte auf Bestätigung … Code $code", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton({ Kern.edupoolSeite?.let { zeigen(it) } }) { Text("Seite wieder öffnen") }
                    TextButton({ Kern.edupoolCode = null }) { Text("Abbrechen") }
                }
            }
            Kern.geheim.edupool.isEmpty() -> Button({ scope.launch { Kern.edupoolVerbinden { zeigen(it) } } }) { Text("Mit Edupool Boards verbinden") }
            else -> {
                Schalter("Aufgaben zeigen", x.aufgaben) { an -> e { it.copy(aufgaben = an) } }
                FarbWahl(x.aufgabenFarbe, Kern.aufgaben?.farben.orEmpty()) { v -> e { it.copy(aufgabenFarbe = v.trim()) } }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton({ scope.launch { Kern.edupoolVerbinden { zeigen(it) } } }) { Text("Neu verbinden") }
                    TextButton({ g { it.copy(edupool = "") }; e { it.copy(aufgaben = false) }; Kern.aufgaben = null }) { Text("Trennen", color = MaterialTheme.colorScheme.error) }
                }
            }
        }
    }
    gruppe("Farben der Personen", "Kommen aus dem Edupool-Board „Medien“ (Karte je Person). Gilt für den Störungs-Chat und den Chat – der Name wird nach Vorname (+ Anfang des Nachnamens) zugeordnet, „Viviane Haist“ → „Vivi“.") {
        Schalter("Chat-Blasen in diesen Farben", x.chatFarben) { an -> e { it.copy(chatFarben = an) } }
        val alle = Kern.farbenPersonen
        val auswahl = (alle.values + PERSONEN_PALETTE).distinctBy { de.oejendorferdamm.dammapp.kern.Aufgaben.farbNorm(it) }
        alle.keys.sorted().forEach { name ->
            Text(name, style = MaterialTheme.typography.bodyMedium)
            androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(auswahl.size) { i ->
                    val f = auswahl[i]
                    val an = de.oejendorferdamm.dammapp.kern.Aufgaben.farbNorm(f) == de.oejendorferdamm.dammapp.kern.Aufgaben.farbNorm(alle[name] ?: "")
                    androidx.compose.foundation.layout.Box(Modifier.size(30.dp).background(hexFarbe(f), androidx.compose.foundation.shape.CircleShape)
                        .border(if (an) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, androidx.compose.foundation.shape.CircleShape)
                        .clickable { e { it.copy(eigeneFarben = it.eigeneFarben + (name to f)) } })
                }
            }
        }
        var neu by remember { mutableStateOf("") }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(neu, { neu = it }, Modifier.weight(1f), singleLine = true, label = { Text("Name wie im Chat, z. B. Vivi") })
            FilledTonalButton({ e { it.copy(eigeneFarben = it.eigeneFarben + (neu.trim() to PERSONEN_PALETTE[6])) }; neu = "" }, enabled = neu.trim().length >= 3) { Text("Hinzufügen") }
        }
        if (x.eigeneFarben.isNotEmpty()) TextButton({ e { it.copy(eigeneFarben = emptyMap()) } }) { Text("Eigene Farben zurücksetzen", color = MaterialTheme.colorScheme.error) }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.mitteilungen() {
    val x = Kern.einstellungen
    gruppe("Neuigkeiten", "Ohne Push-Server fragt die App selbst nach: etwa stündlich, fest um 6:45 und nach 13:30, an Schultagen bis 8 Uhr alle 15 Minuten. Android bestimmt den genauen Zeitpunkt. Die Mitteilungen zum Vertretungsplan stehen unter „Schule“.") {
        Schalter("Störungen, Aufgaben und Kommentare melden", x.mitteilungen) { an -> e { it.copy(mitteilungen = an) } }
    }
    gruppe("Chat", "Während der Arbeit (Schultag 6–17 Uhr) kommt jede Nachricht sofort. Sonst ist Ruhe – dann kommt abends eine Zusammenfassung. Der Chat muss einmal geöffnet worden sein.") {
        Schalter("Neue Chat-Nachrichten melden", x.chatMelden) { an -> e { it.copy(chatMelden = an) } }
        if (x.chatMelden) Feld("Zusammenfassung um", x.chatZusammenfassung) { v -> e { it.copy(chatZusammenfassung = v) } }
    }
    gruppe("Flurfunk · experimentell", "Liest morgens den Flurfunk-Chat mit: Krankmeldungen, „Wer kann …?“, wer übernimmt und das Foto des Plans stehen dann im Vertretungsplan unter „Flurfunk heute“ – was dich (Kürzel, Name, deine Klassen) betrifft, steht oben. Bleibt alles auf dem Gerät.") {
        Schalter("Flurfunk für den Vertretungsplan nutzen", x.flurfunk) { an -> e { it.copy(flurfunk = an) } }
        if (x.flurfunk) {
            Feld("Name des Chats", x.flurfunkRaum) { v -> e { it.copy(flurfunkRaum = v.trim().ifEmpty { "Flurfunk" }) } }
            Feld("Vertretungsplanung (zählt mehr)", x.flurfunkPlaner) { v -> e { it.copy(flurfunkPlaner = v) } }
            FlurfunkAuswertung()
        }
    }
    gruppe("System", "App-Sperre: Beim Öffnen fragt Android nach Fingerabdruck, Gesicht oder der Displaysperre. Ohne eingerichtete Displaysperre bleibt die App offen.") {
        val c = LocalContext.current
        Schalter("App sperren", x.appSperre) { an -> e { it.copy(appSperre = an) } }
        FilledTonalButton({ c.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName)) }) { Text("Mitteilungen in Android einstellen") }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.wetter() {
    val x = Kern.einstellungen
    gruppe("Wetter", "Für Wetter und Pausenwetter (Open-Meteo).") {
        Feld("Ort", x.ortName) { v -> e { it.copy(ortName = v) } }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { Feld("Breite", x.lat.toString(), tastatur = KeyboardType.Decimal) { v -> v.replace(',', '.').toDoubleOrNull()?.let { d -> e { it.copy(lat = d) } } } }
            Box(Modifier.weight(1f)) { Feld("Länge", x.lon.toString(), tastatur = KeyboardType.Decimal) { v -> v.replace(',', '.').toDoubleOrNull()?.let { d -> e { it.copy(lon = d) } } } }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.weiteres() {
    val x = Kern.einstellungen
    gruppe("Region", "Für Ferien und Feiertage – dann zählen freie Tage nicht als Schultag.") {
        Feld("Bundesland, z. B. HH", x.bundesland) { v -> e { it.copy(bundesland = v.trim().uppercase().take(2)) } }
    }
    gruppe("Kalender", "Termine aus den Kalendern des Geräts (Google, Exchange …) auf der Startseite und im Briefing.") {
        Schalter("Termine zeigen", x.termine) { an -> e { it.copy(termine = an) } }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.ueber() {
    gruppe("DammAPP für Android") {
        Text("Version ${BuildConfig.VERSION_NAME}")
        Kern.updateNeu?.let { Text("Neue Version $it ist da.", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleSmall) }
        val c = LocalContext.current
        val scope = rememberCoroutineScope()
        var stand by remember { mutableStateOf("") }
        FilledTonalButton({ scope.launch {
            stand = "Suche …"
            val i = Update.pruefen()
            stand = when {
                i == null -> "Keine Verbindung zu GitHub."
                !Update.istNeuer(i.version, BuildConfig.VERSION_NAME) -> "Aktuell."
                !Update.darfInstallieren(c) -> { Update.erlaubnisOeffnen(c); "Bitte „Unbekannte Apps installieren“ erlauben und noch einmal tippen." }
                else -> { val f = Update.laden(c, i) {}; if (Update.signaturPasst(c, f)) { Update.installieren(c, f); "Installiere ${i.version} …" } else "Signatur passt nicht – abgebrochen." }
            }
        } }) { Text("Nach Update suchen") }
        if (stand.isNotEmpty()) Text(stand, style = MaterialTheme.typography.bodySmall)
        TextButton({ c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Teyro/DammAPP-Android"))) }) { Text("DammAPP auf GitHub") }
    }
}

/** weiche Kartenfarben wie in Edupool (dunkle Schrift bleibt lesbar) */
private val PERSONEN_PALETTE = listOf("#e6837b", "#e3b94f", "#5fb58a", "#b38ac4", "#e889b5", "#6fb8b3", "#8f9bd6", "#b89b7a", "#a3c46b", "#78b9d9")
