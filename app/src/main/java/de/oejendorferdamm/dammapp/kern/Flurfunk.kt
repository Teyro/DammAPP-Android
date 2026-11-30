package de.oejendorferdamm.dammapp.kern

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * Experimentell: der Flurfunk-Chat als Frühwarnung für den Vertretungsplan. Morgens (Mo–Fr, 7:30–9:30) melden sich dort
 * Kranke, es wird nach Vertretung gefragt, jemand übernimmt, und meist kommt ein Foto des Plans. Aus jeder Nachricht wird
 * – mit einfachen Regeln, ohne KI und ohne dass etwas das Gerät verlässt – ein Hinweis mit Art, Klassen und Stunden.
 * Gleiche Regeln wie in der iPhone-App.
 */
object Flurfunk {
    enum class Art(val titel: String, val symbol: String) {
        KRANK("Krankmeldung", "🤒"), FRAGE("Sucht Vertretung", "🙋"), VERTRETUNG("Übernimmt / Änderung", "🔁"), PLAN("Vertretungsplan", "📋"), INFO("Hinweis", "💬")
    }

    data class Hinweis(
        val id: String, val art: Art, val text: String, val wer: String, val zeit: Long,
        val klassen: List<String> = emptyList(), val stunden: List<Int> = emptyList(),
        /** nennt mich (Kürzel/Name) oder eine meiner Klassen */ val meins: Boolean = false,
        /** Foto des Plans (mxc://…) */ val bild: String = "",
    )

    private fun zeit(ms: Long): ZonedDateTime = Instant.ofEpochMilli(ms).atZone(Zeit.zone)

    /** Mo–Fr zwischen [von] und [bis] (Minuten seit Mitternacht), Vorgabe 7:30–9:30 */
    fun imFenster(ms: Long, von: Int = 450, bis: Int = 570): Boolean {
        val z = zeit(ms); val m = z.hour * 60 + z.minute
        return z.dayOfWeek != DayOfWeek.SATURDAY && z.dayOfWeek != DayOfWeek.SUNDAY && m in von..bis
    }

    private fun treffer(t: String, muster: String) = Regex(muster, RegexOption.IGNORE_CASE).containsMatchIn(t)

    /** „2c“, „4 a“, „VSK 1“ → [„2c“, „4a“, „vsk1“] */
    fun klassen(t: String): List<String> = Regex("\\b(vsk\\s?[12ab]|[1-4]\\s?[a-d])\\b", RegexOption.IGNORE_CASE).findAll(t)
        .map { it.groupValues[1].lowercase().replace(" ", "") }.distinct().toList()

    /** „3. Std“, „3./4. Stunde“, „1.-3. Stunde“, „erste Stunde“ → Stundennummern */
    fun stunden(t: String): List<Int> {
        val r = sortedSetOf<Int>()
        Regex("([0-8])\\s*\\.\\s*(?:(?:-|–|bis|/|\\+|und|u\\.)\\s*([0-8])\\s*\\.\\s*)?(?:std|stunde|h\\b)", RegexOption.IGNORE_CASE).findAll(t).forEach { m ->
            val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toIntOrNull() ?: a
            if (b >= a && b - a < 7) r.addAll(a..b) else { r.add(a); r.add(b) }
        }
        val worte = mapOf("erste" to 1, "ersten" to 1, "zweite" to 2, "zweiten" to 2, "dritte" to 3, "dritten" to 3, "vierte" to 4, "vierten" to 4,
            "fünfte" to 5, "fünften" to 5, "sechste" to 6, "sechsten" to 6)
        for ((w, z) in worte) if (treffer(t, "\\b$w\\s+(std|stunde)")) r.add(z)
        return r.toList()
    }

    /** Art einer Nachricht; null = Plauderei („Guten Morgen“, „Danke“) ohne Klasse und Stunde */
    fun art(t: String, anhang: Matrix.Anhang?): Art? {
        if (anhang != null && (anhang.art == "bild" || anhang.name.lowercase().endsWith(".pdf"))) return Art.PLAN
        if (treffer(t, "vertretungsplan|v-?plan|\\bplan (ist|hängt|kommt)")) return Art.PLAN
        if (treffer(t, "kann jemand|könnte jemand|wer kann|wer könnte|hat jemand|braucht jemand|suche (jemand|vertretung)|brauche (jemand|vertretung|hilfe)")) return Art.FRAGE
        // „wieder da“ zählt mit, damit eine frühere Krankmeldung aufgehoben werden kann
        if (treffer(t, """wieder\s+(da|gesund|fit)|doch\s+da|kommt\s+doch""")) return Art.KRANK
        if (treffer(t, "krank|erkrankt|\\bfehle\\b|fällt aus|bin (heute )?(nicht da|raus)|kann heute nicht|arzt|fieber|migräne|magen|bleibe? zu ?hause|kind ist krank|\\bAU\\b")) return Art.KRANK
        if (treffer(t, "übernehm|vertret|spring\\w* ein|mach(e)? ich|nehme ich|bin ich (drin|da)|gehe ich|aufgeteilt|aufteilen|zusammengelegt|tausch")) return Art.VERTRETUNG
        return if (klassen(t).isEmpty() && stunden(t).isEmpty()) null else Art.INFO
    }

    /** Kürzel (genau, als eigenes Wort), Namen (Groß-/Kleinschreibung egal) und eigene Klassen */
    fun meins(t: String, kuerzel: List<String>, namen: List<String>, klassen: List<String>): Boolean {
        if (kuerzel.any { it.length >= 2 && Regex("\\b${Regex.escape(it)}\\b").containsMatchIn(t) }) return true
        if (namen.any { it.length >= 3 && Regex("\\b${Regex.escape(it)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(t) }) return true
        val k = klassen(t)
        return klassen.any { it.lowercase().replace(" ", "") in k }
    }

    fun hinweis(n: Matrix.Nachricht, wer: String, kuerzel: List<String> = emptyList(), namen: List<String> = emptyList(), klassen: List<String> = emptyList()): Hinweis? {
        val t = n.anhang?.beschriftung?.takeIf { it.isNotEmpty() } ?: n.text
        if (n.verschluesselt) return null
        val a = art(t, n.anhang) ?: return null
        return Hinweis(n.id, a, t, wer, n.zeit, klassen(t), stunden(t), meins(t, kuerzel, namen, klassen),
            if (a == Art.PLAN && n.anhang?.art == "bild") n.anhang.mxc else "")
    }

    /** Was sich aus mehreren Wochen Flurfunk lernen lässt */
    data class Auswertung(
        val tage: Int, val nachrichten: Int, val jeArt: Map<Art, Int>,
        /** typische Uhrzeit (Median) des ersten Plan-Fotos bzw. der ersten Krankmeldung des Tages */ val planUm: String?, val krankUm: String?,
        val klassen: List<Pair<String, Int>>, val stunden: List<Pair<Int, Int>>,
        /** Tage, an denen der Plan noch einmal kam (Nachtrag) */ val nachtraege: Int, val meins: Int, val beispiele: List<Hinweis>,
    )

    fun auswerten(h: List<Hinweis>, nachrichten: Int): Auswertung {
        val jeTag = h.groupBy { zeit(it.zeit).toLocalDate() }
        fun median(art: Art): String? {
            val m = jeTag.values.mapNotNull { l -> l.filter { it.art == art }.minOfOrNull { it.zeit } }.map { zeit(it).let { z -> z.hour * 60 + z.minute } }.sorted()
            if (m.isEmpty()) return null
            val x = m[m.size / 2]; return "%d:%02d".format(x / 60, x % 60)
        }
        val kl = h.flatMap { it.klassen }.groupingBy { it }.eachCount()
        val st = h.flatMap { it.stunden }.groupingBy { it }.eachCount()
        // Beispiele: je Art die zwei neuesten, die Klasse oder Stunde nennen (sonst die neuesten)
        val beispiele = Art.values().flatMap { art ->
            val l = h.filter { it.art == art }.sortedByDescending { it.zeit }
            (l.filter { it.klassen.isNotEmpty() || it.stunden.isNotEmpty() } + l).distinct().take(2)
        }
        return Auswertung(jeTag.size, nachrichten, h.groupingBy { it.art }.eachCount(), median(Art.PLAN), median(Art.KRANK),
            kl.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take(6).map { it.key to it.value },
            st.entries.sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key }).take(4).map { it.key to it.value },
            jeTag.values.count { l -> l.count { it.art == Art.PLAN } > 1 }, h.count { it.meins }, beispiele)
    }

    /** Nachrichten eines Raums rückwärts laden, bis [bis] (ms) erreicht ist (höchstens [max] Seiten à 100) */
    fun verlauf(m: Matrix, raum: String, bis: Long, max: Int = 40): Matrix.Raum {
        var r = Matrix.Raum(raum)
        var von = ""
        repeat(max) {
            r = Matrix.aelterEinarbeiten(m.aelter(raum, von, 100), r)
            von = r.vorher
            if (von.isEmpty() || (r.nachrichten.firstOrNull()?.zeit ?: 0) < bis) return r.copy(nachrichten = r.nachrichten.filter { it.zeit >= bis })
        }
        return r.copy(nachrichten = r.nachrichten.filter { it.zeit >= bis })
    }

    /** Raum mit diesem Namen unter den eigenen Räumen finden (ein kleiner /sync ohne Nachrichten) */
    fun raumSuchen(m: Matrix, name: String): String? {
        val f = """{"room":{"timeline":{"limit":0},"state":{"types":["m.room.name"]},"ephemeral":{"types":[]}},"presence":{"types":[]}}"""
        val join = Matrix.anfrage("/_matrix/client/v3/sync?timeout=0&filter=" + Matrix.enc(f), token = m.token, frist = 60).optJSONObject("rooms")?.optJSONObject("join") ?: return null
        val n = name.trim().lowercase()
        var gefunden: String? = null
        for (id in join.keys()) {
            val ev = join.optJSONObject(id)?.optJSONObject("state")?.optJSONArray("events") ?: continue
            val titel = (0 until ev.length()).mapNotNull { ev.optJSONObject(it) }.firstOrNull { it.optString("type") == "m.room.name" }
                ?.optJSONObject("content")?.optString("name").orEmpty().lowercase()
            if (titel == n) return id
            if (gefunden == null && titel.isNotEmpty() && n in titel) gefunden = id
        }
        return gefunden
    }

    /** Hinweise aus einem geladenen Raum (Zeitfenster, ohne Plauderei), neueste zuletzt */
    // MARK: Neues aus dem Flurfunk (wie iOS)

    private val keinName = setOf("ich", "sie", "er", "es", "die", "der", "das", "wer", "heute", "morgen", "klasse", "kind", "mein", "meine", "unser",
        "unsere", "jemand", "leider", "auch", "noch", "frau", "herr", "hallo", "guten", "liebe", "info", "kollege", "kollegin",
        "schüler", "schülerin", "mama", "papa", "mutter", "vater", "tochter", "sohn", "wir", "ihr", "man", "alle", "keiner")
    private const val VERB = """(?:ist|hat\s+sich|hat|fehlt|fällt|meldet\s+sich|bleibt|kommt)"""

    private fun erster(muster: String, t: String) = Regex(muster).findAll(t).map { it.groupValues[1] }.firstOrNull { it.lowercase() !in keinName }

    /**
     * Wer ist krank? „Beutel hat sich krankgemeldet“, „Frau Kurz fällt heute aus“, „BEU krank“ → die genannte Person;
     * „bin krank“, „ich fehle heute“ → wer schreibt. null bei Fragen, anderen Tagen, Kindern oder wenn niemand erkennbar ist.
     */
    fun krankePerson(t: String, absender: String): String? {
        if (t.trim().endsWith("?")) return null
        if (treffer(t, """\b(morgen|gestern|nächste woche|übermorgen)\b""") && !treffer(t, """\bheute\b""")) return null
        if (treffer(t, """\b(kind(er)?|schüler(in|innen)?|tochter|sohn)\b[^.!?\n]{0,25}krank""") && !treffer(t, """\b(mein|meine)\s+(kind|tochter|sohn)\b""")) return null
        if (treffer(t, """\b(nicht\s+(mehr\s+)?krank|wieder\s+(da|gesund|fit)|doch\s+da)\b""")) return null
        erster("""(?:(?:Frau|Herr|Fr\.|Hr\.)\s+)?([A-ZÄÖÜ][A-Za-zÄÖÜäöüß-]{1,20})\s+$VERB\b[^.!?\n]{0,30}?(?:krank|fehlt|aus\b|nicht)""", t)?.let { return it }
        erster("""^\s*([A-ZÄÖÜ][A-Za-zÄÖÜäöü]{1,3})\s*(?::|-|–)?\s*krank""", t)?.let { return it }
        return if (treffer(t, """\b(ich|bin|mich|fehle|mir|mein(e)?\s+(kind|tochter|sohn))\b""")) absender else null
    }

    /** „Beutel ist wieder da“, „Kurz kommt doch“ → wer wieder da ist (hebt eine frühere Krankmeldung auf) */
    fun wiederDa(t: String, absender: String): String? {
        if (!treffer(t, """\b(wieder\s+(da|gesund|fit)|doch\s+da|kommt\s+doch|nicht\s+(mehr\s+)?krank)\b""")) return null
        return erster("""([A-ZÄÖÜ][A-Za-zÄÖÜäöüß-]{1,20})\s+(?:ist|kommt|bin)\b""", t) ?: if (treffer(t, """\b(ich|bin)\b""")) absender else null
    }

    private val TRENNER = Regex("""[\s-]+""")

    /** Schreibt hier jemand aus der Vertretungsplanung? [planer] = Vornamen bzw. Namen („Yvonne, Louise, Sonja“) */
    fun istPlanung(wer: String, planer: List<String>): Boolean {
        val w = wer.lowercase().split(TRENNER)
        return planer.any { p -> val t = p.lowercase().split(TRENNER).filter { it.isNotEmpty() }; t.isNotEmpty() && t.all { it in w } }
    }

    fun planer(text: String) = text.split(Regex("""[,;\n]""")).map { it.trim() }.filter { it.isNotEmpty() }

    /** Steht [person] schon im Plan? Vergleich über Kürzel und Kürzel-Tabelle (Name → Kürzel) */
    fun imPlan(person: String, fehlen: List<String>, kollegium: Map<String, String>): Boolean {
        val p = person.lowercase()
        return fehlen.any { k -> val n = (Kuerzel.name(k, kollegium) ?: "").lowercase(); k.lowercase() == p || n.split(" ").contains(p) || (n.isNotEmpty() && n == p) }
    }

    /** Kennen wir die Person? (Kürzel oder ein Namensteil aus der Kürzel-Tabelle) */
    fun bekannt(person: String, kollegium: Map<String, String>): Boolean {
        val p = person.lowercase()
        return kollegium.any { (k, n) -> k.lowercase() == p || n.lowercase().split(" ").contains(p) || n.lowercase() == p }
    }

    /** [gewicht] 0…5: Planung +2, bekannte Person +1, selbst gemeldet +1, eindeutiges Wort +1, zweite Meldung +1 */
    data class Krank(val person: String, val zeit: Long, val wer: String, val imPlan: Boolean, val text: String, val vonPlanung: Boolean = false, val gewicht: Int = 1) {
        val sicher get() = gewicht >= 3
    }
    data class Neues(val krank: List<Krank> = emptyList(), val wiederDa: List<String> = emptyList(), val aenderungen: List<Hinweis> = emptyList(), val plan: Hinweis? = null) {
        val leer get() = krank.isEmpty() && aenderungen.isEmpty() && plan == null
        val nachtraeglich get() = krank.filter { !it.imPlan }
    }

    fun neues(h: List<Hinweis>, fehlen: List<String>, kollegium: Map<String, String>, planer: List<String> = emptyList()): Neues {
        val krank = mutableListOf<Krank>(); val wieder = mutableListOf<String>(); val aenderungen = mutableListOf<Hinweis>(); var plan: Hinweis? = null
        for (x in h.sortedBy { it.zeit }) {
            val planung = istPlanung(x.wer, planer)
            val zurueck = wiederDa(x.text, x.wer)
            if (zurueck != null) { krank.removeAll { it.person.equals(zurueck, true) }; wieder += zurueck; continue }
            when (x.art) {
                Art.KRANK -> {
                    val p = krankePerson(x.text, x.wer) ?: continue
                    val selbst = p == x.wer; val kennt = bekannt(p, kollegium)
                    // Plausibilität: mit Kürzel-Tabelle nur bekannte Namen – außer selbst gemeldet oder von der Planung
                    if (kollegium.isNotEmpty() && !kennt && !selbst && !planung) continue
                    var g = (if (planung) 2 else 0) + (if (kennt) 1 else 0) + (if (selbst) 1 else 0)
                    if (treffer(x.text, """krankgemeldet|krank gemeldet|fällt\s+(heute\s+)?aus|ist\s+(heute\s+)?krank|bin\s+(heute\s+)?krank|\bAU\b""")) g++
                    val i = krank.indexOfFirst { it.person.equals(p, true) }
                    if (i >= 0) krank[i] = krank[i].copy(gewicht = minOf(5, maxOf(krank[i].gewicht, g) + 1), vonPlanung = krank[i].vonPlanung || planung)
                    else krank += Krank(p, x.zeit, x.wer, imPlan(p, fehlen, kollegium), x.text, planung, minOf(5, g))
                }
                Art.VERTRETUNG, Art.FRAGE -> aenderungen += x
                Art.PLAN -> plan = x
                Art.INFO -> if (planung) aenderungen += x   // Hinweise der Planung sind immer wichtig
            }
        }
        return Neues(krank.sortedWith(compareBy<Krank> { it.imPlan }.thenByDescending { it.gewicht }.thenBy { it.zeit }), wieder, aenderungen, plan)
    }

    fun hinweise(r: Matrix.Raum, fenster: Boolean = true, kuerzel: List<String>, namen: List<String>, klassen: List<String>): List<Hinweis> =
        r.nachrichten.filter { !fenster || imFenster(it.zeit) }.mapNotNull { hinweis(it, r.name(it.absender), kuerzel, namen, klassen) }

    fun tagBeginn(d: LocalDate = Zeit.heute(), stunde: Int = 6): Long = d.atTime(stunde, 0).atZone(Zeit.zone).toInstant().toEpochMilli()
}
