@file:kotlinx.serialization.UseSerializers(de.oejendorferdamm.dammapp.kern.LDTSerializer::class)

package de.oejendorferdamm.dammapp.daten

import de.oejendorferdamm.dammapp.kern.IServQuelle
import de.oejendorferdamm.dammapp.kern.Schulzeit
import de.oejendorferdamm.dammapp.kern.Unterricht
import kotlinx.serialization.Serializable


/** Alle Einstellungen (ohne Passwörter – die liegen verschlüsselt in [Geheim]) */
@Serializable
data class Einstellungen(
    val ortName: String = "Hamburg",
    val lat: Double = 53.5511,
    val lon: Double = 9.9937,
    val bundesland: String = "HH",
    // Vertretung
    val vertretung: Boolean = true,
    val vertretungLink: String = "",
    val kuerzel: String = "",
    /** Kürzel in Untis, falls es anders heißt (z. B. „Geo“ statt „Gri“) – leer = wie im Vertretungsplan */
    val untisKuerzel: String = "",
    val haeuser: Map<String, List<String>> = emptyMap(),
    val kollegium: Map<String, String> = emptyMap(),
    val vertretungMelden: Boolean = false,
    val vertretungDa: Boolean = false,
    val vertretungDringend: Boolean = false,
    // Schultag
    val schulzeiten: List<Schulzeit> = Schulzeit.standard,
    val unterricht: List<Unterricht> = emptyList(),
    val aufsichtErinnern: Boolean = true,
    val schulBenachrichtigung: Boolean = true,
    val mitnehmen: Boolean = true,
    // WebUntis
    val untisAn: Boolean = false,
    val untisLink: String = "",
    val untisSchule: String = "",
    val untisBenutzer: String = "",
    val untisUebernehmen: Boolean = true,
    // Mensa, Obst, Termine
    val mensa: Boolean = false,
    val mensaAdresse: String = "",
    val mensaBenutzer: String = "",
    val favoriten: String = "",
    val meiden: String = "",
    val lieblingsGerichte: List<String> = emptyList(),
    val nichtLecker: List<String> = emptyList(),
    val obst: Boolean = false,
    val obstKalender: String = "",
    val schulKalender: String = "",
    val termine: Boolean = true,
    // IServ
    val iservServer: String = "",
    val iservBenutzer: String = "",
    val iservHosts: List<String> = emptyList(),
    val abwesenheiten: Boolean = false,
    val abwesendKlassen: String = "",
    /** Ausgegraut: stehen in der Liste, zählen aber nicht mit */
    val abwesendAus: List<String> = emptyList(),
    /** Von Hand zugeordnet: Name (klein) → Gruppe („2b“, „Lehrkräfte“ …) – über die Nextcloud der Schule auf allen Geräten gleich */
    val abwesendGruppen: Map<String, String> = emptyMap(),
    /** Gruppen in dieser Reihenfolge (bearbeitbar, mit Vorgabe der Schule) */
    val abwesendGruppenListe: List<String> = de.oejendorferdamm.dammapp.kern.Zuordnung.VORGABE,
    /** Nextcloud der Schule (WebDAV): Untis-Sicherung – das App-Passwort liegt in [Geheimnisse] */
    val nextcloudServer: String = "",
    val nextcloudBenutzer: String = "",
    /** Störungs-Chat: so heiße ich in den Kommentaren (leer = aus dem IServ-Benutzer erkannt) */
    val ichName: String = "",
    val sichtschutz: Boolean = true,
    val abwesendQuelle: IServQuelle? = null,
    val stoerungen: Boolean = false,
    val erledigteZeigen: Boolean = false,
    val stoerungQuelle: IServQuelle? = null,
    // Edupool
    val aufgaben: Boolean = false,
    val aufgabenFarbe: String = "#76a5af",
    // Mitteilungen
    val mitteilungen: Boolean = false,
    /** Chat: während der Arbeit sofort, sonst gesammelt um [chatZusammenfassung] */
    val chatMelden: Boolean = true,
    val chatZusammenfassung: String = "18:00",
    /** Chat-Blasen anderer in ihrer Edupool-Farbe; [eigeneFarben] = von Hand (Name → #rrggbb), geht vor Edupool */
    val chatFarben: Boolean = true,
    val eigeneFarben: Map<String, String> = emptyMap(),
    /** Fußball-Kalender der Schule (ICS); leer = Aushang */
    val fussballKalender: String = "",
    /** Experimentell: Flurfunk-Chat für den Vertretungsplan auswerten; [flurfunkRaum] = Name des Raums */
    val flurfunk: Boolean = false,
    val flurfunkRaum: String = "Flurfunk",
    /** Wer den Vertretungsplan macht – deren Nachrichten im Flurfunk zählen mehr (Vornamen oder Namen, mit Komma getrennt) */
    val flurfunkPlaner: String = "Yvonne, Louise, Sonja",
    /** DammDashboard (Board-Statistik) – nur mit Schulcode freischaltbar */
    val dashboard: Boolean = false,
    // Startseite
    val kachelReihenfolge: List<String> = emptyList(),
    val kachelAus: List<String> = emptyList(),
    /** Material You: Farben aus dem Hintergrundbild (Android 12+); aus = DammAPP-Blau */
    val dynamischeFarben: Boolean = true,
    /** App-Sperre: beim Zurückkommen Fingerabdruck/Gesicht bzw. Displaysperre verlangen */
    val appSperre: Boolean = false,
) {
    /** Name, unter dem man in Untis steht */
    val untisName get() = untisKuerzel.ifEmpty { kuerzel.ifEmpty { untisBenutzer } }
    val mensaBereit get() = mensa && mensaAdresse.isNotEmpty() && mensaBenutzer.isNotEmpty()
    val obstBereit get() = obst && obstKalender.isNotEmpty()
    val klassenListe get() = abwesendKlassen.split(Regex("[,; ]+")).filter { it.isNotEmpty() }
}

/** Passwörter und Schlüssel – verschlüsselt mit dem Android-Schlüsselspeicher */
@Serializable
data class Geheimnisse(
    val freigabe: String = "",
    val mensa: String = "",
    val iserv: String = "",
    val totp: String = "",
    val edupool: String = "",
    val untisPasswort: String = "",
    val untisSchluessel: String = "",
    /** Passwort der Freigabe „Schul-Ordner“ – für die Untis-Sicherung, wenn WebUntis ausfällt */
    val schulOrdner: String = "",
    /** App-Passwort der Schul-Nextcloud */
    val nextcloud: String = "",
    /** Chat (Matrix): „@benutzer:server\tToken“ */
    val matrix: String = "",
)
