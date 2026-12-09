package de.oejendorferdamm.dammapp

import de.oejendorferdamm.dammapp.kern.ChatMelden
import de.oejendorferdamm.dammapp.kern.StoerungVerlauf
import de.oejendorferdamm.dammapp.ui.Dashboard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlurfunkMeldenTest {
    @Test fun flurfunkSofort() {
        assertTrue(ChatMelden.istFlurfunk("Flurfunk Öjendorfer Damm", " flurfunk "))
        assertFalse(ChatMelden.istFlurfunk("Kollegium", "Flurfunk"))
        assertFalse(ChatMelden.istFlurfunk("Flurfunk", ""))
    }

    @Test fun antwortImVerlauf() {
        val v = StoerungVerlauf(listOf(StoerungVerlauf.Eintrag("Technik", "", "Beamer  in Raum 12\ngeht wieder?")), null)
        assertTrue(StoerungVerlauf.enthaelt(v, "beamer in raum 12 geht wieder?"))
        assertFalse(StoerungVerlauf.enthaelt(v, "Danke, erledigt"))
    }

    @Test fun schulcode() {
        assertTrue(Dashboard.codeStimmt("5586"))
        assertTrue(Dashboard.codeStimmt(" 5568 "))
        assertFalse(Dashboard.codeStimmt("1234"))
    }
}
