package de.oejendorferdamm.dammapp

import de.oejendorferdamm.dammapp.kern.Flurfunk
import de.oejendorferdamm.dammapp.kern.FussballPlan
import de.oejendorferdamm.dammapp.kern.Matrix
import de.oejendorferdamm.dammapp.kern.Zeit
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class ChatAusbauTest {
    /** Antwort (ohne Zitat), Reaktion, Bearbeitung, Löschung, Einladung, Direktchat aus m.direct mit Profilbild der Person */
    @Test fun beziehungenEinladungDirekt() {
        val j = JSONObject("""{"next_batch":"s1","account_data":{"events":[{"type":"m.direct","content":{"@kim:s":["!d:s"]}}]},
         "rooms":{"invite":{"!e:s":{"invite_state":{"events":[
            {"type":"m.room.member","state_key":"@eltern.max:s","sender":"@eltern.max:s","content":{"displayname":"Eltern von Max","membership":"join"}},
            {"type":"m.room.member","state_key":"@ich:s","sender":"@eltern.max:s","content":{"membership":"invite"}}]}}},
          "join":{"!d:s":{"timeline":{"prev_batch":"p0","events":[
            {"type":"m.room.member","state_key":"@kim:s","sender":"@kim:s","content":{"displayname":"Kim","avatar_url":"mxc://s/kim"}},
            {"type":"m.room.message","event_id":"e1","sender":"@kim:s","origin_server_ts":1700000000000,"content":{"msgtype":"m.text","body":"Hallo"}},
            {"type":"m.room.message","event_id":"e2","sender":"@ich:s","origin_server_ts":1700000001000,"content":{"msgtype":"m.text","body":"> <@kim:s> Hallo\n\nMoin!","m.relates_to":{"m.in_reply_to":{"event_id":"e1"}}}},
            {"type":"m.reaction","event_id":"e3","sender":"@ich:s","content":{"m.relates_to":{"rel_type":"m.annotation","event_id":"e1","key":"👍"}}},
            {"type":"m.reaction","event_id":"e4","sender":"@kim:s","content":{"m.relates_to":{"rel_type":"m.annotation","event_id":"e1","key":"👍"}}},
            {"type":"m.room.message","event_id":"e5","sender":"@kim:s","origin_server_ts":1700000002000,"content":{"body":"* Hallo du","m.new_content":{"msgtype":"m.text","body":"Hallo du"},"m.relates_to":{"rel_type":"m.replace","event_id":"e1"}}},
            {"type":"m.room.message","event_id":"e6","sender":"@kim:s","origin_server_ts":1700000003000,"content":{"msgtype":"m.text","body":"weg"}},
            {"type":"m.room.redaction","event_id":"e7","sender":"@kim:s","redacts":"e6","content":{}},
            {"type":"m.room.redaction","event_id":"e8","sender":"@kim:s","redacts":"e4","content":{}}]},
            "ephemeral":{"events":[{"type":"m.typing","content":{"user_ids":["@kim:s","@ich:s"]}}]}}}}}""")
        val direkt = Matrix.direkt(j)!!
        val r = Matrix.einarbeiten(j, emptyList(), "@ich:s", direkt).first
        val d = r.first { it.id == "!d:s" }
        assertEquals("Kim", d.name)
        assertEquals("mxc://s/kim", d.bild)
        assertFalse(d.gruppe)
        assertEquals("p0", d.vorher)
        assertEquals(listOf("@kim:s"), d.tippen)
        assertEquals(listOf("Hallo du", "Moin!"), d.nachrichten.map { it.text })
        assertTrue(d.nachrichten[0].bearbeitet)
        assertEquals("e1", d.nachrichten[1].antwortAuf)
        assertEquals(listOf("👍" to listOf("@ich:s")), d.nachrichten[0].reaktionenGruppiert)
        val e = r.first { it.id == "!e:s" }
        assertTrue(e.einladung)
        assertEquals("Eltern von Max", e.name)
        val r2 = Matrix.einarbeiten(JSONObject("""{"next_batch":"s2","rooms":{"join":{"!e:s":{"timeline":{"events":[]}}}}}"""), r, "@ich:s").first
        assertFalse(r2.first { it.id == "!e:s" }.einladung)
    }

    /** Ältere Nachrichten kommen vorne dazu, Dubletten nicht */
    @Test fun aelter() {
        val raum = Matrix.Raum("!a:s", nachrichten = listOf(Matrix.Nachricht("e3", "@a:s", "neu", 3)))
        val j = JSONObject("""{"end":"x1","chunk":[{"type":"m.room.message","event_id":"e3","sender":"@a:s","origin_server_ts":3,"content":{"body":"neu"}},{"type":"m.room.message","event_id":"e2","sender":"@a:s","origin_server_ts":2,"content":{"body":"zwei"}},{"type":"m.room.message","event_id":"e1","sender":"@b:s","origin_server_ts":1,"content":{"body":"eins"}}],"state":[{"type":"m.room.member","state_key":"@b:s","content":{"displayname":"Bea"}}]}""")
        val r = Matrix.aelterEinarbeiten(j, raum)
        assertEquals(listOf("eins", "zwei", "neu"), r.nachrichten.map { it.text })
        assertEquals("x1", r.vorher)
        assertEquals("Bea", r.name("@b:s"))
    }
}

class FussballPlanTest {
    @Test fun aushangUndKalender() {
        val mo = FussballPlan.tag(LocalDate.of(2026, 11, 30), null)
        assertEquals(4, mo.size)
        assertEquals("blau", mo[0].platz); assertEquals("Jahrgang 3", mo[0].klassen)
        assertEquals("VSK + 1", mo[1].klassen)
        assertTrue(mo[3].maedchen)
        assertTrue(FussballPlan.tag(LocalDate.of(2026, 11, 29), null).isEmpty())
        val k = FussballPlan.tag(LocalDate.of(2026, 11, 30), listOf("2. Pause Jahrgang 4 bunt Mädchen", "Jahrgang 1 / VSK blau"))
        assertEquals(listOf(1, 2), k.map { it.pause })
        assertEquals("VSK + 1", k[0].klassen); assertEquals("bunt", k[1].platz); assertTrue(k[1].maedchen)
        assertTrue(FussballPlan.tag(LocalDate.of(2026, 11, 30), listOf("Fußball fällt aus")).isEmpty())
        assertEquals(0, FussballPlan.jahrgang("VSKb")); assertEquals(3, FussballPlan.jahrgang("3c"))
    }
}

class FlurfunkTest {
    @Test fun regeln() {
        assertEquals(listOf("2c", "4a", "vsk1"), Flurfunk.klassen("Wer kann in die 2c und 4 a? VSK 1 auch"))
        assertEquals(listOf(3, 4, 6), Flurfunk.stunden("3./4. Stunde und 6. Std"))
        assertEquals(listOf(1), Flurfunk.stunden("die ersten Stunde"))
        assertEquals(listOf(1, 2, 3), Flurfunk.stunden("1.-3. Stunde, 1. Pause"))
        assertEquals(Flurfunk.Art.KRANK, Flurfunk.art("Bin heute krank, sorry", null))
        assertEquals(Flurfunk.Art.FRAGE, Flurfunk.art("Kann jemand die 3b in der 2. Stunde nehmen?", null))
        assertEquals(Flurfunk.Art.VERTRETUNG, Flurfunk.art("Übernehme ich!", null))
        assertEquals(Flurfunk.Art.PLAN, Flurfunk.art("Neuer Vertretungsplan ist hochgeladen", null))
        assertNull(Flurfunk.art("Guten Morgen ☀️", null))
        assertEquals(Flurfunk.Art.PLAN, Flurfunk.art("", Matrix.Anhang("bild", "mxc://s/a", "IMG_1.jpg")))
        assertTrue(Flurfunk.meins("Sta übernimmt die 1a", listOf("Sta"), emptyList(), emptyList()))
        assertFalse(Flurfunk.meins("Stadtteilschule", listOf("Sta"), emptyList(), emptyList()))
        assertTrue(Flurfunk.meins("2B ist heute aufgeteilt", emptyList(), emptyList(), listOf("2b")))
    }

    @Test fun auswertung() {
        fun ms(tag: Int, h: Int, m: Int) = LocalDateTime.of(2026, 11, tag, h, m).atZone(Zeit.zone).toInstant().toEpochMilli()
        val h = listOf(
            Flurfunk.Hinweis("1", Flurfunk.Art.KRANK, "krank", "A", ms(23, 7, 31)),
            Flurfunk.Hinweis("2", Flurfunk.Art.PLAN, "", "B", ms(23, 7, 50)),
            Flurfunk.Hinweis("3", Flurfunk.Art.PLAN, "", "B", ms(23, 8, 20)),
            Flurfunk.Hinweis("4", Flurfunk.Art.PLAN, "", "B", ms(24, 7, 40), klassen = listOf("2c")),
            Flurfunk.Hinweis("5", Flurfunk.Art.FRAGE, "2c 3. Std?", "C", ms(24, 7, 45), listOf("2c"), listOf(3), meins = true),
        )
        val a = Flurfunk.auswerten(h, 12)
        assertEquals(2, a.tage)
        assertEquals("7:50", a.planUm)
        assertEquals("7:31", a.krankUm)
        assertEquals(1, a.nachtraege)
        assertEquals("2c", a.klassen.first().first)
        assertEquals(1, a.meins)
        assertTrue(Flurfunk.imFenster(ms(24, 7, 45)))
        assertFalse(Flurfunk.imFenster(ms(28, 8, 0)))
    }
}

class ChatSpeicherTest {
    @Test fun hinUndZurueck() {
        val n = Matrix.Nachricht("e1", "@x:s", "Hallo", 1, anhang = Matrix.Anhang("bild", "mxc://s/b", "b.jpg"), reaktionen = listOf(Matrix.Reaktion("e2", "@y:s", "👍")))
        val r = Matrix.Raum("!a:s", titel = "Kollegium", tippen = listOf("@x:s"), nachrichten = (0 until 200).map { n.copy(id = "e$it") })
        val s = de.oejendorferdamm.dammapp.kern.ChatSpeicher.aus("@ich:s", "s9", mapOf("@x:s" to listOf("!a:s")), listOf(r, Matrix.Raum("!e:s", einladung = true)), mapOf("@x:s" to Matrix.Person("@x:s", "X")))
        val json = de.oejendorferdamm.dammapp.kern.JSON.encodeToString(de.oejendorferdamm.dammapp.kern.ChatSpeicher.serializer(), s)
        val z = de.oejendorferdamm.dammapp.kern.JSON.decodeFromString(de.oejendorferdamm.dammapp.kern.ChatSpeicher.serializer(), json)
        assertEquals("s9", z.weiter)
        assertEquals(listOf("!a:s"), z.raeume.map { it.id })
        assertEquals(150, z.raeume[0].nachrichten.size)
        assertEquals("bild", z.raeume[0].nachrichten[0].anhang?.art)
        assertTrue(z.raeume[0].tippen.isEmpty())
        assertTrue(z.gilt("@ich:s")); assertFalse(z.gilt("@anders:s"))
    }
}

class PersonenSucheTest {
    @Test fun passtUndGleich() {
        val p = Matrix.Person("@viviane.haist:s", "Viviane Haist")
        assertTrue(Matrix.passt(p, "vi"))
        assertTrue(Matrix.passt(p, "haist"))
        assertTrue(Matrix.passt(p, "viv hai"))
        assertFalse(Matrix.passt(p, "ist"))
        assertTrue(Matrix.passt(Matrix.Person("@x:s", "Eltern von Max Muster"), "Eltern von Max"))
        assertTrue(Matrix.gleich("@AbC:s", "@abc:s"))
        assertFalse(Matrix.gleich("@a:s", "@b:s"))
    }
}

class KuerzelTest {
    private val t = mapOf("STA" to "Stake", "MEY" to "Meyer", "KÖ" to "Frau Köhler")

    @org.junit.Test fun teile() {
        val k = de.oejendorferdamm.dammapp.kern.Kuerzel
        org.junit.Assert.assertEquals(Triple("", "Sta", "ke"), k.teile("STA", t))
        org.junit.Assert.assertEquals(Triple("Frau ", "Kö", "hler"), k.teile("KÖ", t))
        org.junit.Assert.assertEquals(Triple("Sonja ", "Ho", "ffmann"), k.teile("HO", mapOf("HO" to "Sonja Hoffmann")))
        org.junit.Assert.assertEquals(Triple("", "XY", " (Anna Berg)"), k.teile("XY", mapOf("XY" to "Anna Berg")))
    }

    @org.junit.Test fun ersetzt() {
        val a = de.oejendorferdamm.dammapp.kern.Kuerzel.ersetzt("Aufteilung 2a: STA, Mey und die sta", t)
        org.junit.Assert.assertEquals("Aufteilung 2a: Stake, Meyer und die sta", a.text)
        org.junit.Assert.assertEquals(listOf("Sta", "Mey"), a.spanStyles.map { a.text.substring(it.start, it.end) })
    }

    @org.junit.Test fun abgleich() {
        val k = de.oejendorferdamm.dammapp.kern.Kuerzel
        org.junit.Assert.assertEquals(mapOf("STA" to "Stake", "MEY" to "Meyer"), k.zusammen(mapOf("STA" to "Stake"), mapOf("STA" to "Alt", "MEY" to "Meyer"), true))
        org.junit.Assert.assertEquals(mapOf("STA" to "Stake"), k.zusammen(mapOf("STA" to "Stake"), mapOf("MEY" to "Meyer"), false))
        org.junit.Assert.assertEquals(t, k.lesen(k.daten(t)))
    }

    @org.junit.Test fun kennung() {
        org.junit.Assert.assertEquals("@12345:s5586.schuldock.de", de.oejendorferdamm.dammapp.kern.Matrix.kennung("12345", "@99:s5586.schuldock.de"))
        org.junit.Assert.assertNull(de.oejendorferdamm.dammapp.kern.Matrix.kennung("Johanna Griese", "@99:s5586.schuldock.de"))
    }
}

class FlurfunkNeuesUndMeldezeitTest {
    private val F = de.oejendorferdamm.dammapp.kern.Flurfunk
    private val A = de.oejendorferdamm.dammapp.kern.Abwesenheiten

    @org.junit.Test fun krankePerson() {
        org.junit.Assert.assertEquals("Beutel", F.krankePerson("Beutel hat sich krankgemeldet", "Louise Khalaf"))
        org.junit.Assert.assertEquals("Kurz", F.krankePerson("Frau Kurz fällt heute aus, bitte 2c aufteilen", "X"))
        org.junit.Assert.assertEquals("BEU", F.krankePerson("BEU krank", "X"))
        org.junit.Assert.assertEquals("Sonja Hoffmann", F.krankePerson("Ich bin leider krank", "Sonja Hoffmann"))
        org.junit.Assert.assertNull(F.krankePerson("Die 3b ist heute krank zuhause?", "X"))
    }

    @org.junit.Test fun neues() {
        val h = listOf(de.oejendorferdamm.dammapp.kern.Flurfunk.Hinweis("1", de.oejendorferdamm.dammapp.kern.Flurfunk.Art.KRANK, "Beutel hat sich krankgemeldet", "Louise", 1000),
            de.oejendorferdamm.dammapp.kern.Flurfunk.Hinweis("2", de.oejendorferdamm.dammapp.kern.Flurfunk.Art.KRANK, "Kruse ist krank", "A", 2000),
            de.oejendorferdamm.dammapp.kern.Flurfunk.Hinweis("3", de.oejendorferdamm.dammapp.kern.Flurfunk.Art.VERTRETUNG, "Ich übernehme 2c", "B", 3000))
        val n = F.neues(h, listOf("Kru"), mapOf("Kru" to "Kruse", "Beu" to "Beutel"), listOf("Louise"))
        org.junit.Assert.assertTrue(n.krank[0].vonPlanung && n.krank[0].sicher)
        org.junit.Assert.assertEquals(listOf("Beutel", "Kruse"), n.krank.map { it.person })
        org.junit.Assert.assertEquals(listOf("Beutel"), n.nachtraeglich.map { it.person })
        org.junit.Assert.assertEquals(1, n.aenderungen.size)
    }

    @org.junit.Test fun meldezeit() {
        val csv = "Nachname;Vorname;Klasse;Beginn;Ende;Grund;Erstellt von;Erstellt am\nMuster;Mia;2a;30.11.2026;30.11.2026;krank;Eltern Muster;30.11.2026 07:12\nTest;Tom;2b;30.11.2026;01.12.2026;krank;Eltern Test;29.11.2026 19:40\n"
        val l = A.ausCSV(csv)!!
        org.junit.Assert.assertEquals("2026-11-30T07:12", l[0].gemeldet)
        org.junit.Assert.assertEquals("2026-11-30", l[0].von)
        org.junit.Assert.assertTrue(A.zuSpaet(l[0]))
        org.junit.Assert.assertFalse(A.zuSpaet(l[1]))
        val a = de.oejendorferdamm.dammapp.kern.Abwesenheit("x", "", "2026-11-30", "2026-11-30", "krank", gemeldet = "2026-11-30T06:29")
        org.junit.Assert.assertFalse(A.zuSpaet(a))
        org.junit.Assert.assertTrue(A.zuSpaet(a.copy(gemeldet = "2026-11-30T06:30")))
    }
}

class FlurfunkPlausibelTest {
    private val F = de.oejendorferdamm.dammapp.kern.Flurfunk
    private fun h(t: String, wer: String = "A", z: Long = 0) = de.oejendorferdamm.dammapp.kern.Flurfunk.Hinweis(t, de.oejendorferdamm.dammapp.kern.Flurfunk.Art.KRANK, t, wer, z)
    private val k = mapOf("Beu" to "Beutel", "Kru" to "Kruse")

    @org.junit.Test fun plausibel() {
        org.junit.Assert.assertTrue(F.neues(listOf(h("Müller ist krank")), emptyList(), k).krank.isEmpty())
        org.junit.Assert.assertFalse(F.neues(listOf(h("Müller ist krank", "Louise Khalaf")), emptyList(), k, listOf("Louise")).krank.isEmpty())
        org.junit.Assert.assertNull(F.krankePerson("Ist Beutel heute krank?", "A"))
        org.junit.Assert.assertNull(F.krankePerson("Beutel ist morgen krank", "A"))
        org.junit.Assert.assertNull(F.krankePerson("In der 2c sind viele Kinder krank", "A"))
        org.junit.Assert.assertEquals("Sonja Hoffmann", F.krankePerson("Mein Kind ist krank, ich bleibe zu Hause", "Sonja Hoffmann"))
        val n = F.neues(listOf(h("Beutel ist krank"), h("Beutel ist wieder da", "B", 60)), emptyList(), k)
        org.junit.Assert.assertTrue(n.krank.isEmpty()); org.junit.Assert.assertEquals(listOf("Beutel"), n.wiederDa)
        val z = F.neues(listOf(h("Kruse ist krank"), h("Kruse hat sich krankgemeldet", "Yvonne Muster", 60)), emptyList(), k, listOf("Yvonne"))
        org.junit.Assert.assertEquals(1, z.krank.size); org.junit.Assert.assertTrue(z.krank[0].vonPlanung && z.krank[0].sicher)
        org.junit.Assert.assertTrue(F.istPlanung("Louise Khalaf", F.planer("Yvonne, Louise, Sonja")))
        org.junit.Assert.assertFalse(F.istPlanung("Christian Normann", F.planer("Yvonne, Louise, Sonja")))
    }
}

class MitgliederTest {
    @org.junit.Test fun admin() {
        org.junit.Assert.assertEquals("Christian Normann" to true, de.oejendorferdamm.dammapp.ui.ohneAdmin("Christian Normann-Admin"))
        org.junit.Assert.assertEquals("Jörn Westphal" to true, de.oejendorferdamm.dammapp.ui.ohneAdmin("Jörn Westphal Admin"))
        org.junit.Assert.assertEquals("Viviane Haist" to false, de.oejendorferdamm.dammapp.ui.ohneAdmin("Viviane Haist"))
        org.junit.Assert.assertEquals("Admin" to false, de.oejendorferdamm.dammapp.ui.ohneAdmin("Admin"))
    }
}

class AbwesenheitGruppenTest {
    private val A = de.oejendorferdamm.dammapp.kern.Abwesenheiten
    private fun a(n: String, k: String = "") = de.oejendorferdamm.dammapp.kern.Abwesenheit(n, k, "2026-12-01", "2026-12-01", "krank")

    @org.junit.Test fun gruppiert() {
        val g = A.gruppiert(listOf(a("Mia Muster"), a("Sonja Hoffmann"), a("Tom Test", "10a"), a("Ida Ohne")), mapOf("mia muster" to "2b", "sonja hoffmann" to "Lehrkraft"))
        org.junit.Assert.assertEquals(listOf("2b", "10a", "Lehrkraft", "Ohne Zuordnung"), g.map { it.first })
    }

    @org.junit.Test fun detailseite() {
        val html = "<dl><dt>Name</dt><dd>Sonja Hoffmann</dd><dt>Klasse/Information</dt><dd></dd><dt>Abwesenheitszeit</dt><dd>30.11.2026 - 01.12.2026</dd>" +
            "<dt>Erstellt von</dt><dd>Sonja Hoffmann</dd><dt>Erstellt am</dt><dd> 30.11.2026 05:46 </dd></dl>"
        val d = de.oejendorferdamm.dammapp.kern.AbwesenheitenDetails.aus(html)!!
        org.junit.Assert.assertEquals("Sonja Hoffmann", d.name); org.junit.Assert.assertEquals("2026-11-30", d.von); org.junit.Assert.assertEquals("2026-11-30T05:46", d.gemeldet)
        val links = de.oejendorferdamm.dammapp.kern.AbwesenheitenDetails.links("<a href=\"/iserv/absence/1234\">x</a> <a href=\"/iserv/absence/1234/edit\">e</a> {\"url\":\"\\/iserv\\/absence\\/show\\/5678\"}", "https://schule.de/iserv/absence")
        org.junit.Assert.assertEquals(listOf("https://schule.de/iserv/absence/1234", "https://schule.de/iserv/absence/show/5678"), links)
    }

    /** „Nachname, Vorname“ aus der Liste = „Vorname Nachname“ der Detailseite; Kennungen aus DataTables */
    @org.junit.Test fun namenUndKennungen() {
        val d = de.oejendorferdamm.dammapp.kern.AbwesenheitenDetails
        org.junit.Assert.assertTrue(d.gleicherName("Muster-Beispiel, Lisa", "Lisa Muster-Beispiel"))
        org.junit.Assert.assertFalse(d.gleicherName("Lisa Muster", "Lisa Muster-Beispiel"))
        org.junit.Assert.assertEquals(listOf("812", "812"), d.ids("{\"data\":[{\"DT_RowId\":\"row_812\",\"id\":812}]}"))
        val html = "<div><strong>Name</strong></div><div>Lisa Muster</div><div><strong>Abwesenheitszeit</strong></div><div>04.12.2026 - 09.12.2026</div>" +
            "<div><strong>Erstellt am</strong></div><div>05.12.2026 07:51</div>"
        org.junit.Assert.assertEquals("2026-12-05T07:51", d.aus(html)?.gemeldet)
    }

    @org.junit.Test
    fun aktualisiertAm() {
        val csv = "\uFEFFAbwesenheitszeit;Dauer;Name;Klasse/Information;Status;\"Aktualisiert am\"\n" +
            "\"04.12.2026 - 09.12.2026\";\"6 Tage\";\"Kim Muster\";;unentschuldigt;\"05.12.2026 07:51\"\n" +
            "30.11.2026;\"1 Tag\";\"Cem Probe\";;entschuldigt;\"30.11.2026 04:27\"\n" +
            "02.12.2026;\"1 Tag\";\"Ali Test\";;entschuldigt;\"02.12.2026 09:19\"\n"
        val l = de.oejendorferdamm.dammapp.kern.Abwesenheiten.ausCSV(csv)!!
        org.junit.Assert.assertEquals(3, l.size)
        org.junit.Assert.assertEquals("2026-12-09", l[0].bis)
        org.junit.Assert.assertEquals("2026-12-05T07:51", l[0].gemeldet)
        org.junit.Assert.assertEquals("2026-11-30T04:27", l[1].gemeldet)
        org.junit.Assert.assertNull(l[2].gemeldet)
    }
}
