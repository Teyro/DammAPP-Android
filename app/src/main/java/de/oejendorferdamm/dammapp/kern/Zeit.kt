@file:kotlinx.serialization.UseSerializers(LDTSerializer::class, LDSerializer::class)

package de.oejendorferdamm.dammapp.kern

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/** Zeiten immer in deutscher Zeit, unabhängig von der Geräteeinstellung (wie MorgenKern.Zeit) */
object Zeit {
    val zone: ZoneId = ZoneId.of("Europe/Berlin")
    val DE: Locale = Locale.GERMANY
    fun jetzt(): LocalDateTime = LocalDateTime.now(zone)
    fun heute(): LocalDate = LocalDate.now(zone)

    /** "06:15" → 375; ungültig/leer → null */
    fun minuten(s: String): Int? {
        val t = s.split(":").mapNotNull { it.trim().toIntOrNull() }
        if (t.size != 2 || t[0] !in 0..23 || t[1] !in 0..59) return null
        return t[0] * 60 + t[1]
    }
    fun hhmm(m: Int) = "%02d:%02d".format(m / 60, m % 60)
    fun uhrzeit(d: LocalDateTime) = hhmm(d.hour * 60 + d.minute)
    fun minutenVon(d: LocalDateTime) = d.hour * 60 + d.minute
    fun iso(d: LocalDate): String = d.toString()
    fun tag(iso: String): LocalDate? = runCatching { LocalDate.parse(iso.take(10)) }.getOrNull()
    val wochentage = listOf("Montag", "Dienstag", "Mittwoch", "Donnerstag", "Freitag", "Samstag", "Sonntag")
    fun wochentag(d: LocalDate) = wochentage[d.dayOfWeek.value - 1]
    fun wochenende(d: LocalDate) = d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY
    fun datumLang(d: LocalDate): String = d.format(DateTimeFormatter.ofPattern("EEEE, d. MMMM", DE))
    fun datumKurz(d: LocalDateTime): String = d.format(DateTimeFormatter.ofPattern("dd.MM. HH:mm", DE))

    /** „vor 3 Stunden“, „gestern“, „vor 4 Tagen“ */
    fun relativ(d: LocalDateTime, bezug: LocalDateTime = jetzt()): String {
        val min = java.time.Duration.between(d, bezug).toMinutes()
        return when {
            min < 1 -> "gerade eben"
            min < 60 -> "vor $min Min."
            min < 24 * 60 && d.toLocalDate() == bezug.toLocalDate() -> "vor ${min / 60} Std."
            d.toLocalDate() == bezug.toLocalDate().minusDays(1) -> "gestern"
            else -> "vor ${java.time.temporal.ChronoUnit.DAYS.between(d.toLocalDate(), bezug.toLocalDate())} Tagen"
        }
    }
}

/** Ein freier Tag (Ferien oder Feiertag) – ISO-Daten von/bis */
@kotlinx.serialization.Serializable
data class FreierTag(val von: String, val bis: String, val name: String, val ferien: Boolean)

object FreieTage {
    /** Ferien und Feiertage (OpenHolidays, ohne Schlüssel) – ein gutes Jahr voraus */
    fun laden(bundesland: String, jetzt: LocalDate = Zeit.heute()): List<FreierTag> {
        val q = "countryIsoCode=DE&subdivisionCode=DE-$bundesland&languageIsoCode=DE&validFrom=${jetzt.minusDays(7)}&validTo=${jetzt.plusDays(400)}"
        val f = Netz.json("https://openholidaysapi.org/SchoolHolidays?$q")
        val t = Netz.json("https://openholidaysapi.org/PublicHolidays?$q")
        return lesen(f, t, bundesland)
    }

    fun lesen(ferien: Any?, feiertage: Any?, bundesland: String): List<FreierTag> {
        fun name(x: JSONObject): String {
            val n = x.optJSONArray("name") ?: return "frei"
            val liste = (0 until n.length()).mapNotNull { n.optJSONObject(it) }
            return (liste.firstOrNull { it.optString("language") == "DE" } ?: liste.firstOrNull())?.optString("text") ?: "frei"
        }
        val erg = ArrayList<FreierTag>()
        (ferien as? JSONArray)?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { x ->
            if (x.has("startDate") && x.has("endDate")) erg.add(FreierTag(x.getString("startDate"), x.getString("endDate"), name(x), true)) } }
        (feiertage as? JSONArray)?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { x ->
            val landweit = x.optBoolean("nationwide", true)
            val subs = x.optJSONArray("subdivisions")
            val hier = subs != null && (0 until subs.length()).any { subs.optJSONObject(it)?.optString("code") == "DE-$bundesland" }
            if ((landweit || hier) && x.has("startDate") && x.has("endDate")) erg.add(FreierTag(x.getString("startDate"), x.getString("endDate"), name(x), false))
        } }
        return erg
    }

    /** Feiertag geht vor Ferien */
    fun am(tage: List<FreierTag>, tag: LocalDate): FreierTag? {
        val t = tag.toString()
        val treffer = tage.filter { it.von <= t && t <= it.bis }
        return treffer.firstOrNull { !it.ferien } ?: treffer.firstOrNull()
    }
}

/** Welcher Schultag gezeigt wird: heute, ab 16 Uhr der nächste (ohne Wochenende und freie Tage) */
object Tagwahl {
    const val UMSCHALT_STUNDE = 16
    /** Speiseplan schaltet schon nach dem Mittag um – freitags damit auf die nächste Woche */
    const val ESSEN_STUNDE = 14
    fun ziel(jetzt: LocalDateTime = Zeit.jetzt(), frei: List<FreierTag> = emptyList(), ab: Int = UMSCHALT_STUNDE): LocalDate {
        var d = jetzt.toLocalDate()
        if (jetzt.hour >= ab) d = d.plusDays(1)
        repeat(30) {
            if (!Zeit.wochenende(d) && FreieTage.am(frei, d) == null) return d
            d = d.plusDays(1)
        }
        return d
    }
    /** „heute“, „morgen“ oder „Montag“ */
    fun name(tag: LocalDate, jetzt: LocalDate = Zeit.heute()): String = when (tag) {
        jetzt -> "heute"
        jetzt.plusDays(1) -> "morgen"
        else -> Zeit.wochentag(tag)
    }
}

/** Kleine Netzhilfe mit Zeitlimit; Antwort als Text und Status */
object Netz {
    const val UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
    data class Antwort(val text: String, val status: Int, val bytes: ByteArray = ByteArray(0))

    /**
     * Handys verlieren kurz die Namensauflösung (WLAN-Wechsel, Energiesparen, Privates DNS) – „Unable to resolve host“.
     * Dann bis zu dreimal kurz warten und neu fragen, statt gleich aufzugeben. Gilt nur für Fehler vor dem Senden.
     */
    fun <T> mitWiederholung(f: () -> T): T {
        var i = 0
        while (true) {
            try { return f() } catch (e: java.net.UnknownHostException) { if (++i >= 3) throw e; Thread.sleep(700L * i) }
        }
    }

    /** DNS für OkHttp mit Wiederholung */
    val dns = object : okhttp3.Dns { override fun lookup(hostname: String) = mitWiederholung { okhttp3.Dns.SYSTEM.lookup(hostname) } }

    /** Verständlicher Text für Netzfehler (statt „Unable to resolve host …“) */
    fun fehlerText(e: Throwable, sonst: String = "Server nicht erreichbar"): String = when (e) {
        is java.net.UnknownHostException -> "Keine Verbindung" + (Regex("\"([^\"]+)\"").find(e.message ?: "")?.let { " zu ${it.groupValues[1]}" } ?: "") + " – Internet bzw. WLAN prüfen."
        is java.net.SocketTimeoutException -> "Zeitüberschreitung – der Server antwortet gerade nicht."
        is java.net.ConnectException -> "Verbindung abgelehnt – später noch einmal versuchen."
        is javax.net.ssl.SSLException -> "Sichere Verbindung fehlgeschlagen (${e.message})."
        else -> e.message?.takeIf { it.isNotBlank() } ?: sonst
    }

    fun anfrage(url: String, methode: String = "GET", kopf: Map<String, String> = emptyMap(), koerper: ByteArray? = null, zeit: Int = 20_000): Antwort = mitWiederholung { anfrageEinmal(url, methode, kopf, koerper, zeit) }

    private fun anfrageEinmal(url: String, methode: String, kopf: Map<String, String>, koerper: ByteArray?, zeit: Int): Antwort {
        // OkHttp: HttpURLConnection lehnt WebDAV-Methoden (PROPFIND) ab – der Vertretungsplan ließ sich damit nie laden
        val r = okhttp3.Request.Builder().url(url.toHttpUrlOrNull() ?: throw java.io.IOException("Ungültige Adresse: $url")).header("User-Agent", UA)
        kopf.forEach { (k, v) -> r.header(k, v) }
        r.method(methode, (koerper ?: if (methode == "POST" || methode == "PUT") ByteArray(0) else null)?.toRequestBody())
        client.newBuilder().connectTimeout(zeit.toLong(), TimeUnit.MILLISECONDS).readTimeout(zeit.toLong(), TimeUnit.MILLISECONDS).build()
            .newCall(r.build()).execute().use { a ->
                val b = a.body?.bytes() ?: ByteArray(0)
                return Antwort(String(b, Charsets.UTF_8), a.code, b)
            }
    }
    private val client by lazy { okhttp3.OkHttpClient() }

    /** JSON (Objekt oder Liste); Fehlerstatus → Ausnahme */
    fun json(url: String, methode: String = "GET", kopf: Map<String, String> = emptyMap(), koerper: ByteArray? = null): Any? {
        val a = anfrage(url, methode, kopf + ("Accept" to "application/json"), koerper)
        if (a.status !in 200..299) throw java.io.IOException("HTTP ${a.status}")
        return jsonAus(a.text)
    }

    fun jsonAus(t: String): Any? = t.trim().let { s -> when {
        s.startsWith("{") -> runCatching { JSONObject(s) }.getOrNull()
        s.startsWith("[") -> runCatching { JSONArray(s) }.getOrNull()
        else -> null
    } }
}
