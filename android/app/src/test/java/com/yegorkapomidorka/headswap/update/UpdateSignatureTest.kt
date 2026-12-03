package com.yegorkapomidorka.headswap.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateSignatureTest {
    private val ours = setOf("aa11")

    @Test fun sameSignerInstalls() = assertTrue(Updater.signersMatch(ours, setOf("aa11")))

    @Test fun foreignSignerIsRejected() = assertFalse(Updater.signersMatch(ours, setOf("bb22")))

    @Test fun unsignedOrUnreadableArchiveIsRejected() = assertFalse(Updater.signersMatch(ours, emptySet()))

    @Test fun unreadableInstalledSignatureIsRejected() = assertFalse(Updater.signersMatch(emptySet(), setOf("aa11")))

    @Test fun rotatedKeyHistoryStillMatches() = assertTrue(Updater.signersMatch(setOf("old", "new"), setOf("new")))
}
