package de.oejendorferdamm.dammapp

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import de.oejendorferdamm.dammapp.daten.Kern
import de.oejendorferdamm.dammapp.hintergrund.Hintergrund
import de.oejendorferdamm.dammapp.ui.App
import de.oejendorferdamm.dammapp.ui.Bereich
import de.oejendorferdamm.dammapp.ui.SperrBildschirm
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** Aus Mitteilung oder Widget: diesen Bereich öffnen (dammapp://stoerungen …) */
    private val ziel = mutableStateOf<Bereich?>(null)

    private val erlaubnis = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        lifecycleScope.launch { Kern.aktualisieren() }
    }

    /** App-Sperre: gesperrt nach dem Start und jedes Mal, wenn die App im Hintergrund war */
    private val gesperrt = mutableStateOf(false)
    private var pruefungLaeuft = false
    /** nur nach echtem Hintergrund von selbst fragen – nach „Abbrechen“ (Displaysperre-Activity) sonst gleich die nächste Abfrage */
    private var warWeg = false
    private val displaysperre = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        pruefungLaeuft = false
        if (it.resultCode == RESULT_OK) gesperrt.value = false
    }

    private fun entsperren() {
        if (pruefungLaeuft) return
        val km = getSystemService(KeyguardManager::class.java)
        // ohne Displaysperre gibt es nichts zu prüfen – dann nicht aussperren
        if (km == null || !km.isDeviceSecure) { gesperrt.value = false; return }
        pruefungLaeuft = true
        if (Build.VERSION.SDK_INT >= 30) {
            BiometricPrompt.Builder(this).setTitle("DammAPP entsperren")
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build().authenticate(CancellationSignal(), mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(r: BiometricPrompt.AuthenticationResult) { pruefungLaeuft = false; gesperrt.value = false }
                    override fun onAuthenticationError(code: Int, text: CharSequence) { pruefungLaeuft = false }
                })
        } else {
            @Suppress("DEPRECATION")
            val i = km.createConfirmDeviceCredentialIntent("DammAPP entsperren", null)
            if (i == null) { pruefungLaeuft = false; gesperrt.value = false } else displaysperre.launch(i)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("gesperrt", gesperrt.value)
    }

    override fun onStop() {
        super.onStop()
        if (Kern.einstellungen.appSperre && !pruefungLaeuft && !Kern.vorschau && !isChangingConfigurations) { gesperrt.value = true; warWeg = true }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Kern.init(this)
        if (BuildConfig.TESTEINSTIEGE && intent.getBooleanExtra("vorschau", false)) Kern.vorschauDaten()
        if (BuildConfig.TESTEINSTIEGE && intent.getBooleanExtra("assistent", false)) Kern.assistentOffen = true
        ziel.value = Bereich.aus(intent)
        warWeg = savedInstanceState == null // frisch gestartet: gleich nach Fingerabdruck/Code fragen (wie auf dem iPhone)
        // beim Drehen (neu erzeugt) nicht wieder sperren
        gesperrt.value = Kern.einstellungen.appSperre && !Kern.vorschau && savedInstanceState?.getBoolean("gesperrt", true) != false
        // gesperrt: App ganz weg statt nur verdeckt – Dialoge und Blätter lägen sonst über der Sperre
        setContent { if (gesperrt.value) SperrBildschirm(::entsperren) else App(ziel) }
        val fehlt = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            if (Kern.einstellungen.termine) add(Manifest.permission.READ_CALENDAR)
        }.filter { checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (Kern.vorschau) return
        if (fehlt.isNotEmpty() && savedInstanceState == null) erlaubnis.launch(fehlt.toTypedArray())
        Hintergrund.planen(this)
    }

    override fun onResume() {
        super.onResume()
        Kern.vordergrund = true
        if (gesperrt.value && warWeg) { warWeg = false; entsperren() }
        lifecycleScope.launch { Kern.aktualisieren() }
    }

    override fun onPause() {
        Kern.vordergrund = false
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        ziel.value = Bereich.aus(intent)
    }
}
