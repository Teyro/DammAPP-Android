/*
 * DammAPP – Copyright (C) 2026 Teyro – GNU GPL v3 oder neuer, siehe LICENSE
 */
package de.oejendorferdamm.dammapp.update

import android.content.Context
import de.oejendorferdamm.core.update.GithubUpdate
import java.io.File

/**
 * Updates nur aus den GitHub-Releases von Teyro/DammAPP-Android mit derselben Signatur wie die installierte App.
 * Der eigentliche Weg liegt in damm-core ([GithubUpdate]) – hier nur der Repo-Name.
 */
object Update {
    private val g = GithubUpdate("DammAPP-Android")
    suspend fun pruefen() = g.pruefen()
    suspend fun laden(context: Context, info: GithubUpdate.Info, fortschritt: (Float) -> Unit) = g.laden(context, info, fortschritt)
    fun istNeuer(neu: String, alt: String) = g.istNeuer(neu, alt)
    fun signaturPasst(context: Context, apk: File) = GithubUpdate.pruefe(context, apk) == GithubUpdate.Pruefung.IN_ORDNUNG
    fun darfInstallieren(context: Context) = GithubUpdate.darfInstallieren(context)
    fun erlaubnisOeffnen(context: Context) = GithubUpdate.erlaubnisOeffnen(context)
    fun installieren(context: Context, apk: File) = GithubUpdate.installieren(context, apk)
}
