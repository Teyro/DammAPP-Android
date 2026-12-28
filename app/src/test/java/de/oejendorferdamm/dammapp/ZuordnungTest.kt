package de.oejendorferdamm.dammapp

import de.oejendorferdamm.dammapp.kern.Abwesenheit
import de.oejendorferdamm.dammapp.kern.Abwesenheiten
import de.oejendorferdamm.dammapp.kern.Zuordnung
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ZuordnungTest {
    @Test fun umbenennenUndLoeschen() {
        var z = Zuordnung(listOf("Lehrkräfte", "2b"), mapOf("mia" to "2b", "sonja" to "Lehrkräfte"))
        z = z.umbenannt("2b", "2b Füchse")
        assertEquals(listOf("Lehrkräfte", "2b Füchse"), z.gruppen)
        assertEquals("2b Füchse", z.personen["mia"])
        z = z.umbenannt("2b Füchse", "Lehrkräfte")
        assertEquals(listOf("Lehrkräfte"), z.gruppen)
        assertTrue(z.ohne("Lehrkräfte").personen.isEmpty())
    }

    @Test fun ersterAbgleichUndFormatWieIos() {
        val n = Zuordnung(listOf("A"), mapOf("x" to "A"))
        val l = Zuordnung(listOf("A", "B"), mapOf("x" to "B", "y" to "B"))
        assertEquals(Zuordnung(listOf("A", "B"), mapOf("x" to "A", "y" to "B")), Zuordnung.zusammen(n, l, true))
        assertEquals(n, Zuordnung.zusammen(n, l, false))
        assertEquals(l, Zuordnung.zusammen(null, l, true))
        // so schreibt es die iOS-App (JSONEncoder, sortedKeys)
        val ios = """{ "gruppen" : [ "Lehrkräfte", "2b" ], "personen" : { "mia muster" : "2b" } }"""
        assertEquals(Zuordnung(listOf("Lehrkräfte", "2b"), mapOf("mia muster" to "2b")), Zuordnung.lesen(ios.toByteArray()))
        assertEquals(n, Zuordnung.lesen(Zuordnung.daten(n)))
        // kaputte Datei darf nicht als „fehlt“ gelten – sonst wird die Tabelle der Schule überschrieben
        assertTrue(runCatching { Zuordnung.lesen("<html>".toByteArray()) }.isFailure)
        assertTrue(runCatching { de.oejendorferdamm.dammapp.kern.Kuerzel.lesen("<html>".toByteArray()) }.isFailure)
    }

    @Test fun reihenfolgeDerListe() {
        fun a(n: String, k: String = "") = Abwesenheit(name = n, klasse = k, von = "2026-12-01", bis = "2026-12-01", art = "krank")
        val g = Abwesenheiten.gruppiert(listOf(a("Mia"), a("Sonja"), a("Tom", "10a")), mapOf("mia" to "2b", "sonja" to "Lehrkräfte"), Zuordnung.VORGABE)
        assertEquals(listOf("Lehrkräfte", "2b", "10a"), g.map { it.first })
    }
}

class ZuordnungMenueTest {
    @Test fun klassenUnterOberbegriffen() {
        val m = Zuordnung.menue(Zuordnung.VORGABE + "Klasse 3 Ausflug" + "10a")
        assertEquals(listOf("Lehrkräfte", "Erzieher/PTF", "Schulbegleitung", "Klasse 1", "Klasse 2", "Klasse 3", "Klasse 4", "VSK", "Klasse 3 Ausflug", "Klasse 10"), m.map { it.first })
        assertEquals(listOf("2a", "2b", "2c"), m.first { it.first == "Klasse 2" }.second)
        assertEquals(listOf("VSK 1", "VSK 2"), m.first { it.first == "VSK" }.second)
        assertEquals(listOf("Lehrkräfte"), m.first().second)
    }
}

class ZuordnungBereinigtTest {
    @Test fun alteSchreibweise() {
        val alt = Zuordnung(listOf("Lehrkräfte", "Erzieher/PdF"), mapOf("kim" to "Erzieher/PdF"))
        val z = Zuordnung.zusammen(alt, Zuordnung(), false)
        assertEquals(listOf("Lehrkräfte", "Erzieher/PTF"), z.gruppen)
        assertEquals("Erzieher/PTF", z.personen["kim"])
        assertEquals(listOf("A"), Zuordnung(listOf("A")).bereinigt().gruppen)
    }
}
