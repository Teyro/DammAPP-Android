package de.oejendorferdamm.dammapp.kern

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import kotlinx.serialization.json.Json

/**
 * Kürzel-Tabelle: Kürzel → Name, für neue Kolleginnen und Kollegen. Das Kürzel steht fett, der Rest des Namens normal:
 * „STA“ + „Stake“ → **Sta**ke. Liegt für alle Geräte (Android, iOS) in der Nextcloud der Schule (wie in der iOS-App).
 */
object Kuerzel {
    const val DATEI = "DammAPP/kuerzel.json"

    fun name(k: String, t: Map<String, String>): String? =
        (t[k] ?: t.entries.firstOrNull { it.key.equals(k, true) }?.value)?.takeIf { it.isNotBlank() }

    /**
     * Name in normaler Schreibweise, fett der Teil, der zum Kürzel passt: „STA“ + „Stake“ → **Sta**ke,
     * „HO“ + „Sonja Hoffmann“ → Sonja **Ho**ffmann (Anfang des Nachnamens zuerst). Passt nichts: **HO** (Sonja Hoffmann)
     */
    fun teile(k: String, t: Map<String, String>): Triple<String, String, String> {
        val n = name(k, t) ?: return Triple("", k, "")
        val anfaenge = n.indices.filter { it == 0 || n[it - 1] == ' ' || n[it - 1] == '-' }
        for (i in anfaenge.reversed()) {
            if (i + k.length <= n.length && n.substring(i, i + k.length).equals(k, ignoreCase = true))
                return Triple(n.substring(0, i), n.substring(i, i + k.length), n.substring(i + k.length))
        }
        return Triple("", k, " ($n)")
    }

    fun fett(k: String, t: Map<String, String>): AnnotatedString = buildAnnotatedString {
        val (v, f, r) = teile(k, t)
        append(v)
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(f) }
        append(r)
    }

    private val wort = Regex("""(?<!\p{L})\p{L}{2,5}(?!\p{L})""")

    /** Freier Text: jedes groß geschriebene Wort („STA“, „Sta“), das als Kürzel in der Tabelle steht, wird ergänzt */
    fun ersetzt(text: String, t: Map<String, String>): AnnotatedString = buildAnnotatedString {
        if (t.isEmpty()) { append(text); return@buildAnnotatedString }
        var pos = 0
        for (m in wort.findAll(text)) {
            val w = m.value
            val gross = w == w.uppercase() || w == w.take(1).uppercase() + w.drop(1).lowercase()
            if (t[w] == null && !(gross && name(w, t) != null)) continue
            append(text.substring(pos, m.range.first))
            append(fett(w, t))
            pos = m.range.last + 1
        }
        append(text.substring(pos))
    }

    /** Beim ersten Abgleich werden eigene Einträge ergänzt (die der Nextcloud gewinnen), danach gilt die Nextcloud */
    fun zusammen(nextcloud: Map<String, String>, lokal: Map<String, String>, ersterAbgleich: Boolean) =
        if (ersterAbgleich) lokal + nextcloud else nextcloud

    private val json = Json { prettyPrint = true }
    /** Wirft bei unlesbarem Inhalt – als „leer“ gelesen, würde die nächste Änderung die Tabelle der Schule überschreiben */
    fun lesen(b: ByteArray): Map<String, String> = if (b.isEmpty()) emptyMap() else json.decodeFromString(kotlinx.serialization.serializer<Map<String, String>>(), b.decodeToString())
    fun daten(t: Map<String, String>): ByteArray = json.encodeToString(kotlinx.serialization.serializer<Map<String, String>>(), t.toSortedMap()).toByteArray()
}
