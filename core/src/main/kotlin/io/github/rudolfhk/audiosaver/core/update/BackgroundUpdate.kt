package io.github.rudolfhk.audiosaver.core.update

/**
 * "Install updates automatically": what the background job does with what it knows. Pure, so the
 * whole table is unit-tested. The Android side gathers the facts and carries the step out.
 */
object BackgroundUpdate {

    data class Facts(
        /** "Check for updates" and "Install updates automatically" are both on. */
        val enabled: Boolean,
        /** The newest release of this app, when it is newer than the installed one. */
        val release: Release?,
        /** The release the job is done with: handed to Android already, or not installable here. */
        val handled: String? = null,
        /** A download runs or waits, or a Media Keep screen is open. Installing would end it. */
        val busy: Boolean = false,
        /** Android can install the app's own update without asking (Android 12 and newer). */
        val silent: Boolean = true,
    )

    sealed interface Step {
        /** The setting is off: the job removes itself. */
        data object Stop : Step

        /** Nothing to do until the next check finds something. */
        data object Idle : Step

        /** Not now, it would interrupt the user. Soon again. */
        data object Later : Step

        /**
         * Download, check and hand to Android. [silent]: ask it to install without its dialog. When
         * Android wants the user's OK anyway, a notification opens the dialog.
         */
        data class Install(val release: Release, val silent: Boolean) : Step
    }

    fun next(facts: Facts): Step {
        if (!facts.enabled) return Step.Stop
        val release = facts.release?.takeIf { it.apk != null && it.tag != facts.handled } ?: return Step.Idle
        if (facts.busy) return Step.Later
        return Step.Install(release, facts.silent)
    }
}
