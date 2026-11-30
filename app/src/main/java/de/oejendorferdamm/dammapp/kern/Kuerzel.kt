package de.oejendorferdamm.dammapp.kern

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import kotlinx.serialization.json.Json

/**
 * Kürzel-Tabelle: Kürzel → Name, für neue Kolleginnen und Kollegen. Das Kürzel steht fett, der Rest des Namens normal:
 * „STA“ + „Stake“ → **STA**ke. Liegt für alle Geräte (Android, iOS) in der Nextcloud der Schule (wie in der iOS-App).
 */
object Kuerzel {
    const val DATEI = "DammAPP/kuerzel.json"

    fun name(k: String, t: Map<String, String>): String? =
        (t[k] ?: t.entries.firstOrNull { it.key.equals(k, true) }?.value)?.takeIf { it.isNotBlank() }

    /** Fett + Rest: passt der Name zum Kürzel, nur die fehlenden Buchstaben, sonst „ Name“ */
    fun teile(k: String, t: Map<String, String>): Pair<String, String> {
        val n = name(k, t) ?: return k to ""
        return if (n.length > k.length && n.startsWith(k, ignoreCase = true)) k to n.drop(k.length) else k to " $n"
    }

    fun fett(k: String, t: Map<String, String>): AnnotatedString = buildAnnotatedString {
        val (f, r) = teile(k, t)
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
    fun lesen(b: ByteArray): Map<String, String> = runCatching { json.decodeFromString(kotlinx.serialization.serializer<Map<String, String>>(), b.decodeToString()) }.getOrDefault(emptyMap())
    fun daten(t: Map<String, String>): ByteArray = json.encodeToString(kotlinx.serialization.serializer<Map<String, String>>(), t.toSortedMap()).toByteArray()
}
