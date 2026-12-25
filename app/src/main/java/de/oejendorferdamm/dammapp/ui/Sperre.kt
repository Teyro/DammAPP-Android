package de.oejendorferdamm.dammapp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.AutofillNode
import androidx.compose.ui.autofill.AutofillType
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalAutofill
import androidx.compose.ui.platform.LocalAutofillTree
import androidx.compose.ui.unit.dp

/** Passwortmanager (Google, Bitwarden, KeePassDX …) darf Zugangsfelder ausfüllen – Benutzer bzw. Passwort, erkannt am Titel */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.zugangsFeld(titel: String, geheim: Boolean, f: (String) -> Unit): Modifier = ausfuellen(zugangsArt(titel, geheim), f)

@OptIn(ExperimentalComposeUiApi::class)
private fun Modifier.ausfuellen(typ: AutofillType?, f: (String) -> Unit): Modifier = if (typ == null) this else composed {
    val autofill = LocalAutofill.current
    val neu by rememberUpdatedState(f)
    val knoten = remember(typ) { AutofillNode(listOf(typ)) { neu(it) } }
    LocalAutofillTree.current += knoten
    onGloballyPositioned { knoten.boundingBox = it.boundsInWindow() }
        .onFocusChanged { if (it.isFocused) autofill?.requestAutofillForNode(knoten) else autofill?.cancelAutofillForNode(knoten) }
}

/** Welche Art Zugangsfeld: Passwort, Benutzer/E-Mail – sonst keins */
@OptIn(ExperimentalComposeUiApi::class)
private fun zugangsArt(titel: String, geheim: Boolean): AutofillType? = when {
    geheim && !titel.contains("Schlüssel", true) && !titel.contains("Code", true) -> AutofillType.Password
    titel.contains("Benutzer", true) || titel.contains("E-Mail", true) || titel.contains("Login", true) -> AutofillType.Username
    else -> null
}

/** Über allem, solange die App gesperrt ist (App-Sperre in den Einstellungen) */
@Composable fun SperrBildschirm(entsperren: () -> Unit) {
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Rounded.Lock, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(16.dp))
            Text("DammAPP ist gesperrt", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(24.dp))
            Button(entsperren) { Text("Entsperren") }
        }
    }
}
