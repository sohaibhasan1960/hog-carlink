package com.yegorkapomidorka.headswap.aa

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 02 R9: инъекция видеосбоев стенда (разбор файла, каждый N-й кадр, IDR не теряется, переполнение очереди). */
class VideoFaultsTest {
    @After
    fun off() = VideoFaults.set(0, 0)

    @Test
    fun parseFile() {
        assertEquals(60 to 40, VideoFaults.parse("drop=60 delay=40"))
        assertEquals(60 to 0, VideoFaults.parse("drop=60\n"))
        assertEquals(0 to 2_000, VideoFaults.parse("delay=99999, junk x=1"))
        assertEquals(0 to 0, VideoFaults.parse(null))
        assertEquals(0 to 0, VideoFaults.parse(""))
    }

    @Test
    fun offByDefaultAndEveryNthNonIdrDropped() {
        assertFalse(VideoFaults.active)
        assertFalse(VideoFaults.dropFrame(false))
        VideoFaults.set(3, 0)
        assertTrue(VideoFaults.active)
        val got = (1..9).map { VideoFaults.dropFrame(false) }
        assertEquals(listOf(false, false, true, false, false, true, false, false, true), got)
        assertFalse(VideoFaults.dropFrame(true))
    }

    @Test
    fun injectedDropGatesFeedQueueUntilIdrLikeOverflow() {
        VideoFaults.set(2, 0)
        val q = FeedQueue(16, injectDrop = { VideoFaults.dropFrame(it) })
        fun p() = FeedItem.Frame(byteArrayOf(1), 0, false, 0)
        assertEquals(Offer.ACCEPTED, q.offerFrame(p()))
        assertEquals(Offer.DROPPED_FULL, q.offerFrame(p()))      // мост получит onNeedAaKeyFrame, как при переполнении
        assertEquals(Offer.DROPPED_GATED, q.offerFrame(p()))     // до IDR закрыто
        assertEquals(Offer.ACCEPTED, q.offerFrame(FeedItem.Frame(byteArrayOf(5), 0, true, 0)))
    }
}
