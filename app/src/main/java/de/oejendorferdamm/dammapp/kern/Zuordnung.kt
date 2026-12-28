package de.oejendorferdamm.dammapp.kern

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Gruppen für die Abwesenheiten (Lehrkräfte, Erzieher/PTF, VSK 1, 2a …) und wer zu welcher Gruppe gehört.
 * Liegt für alle Geräte (Android, iOS) in der Nextcloud der Schule (DammAPP/zuordnung.json) – gleiches Format wie die iOS-App.
 */
@Serializable
data class Zuordnung(val gruppen: List<String> = VORGABE, val personen: Map<String, String> = emptyMap()) {
    /** Gruppe umbenennen – alle Personen ziehen mit; auf eine bestehende umbenannt = zusammengelegt */
    fun umbenannt(alt: String, neu: String): Zuordnung {
        val n = neu.trim()
        if (n.isEmpty() || n == alt) return this
        val g = gruppen.map { if (it == alt) n else it }.let { if (alt !in gruppen && n !in it) it + n else it }.distinct()
        return Zuordnung(g, personen.mapValues { if (it.value == alt) n else it.value })
    }

    /** Alte Schreibweisen korrigieren (26.12.4.1 hieß es fälschlich „Erzieher/PdF“) – auch in der Datei der Nextcloud */
    fun bereinigt(): Zuordnung {
        val alt = "Erzieher/PdF"; val neu = "Erzieher/PTF"
        if (alt !in gruppen && alt !in personen.values) return this
        return if (alt in gruppen) umbenannt(alt, neu) else copy(personen = personen.mapValues { if (it.value == alt) neu else it.value })
    }

    /** Gruppe löschen – ihre Personen sind dann wieder ohne Zuordnung (bzw. in ihrer IServ-Klasse) */
    fun ohne(g: String) = Zuordnung(gruppen - g, personen.filterValues { it != g })

    companion object {
        const val DATEI = "DammAPP/zuordnung.json"
        val VORGABE = listOf("Lehrkräfte", "Erzieher/PTF", "Schulbegleitung",
            "1a", "1b", "1c", "2a", "2b", "2c", "3a", "3b", "3c", "4a", "4b", "4c", "VSK 1", "VSK 2")

        /** Oberbegriff fürs Menü: „2b“ → „Klasse 2“, „VSK 1“ → „VSK“, sonst null (steht dann direkt im Menü) */
        fun oberbegriff(g: String): String? {
            val t = g.trim()
            if (t.lowercase().startsWith("vs")) return "VSK"
            return Regex("""^(\d+)\s*[A-Za-zÄÖÜäöü]""").find(t)?.let { "Klasse " + it.groupValues[1] }
        }

        /** Zweistufiges Menü in der Reihenfolge der Liste: (Titel, Gruppen) – eine Gruppe ohne Oberbegriff steht allein mit sich selbst als Titel */
        fun menue(gruppen: List<String>): List<Pair<String, List<String>>> {
            val aus = LinkedHashMap<String, MutableList<String>>()
            gruppen.forEach { g -> aus.getOrPut(oberbegriff(g) ?: g) { mutableListOf() }.add(g) }
            return aus.map { it.key to it.value }
        }

        /** Erster Abgleich: die Nextcloud gewinnt, eigene Gruppen und Zuordnungen kommen dazu; danach gilt die Nextcloud */
        fun zusammen(nextcloud: Zuordnung?, lokal: Zuordnung, ersterAbgleich: Boolean): Zuordnung = when {
            nextcloud == null -> lokal // Datei fehlt noch: eigener Stand wird der erste
            !ersterAbgleich -> nextcloud
            else -> Zuordnung(nextcloud.gruppen + lokal.gruppen.filter { it !in nextcloud.gruppen }, lokal.personen + nextcloud.personen)
        }.bereinigt()

        private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
        /** Wirft bei unlesbarem Inhalt (null = leere Datei) – sonst überschriebe der eigene Stand die Gruppen der Schule */
        fun lesen(b: ByteArray): Zuordnung? = if (b.isEmpty()) null else json.decodeFromString(serializer(), b.decodeToString())
        fun daten(z: Zuordnung): ByteArray = json.encodeToString(serializer(), z.copy(personen = z.personen.toSortedMap())).toByteArray()
    }
}
