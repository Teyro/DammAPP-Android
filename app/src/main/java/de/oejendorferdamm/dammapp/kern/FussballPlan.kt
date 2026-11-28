package de.oejendorferdamm.dammapp.kern

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Pausenbelegung der Fußballplätze: „blau“ = Fußballplatz an der Turnhalle, „bunt“ = Platz bei Haus 1 (ehemals Steinplatz).
 * Grundlage ist der Fußball-Kalender der Schule (Link in den Einstellungen); sagt er für einen Tag nichts, gilt der Aushang.
 * Gleiche Regeln wie in DammTable (Termine.kt) und der iPhone-App.
 */
object FussballPlan {
    /** [jahrgaenge]: 0 = VSK */
    data class Belegung(val pause: Int, val platz: String, val jahrgaenge: Set<Int>, val maedchen: Boolean = false) {
        /** „Jahrgang 3“, „VSK + 1“, „alle“ */
        val klassen: String get() {
            if (jahrgaenge == setOf(0, 1, 2, 3, 4)) return "alle"
            val j = jahrgaenge.sorted().map { if (it == 0) "VSK" else "$it" }
            return if (j.size == 1 && j[0] != "VSK") "Jahrgang ${j[0]}" else j.joinToString(" + ")
        }
    }

    /** Aushang „ab November 2026“; Index 0 = Montag */
    val AUSHANG: List<List<Belegung>> = listOf(
        listOf(Belegung(1, "bunt", setOf(1, 0)), Belegung(2, "bunt", setOf(1, 2), true), Belegung(1, "blau", setOf(3)), Belegung(2, "blau", setOf(4))),
        listOf(Belegung(1, "bunt", setOf(3, 4), true), Belegung(2, "bunt", setOf(4)), Belegung(1, "blau", setOf(1, 0)), Belegung(2, "blau", setOf(2))),
        listOf(Belegung(1, "bunt", setOf(4)), Belegung(2, "bunt", setOf(2)), Belegung(1, "blau", setOf(3)), Belegung(2, "blau", setOf(3, 4), true)),
        listOf(Belegung(1, "bunt", setOf(2)), Belegung(2, "bunt", setOf(3)), Belegung(1, "blau", setOf(4)), Belegung(2, "blau", setOf(1, 0))),
        listOf(Belegung(1, "bunt", setOf(1, 0)), Belegung(2, "bunt", setOf(3)), Belegung(1, "blau", setOf(2)), Belegung(2, "blau", setOf(1, 2), true)),
    )

    /** „2a“ → 2, „VSKb“ → 0 */
    fun jahrgang(klasse: String): Int? = klasse.trim().lowercase().let { k -> if (k.startsWith("vsk")) 0 else k.firstOrNull()?.digitToIntOrNull()?.takeIf { it in 1..4 } }

    /** Kalendertitel wie „2. Pause Jahrgang 4 bunt“ oder „Jahrgang 1 / VSK blau Mädchen“; „kein“/„gesperrt“/„fällt aus“ = kein Fußball */
    fun belegungAus(titel: String): Belegung? {
        val t = titel.lowercase()
        if (listOf("kein", "gesperrt", "fällt", "faellt", "ausfall").any { it in t }) return null
        val pause = Regex("([12])\\s*\\.\\s*pause").find(t)?.groupValues?.get(1)?.toInt() ?: 1
        val ohne = t.replace(Regex("[12]\\s*\\.\\s*pause"), "")
        val jg = Regex("(?<![\\d.:])([1-4])(?![\\d.:])").findAll(ohne).map { it.groupValues[1].toInt() }.toMutableSet()
        if ("vsk" in t) jg.add(0)
        return Belegung(pause, if ("bunt" in t || "stein" in t) "bunt" else "blau", if (jg.isEmpty()) setOf(0, 1, 2, 3, 4) else jg, "mädchen" in t || "maedchen" in t)
    }

    /** Alle Belegungen eines Tages, nach Pause und Platz (blau vor bunt). [kalender] = Titel des Tages; null/leer = Aushang */
    fun tag(datum: LocalDate, kalender: List<String>?): List<Belegung> {
        if (datum.dayOfWeek == DayOfWeek.SATURDAY || datum.dayOfWeek == DayOfWeek.SUNDAY) return emptyList()
        val b = if (!kalender.isNullOrEmpty()) kalender.mapNotNull { belegungAus(it) } else AUSHANG[datum.dayOfWeek.value - 1]
        return b.sortedWith(compareBy({ it.pause }, { it.platz })).distinct()
    }

    /** Kalender (ICS) → ISO-Tag → Titel */
    fun kalender(ics: String, ab: LocalDate = Zeit.heute()): Map<String, List<String>> =
        SchulKalender.termine(ics, ab, 21).groupBy({ it.datum }, { it.titel })
}
