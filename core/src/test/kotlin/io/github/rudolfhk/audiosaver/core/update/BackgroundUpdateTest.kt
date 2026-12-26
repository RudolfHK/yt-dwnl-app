package io.github.rudolfhk.audiosaver.core.update

import io.github.rudolfhk.audiosaver.core.update.BackgroundUpdate.Facts
import io.github.rudolfhk.audiosaver.core.update.BackgroundUpdate.Handled
import io.github.rudolfhk.audiosaver.core.update.BackgroundUpdate.Step
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class BackgroundUpdateTest {

    private val apk = ApkAsset("MediaKeep-1.0.1.apk", "https://example.org/MediaKeep-1.0.1.apk", 5_000_000, "a".repeat(64))
    private val release = Release("v1.0.1", "Media Keep 1.0.1", "https://example.org/v1.0.1", Instant.EPOCH, apk)

    private fun next(facts: Facts) = BackgroundUpdate.next(facts)

    @Test fun `off stops the job, whatever else is true`() {
        assertEquals(Step.Stop, next(Facts(enabled = false, release = release)))
        assertEquals(Step.Stop, next(Facts(enabled = false, release = null, busy = true)))
    }

    @Test fun `nothing newer means nothing to do`() {
        assertEquals(Step.Idle, next(Facts(enabled = true, release = null)))
    }

    @Test fun `a release without an apk can't be installed`() {
        assertEquals(Step.Idle, next(Facts(enabled = true, release = release.copy(apk = null))))
    }

    @Test fun `Android 12 and newer install without asking`() {
        assertEquals(Step.Install(release, silent = true), next(Facts(enabled = true, release = release, silent = true)))
    }

    @Test fun `Android 10 and 11 get it ready and ask`() {
        assertEquals(Step.Install(release, silent = false), next(Facts(enabled = true, release = release, silent = false)))
    }

    @Test fun `a running download or an open screen waits`() {
        assertEquals(Step.Later, next(Facts(enabled = true, release = release, busy = true)))
        assertEquals(Step.Later, next(Facts(enabled = true, release = release, busy = true, silent = false)))
    }

    @Test fun `a release the job is done with isn't tried again`() {
        val handled = Handled("v1.0.1", permitted = true)
        assertEquals(Step.Idle, next(Facts(enabled = true, release = release, handled = handled)))
        val newer = release.copy(tag = "v1.0.2")
        assertEquals(Step.Install(newer, silent = true), next(Facts(enabled = true, release = newer, handled = handled)))
    }

    @Test fun `tried before the user allowed installs, it's tried again once they are allowed`() {
        val asked = Handled("v1.0.1", permitted = false)
        assertEquals(Step.Idle, next(Facts(enabled = true, release = release, handled = asked, permitted = false)), "not the same question every few hours")
        assertEquals(Step.Install(release, silent = true), next(Facts(enabled = true, release = release, handled = asked, permitted = true)))
        val tried = Handled("v1.0.1", permitted = true)
        assertEquals(Step.Idle, next(Facts(enabled = true, release = release, handled = tried, permitted = false)), "taking it back changes nothing")
    }

    @Test fun `busy doesn't matter when there's nothing to install`() {
        assertEquals(Step.Idle, next(Facts(enabled = true, release = null, busy = true)))
    }
}
