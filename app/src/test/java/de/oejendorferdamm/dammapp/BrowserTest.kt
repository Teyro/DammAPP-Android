package de.oejendorferdamm.dammapp

import de.oejendorferdamm.dammapp.kern.Browser
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.ServerSocket
import kotlin.concurrent.thread

/** Weiterleitungen wie im Browser: 307 behält POST und Inhalt, 302/303 nach POST wird GET; Cookies an jeder Station */
class BrowserTest {
    private val s = ServerSocket(0)
    private val basis get() = "http://127.0.0.1:${s.localPort}"

    /** Winziger HTTP-Server (eine Anfrage je Verbindung) */
    @Before fun start() {
        thread(isDaemon = true) {
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: break
                c.use {
                    val ein = c.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    val (methode, ziel) = ein.readLine().split(" ").let { it[0] to it[1] }
                    val kopf = generateSequence { ein.readLine()?.takeIf { it.isNotEmpty() } }.associate { it.substringBefore(":").lowercase() to it.substringAfter(":").trim() }
                    val laenge = kopf["content-length"]?.toInt() ?: 0
                    val inhalt = CharArray(laenge).also { var n = 0; while (n < laenge) n += ein.read(it, n, laenge - n) }.concatToString()
                    val pfad = ziel.substringBefore("?")
                    val (code, ort, keks, text) = when (pfad) {
                        "/login" -> listOf("307", "/sso", "sitzung=abc; Path=/", "")
                        "/sso" -> listOf("302", "/start?m=$methode&b=$inhalt", "", "")
                        else -> listOf("200", "", "", "$methode ${ziel.substringAfter("?")} ${kopf["cookie"]}")
                    }
                    val b = text.toByteArray()
                    val antwort = StringBuilder("HTTP/1.1 $code X\r\nContent-Length: ${b.size}\r\nConnection: close\r\n")
                    if (ort.isNotEmpty()) antwort.append("Location: $ort\r\n")
                    if (keks.isNotEmpty()) antwort.append("Set-Cookie: $keks\r\n")
                    c.getOutputStream().apply { write((antwort.toString() + "\r\n").toByteArray()); write(b); flush() }
                }
            }
        }
    }

    @After fun stop() = s.close()

    /** Vertretungsplan-Ordner: WebDAV-Methode samt Inhalt muss wirklich ankommen */
    @Test fun propfind() {
        val a = de.oejendorferdamm.dammapp.kern.Netz.anfrage("$basis/ordner?x", "PROPFIND", mapOf("Depth" to "1"), "<d:propfind/>".toByteArray())
        assertEquals(200, a.status)
        assertTrue(a.text.startsWith("PROPFIND x"))
    }

    @Test fun weiterleitungenUndCookies() {
        val b = Browser()
        val a = b.anfrage("$basis/login", "POST", koerper = "user=x".toByteArray(), inhaltTyp = "application/x-www-form-urlencoded")
        assertEquals(200, a.status)
        // /sso bekam POST mit Inhalt (307), /start danach GET (302), Cookie überall dabei
        assertEquals("GET m=POST&b=user=x sitzung=abc", a.text)
        assertTrue(a.url.endsWith("/start?m=POST&b=user=x"))
        assertEquals(3, b.protokoll.size)
        assertTrue(Browser.Kekse.aus(b.kekse.text()).loadForRequest(okhttp3.HttpUrl.Builder().scheme("http").host("127.0.0.1").build()).any { it.name == "sitzung" })
    }
}
