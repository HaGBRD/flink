package de.sash.flink

import android.content.Context
import org.mozilla.geckoview.ContentBlocking
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoRuntimeSettings

/**
 * Es darf genau EINE GeckoRuntime pro App geben. Sie wird erst erzeugt, wenn
 * die Browser-Oberfläche startet (nicht in den Hintergrund-Prozessen von Gecko).
 */
object Gecko {
    private var runtime: GeckoRuntime? = null

    fun runtime(ctx: Context): GeckoRuntime {
        runtime?.let { return it }

        // Strenger Tracking-Schutz wie in Firefox "Streng":
        // weniger Tracker = weniger Daten, weniger CPU, mehr Akku.
        val blocking = ContentBlocking.Settings.Builder()
            .antiTracking(ContentBlocking.AntiTracking.STRICT)
            .enhancedTrackingProtectionLevel(ContentBlocking.EtpLevel.STRICT)
            .cookieBehavior(ContentBlocking.CookieBehavior.ACCEPT_FIRST_PARTY_AND_ISOLATE_OTHERS)
            .build()

        val settings = GeckoRuntimeSettings.Builder()
            .aboutConfigEnabled(true)          // about:config für Feintuning
            .extensionsProcessEnabled(true)    // Add-ons in eigenem Prozess
            .extensionsWebAPIEnabled(true)     // "Zu Firefox hinzufügen" auf addons.mozilla.org
            .contentBlocking(blocking)
            .preferredColorScheme(GeckoRuntimeSettings.COLOR_SCHEME_SYSTEM)
            .consoleOutput(false)
            .remoteDebuggingEnabled(false)
            .build()

        val rt = GeckoRuntime.create(ctx.applicationContext, settings)
        runtime = rt
        Addons.setup(ctx.applicationContext, rt)
        return rt
    }
}
