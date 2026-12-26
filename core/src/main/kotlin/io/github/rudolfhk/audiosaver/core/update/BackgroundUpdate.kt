package io.github.rudolfhk.audiosaver.core.update

/**
 * "Install updates automatically": what the background job does with what it knows. Pure, so the
 * whole table is unit-tested. The Android side gathers the facts and carries the step out.
 */
object BackgroundUpdate {

    /** The release the job is done with: handed to Android, or not installable here. */
    data class Handled(
        val tag: String,
        /** Whether Android allowed the app to install its updates back then. If not, it asked the user. */
        val permitted: Boolean,
    )

    data class Facts(
        /** "Check for updates" and "Install updates automatically" are both on. */
        val enabled: Boolean,
        /** The newest release of this app, when it is newer than the installed one. */
        val release: Release?,
        val handled: Handled? = null,
        /** "Install unknown apps" is allowed for Media Keep. */
        val permitted: Boolean = true,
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
        val release = facts.release?.takeIf { it.apk != null } ?: return Step.Idle
        if (done(release, facts.handled, facts.permitted)) return Step.Idle
        if (facts.busy) return Step.Later
        return Step.Install(release, facts.silent)
    }

    /**
     * Each release is tried once, so nobody gets the same question every few hours. Except when the
     * permission came later: now it can go through without a question.
     */
    fun done(release: Release, handled: Handled?, permitted: Boolean): Boolean =
        handled?.tag == release.tag && (handled.permitted || !permitted)
}
