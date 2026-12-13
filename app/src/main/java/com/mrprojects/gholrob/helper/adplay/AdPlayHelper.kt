package com.mrprojects.witk.helper.adplay

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.mrprojects.gholrob.AppConfig
import com.mrprojects.gholrob.helper.getDeviceID
import ir.addata.adplay.AdplayConfig
import ir.addata.adplay.AdplaySdk
import ir.addata.adplay.ApiResult
import ir.addata.adplay.BannerPlaceType
import ir.addata.adplay.HostDataProviders
import ir.addata.adplay.creative.CreativeDownloader
import ir.addata.adplay.model.AdType
import ir.addata.adplay.model.CreativeShowType
import ir.addata.adplay.presentation.AdCreativeRenderer
import ir.addata.adplay.presentation.AdCreativeView
import ir.addata.adplay.presentation.AdPresentationResult
import ir.addata.adplay.presentation.AudioPrepareResult
import ir.addata.adplay.presentation.InterstitialAudioPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import timber.log.Timber
import java.net.URI

/**
 * Host-side wrapper around the Adplay SDK, bound to a single [ComponentActivity].
 *
 * Usage: call [start] once (e.g. in onCreate). The helper is lifecycle-aware and closes itself
 * in onDestroy. It is single-use: after [close] it cannot be started again; create a new instance.
 *
 * @param allowedClickHosts Host-side click destination policy:
 *  - null => any HTTPS destination is allowed (explicit decision; tighten it later)
 *  - set  => only these hosts (and their subdomains) are allowed, e.g. setOf("example.com").
 *            Provide hosts in lowercase.
 * The SDK itself also rejects non-HTTPS URLs, URLs with user info, and non-standard ports.
 *
 * Security note: an API token shipped in a client app can be extracted. Rely on server-side
 * authorization, scoping, rotation and rate limits. Never log the token.
 *
 * Privacy note: collectAdvertisingId and collectPublicIp are enabled below. Make sure the app's
 * privacy policy / store data-safety disclosures match these settings.
 */
class AdPlayHelper(
    private val activity: ComponentActivity,
    private val allowedClickHosts: Set<String>? = null,
) : DefaultLifecycleObserver {

    /** The SDK instance, or null if not started (e.g. missing token) or already closed. */
    var sdk: AdplaySdk? = null
        private set

    private var config: AdplayConfig? = null
    private var initJob: Job? = null
    private var audioPlayer: InterstitialAudioPlayer? = null
    private val views = mutableSetOf<AdCreativeView>()

    /** Completed when initialize() finishes (successfully or not) or the helper is closed. */
    private val ready = CompletableDeferred<Unit>()

    private var observing = false
    private var closed = false
    private var refreshing = false  // main-thread only

    /** Single click policy instance shared by all ad calls. */
    private val clickPolicy: (URI) -> Boolean = { approveClick(it) }

    // ---------------------------------------------------------------- start / close

    fun start() {
        if (sdk != null || closed) return  // prevent duplicate initialization
        observeLifecycle()

        val token = AppConfig.ADPLAY_KEY
        if (token.isBlank()) {
            Timber.e("ADPLAY_KEY is empty; ads disabled")
            return
        }

        val deviceId = getDeviceID()
        val cfg = AdplayConfig(
            apiToken = token,
            collectAdvertisingId = true,
            collectDeviceId = false,   // the host app supplies a stable device ID itself
            collectPublicIp = true,
        )
        val created = AdplaySdk(
            activity.applicationContext,
            cfg,
            HostDataProviders(deviceId = { deviceId }),
        )
        config = cfg
        sdk = created

        initJob = activity.lifecycleScope.launch {
            try {
                val result = created.initialize()
                if (result.initialized) {
                    Timber.d("AdPlay initialized; creatives=${result.creatives.size}")
                } else {
                    // Keep the app usable; cached creatives may still be available.
                    Timber.e("AdPlay initialization failed: ${result.error}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "AdPlay initialization threw")
            } finally {
                ready.complete(Unit)
            }
        }
    }

    /**
     * Explicit refresh via loadAds(). Returns true on a successful fetch (the list may be empty).
     * The host decides when to call this; do not wrap it in an extra retry loop.
     */
    suspend fun refreshAds(): Boolean {
        if (refreshing) return false
        val s = awaitSdk() ?: return false
        refreshing = true
        return try {
            when (val r = s.loadAds()) {
                is ApiResult.Success -> true
                is ApiResult.HttpError -> { Timber.w("AdPlay refresh failed: HTTP ${r.statusCode}"); false }
                is ApiResult.NetworkError -> { Timber.w("AdPlay refresh failed: network"); false }
                is ApiResult.DecodeError -> { Timber.w("AdPlay refresh failed: invalid response"); false }
            }
        } finally {
            refreshing = false
        }
    }

    fun close() {
        if (closed) return
        closed = true
        if (observing) {
            activity.lifecycle.removeObserver(this)
            observing = false
        }
        initJob?.cancel()
        initJob = null
        ready.complete(Unit)
        audioPlayer?.release()
        audioPlayer = null
        views.forEach { it.dispose() }
        views.clear()
        sdk?.close()
        sdk = null
        config = null
    }

    // ---------------------------------------------------------------- lifecycle

    override fun onStart(owner: LifecycleOwner) {
        views.forEach { it.onHostStarted() }
    }

    override fun onStop(owner: LifecycleOwner) {
        views.forEach { it.onHostStopped() }
        audioPlayer?.onHostStopped()
    }

    override fun onDestroy(owner: LifecycleOwner) = close()

    private fun observeLifecycle() {
        if (observing || closed) return
        observing = true
        activity.lifecycle.addObserver(this)
    }

    // ---------------------------------------------------------------- views

    /**
     * AdCreativeView only has a (Context) constructor, so it must be created in code (not XML).
     * If [container] is given, the view is added to it with match_parent.
     */
    fun createView(container: ViewGroup? = null): AdCreativeView {
        observeLifecycle()
        val view = AdCreativeView(activity)
        container?.addView(
            view,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        views += view
        if (activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            view.onHostStarted()
        }
        return view
    }

    fun releaseView(view: AdCreativeView) {
        if (views.remove(view)) view.dispose()
    }

    // ---------------------------------------------------------------- ad formats

    suspend fun showBanner(
        renderer: AdCreativeRenderer,   // AdCreativeView is also an AdCreativeRenderer
        slot: BannerPlaceType,
        showType: CreativeShowType = CreativeShowType.Permanent,
    ): AdPresentationResult {
        val s = awaitSdk() ?: return unavailable()
        return s.showBanner(renderer, slot, showType = showType, clickPolicy = clickPolicy)
    }

    suspend fun showSplash(
        renderer: AdCreativeRenderer,
        showType: CreativeShowType = CreativeShowType.Permanent,
    ): AdPresentationResult {
        val s = awaitSdk() ?: return unavailable()
        return s.showSplash(renderer, showType = showType)
    }

    suspend fun showPopup(renderer: AdCreativeRenderer, popupId: Int? = null): AdPresentationResult {
        val s = awaitSdk() ?: return unavailable()
        val id = popupId
            ?: s.activeCreatives.firstOrNull { it.adType == AdType.Popup }?.id
            ?: return AdPresentationResult.MissingCreative
        return s.showPopup(renderer, id, clickPolicy)
    }

    suspend fun showPopupButton(
        buttonRenderer: AdCreativeRenderer,
        popupRenderer: AdCreativeRenderer,
        showType: CreativeShowType = CreativeShowType.Permanent,
        scope: CoroutineScope = activity.lifecycleScope,
        onPopupResult: (AdPresentationResult) -> Unit = {},
    ): AdPresentationResult {
        val s = awaitSdk() ?: return unavailable()
        return s.showPopupButton(buttonRenderer, showType) { relatedPopupId ->
            scope.launch {
                onPopupResult(s.showRelatedPopup(popupRenderer, relatedPopupId, clickPolicy))
            }
        }
    }

    // ---------------------------------------------------------------- internals

    /** Waits for initialize() to finish; never call show APIs before that. */
    private suspend fun awaitSdk(): AdplaySdk? {
        if (sdk == null) return null
        ready.await()
        return sdk
    }

    private fun unavailable() = AdPresentationResult.LoadFailure("AdPlay SDK is not available")

    private fun approveClick(uri: URI): Boolean {
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase() ?: return false
        val allowed = allowedClickHosts ?: return true  // null = any HTTPS destination (explicit decision)
        return allowed.any { host == it || host.endsWith(".$it") }
    }
}