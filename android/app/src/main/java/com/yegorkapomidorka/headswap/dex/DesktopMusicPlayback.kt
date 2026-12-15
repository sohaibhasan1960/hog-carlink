// Ported from SadykovIV/headswap_desk (GPL-3.0), author Ildar Sadykov.
package com.yegorkapomidorka.headswap.dex

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.yegorkapomidorka.headswap.AppLog
import com.yegorkapomidorka.headswap.aa.BridgeHost

/** Main-process memory survives USB service grace. No track names, URIs or PCM are logged/saved. */
internal object DesktopMusicPlayback {
    private val main = Handler(Looper.getMainLooper())
    private var context: Context? = null
    private val link = DesktopMusicUsbLink(BridgeHost.GRACE_MS)
    private var ready: (() -> Boolean)? = null
    private var audioReady: (() -> Boolean)? = null
    private var watched: MediaController? = null
    /** HOG (ADR 0085): the pending resume was created by a wireless close (cancelOwned may drop it). */
    private var pendingWireless = false
    private var callback: MediaController.Callback? = null
    private var mediaManager: MediaSessionManager? = null
    private var sessionsListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var selectedListener: MediaSessionManager.OnMediaKeyEventSessionChangedListener? = null
    private val policy = DesktopMusicResumePolicy { reason ->
        AppLog.i("DESKTOP MUSIC: resume cancelled ($reason)", false)
    }
    private val tick = object : Runnable {
        override fun run() {
            val app = context ?: return
            if (!allowed(app)) { clear("access ended"); return }
            val systemReady = receivingVideo()
            if (systemReady) link.markReady()
            if (policy.hasPending) checkPending(systemReady && runCatching { audioReady?.invoke() == true }.getOrDefault(false))
            scheduleNext()
        }
    }

    /** [supported]: USB (pause on physical detach) or, HOG ADR 0085, Wi-Fi (pause when the wireless session closes). */
    fun attach(context: Context, serviceOwner: Any, owner: Any, supported: Boolean,
        ready: () -> Boolean, audioReady: () -> Boolean) = onMain {
        if (!supported || !allowed(context)) { clear("unsupported link"); return@onMain }
        this.context = context.applicationContext
        link.attach(serviceOwner, owner, SystemClock.elapsedRealtime())
        this.ready = ready
        this.audioReady = audioReady
        main.removeCallbacks(tick)
        tick.run()
    }

    /** An old session cannot retire a replacement session. Physical detach may be reported later. */
    fun linkClosed(owner: Any) = onMain {
        if (!link.close(owner, SystemClock.elapsedRealtime())) return@onMain
        ready = null
        audioReady = null
        scheduleNext()
    }

    fun physicalDetach(serviceOwner: Any) = onMain { pauseOnLoss(serviceOwner, wireless = false) }

    /**
     * HOG (ADR 0085): the wireless session closed (car switched off, or a drop mid-trip). Capture is released at once and
     * the car's player would go on in the phone speaker. Same pause and resume-when-desktop-is-back as a USB detach;
     * the service cancels the resume when the car leaves ([cancel]). Call before the audio capture is detached.
     * Our own Quran session is handled by the service itself, so it is left out here.
     */
    fun linkLost(serviceOwner: Any) = onMain { pauseOnLoss(serviceOwner, wireless = true) }

    private fun pauseOnLoss(serviceOwner: Any, wireless: Boolean) {
        val app = context ?: return
        val event = if (wireless) "wireless session close" else "physical USB detach"
        pauseOnLossChecked(app, serviceOwner, wireless, event)
    }

    /** Wi-Fi only: the safe single-session path did not apply - pause every other app that plays, without a resume. */
    private fun pauseAllWithoutResume(players: List<MediaController>, why: String) {
        if (players.isEmpty()) return
        for (c in players) runCatching { c.transportControls.pause() }
        AppLog.i("DESKTOP MUSIC: wireless session close - paused ${players.size} without resume ($why): ${players.joinToString { it.packageName }}", false)
    }

    private fun pauseOnLossChecked(app: Context, serviceOwner: Any, wireless: Boolean, event: String) {
        // A failed retry may replace the working session before USB reports physical detach.
        // Consume the service's proof before any Binder call so the old link cannot resume or pause twice.
        if (link.serviceOwner !== serviceOwner || !allowed(app)) return
        // The selected media-key session API is Android 13+, like the whole delegated access.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (receivingVideo()) link.markReady() // The first frame may arrive between readiness polls.
        fun skip(why: String) {
            AppLog.i("DESKTOP MUSIC: no pause on $event ($why)", false)
            // HOG (ADR 0085): по воздуху без паузы плеер звучит из динамика телефона - ставим на паузу всё чужое, без продолжения
            if (wireless) runCatching {
                if (app.checkSelfPermission(android.Manifest.permission.MEDIA_CONTENT_CONTROL) != PackageManager.PERMISSION_GRANTED) return@runCatching
                pauseAllWithoutResume(app.getSystemService(MediaSessionManager::class.java).getActiveSessions(null).filter {
                    it.playbackState?.state == PlaybackState.STATE_PLAYING && it.packageName != app.packageName }, why)
            }
        }
        if (!link.consumePhysicalDetach(serviceOwner, SystemClock.elapsedRealtime())) { skip("desktop was not ready"); return }
        if (policy.hasPending) { skip("resume already pending"); return }
        try {
            if (app.checkSelfPermission(android.Manifest.permission.MEDIA_CONTENT_CONTROL) != PackageManager.PERMISSION_GRANTED) {
                skip("no MEDIA_CONTENT_CONTROL"); return
            }
            val manager = app.getSystemService(MediaSessionManager::class.java)
            val selected = manager.mediaKeyEventSession ?: run { skip("no media-key session"); return }
            val active = manager.getActiveSessions(null)
            val playing = active.filter { it.playbackState?.state == PlaybackState.STATE_PLAYING &&
                (!wireless || it.packageName != app.packageName) }
            val target = playing.singleOrNull()?.takeIf { it.sessionToken == selected } ?: run {
                val why = "playing=${playing.size}: ${playing.joinToString { it.packageName }}, selected=${manager.mediaKeyEventSessionPackageName}"
                if (wireless) pauseAllWithoutResume(playing, why) else skip(why)
                return
            }
            val info = target.playbackInfo
            if (info.playbackType != MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL ||
                info.audioAttributes.usage != AudioAttributes.USAGE_MEDIA) {
                val why = "${target.packageName}: type=${info.playbackType} usage=${info.audioAttributes.usage}"
                if (wireless) pauseAllWithoutResume(playing, why) else skip(why)
                return
            }
            val before = snapshot(target) ?: run { skip("no playback state"); return }
            releaseObserver()
            if (!policy.pause(before, SystemClock.elapsedRealtime())) { skip("policy refused"); return }
            if (!policy.hasPending) {
                target.transportControls.pause()
                AppLog.i("DESKTOP MUSIC: paused current session; item cannot be safely resumed", false)
                return
            }
            pendingWireless = wireless
            watched = target
            val listener = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    if (watched !== target || !policy.hasPending) return
                    checkPending(false, playbackCallback = true, event = state)
                }
                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    if (watched === target && policy.hasPending) checkPending(false)
                }
                override fun onSessionDestroyed() {
                    if (watched === target) cancelPending("session destroyed")
                }
            }
            callback = listener
            target.registerCallback(listener, main)
            mediaManager = manager
            sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener {
                if (watched === target && policy.hasPending) checkPending(false)
            }.also { manager.addOnActiveSessionsChangedListener(it, null, main) }
            selectedListener = MediaSessionManager.OnMediaKeyEventSessionChangedListener { _, token ->
                if (watched === target && policy.hasPending && !runCatching {
                    policy.acceptsSelectionEvent(token) { manager.mediaKeyEventSession }
                }.getOrDefault(false)) cancelPending("selected player changed")
            }.also { manager.addOnMediaKeyEventSessionChangedListener(app.mainExecutor, it) }
            target.transportControls.pause()
            AppLog.i("DESKTOP MUSIC: paused current session on $event", false)
            main.removeCallbacks(tick)
            tick.run()
        } catch (_: Exception) { cancelPending("pause unavailable") }
    }

    fun serviceDestroyed(serviceOwner: Any, physicallyDetached: Boolean) = onMain {
        if (link.serviceOwner !== serviceOwner) return@onMain
        link.owner?.let(::linkClosed)
        // Only physicalDetach() can create this intention. A failed reconnect may end its own
        // service before any new frames arrive; that lifecycle event is not a player decision.
        if (policy.hasPending) {
            link.clear()
            AppLog.i("DESKTOP MUSIC: retaining paused session after USB service ended", false)
            scheduleNext()
        } else if (physicallyDetached) link.clear() else clear("USB service ended")
    }

    /** HOG (ADR 0085): cancel only this service's state; a stale call from an ended service must not clear a newer one. */
    fun cancelOwned(serviceOwner: Any, reason: String) = onMain {
        val current = link.serviceOwner
        if (current != null && current !== serviceOwner) return@onMain
        if (policy.hasPending && !pendingWireless) return@onMain   // a USB resume waits for the cable, not for the car's BT
        clear(reason)
    }

    /** Also called when Stop is pressed after the foreground service has already left its grace. */
    fun cancel(reason: String) = onMain { clear(reason) }

    private fun checkPending(systemReady: Boolean, playbackCallback: Boolean = false, event: PlaybackState? = null) {
        val app = context ?: return
        val target = watched ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        try {
            if (app.checkSelfPermission(android.Manifest.permission.MEDIA_CONTENT_CONTROL) != PackageManager.PERMISSION_GRANTED) {
                cancelPending("media control permission lost"); return
            }
            val manager = app.getSystemService(MediaSessionManager::class.java)
            val selected = manager.mediaKeyEventSession
            val active = manager.getActiveSessions(null)
            val current = active.firstOrNull { it.sessionToken == target.sessionToken }
            val otherPlaying = active.any { it.sessionToken != target.sessionToken && it.playbackState?.state == PlaybackState.STATE_PLAYING }
            val value = current?.let { snapshot(it, if (playbackCallback) event else it.playbackState) }
            val hadAcknowledgement = policy.acknowledged
            val resume = policy.takeResume(systemReady, value, selected, otherPlaying, SystemClock.elapsedRealtime())
            if (!hadAcknowledgement && policy.acknowledged)
                AppLog.i("DESKTOP MUSIC: player acknowledged PAUSE; waiting for USB desktop and audio", false)
            if (resume == target.sessionToken) {
                releaseObserver()
                runCatching { target.transportControls.play() }
                    .onSuccess { AppLog.i("DESKTOP MUSIC: sent PLAY to the paused session after USB desktop became ready", false) }
                    .onFailure { AppLog.i("DESKTOP MUSIC: player rejected PLAY (${it.javaClass.simpleName})", false) }
            } else if (!policy.hasPending) releaseObserver()
            scheduleNext()
        } catch (_: Exception) { cancelPending("media session changed or access lost") }
    }

    private fun scheduleNext() {
        main.removeCallbacks(tick)
        val delay = if (link.owner != null && !link.physicallyDetached && (!link.sawReady || policy.hasPending)) 250L
            else policy.nextDeadlineDelay(SystemClock.elapsedRealtime())
        if (delay != null) main.postDelayed(tick, delay)
    }

    private fun receivingVideo(): Boolean = !link.physicallyDetached && link.owner != null &&
        runCatching { ready?.invoke() == true }.getOrDefault(false)

    private fun snapshot(controller: MediaController, state: PlaybackState? = controller.playbackState): DesktopMusicResumePolicy.Playback? {
        state ?: return null
        val metadata = controller.metadata
        val item = metadata?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)?.takeIf { it.isNotEmpty() }
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_MEDIA_URI)?.takeIf { it.isNotEmpty() }
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)?.takeIf { it.isNotEmpty() }?.let {
                listOf(it, metadata.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(),
                    metadata.getLong(MediaMetadata.METADATA_KEY_DURATION).toString()).joinToString("\u0000")
            } ?: state.activeQueueItemId.takeIf { it != MediaSession.QueueItem.UNKNOWN_ID.toLong() }?.let { "queue:$it" }
        return DesktopMusicResumePolicy.Playback(controller.sessionToken, item, when (state.state) {
            PlaybackState.STATE_PLAYING -> DesktopMusicResumePolicy.State.PLAYING
            PlaybackState.STATE_PAUSED -> DesktopMusicResumePolicy.State.PAUSED
            else -> DesktopMusicResumePolicy.State.OTHER
        }, state.position)
    }

    private fun allowed(context: Context): Boolean = DelegatedDesktopAccess.isReady(context)
    private fun releaseObserver() {
        val old = watched; val listener = callback
        watched = null; callback = null
        if (old != null && listener != null) runCatching { old.unregisterCallback(listener) }
        val manager = mediaManager
        sessionsListener?.let { runCatching { manager?.removeOnActiveSessionsChangedListener(it) } }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            selectedListener?.let { runCatching { manager?.removeOnMediaKeyEventSessionChangedListener(it) } }
        }
        mediaManager = null; sessionsListener = null; selectedListener = null
    }
    private fun cancelPending(reason: String) {
        if (policy.hasPending) AppLog.i("DESKTOP MUSIC: resume cancelled ($reason)", false)
        policy.cancel()
        releaseObserver()
        scheduleNext()
    }
    private fun clear(reason: String) {
        main.removeCallbacks(tick)
        cancelPending(reason)
        link.clear(); ready = null; audioReady = null; context = null
        main.removeCallbacks(tick)
    }
    private fun onMain(action: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) action() else main.post(action)
    }
}
