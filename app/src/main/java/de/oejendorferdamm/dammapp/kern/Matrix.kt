package de.oejendorferdamm.dammapp.kern

import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Chat über den Matrix-Server der Schule (IServ-Messenger, Element): Anmeldung mit den IServ-Zugangsdaten,
 * Räume mit Nachrichten über /sync, Antworten, Reaktionen, Bearbeiten/Löschen, Anhänge, Einladungen und neue Direktchats.
 * shortcut: keine Ende-zu-Ende-Verschlüsselung – nachrüsten, wenn die Schule E2EE erzwingt.
 */
class Matrix(val token: String, /** eigene Matrix-ID (@benutzer:server) */ val ich: String) {
    /** [anhang] gesetzt: Bild/Video/Audio/Datei – [text] ist dann nur Beschriftung bzw. „📷 Foto“; [antwortAuf] = Event-ID oder leer */
    @Serializable data class Nachricht(
        val id: String, val absender: String, val text: String, val zeit: Long, val verschluesselt: Boolean = false, val anhang: Anhang? = null,
        val antwortAuf: String = "", val bearbeitet: Boolean = false, val reaktionen: List<Reaktion> = emptyList(),
    ) {
        /** Emoji → Absender, in der Reihenfolge des ersten Auftretens */
        val reaktionenGruppiert: List<Pair<String, List<String>>> get() = reaktionen.groupBy({ it.emoji }, { it.absender }).toList()
    }

    @Serializable data class Reaktion(val id: String, val absender: String, val emoji: String)

    /** Jemand aus dem Verzeichnis des Chat-Servers (Kollegium, Eltern) */
    @Serializable data class Person(val id: String, val name: String, val bild: String = "")

    @Serializable data class Anhang(val art: String, val mxc: String, val name: String, val beschriftung: String = "", val breite: Int = 0, val hoehe: Int = 0, val vorschau: String = "") {
        val text: String get() = beschriftung.ifEmpty { when (art) { "bild" -> "📷 Foto"; "video" -> "🎬 Video"; "audio" -> "🎤 Sprachnachricht"; else -> "📎 $name" } }
    }

    @Serializable data class Raum(
        val id: String, val titel: String = "", val namen: Map<String, String> = emptyMap(), val helden: List<String> = emptyList(),
        val ungelesen: Int = 0, val verschluesselt: Boolean = false, val nachrichten: List<Nachricht> = emptyList(),
        /** angepinnt = Favorit (Tag „m.favourite“, gleich wie in Element) */ val angepinnt: Boolean = false,
        /** Matrix-ID → Profilbild (mxc://…); [avatar] = Bild des Raums */ val bilder: Map<String, String> = emptyMap(), val avatar: String = "",
        /** Einladung, noch nicht angenommen ([einlader] = wer einlädt) */ val einladung: Boolean = false, val einlader: String = "",
        /** Direktchat mit dieser Person (aus „m.direct“, wie Element) */ val partner: String = "",
        /** Merkzeichen für ältere Nachrichten (leer = Anfang erreicht oder unbekannt) */ val vorher: String = "",
        /** wer gerade tippt (ohne mich) */ val tippen: List<String> = emptyList(),
    ) {
        /** die andere Person im Direktchat (sonst leer) */
        val gegenueber: String get() = partner.ifEmpty { if (helden.size == 1) helden[0] else "" }
        val gruppe: Boolean get() = gegenueber.isEmpty() && (titel.isNotEmpty() || helden.size > 1)
        /** Bild für die Liste: Raumbild, im Direktchat das der anderen Person */
        val bild: String get() = if (avatar.isEmpty() && gegenueber.isNotEmpty()) bilder[gegenueber] ?: "" else avatar
        val name: String get() = titel.ifEmpty {
            if (gegenueber.isNotEmpty()) name(gegenueber)
            else helden.joinToString(", ") { namen[it] ?: lokal(it) }.ifEmpty { if (einlader.isEmpty()) "Chat" else name(einlader) }
        }
        fun name(von: String) = namen[von] ?: lokal(von)
        val letzte: Long get() = nachrichten.lastOrNull()?.zeit ?: 0
    }

    class AnmeldeFehler : Exception("Anmeldung am Chat fehlgeschlagen – IServ-Benutzername und Passwort prüfen.")

    fun sync(seit: String, warten: Int = 0): JSONObject {
        val filter = """{"room":{"timeline":{"limit":30},"state":{"lazy_load_members":true}}}"""
        var q = "filter=" + enc(filter) + "&timeout=$warten"
        if (seit.isNotEmpty()) q += "&since=" + enc(seit)
        return anfrage("/_matrix/client/v3/sync?$q", token = token, frist = warten / 1000L + 30)
    }

    private fun schicken(raum: String, typ: String, inhalt: JSONObject) {
        anfrage("/_matrix/client/v3/rooms/${enc(raum)}/send/$typ/${txn()}", "PUT", token, inhalt)
    }

    /** Text senden; [antwortAuf] = Event-ID der Nachricht, auf die geantwortet wird */
    fun senden(raum: String, text: String, antwortAuf: String = "") {
        val c = JSONObject().put("msgtype", "m.text").put("body", text)
        if (antwortAuf.isNotEmpty()) c.put("m.relates_to", JSONObject().put("m.in_reply_to", JSONObject().put("event_id", antwortAuf)))
        schicken(raum, "m.room.message", c)
    }

    /** Eigene Nachricht ändern (wie „Bearbeiten“ in Element) */
    fun bearbeiten(raum: String, event: String, text: String) = schicken(raum, "m.room.message", JSONObject().put("msgtype", "m.text").put("body", "* $text")
        .put("m.new_content", JSONObject().put("msgtype", "m.text").put("body", text))
        .put("m.relates_to", JSONObject().put("rel_type", "m.replace").put("event_id", event)))

    /** Nachricht oder Reaktion löschen (Redaction) */
    fun loeschen(raum: String, event: String) { anfrage("/_matrix/client/v3/rooms/${enc(raum)}/redact/${enc(event)}/${txn()}", "PUT", token, JSONObject()) }

    fun reagieren(raum: String, event: String, emoji: String) =
        schicken(raum, "m.reaction", JSONObject().put("m.relates_to", JSONObject().put("rel_type", "m.annotation").put("event_id", event).put("key", emoji)))

    /** „tippt …“ bei den anderen anzeigen */
    fun tippt(raum: String, an: Boolean) {
        runCatching { anfrage("/_matrix/client/v3/rooms/${enc(raum)}/typing/${enc(ich)}", "PUT", token, JSONObject().put("typing", an).apply { if (an) put("timeout", 8000) }) }
    }

    /** Datei hochladen → mxc://… */
    fun hochladen(daten: ByteArray, name: String, typ: String): String {
        val r = Request.Builder().url("$SERVER/_matrix/media/v3/upload?filename=${enc(name)}").header("User-Agent", Netz.UA).header("Authorization", "Bearer $token")
            .post(daten.toRequestBody(typ.toMediaType())).build()
        netz.newBuilder().writeTimeout(120, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build().newCall(r).execute().use { a ->
            val j = runCatching { JSONObject(a.body?.string() ?: "") }.getOrDefault(JSONObject())
            if (!a.isSuccessful) throw Exception("Hochladen fehlgeschlagen (HTTP ${a.code})")
            return j.optString("content_uri").ifEmpty { throw Exception("Hochladen fehlgeschlagen") }
        }
    }

    /** Foto/Video/Datei senden (erst hochladen, dann als Nachricht) */
    fun anhangSenden(raum: String, daten: ByteArray, name: String, typ: String, breite: Int = 0, hoehe: Int = 0) {
        val mxc = hochladen(daten, name, typ)
        val art = when { typ.startsWith("image/") -> "m.image"; typ.startsWith("video/") -> "m.video"; typ.startsWith("audio/") -> "m.audio"; else -> "m.file" }
        val info = JSONObject().put("mimetype", typ).put("size", daten.size)
        if (breite > 0) info.put("w", breite).put("h", hoehe)
        schicken(raum, "m.room.message", JSONObject().put("msgtype", art).put("body", name).put("url", mxc).put("info", info))
    }

    /** Ältere Nachrichten eines Raums (rückwärts ab [von]) */
    fun aelter(raum: String, von: String, anzahl: Int = 40): JSONObject =
        anfrage("/_matrix/client/v3/rooms/${enc(raum)}/messages?dir=b&limit=$anzahl&filter=${enc("""{"lazy_load_members":true}""")}" + (if (von.isEmpty()) "" else "&from=${enc(von)}"), token = token)

    /** Einladung annehmen / ablehnen (bzw. Raum verlassen) */
    fun beitreten(raum: String) { anfrage("/_matrix/client/v3/join/${enc(raum)}", "POST", token, JSONObject()) }
    fun verlassen(raum: String) { anfrage("/_matrix/client/v3/rooms/${enc(raum)}/leave", "POST", token, JSONObject()) }

    /** Personen im Verzeichnis des Chat-Servers suchen (Name oder Benutzername) */
    fun personen(text: String): List<Person> {
        val j = anfrage("/_matrix/client/v3/user_directory/search", "POST", token, JSONObject().put("search_term", text).put("limit", 50))
        return j.optJSONArray("results").liste().mapNotNull { p ->
            val id = p.optString("user_id"); if (id.isEmpty() || gleich(id, ich)) null
            else Person(id, p.optString("display_name").takeIf { it.isNotEmpty() && it != "null" } ?: lokal(id), p.optString("avatar_url").takeIf { it != "null" }.orEmpty())
        }
    }

    /** Alle, die in einem Raum sind (Anzeigename, Bild) – IServ lässt die Verzeichnissuche oft nur sich selbst finden */
    fun mitglieder(raum: String): List<Person> {
        val j = anfrage("/_matrix/client/v3/rooms/${enc(raum)}/joined_members", token = token).optJSONObject("joined") ?: return emptyList()
        return j.keys().asSequence().filter { !gleich(it, ich) }.map { id ->
            val p = j.optJSONObject(id) ?: JSONObject()
            Person(id, p.optString("display_name").takeIf { it.isNotEmpty() && it != "null" } ?: lokal(id), p.optString("avatar_url").takeIf { it != "null" }.orEmpty())
        }.toList()
    }

    /** Profil (Anzeigename, Bild) – wenn der Raum es nicht mitliefert */
    fun profil(id: String): Person? = runCatching {
        val j = anfrage("/_matrix/client/v3/profile/${enc(id)}", token = token)
        Person(id, j.optString("displayname").takeIf { it.isNotEmpty() && it != "null" } ?: lokal(id), j.optString("avatar_url").takeIf { it != "null" }.orEmpty())
    }.getOrNull()

    /** Neuen Direktchat anlegen und (wie Element) in „m.direct“ eintragen; [direkt] = bisherige Liste */
    fun direktChat(mit: String, direkt: Map<String, List<String>>): String {
        val j = anfrage("/_matrix/client/v3/createRoom", "POST", token, JSONObject().put("is_direct", true).put("invite", JSONArray().put(mit)).put("preset", "trusted_private_chat"))
        val raum = j.optString("room_id").ifEmpty { throw Exception("Chat konnte nicht angelegt werden") }
        val d = JSONObject(); (direkt + (mit to (direkt[mit].orEmpty() + raum))).forEach { (k, v) -> d.put(k, JSONArray(v)) }
        runCatching { anfrage("/_matrix/client/v3/user/${enc(ich)}/account_data/m.direct", "PUT", token, d) }
        return raum
    }

    /** Anpinnen = Favorit in Matrix (erscheint auch in Element oben) */
    fun anpinnen(raum: String, an: Boolean) {
        anfrage("/_matrix/client/v3/user/${enc(ich)}/rooms/${enc(raum)}/tags/m.favourite", if (an) "PUT" else "DELETE", token, if (an) JSONObject().put("order", 0.5) else null)
    }

    /**
     * Bild/Datei laden. Reihenfolge: v1 (angemeldet) Vorschau → v1 ganz → alter v3-Weg; http(s)-Adressen direkt.
     * Manche Profilbilder kommen nur über einen dieser Wege (z. B. kein Vorschaubild für das Format). [groesse] > 0 = Vorschaubild
     */
    fun medien(mxc: String, groesse: Int = 0): ByteArray {
        if (mxc.startsWith("http")) return laden(mxc)
        medienPfad(mxc) ?: throw Exception("keine mxc-Adresse")
        val wege = listOfNotNull(if (groesse > 0) medienPfad(mxc, groesse) else null, medienPfad(mxc))
        var letzter: Exception = Exception("Anhang nicht ladbar")
        for (p in wege + wege.map { it.replace("/_matrix/client/v1/media/", "/_matrix/media/v3/") }) {
            try { return laden(SERVER + p) } catch (e: Exception) { letzter = e }
        }
        throw letzter
    }

    private fun laden(url: String): ByteArray {
        val r = Request.Builder().url(url).header("User-Agent", Netz.UA)
        if (url.startsWith(SERVER)) r.header("Authorization", "Bearer $token")
        netz.newBuilder().readTimeout(60, TimeUnit.SECONDS).build().newCall(r.build()).execute().use { a ->
            if (!a.isSuccessful) throw Exception("HTTP ${a.code}")
            return a.body?.bytes() ?: ByteArray(0)
        }
    }

    /** Profil wie [profil], aber mit Fehlertext (für die Diagnose) */
    fun profilMitFehler(id: String): Pair<Person?, String> = try {
        val j = anfrage("/_matrix/client/v3/profile/${enc(id)}", token = token)
        Person(id, j.optString("displayname").takeIf { it.isNotEmpty() && it != "null" } ?: lokal(id), j.optString("avatar_url").takeIf { it != "null" }.orEmpty()) to ""
    } catch (e: Exception) { null to (e.message ?: "Fehler") }

    fun gelesen(raum: String, event: String) {
        runCatching { anfrage("/_matrix/client/v3/rooms/${enc(raum)}/read_markers", "POST", token, JSONObject().put("m.fully_read", event).put("m.read", event)) }
    }

    companion object {
        const val SERVER = "https://s5586.schuldock.de"
        private val netz = OkHttpClient.Builder().dns(Netz.dns).connectTimeout(20, TimeUnit.SECONDS).build()

        private fun txn() = "dm${System.currentTimeMillis()}${(100..999).random()}"

        /** „@vorname.name:s5586.schuldock.de“ → „vorname.name“ */
        fun lokal(id: String) = id.removePrefix("@").substringBefore(":")
        /** Benutzername zum Anzeigen – null, wenn es nur eine technische Kennung ist (UUID oder Nummer wie bei Schuldock) */
        fun lesbareKennung(id: String): String? = lokal(id).takeUnless { Regex("^([0-9a-fA-F]{8}-[0-9a-fA-F-]{20,}|[0-9]+)$").matches(it) }
        /** Eingabe als Kennung: „@name:server“ bleibt, eine Nummer oder ein Benutzername ohne Leerzeichen bekommt den eigenen Server */
        fun kennung(text: String, ich: String): String? {
            val t = text.trim().lowercase()
            if (t.startsWith("@") && ":" in t) return t
            if (t.length < 3 || !Regex("^[a-z0-9._=\\-]+$").matches(t) || ":" !in ich) return null
            return "@$t:${ich.substringAfter(":")}"
        }
        /** dieselbe Person? (Groß-/Kleinschreibung egal) */
        fun gleich(a: String, b: String) = a.equals(b, ignoreCase = true) || (lokal(a).isNotEmpty() && lokal(a).equals(lokal(b), ignoreCase = true))

        /** Passt [p] zur Suche? Jedes Wort muss am Anfang eines Namensteils oder im Benutzernamen stehen */
        fun passt(p: Person, suche: String): Boolean {
            val teile = (p.name + " " + lokal(p.id).replace('.', ' ').replace('_', ' ').replace('-', ' ')).lowercase().split(Regex("\\s+"))
            return suche.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }.all { w -> teile.any { it.startsWith(w) } }
        }
        /** mxc://server/id → Pfad zum angemeldeten Laden (v1) */
        fun medienPfad(mxc: String, groesse: Int = 0): String? {
            val t = mxc.removePrefix("mxc://").split("/")
            if (!mxc.startsWith("mxc://") || t.size != 2 || t.any { it.isEmpty() }) return null
            return if (groesse > 0) "/_matrix/client/v1/media/thumbnail/${enc(t[0])}/${enc(t[1])}?width=$groesse&height=$groesse&method=scale"
            else "/_matrix/client/v1/media/download/${enc(t[0])}/${enc(t[1])}"
        }

        /** Anhang aus dem Inhalt (msgtype m.image/m.video/m.audio/m.file) */
        fun anhang(c: JSONObject): Anhang? {
            val art = when (c.optString("msgtype")) { "m.image" -> "bild"; "m.video" -> "video"; "m.audio" -> "audio"; "m.file" -> "datei"; else -> return null }
            // shortcut: verschlüsselte Anhänge (content.file) werden nicht entschlüsselt
            val mxc = c.optString("url").ifEmpty { c.optJSONObject("file")?.optString("url").orEmpty() }.ifEmpty { return null }
            val body = c.optString("body"); val datei = c.optString("filename")
            val info = c.optJSONObject("info") ?: JSONObject()
            return Anhang(art, mxc, datei.ifEmpty { body }, if (datei.isNotEmpty() && body != datei) body else "", info.optInt("w"), info.optInt("h"), info.optString("thumbnail_url"))
        }

        fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        fun anfrage(pfad: String, methode: String = "GET", token: String? = null, koerper: JSONObject? = null, frist: Long = 30): JSONObject {
            val r = Request.Builder().url(SERVER + pfad).header("User-Agent", Netz.UA)
            token?.let { r.header("Authorization", "Bearer $it") }
            r.method(methode, koerper?.toString()?.toRequestBody("application/json".toMediaType()))
            netz.newBuilder().readTimeout(frist, TimeUnit.SECONDS).build().newCall(r.build()).execute().use { a ->
                val j = runCatching { JSONObject(a.body?.string() ?: "") }.getOrDefault(JSONObject())
                // 403 mit Token = in diesem Raum nicht erlaubt, die Anmeldung gilt weiter
                if (a.code == 401 || (a.code == 403 && token == null)) throw AnmeldeFehler()
                if (a.code == 403) throw Exception("Das ist in diesem Chat nicht erlaubt.")
                if (a.code !in 200..299) throw Exception("Chat-Server antwortet nicht (HTTP ${a.code})" + j.optString("error").let { if (it.isEmpty()) "." else ": $it." })
                return j
            }
        }

        /** IServ-Login ist oft die E-Mail (Schuldock-SSO), der Chat kennt meist nur den Namen davor → nacheinander probieren */
        fun kennungen(benutzer: String): List<JSONObject> {
            val b = benutzer.trim().lowercase(); val at = b.indexOf("@")
            if (at <= 0) return listOf(JSONObject().put("type", "m.id.user").put("user", b))
            return listOf(JSONObject().put("type", "m.id.user").put("user", b.substring(0, at)),
                JSONObject().put("type", "m.id.thirdparty").put("medium", "email").put("address", b),
                JSONObject().put("type", "m.id.user").put("user", b))
        }

        fun anmelden(benutzer: String, passwort: String): Matrix {
            for (k in kennungen(benutzer)) {
                val j = try { anfrage("/_matrix/client/v3/login", "POST", koerper = JSONObject().put("type", "m.login.password")
                    .put("identifier", k).put("password", passwort).put("initial_device_display_name", "DammAPP Android")) } catch (e: AnmeldeFehler) { continue }
                val t = j.optString("access_token"); val u = j.optString("user_id")
                if (t.isNotEmpty() && u.isNotEmpty()) return Matrix(t, u)
            }
            throw AnmeldeFehler()
        }

        /** Angepinnte oben, sonst neueste zuerst */
        fun sortiert(r: Collection<Raum>) = r.sortedWith(compareByDescending<Raum> { it.angepinnt }.thenByDescending { it.letzte })

        /** Suche in Chat-Namen und Nachrichten (Groß-/Kleinschreibung egal) */
        fun suchen(r: List<Raum>, text: String): List<Raum> = text.trim().let { t -> if (t.isEmpty()) r else r.filter { x -> x.name.contains(t, true) || x.nachrichten.any { it.text.contains(t, true) } } }

        /** „m.direct“ aus einem /sync (Person → Direktchats), null = nicht dabei */
        fun direkt(j: JSONObject): Map<String, List<String>>? {
            val e = j.optJSONObject("account_data")?.optJSONArray("events").liste().lastOrNull { it.optString("type") == "m.direct" } ?: return null
            val c = e.optJSONObject("content") ?: JSONObject()
            return c.keys().asSequence().associateWith { k -> c.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty() }
        }

        /**
         * Antwort von /sync in die bekannten Räume einarbeiten; Räume neueste zuerst + Merkzeichen für den nächsten Abruf.
         * [direkt] = Direktchats aus „m.direct“ (Person → Räume)
         */
        fun einarbeiten(j: JSONObject, alt: List<Raum>, ich: String = "", direkt: Map<String, List<String>> = emptyMap()): Pair<List<Raum>, String> {
            val raeume = LinkedHashMap(alt.associateBy { it.id })
            val rooms = j.optJSONObject("rooms") ?: JSONObject()
            rooms.optJSONObject("leave")?.keys()?.forEach { raeume.remove(it) }
            // Einladungen: nur „gestrippter“ Zustand (Name, wer einlädt)
            val invite = rooms.optJSONObject("invite") ?: JSONObject()
            for (id in invite.keys()) {
                var raum = (raeume[id] ?: Raum(id)).copy(einladung = true)
                for (e in invite.optJSONObject(id)?.optJSONObject("invite_state")?.optJSONArray("events").liste()) {
                    raum = ereignis(e, raum)
                    if (e.optString("type") == "m.room.member" && e.optString("state_key") == ich && e.optString("sender").isNotEmpty()) raum = raum.copy(einlader = e.optString("sender"))
                }
                if (raum.nachrichten.isEmpty()) {
                    val wer = if (raum.einlader.isEmpty()) "Jemand" else raum.name(raum.einlader)
                    raum = raum.copy(nachrichten = listOf(Nachricht("einladung-$id", raum.einlader, "$wer lädt dich in den Chat ein", System.currentTimeMillis())))
                }
                raeume[id] = raum
            }
            val join = rooms.optJSONObject("join") ?: JSONObject()
            for (id in join.keys()) {
                val r = join.optJSONObject(id) ?: continue
                var raum = raeume[id] ?: Raum(id)
                if (raum.einladung) raum = raum.copy(einladung = false, nachrichten = emptyList())
                val tl = r.optJSONObject("timeline") ?: JSONObject()
                val luecke = tl.optBoolean("limited")
                if (luecke || raum.vorher.isEmpty()) raum = raum.copy(vorher = tl.optString("prev_batch").ifEmpty { raum.vorher })
                if (luecke) raum = raum.copy(nachrichten = emptyList()) // Lücke: nur das Neue (Älteres per Nachladen)
                for (e in r.optJSONObject("state")?.optJSONArray("events").liste() + tl.optJSONArray("events").liste()) raum = ereignis(e, raum)
                for (e in r.optJSONObject("account_data")?.optJSONArray("events").liste()) if (e.optString("type") == "m.tag")
                    raum = raum.copy(angepinnt = e.optJSONObject("content")?.optJSONObject("tags")?.has("m.favourite") == true)
                for (e in r.optJSONObject("ephemeral")?.optJSONArray("events").liste()) if (e.optString("type") == "m.typing")
                    raum = raum.copy(tippen = e.optJSONObject("content")?.optJSONArray("user_ids")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty().filter { it != ich })
                r.optJSONObject("summary")?.optJSONArray("m.heroes")?.let { a -> raum = raum.copy(helden = (0 until a.length()).map { a.optString(it) }) }
                r.optJSONObject("unread_notifications")?.takeIf { it.has("notification_count") }?.let { raum = raum.copy(ungelesen = it.optInt("notification_count")) }
                raeume[id] = raum.copy(nachrichten = raum.nachrichten.takeLast(1000))
            }
            // Direktchats: Partner aus „m.direct“ (sonst bleibt nur m.heroes – fehlt bei manchen Räumen)
            for ((person, liste) in direkt) for (id in liste) raeume[id]?.let { raeume[id] = it.copy(partner = person) }
            return sortiert(raeume.values) to j.optString("next_batch")
        }

        /** Antwort von /messages (ältere Nachrichten) vorne an den Raum hängen */
        fun aelterEinarbeiten(j: JSONObject, raum: Raum): Raum {
            var alt = raum.copy(nachrichten = emptyList())
            for (e in j.optJSONArray("state").liste()) alt = ereignis(e, alt)
            for (e in j.optJSONArray("chunk").liste().asReversed()) alt = ereignis(e, alt)
            val bekannt = raum.nachrichten.map { it.id }.toSet()
            return raum.copy(namen = alt.namen + raum.namen, bilder = alt.bilder + raum.bilder,
                nachrichten = alt.nachrichten.filter { it.id !in bekannt } + raum.nachrichten, vorher = j.optString("end"))
        }

        /** Antwort-Zitat alter Clients („> <@x> …“ + Leerzeile) vorne abschneiden */
        fun ohneZitat(t: String): String {
            if (!t.startsWith(">")) return t
            val z = t.split("\n"); val i = z.indexOfFirst { !it.startsWith(">") }
            return if (i < 0) t else z.drop(i).dropWhile { it.isEmpty() }.joinToString("\n")
        }

        /** Ein Ereignis in den Raum einarbeiten: Zustand (Name, Bild, Mitglieder), Nachricht, Bearbeitung, Reaktion, Löschung */
        fun ereignis(e: JSONObject, raum: Raum): Raum {
            val inhalt = e.optJSONObject("content") ?: JSONObject()
            val bezug = inhalt.optJSONObject("m.relates_to") ?: JSONObject()
            return when (val typ = e.optString("type")) {
                "m.room.name" -> raum.copy(titel = inhalt.optString("name"))
                "m.room.encryption" -> raum.copy(verschluesselt = true)
                "m.room.avatar" -> raum.copy(avatar = inhalt.optString("url"))
                "m.room.member" -> {
                    val k = e.optString("state_key")
                    var r = raum
                    inhalt.optString("displayname").takeIf { it.isNotEmpty() && it != "null" }?.let { r = r.copy(namen = r.namen + (k to it)) }
                    if (inhalt.has("avatar_url")) r = r.copy(bilder = r.bilder + (k to inhalt.optString("avatar_url").takeIf { it != "null" }.orEmpty()))
                    r
                }
                "m.reaction" -> {
                    val ziel = bezug.optString("event_id"); val emoji = bezug.optString("key"); val eid = e.optString("event_id")
                    if (bezug.optString("rel_type") != "m.annotation" || emoji.isEmpty() || eid.isEmpty()) raum
                    else raum.copy(nachrichten = raum.nachrichten.map { n ->
                        if (n.id != ziel || n.reaktionen.any { it.id == eid }) n else n.copy(reaktionen = n.reaktionen + Reaktion(eid, e.optString("sender"), emoji))
                    })
                }
                "m.room.redaction" -> {
                    val ziel = e.optString("redacts").ifEmpty { inhalt.optString("redacts") }
                    raum.copy(nachrichten = raum.nachrichten.filter { it.id != ziel }.map { n -> if (n.reaktionen.any { it.id == ziel }) n.copy(reaktionen = n.reaktionen.filter { it.id != ziel }) else n })
                }
                "m.room.message", "m.room.encrypted" -> {
                    val eid = e.optString("event_id")
                    if (eid.isEmpty() || raum.nachrichten.any { it.id == eid }) return raum
                    if (bezug.optString("rel_type") == "m.replace") {
                        val ziel = bezug.optString("event_id"); val neu = inhalt.optJSONObject("m.new_content") ?: return raum
                        return raum.copy(nachrichten = raum.nachrichten.map { n ->
                            if (n.id != ziel || n.absender != e.optString("sender")) n
                            else anhang(neu).let { a -> n.copy(text = a?.text ?: neu.optString("body").ifEmpty { n.text }, anhang = a ?: n.anhang, bearbeitet = true) }
                        })
                    }
                    val v = typ == "m.room.encrypted"
                    val anhang = if (v) null else anhang(inhalt)
                    val antwort = bezug.optJSONObject("m.in_reply_to")?.optString("event_id").orEmpty()
                    val body = inhalt.optString("body")
                    val text = if (v) "🔒 Verschlüsselte Nachricht – nur in Element/IServ lesbar" else anhang?.text ?: if (antwort.isEmpty()) body else ohneZitat(body)
                    if (text.isEmpty()) raum // gelöscht
                    else raum.copy(nachrichten = raum.nachrichten + Nachricht(eid, e.optString("sender"), text, e.optLong("origin_server_ts"), v, anhang, antwortAuf = antwort))
                }
                else -> raum
            }
        }

        private fun JSONArray?.liste(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
    }
}

/**
 * Zwischenspeicher des Chats: Räume mit Nachrichten und das Merkzeichen des letzten /sync – beim Öffnen sofort da,
 * danach holt der Server nur noch das Neue. Gehört zu einem Konto ([ich]); ein anderes Konto verwirft ihn.
 */
@Serializable
data class ChatSpeicher(
    val ich: String, val weiter: String, val direkt: Map<String, List<String>>, val raeume: List<Matrix.Raum>,
    /** nachgeladene Profile (Name, Bild) einzelner Personen */ val profile: Map<String, Matrix.Person> = emptyMap(), val version: Int = VERSION,
) {
    /** passt zu diesem Konto und dieser Fassung? */
    fun gilt(fuer: String) = version == VERSION && (ich == fuer || fuer.isEmpty())

    companion object {
        const val VERSION = 1
        /** je Raum die letzten 150 Nachrichten; Einladungen nicht (kommen beim nächsten Sync wieder) */
        fun aus(ich: String, weiter: String, direkt: Map<String, List<String>>, raeume: List<Matrix.Raum>, profile: Map<String, Matrix.Person>) =
            ChatSpeicher(ich, weiter, direkt, raeume.filter { !it.einladung }.map { it.copy(nachrichten = it.nachrichten.takeLast(150), tippen = emptyList()) }, profile)
    }
}
