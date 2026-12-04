package de.oejendorferdamm.dammapp

import de.oejendorferdamm.dammapp.kern.Vertretung
import de.oejendorferdamm.dammapp.kern.VertretungsPlan
import org.junit.Assert.assertEquals
import org.junit.Test

/** Derselbe Plan wie in vertretungsplanLesen – aber so, wie LibreOffice ihn als .odt (content.xml) speichert */
class OdtTest {
    private fun c(t: String, span: Int = 1) =
        "<table:table-cell office:value-type=\"string\"" + (if (span > 1) " table:number-columns-spanned=\"$span\"" else "") + "><text:p>$t</text:p></table:table-cell>" +
            "<table:covered-table-cell/>".repeat(span - 1)
    private fun tr(vararg z: String) = "<table:table-row>" + z.joinToString("") + "</table:table-row>"

    @Test fun odtWieDocx() {
        val xml = """<office:document-content><office:automatic-styles>
            <style:style style:name="T.A" style:family="table-column"><style:table-column-properties style:column-width="1cm"/></style:style>
            </office:automatic-styles><office:body><office:text><text:p text:style-name="P1">Freitag, 20.11.2026</text:p>
            <table:table table:name="T"><table:table-column table:style-name="T.A" table:number-columns-repeated="3"/>""" +
            tr(c("Klasse"), c("2a"), c("2c")) + tr(c("2"), c(""), c("Sta")) + tr(c("B"), c("+Sta", 2)) + tr(c("Es fehlen"), c("Mül,<text:s/>Kra", 2)) +
            "</table:table></office:text></office:body></office:document-content>"
        val p = Vertretung.auswerten(Vertretung.odtAlsWord(xml), "Sta")
        assertEquals("2026-11-20", p.datum)
        assertEquals(listOf(VertretungsPlan.Stunde("2", "2c"), VertretungsPlan.Stunde("6", "2a–2c")), p.stunden)
        assertEquals(listOf("Mül", "Kra"), p.fehlen)
    }

    @Test fun senkrechtVerbundenBehaeltLage() {
        val xml = "<office:body><table:table table:name=\"X\"><table:table-column table:number-columns-repeated=\"3\"/>" +
            "<table:table-row><table:table-cell><text:p>a</text:p></table:table-cell><table:table-cell table:number-rows-spanned=\"2\"><text:p>b</text:p></table:table-cell><table:table-cell><text:p>c</text:p></table:table-cell></table:table-row>" +
            "<table:table-row><table:table-cell><text:p>d</text:p></table:table-cell><table:covered-table-cell/><table:table-cell><text:p>f</text:p></table:table-cell></table:table-row>" +
            "</table:table></office:body>"
        val z = Vertretung.zeilen(Vertretung.odtAlsWord(xml))
        assertEquals(listOf("d", "", "f"), z[1].map { it.text })
        assertEquals(listOf(0, 1000, 2000), z[1].map { it.von })
    }

    @Test fun dateilisteMitOdt() {
        val xml = """<d:multistatus><d:response><d:href>/x/1.%20Montag%200911.odt</d:href><d:getlastmodified>Mon, 09 Nov 2026 06:00:00 GMT</d:getlastmodified></d:response>
            <d:response><d:href>/x/.~lock.1.%20Montag%200911.odt%23</d:href><d:getlastmodified>Mon, 09 Nov 2026 06:01:00 GMT</d:getlastmodified></d:response></d:multistatus>"""
        assertEquals(listOf("1. Montag 0911.odt"), Vertretung.wordDateien(xml).map { it.first })
    }
}
