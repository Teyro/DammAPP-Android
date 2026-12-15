package de.oejendorferdamm.dammapp.kern

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

/** Nextcloud der Schule über WebDAV: Ordner auflisten und Dateien laden (z. B. die Fußballplatz-Pläne in „DammAPP“) */
class Nextcloud(private val server: String, private val benutzer: String, private val passwort: String) {
    @kotlinx.serialization.Serializable
    data class Datei(val name: String, val etag: String, val groesse: Long, val ordner: Boolean)

    private val auth get() = "Basic " + java.util.Base64.getEncoder().encodeToString("$benutzer:$passwort".toByteArray())

    /** WebDAV-Adresse (Ordnernamen mit Umlauten kodiert) */
    fun url(pfad: String): String = basis(server, benutzer) + pfad.split('/').filter { it.isNotEmpty() }.joinToString("") { "/" + kodiert(it) }

    private fun pruefen(status: Int, was: String) {
        if (status == 401) throw java.io.IOException("Nextcloud: App-Passwort falsch.")
        if (status == 404) throw java.io.IOException("Nextcloud: $was fehlt.")
        if (status !in 200..299) throw java.io.IOException("Nextcloud nicht erreichbar (HTTP $status).")
    }

    fun liste(pfad: String): List<Datei> {
        // OkHttp statt Netz.anfrage: HttpURLConnection lehnt die Methode PROPFIND ab
        val koerper = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:getetag/><d:getcontentlength/><d:resourcetype/></d:prop></d:propfind>"""
        val r = okhttp3.Request.Builder().url(url(pfad)).header("Authorization", auth).header("Depth", "1").header("User-Agent", Netz.UA)
            .method("PROPFIND", koerper.toRequestBody("application/xml; charset=utf-8".toMediaType())).build()
        geteilt.newCall(r).execute().use { a ->
            pruefen(a.code, "Ordner „$pfad“")
            return lesen(a.body?.string() ?: "")
        }
    }

    fun laden(pfad: String): ByteArray {
        val a = Netz.anfrage(url(pfad), kopf = mapOf("Authorization" to auth), zeit = 30_000)
        pruefen(a.status, "„$pfad“")
        return a.bytes
    }

    /** Datei ablegen: erst in die eigene Wurzel, dann an ihren Platz verschieben (eingebundene Schuldock-Ordner lehnen direkte Zwischendateien ab) */
    fun ablegen(pfad: String, daten: ByteArray, typ: String = "application/json") {
        fun rufe(p: String, methode: String, kopf: Map<String, String> = emptyMap(), koerper: ByteArray? = null): Int {
            val b = okhttp3.Request.Builder().url(if (p.startsWith("http")) p else url(p)).header("Authorization", auth).header("User-Agent", Netz.UA)
            kopf.forEach { (k, v) -> b.header(k, v) }
            b.method(methode, koerper?.toRequestBody(typ.toMediaType()))
            return geteilt.newCall(b.build()).execute().use { it.code }
        }
        val teile = pfad.split('/').filter { it.isNotEmpty() }
        if (teile.size > 1) {
            val m = rufe(teile.dropLast(1).joinToString("/") + "/", "MKCOL")
            if (m !in listOf(201, 405)) throw java.io.IOException(if (m == 401) "Nextcloud: App-Passwort falsch." else "Nextcloud-Ordner: HTTP $m")
        }
        val tmp = "ablage-${System.currentTimeMillis()}-${teile.last()}"
        val p = rufe(tmp, "PUT", koerper = daten)
        if (p !in listOf(200, 201, 204)) throw java.io.IOException(if (p == 401) "Nextcloud: App-Passwort falsch." else "Hochladen: HTTP $p")
        val v = rufe(tmp, "MOVE", mapOf("Destination" to url(pfad), "Overwrite" to "T"))
        if (v !in listOf(201, 204)) { runCatching { rufe(tmp, "DELETE") }; throw java.io.IOException("Verschieben: HTTP $v") }
    }

    companion object {
        const val PLAN_ORDNER = "DammAPP"

        private fun kodiert(teil: String) = java.net.URLEncoder.encode(teil, "UTF-8").replace("+", "%20")

        /**
         * Ordner, unter dem „DammAPP“ und „Untis“ liegen. Als Server geht auch die volle WebDAV-Adresse samt Datenordner
         * („https://…/remote.php/dav/files/<ID>/NAS/cleverTouch/App Daten“) – nötig, wenn die ID anders ist als der Anmeldename.
         */
        fun basis(server: String, benutzer: String): String {
            var s = server.trim().trimEnd('/'); if (!s.startsWith("http")) s = "https://$s"
            val marke = "/remote.php/dav/files/"
            if (marke !in s) return s + marke + kodiert(benutzer)
            // schon Kodiertes (%20) nicht doppelt kodieren
            return s.substringBefore(marke) + marke + s.substringAfter(marke).split('/').filter { it.isNotEmpty() }
                .joinToString("/") { t -> kodiert(runCatching { java.net.URLDecoder.decode(t.replace("+", "%2B"), "UTF-8") }.getOrDefault(t)) }
        }
        private val geteilt = okhttp3.OkHttpClient.Builder().dns(Netz.dns).callTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build()

        /** PROPFIND-Antwort → Dateien (der erste Eintrag ist der Ordner selbst) */
        fun lesen(xml: String): List<Datei> = Regex("""<(?:d|D):response>([\s\S]*?)</(?:d|D):response>""").findAll(xml).drop(1).mapNotNull { m ->
            val r = m.groupValues[1]
            val href = Regex("""<(?:d|D):href>([\s\S]*?)</""").find(r)?.groupValues?.get(1) ?: return@mapNotNull null
            val name = java.net.URLDecoder.decode(href.trimEnd('/').substringAfterLast('/').replace("+", "%2B"), "UTF-8")
            val etag = (Regex("""<(?:d|D):getetag>([\s\S]*?)</""").find(r)?.groupValues?.get(1) ?: "").replace("&quot;", "").replace("\"", "")
            val groesse = Regex("""<(?:d|D):getcontentlength>(\d+)</""").find(r)?.groupValues?.get(1)?.toLongOrNull() ?: 0
            Datei(name, etag, groesse, r.contains("collection"))
        }.toList()

        /** Lesbarer Name: „Fußballplatz_Haus1_Pausenbelegung.pdf“ → „Haus 1“, „…_TH_…“ → „Turnhalle“ */
        fun planName(datei: String): String {
            var n = datei.substringBeforeLast('.')
            for (weg in listOf("Fußballplatz", "Fussballplatz", "Pausenbelegung")) n = n.replace(weg, "", ignoreCase = true)
            n = n.replace('_', ' ').trim().replace(Regex("""(?i)^haus\s*(\d)"""), "Haus $1")
            if (n.equals("TH", true)) n = "Turnhalle"
            return n.ifEmpty { datei }
        }
    }
}
