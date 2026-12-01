package com.example.sessiondeck

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.webkit.ProfileStore
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.dualweb.DualWebConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayInputStream
import java.util.Locale

/**
 * Permanent Application-scoped host FrameLayout for all 6 Party Deck WebViews.
 * Keeps every active WebView attached & `View.VISIBLE` at full `MATCH_PARENT` behind an opaque
 * dark backdrop (`elevation = 5f`) so Chromium never triggers `AwContents.onDetachedFromWindow()`.
 * When no slot is actively viewed (`viewedSlotIndex == null`, including when mounted behind
 * DualWebActivity, in Deck Grid, OLED Stealth, or PiP), `dispatchTouchEvent` returns `false` so
 * zero touches are ever intercepted.
 */
class TouchGatedDeckHost(context: Context) : FrameLayout(context) {
    @Volatile
    var isViewerInteractive: Boolean = false

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        if (!isViewerInteractive) return false
        return super.dispatchTouchEvent(ev)
    }
}

/**
 * Application-scoped singleton pool managing 6 isolated Multi-Profile Flyff Universe WebViews
 * (`slot_1`..`slot_6`), cooling governor, 3-stage auto thermal governor, and 1-second WebSocket
 * watchdog + render-process crash recovery.
 */
class SessionDeckPool(private val appContext: Context) {

    private val prefs = SessionDeckPrefs(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val webViews = mutableMapOf<Int, WebView>()
    private val multiProfileSupported: Boolean =
        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)

    private var staggerLaunchJob: Job? = null
    private var watchdogJob: Job? = null
    private var thermalPollJob: Job? = null

    val hostContainer: TouchGatedDeckHost = TouchGatedDeckHost(appContext).apply {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        setBackgroundColor(Color.parseColor("#0B0E14"))
    }

    private val backdropView: View = View(appContext).apply {
        setBackgroundColor(Color.parseColor("#0B0E14"))
        elevation = 5f
        isClickable = false
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private val _state: MutableStateFlow<SessionDeckState>
    val state: StateFlow<SessionDeckState>

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val rawTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
            if (rawTenths > 0) {
                evaluateThermalGovernor(rawTenths / 10f)
            }
        }
    }

    init {
        hostContainer.addView(
            backdropView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        val initialCooling = prefs.loadCoolingConfig()
        val initialThermal = ThermalGovernorState(
            autoGovernorEnabled = prefs.loadThermalAutoEnabled(),
            targetTempC = prefs.loadThermalTargetTemp(),
            stage3AutoShedEnabled = prefs.loadStage3AutoShed()
        )
        val initialSlots = (1..SessionDeckConstants.SLOT_COUNT).map { idx ->
            DeckSlotState(
                slotIndex = idx,
                label = prefs.loadSlotLabel(idx),
                desktopUa = prefs.loadSlotDesktopUa(idx)
            )
        }
        _state = MutableStateFlow(
            SessionDeckState(
                slots = initialSlots,
                cooling = initialCooling,
                effectiveCooling = initialCooling,
                thermal = initialThermal,
                multiProfileSupported = multiProfileSupported
            )
        )
        state = _state.asStateFlow()

        registerThermalReceiver()
        startWatchdogLoop()
        startThermalPollingLoop()
    }

    /**
     * Safely detaches [hostContainer] from any prior Activity's ViewGroup before attaching into
     * Compose `AndroidView(factory = ...)` so switching between `SessionDeckActivity` and
     * `DualWebActivity` (or Activity recreation) never crashes or drops logged-in sessions.
     */
    fun prepareHostForAttach(): TouchGatedDeckHost {
        (hostContainer.parent as? ViewGroup)?.removeView(hostContainer)
        return hostContainer
    }

    /**
     * Attaches [hostContainer] into [targetParent] if it is not already attached there, cleanly
     * detaching it from any previous Activity's wrapper container without calling `destroy()` or
     * triggering WebView teardown. Safe to invoke on every `ON_RESUME` across live Activities.
     */
    fun attachHostTo(targetParent: ViewGroup) {
        if (hostContainer.parent === targetParent) return
        (hostContainer.parent as? ViewGroup)?.removeView(hostContainer)
        targetParent.addView(
            hostContainer,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
    }

    fun setKeepAliveServiceRunning(running: Boolean) {
        _state.update { it.copy(keepAliveServiceRunning = running) }
    }

    fun clearStatusBanner() {
        _state.update { it.copy(lastStatusBanner = null) }
    }

    fun startAllStaggered() {
        staggerLaunchJob?.cancel()
        staggerLaunchJob = scope.launch {
            _state.update { it.copy(isStaggerLaunching = true, lastStatusBanner = "Launching party slots (550ms stagger)...") }
            for (slotIndex in 1..SessionDeckConstants.SLOT_COUNT) {
                val slot = _state.value.slots.firstOrNull { it.slotIndex == slotIndex }
                if (slot != null && !slot.isRunning) {
                    startSlot(slotIndex)
                    delay(SessionDeckConstants.STAGGER_LAUNCH_DELAY_MS)
                }
            }
            _state.update { it.copy(isStaggerLaunching = false, lastStatusBanner = "All 6 party slots active") }
        }
    }

    fun startSlot(slotIndex: Int, clearThermalPause: Boolean = true) {
        if (slotIndex !in 1..SessionDeckConstants.SLOT_COUNT) return
        mainHandler.post {
            if (webViews.containsKey(slotIndex)) {
                updateSlot(slotIndex) { it.copy(pausedByThermal = false) }
                applyCoolingToSlot(slotIndex, isWakeTransition = false)
                return@post
            }
            val slotState = _state.value.slots.firstOrNull { it.slotIndex == slotIndex } ?: return@post
            val effectiveCooling = _state.value.effectiveCooling
            val isViewed = _state.value.viewedSlotIndex == slotIndex

            val wv = createIsolatedSlotWebView(
                slotIndex = slotIndex,
                desktopUa = slotState.desktopUa,
                cooling = effectiveCooling,
                isBackground = !isViewed
            )
            webViews[slotIndex] = wv

            hostContainer.addView(
                wv,
                0,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            applyElevationAndInteractivity(slotIndex, wv, isViewed)

            if (clearThermalPause) {
                _state.update { st ->
                    st.copy(
                        thermal = st.thermal.copy(
                            pausedByThermalSlots = st.thermal.pausedByThermalSlots - slotIndex
                        )
                    )
                }
            }

            updateSlot(slotIndex) {
                it.copy(
                    status = SlotStatus.LOADING,
                    wsOpenCount = 0,
                    everConnected = false,
                    wsDisconnectedSinceMs = 0L,
                    pausedByThermal = false
                )
            }

            wv.loadUrl(DualWebConstants.FLYFF_UNIVERSE_URL)
            ensureKeepAliveServiceState()
        }
    }

    fun stopSlot(slotIndex: Int, pausedByThermal: Boolean = false) {
        if (slotIndex !in 1..SessionDeckConstants.SLOT_COUNT) return
        mainHandler.post {
            if (_state.value.viewedSlotIndex == slotIndex) {
                setViewedSlotInternal(null)
            }
            val wv = webViews.remove(slotIndex)
            if (wv != null) {
                flushSlotCookies(wv)
                (wv.parent as? ViewGroup)?.removeView(wv)
                wv.stopLoading()
                wv.destroy()
            }
            updateSlot(slotIndex) {
                it.copy(
                    status = if (pausedByThermal) SlotStatus.THERMAL_PAUSED else SlotStatus.STOPPED,
                    wsOpenCount = 0,
                    everConnected = false,
                    wsDisconnectedSinceMs = 0L,
                    pausedByThermal = pausedByThermal
                )
            }
            if (!pausedByThermal) {
                _state.update { st ->
                    st.copy(
                        thermal = st.thermal.copy(
                            pausedByThermalSlots = st.thermal.pausedByThermalSlots - slotIndex
                        )
                    )
                }
            }
            ensureKeepAliveServiceState()
        }
    }

    fun stopAllSlots() {
        staggerLaunchJob?.cancel()
        mainHandler.post {
            setViewedSlotInternal(null)
            for (slotIndex in 1..SessionDeckConstants.SLOT_COUNT) {
                val wv = webViews.remove(slotIndex)
                if (wv != null) {
                    flushSlotCookies(wv)
                    (wv.parent as? ViewGroup)?.removeView(wv)
                    wv.stopLoading()
                    wv.destroy()
                }
            }
            _state.update { st ->
                st.copy(
                    isStaggerLaunching = false,
                    viewedSlotIndex = null,
                    thermal = st.thermal.copy(pausedByThermalSlots = emptySet()),
                    slots = st.slots.map {
                        it.copy(
                            status = SlotStatus.STOPPED,
                            wsOpenCount = 0,
                            everConnected = false,
                            wsDisconnectedSinceMs = 0L,
                            pausedByThermal = false
                        )
                    },
                    lastStatusBanner = "Stopped all party slots"
                )
            }
            ensureKeepAliveServiceState()
        }
    }

    fun reloadSlot(slotIndex: Int) {
        mainHandler.post {
            val wv = webViews[slotIndex]
            if (wv == null) {
                startSlot(slotIndex)
                return@post
            }
            flushSlotCookies(wv)
            updateSlot(slotIndex) {
                it.copy(
                    status = SlotStatus.LOADING,
                    wsOpenCount = 0,
                    wsDisconnectedSinceMs = 0L,
                    lastReloadMs = System.currentTimeMillis()
                )
            }
            val url = wv.url?.takeIf { it.startsWith("http") } ?: DualWebConstants.FLYFF_UNIVERSE_URL
            wv.loadUrl(url)
        }
    }

    /**
     * Signs out & wipes cookies/storage ONLY for the selected slot's isolated profile (`slot_$index`)
     * without affecting the other 5 party slots or Dual Flyff Account 1 / Account 2.
     */
    fun clearSlotSession(slotIndex: Int) {
        if (slotIndex !in 1..SessionDeckConstants.SLOT_COUNT) return
        mainHandler.post {
            val wasRunning = webViews.containsKey(slotIndex)
            val wv = webViews[slotIndex]
            if (multiProfileSupported) {
                runCatching {
                    val profile = ProfileStore.getInstance().getProfile(SessionDeckConstants.profileNameForSlot(slotIndex))
                    profile?.cookieManager?.removeAllCookies {
                        runCatching { profile.cookieManager.flush() }
                    }
                    profile?.webStorage?.deleteAllData()
                }
            } else {
                runCatching {
                    CookieManager.getInstance().removeAllCookies(null)
                    CookieManager.getInstance().flush()
                    WebStorage.getInstance().deleteAllData()
                }
            }
            if (wv != null) {
                wv.clearCache(true)
                wv.clearHistory()
                wv.clearFormData()
                if (wasRunning) {
                    updateSlot(slotIndex) {
                        it.copy(
                            status = SlotStatus.LOADING,
                            wsOpenCount = 0,
                            everConnected = false,
                            wsDisconnectedSinceMs = 0L
                        )
                    }
                    wv.loadUrl(DualWebConstants.FLYFF_UNIVERSE_URL)
                }
            }
            _state.update { it.copy(lastStatusBanner = "Cleared session for Slot $slotIndex only") }
        }
    }

    fun toggleSlotDesktopUa(slotIndex: Int) {
        if (slotIndex !in 1..SessionDeckConstants.SLOT_COUNT) return
        val nextUa = !(_state.value.slots.firstOrNull { it.slotIndex == slotIndex }?.desktopUa ?: false)
        prefs.saveSlotDesktopUa(slotIndex, nextUa)
        updateSlot(slotIndex) { it.copy(desktopUa = nextUa) }
        mainHandler.post {
            val wv = webViews[slotIndex] ?: return@post
            wv.settings.userAgentString = if (nextUa) {
                SessionDeckConstants.DESKTOP_CHROME_UA
            } else {
                WebSettings.getDefaultUserAgent(appContext)
            }
            wv.reload()
        }
    }

    fun renameSlot(slotIndex: Int, newLabel: String) {
        if (slotIndex !in 1..SessionDeckConstants.SLOT_COUNT) return
        val cleaned = newLabel.trim().ifBlank { "Party $slotIndex" }
        prefs.saveSlotLabel(slotIndex, cleaned)
        updateSlot(slotIndex) { it.copy(label = cleaned) }
    }

    fun setViewedSlot(slotIndex: Int?) {
        mainHandler.post {
            if (slotIndex != null && !webViews.containsKey(slotIndex)) {
                startSlot(slotIndex)
            }
            setViewedSlotInternal(slotIndex)
        }
    }

    fun setStealthMode(active: Boolean) {
        mainHandler.post {
            if (active) {
                setViewedSlotInternal(null)
            }
            _state.update { it.copy(stealthModeActive = active) }
        }
    }

    fun selectCoolingPreset(preset: CoolingPreset) {
        val next = CoolingConfig.fromPreset(preset)
        prefs.saveCoolingConfig(next)
        val effective = ThermalGovernorCalculator.applyThermalOverride(next, _state.value.thermal.activeStage)
        _state.update { it.copy(cooling = next, effectiveCooling = effective) }
        mainHandler.post { applyCoolingToAllSlots() }
    }

    fun updateCoolingConfig(transform: (CoolingConfig) -> CoolingConfig) {
        val next = transform(_state.value.cooling)
        prefs.saveCoolingConfig(next)
        val effective = ThermalGovernorCalculator.applyThermalOverride(next, _state.value.thermal.activeStage)
        _state.update { it.copy(cooling = next, effectiveCooling = effective) }
        mainHandler.post { applyCoolingToAllSlots() }
    }

    fun updateThermalSettings(
        autoGovernorEnabled: Boolean = _state.value.thermal.autoGovernorEnabled,
        targetTempC: Float = _state.value.thermal.targetTempC,
        stage3AutoShedEnabled: Boolean = _state.value.thermal.stage3AutoShedEnabled
    ) {
        val clampedTemp = targetTempC.coerceIn(34.0f, 46.0f)
        prefs.saveThermalSettings(autoGovernorEnabled, clampedTemp, stage3AutoShedEnabled)
        _state.update { st ->
            st.copy(
                thermal = st.thermal.copy(
                    autoGovernorEnabled = autoGovernorEnabled,
                    targetTempC = clampedTemp,
                    stage3AutoShedEnabled = stage3AutoShedEnabled
                )
            )
        }
        evaluateThermalGovernor(_state.value.thermal.batteryTempC)
    }

    fun flushAllCookies() {
        mainHandler.post {
            webViews.values.forEach { flushSlotCookies(it) }
        }
    }

    fun pumpAllActiveSlots() {
        val pumpJs = SessionDeckGovernorJs.buildNativePumpScript()
        mainHandler.post {
            webViews.forEach { (_, wv) ->
                runCatching { wv.evaluateJavascript(pumpJs, null) }
            }
        }
    }

    private fun setViewedSlotInternal(slotIndex: Int?) {
        val previous = _state.value.viewedSlotIndex
        _state.update { it.copy(viewedSlotIndex = slotIndex) }
        hostContainer.isViewerInteractive = slotIndex != null

        backdropView.elevation = 5f
        webViews.forEach { (idx, wv) ->
            val isViewed = idx == slotIndex
            applyElevationAndInteractivity(idx, wv, isViewed)
            if (isViewed) {
                wv.bringToFront()
                applyCoolingToSlot(idx, isWakeTransition = (previous != idx))
            } else if (idx == previous) {
                applyCoolingToSlot(idx, isWakeTransition = false)
            }
        }
        if (slotIndex == null) {
            backdropView.bringToFront()
        }
    }

    private fun applyElevationAndInteractivity(slotIndex: Int, wv: WebView, isViewed: Boolean) {
        wv.visibility = View.VISIBLE
        if (isViewed) {
            wv.elevation = 10f
            wv.isClickable = true
            wv.isFocusable = true
            wv.isFocusableInTouchMode = true
            wv.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            wv.requestFocus()
        } else {
            wv.elevation = 0f
            wv.isClickable = false
            wv.isFocusable = false
            wv.isFocusableInTouchMode = false
            wv.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
    }

    private fun applyCoolingToAllSlots() {
        webViews.keys.forEach { idx ->
            applyCoolingToSlot(idx, isWakeTransition = false)
        }
    }

    private fun applyCoolingToSlot(slotIndex: Int, isWakeTransition: Boolean) {
        val wv = webViews[slotIndex] ?: return
        val effective = _state.value.effectiveCooling
        val isBackground = _state.value.viewedSlotIndex != slotIndex

        if (WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO)) {
            runCatching { WebViewCompat.setAudioMuted(wv, effective.muteAllAudio) }
        }
        val js = SessionDeckGovernorJs.buildUpdateConfigScript(
            slotId = slotIndex,
            config = effective,
            isBackground = isBackground,
            isWakeTransition = isWakeTransition
        )
        runCatching { wv.evaluateJavascript(js, null) }
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun createIsolatedSlotWebView(
        slotIndex: Int,
        desktopUa: Boolean,
        cooling: CoolingConfig,
        isBackground: Boolean
    ): WebView {
        // STRICT ORDERING RULE: Construct WebView(appContext), then immediately setProfile()
        // BEFORE reading webView.settings, touching CookieManager, or calling loadUrl().
        val wv = WebView(appContext)
        if (multiProfileSupported) {
            runCatching {
                WebViewCompat.setProfile(wv, SessionDeckConstants.profileNameForSlot(slotIndex))
            }
        }

        wv.visibility = View.VISIBLE
        wv.setBackgroundColor(Color.parseColor("#0B0E14"))
        wv.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        wv.setInitialScale(0)
        wv.overScrollMode = View.OVER_SCROLL_NEVER

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            wv.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        }

        val settings = wv.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        @Suppress("DEPRECATION")
        settings.databaseEnabled = true
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = false
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.userAgentString = if (desktopUa) {
            SessionDeckConstants.DESKTOP_CHROME_UA
        } else {
            WebSettings.getDefaultUserAgent(appContext)
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.OFF_SCREEN_PRERASTER)) {
            runCatching { WebSettingsCompat.setOffscreenPreRaster(settings, false) }
        }

        // Per-profile isolated CookieManager
        val cm = getSlotCookieManager(wv)
        runCatching {
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(wv, true)
        }

        if (WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO)) {
            runCatching { WebViewCompat.setAudioMuted(wv, cooling.muteAllAudio) }
        }

        // Document-Start JS Governor Injection (safe across login redirects)
        val initScript = SessionDeckGovernorJs.buildDocumentStartScript(slotIndex, cooling, isBackground)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            runCatching {
                WebViewCompat.addDocumentStartJavaScript(wv, initScript, setOf("*"))
            }
        }

        wv.addJavascriptInterface(SlotJsBridge(slotIndex), "__sdBridge")

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = false

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                if (_state.value.effectiveCooling.blockAudioDownloads) {
                    val path = request?.url?.path?.lowercase(Locale.US).orEmpty()
                    if (SessionDeckConstants.BLOCKED_AUDIO_EXTENSIONS.any { path.endsWith(it) }) {
                        return WebResourceResponse(
                            "text/plain",
                            "UTF-8",
                            204,
                            "No Content",
                            emptyMap(),
                            ByteArrayInputStream(ByteArray(0))
                        )
                    }
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                updateSlot(slotIndex) { it.copy(currentUrl = url ?: it.currentUrl) }
                if (view != null) {
                    val effective = _state.value.effectiveCooling
                    val bg = _state.value.viewedSlotIndex != slotIndex
                    val fallbackScript = SessionDeckGovernorJs.buildDocumentStartScript(slotIndex, effective, bg)
                    view.evaluateJavascript(fallbackScript, null)
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (view != null) {
                    flushSlotCookies(view)
                    val effective = _state.value.effectiveCooling
                    val bg = _state.value.viewedSlotIndex != slotIndex
                    val fallbackScript = SessionDeckGovernorJs.buildDocumentStartScript(slotIndex, effective, bg)
                    view.evaluateJavascript(fallbackScript, null)
                    applyCoolingToSlot(slotIndex, isWakeTransition = !bg)
                }
                updateSlot(slotIndex) {
                    it.copy(
                        status = if (it.status == SlotStatus.LOADING || it.status == SlotStatus.RECOVERING) SlotStatus.ACTIVE else it.status,
                        currentUrl = url ?: it.currentUrl,
                        pageTitle = view?.title.orEmpty()
                    )
                }
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                handleRenderProcessCrash(slotIndex)
                return true
            }
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView?, title: String?) {
                super.onReceivedTitle(view, title)
                updateSlot(slotIndex) { it.copy(pageTitle = title.orEmpty()) }
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                request?.grant(request.resources)
            }
        }

        return wv
    }

    private fun handleRenderProcessCrash(slotIndex: Int) {
        mainHandler.post {
            val crashed = webViews.remove(slotIndex)
            if (crashed != null) {
                (crashed.parent as? ViewGroup)?.removeView(crashed)
                runCatching { crashed.destroy() }
            }
            if (_state.value.viewedSlotIndex == slotIndex) {
                setViewedSlotInternal(null)
            }
            updateSlot(slotIndex) {
                it.copy(
                    status = SlotStatus.RECOVERING,
                    wsOpenCount = 0,
                    renderCrashCount = it.renderCrashCount + 1
                )
            }
            _state.update { it.copy(lastStatusBanner = "Slot $slotIndex renderer crashed — restarting in 1.5s") }
            mainHandler.postDelayed({
                val current = _state.value.slots.firstOrNull { it.slotIndex == slotIndex }
                if (current?.status == SlotStatus.RECOVERING) {
                    startSlot(slotIndex)
                }
            }, SessionDeckConstants.RENDER_CRASH_RESTART_DELAY_MS)
        }
    }

    private fun getSlotCookieManager(wv: WebView): CookieManager {
        if (multiProfileSupported) {
            runCatching {
                return WebViewCompat.getProfile(wv).cookieManager
            }
        }
        return CookieManager.getInstance()
    }

    private fun flushSlotCookies(wv: WebView) {
        runCatching { getSlotCookieManager(wv).flush() }
    }

    private fun ensureKeepAliveServiceState() {
        val st = _state.value
        val shouldRun = st.activeCount > 0 || st.thermal.pausedByThermalSlots.isNotEmpty()
        if (shouldRun && !st.keepAliveServiceRunning) {
            runCatching { SessionDeckKeepAliveService.start(appContext) }
        } else if (!shouldRun && st.keepAliveServiceRunning) {
            runCatching { SessionDeckKeepAliveService.stop(appContext) }
        }
    }

    private fun registerThermalReceiver() {
        runCatching {
            val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val sticky = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(batteryReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                appContext.registerReceiver(batteryReceiver, filter)
            }
            val rawTenths = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
            if (rawTenths > 0) {
                evaluateThermalGovernor(rawTenths / 10f)
            }
        }
    }

    private fun startThermalPollingLoop() {
        thermalPollJob?.cancel()
        thermalPollJob = scope.launch {
            while (isActive) {
                delay(5_000L)
                val sticky = runCatching {
                    appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                }.getOrNull()
                val rawTenths = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
                val temp = if (rawTenths > 0) rawTenths / 10f else _state.value.thermal.batteryTempC
                evaluateThermalGovernor(temp)
            }
        }
    }

    private fun evaluateThermalGovernor(batteryTempC: Float) {
        val osThermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                (appContext.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus
            }.getOrDefault(PowerManager.THERMAL_STATUS_NONE)
        } else {
            PowerManager.THERMAL_STATUS_NONE
        }

        val current = _state.value
        val th = current.thermal
        val nextStage = ThermalGovernorCalculator.computeNextStage(
            currentStage = th.activeStage,
            batteryTempC = batteryTempC,
            osThermalStatus = osThermal,
            targetTempC = th.targetTempC,
            autoEnabled = th.autoGovernorEnabled,
            stage3OptIn = th.stage3AutoShedEnabled
        )
        val nextEffective = ThermalGovernorCalculator.applyThermalOverride(current.cooling, nextStage)
        val stageChanged = nextStage != th.activeStage || nextEffective != current.effectiveCooling

        val now = System.currentTimeMillis()
        var pausedSlots = th.pausedByThermalSlots
        var lastShedMs = th.lastStage3ActionMs

        // Stage 3 (opt-in): pause Slot 6 then Slot 5 (max 1 every 30s)
        if (nextStage == 3 && th.stage3AutoShedEnabled && now - lastShedMs >= SessionDeckConstants.STAGE_3_SHED_INTERVAL_MS) {
            val candidate = listOf(6, 5).firstOrNull { idx ->
                webViews.containsKey(idx) && idx !in pausedSlots && current.viewedSlotIndex != idx
            }
            if (candidate != null) {
                pausedSlots = pausedSlots + candidate
                lastShedMs = now
                stopSlot(candidate, pausedByThermal = true)
            }
        }

        // Auto-resume Stage 3 paused slots once cooled to <= target + 1.0°C
        if (pausedSlots.isNotEmpty() && batteryTempC > 5f && batteryTempC <= th.targetTempC + SessionDeckConstants.THERMAL_HYSTERESIS_C) {
            if (now - lastShedMs >= SessionDeckConstants.STAGE_3_SHED_INTERVAL_MS) {
                val toResume = listOf(5, 6).firstOrNull { it in pausedSlots }
                if (toResume != null) {
                    pausedSlots = pausedSlots - toResume
                    lastShedMs = now
                    startSlot(toResume, clearThermalPause = true)
                }
            }
        }

        _state.update { st ->
            st.copy(
                effectiveCooling = nextEffective,
                thermal = st.thermal.copy(
                    batteryTempC = batteryTempC,
                    osThermalStatus = osThermal,
                    activeStage = nextStage,
                    pausedByThermalSlots = pausedSlots,
                    lastStage3ActionMs = lastShedMs
                )
            )
        }

        if (stageChanged) {
            mainHandler.post { applyCoolingToAllSlots() }
        }
    }

    private fun startWatchdogLoop() {
        watchdogJob?.cancel()
        watchdogJob = scope.launch {
            while (isActive) {
                delay(SessionDeckConstants.WATCHDOG_INTERVAL_MS)
                val now = System.currentTimeMillis()
                val snapshot = _state.value
                for (slot in snapshot.slots) {
                    if (slot.status != SlotStatus.ACTIVE) continue
                    if (!slot.everConnected) continue
                    if (slot.wsOpenCount > 0) continue
                    if (slot.wsDisconnectedSinceMs <= 0L) continue
                    val offlineFor = now - slot.wsDisconnectedSinceMs
                    val sinceReload = now - slot.lastReloadMs
                    if (offlineFor >= SessionDeckConstants.WATCHDOG_OFFLINE_THRESHOLD_MS &&
                        sinceReload >= SessionDeckConstants.WATCHDOG_RELOAD_COOLDOWN_MS
                    ) {
                        _state.update {
                            it.copy(lastStatusBanner = "Slot ${slot.slotIndex} WS dropped ≥12s — auto-reloading")
                        }
                        reloadSlot(slot.slotIndex)
                    }
                }
            }
        }
    }

    private fun updateSlot(slotIndex: Int, transform: (DeckSlotState) -> DeckSlotState) {
        _state.update { st ->
            st.copy(
                slots = st.slots.map { slot ->
                    if (slot.slotIndex == slotIndex) transform(slot) else slot
                }
            )
        }
    }

    private inner class SlotJsBridge(private val slotIndex: Int) {
        @JavascriptInterface
        fun onHeartbeat(reportedSlotId: Int, openCount: Int, everConnected: Boolean, lastMsgMs: Long) {
            val now = System.currentTimeMillis()
            val targetIdx = if (reportedSlotId in 1..SessionDeckConstants.SLOT_COUNT) reportedSlotId else slotIndex
            updateSlot(targetIdx) { slot ->
                val disconnectedSince = when {
                    openCount > 0 -> 0L
                    !everConnected -> 0L
                    slot.wsDisconnectedSinceMs > 0L -> slot.wsDisconnectedSinceMs
                    else -> now
                }
                slot.copy(
                    status = if (slot.status == SlotStatus.LOADING && openCount > 0) SlotStatus.ACTIVE else slot.status,
                    wsOpenCount = openCount.coerceAtLeast(0),
                    everConnected = slot.everConnected || everConnected,
                    wsDisconnectedSinceMs = disconnectedSince,
                    lastMessageMs = if (lastMsgMs > 0L) lastMsgMs else slot.lastMessageMs,
                    lastHeartbeatMs = now
                )
            }
        }
    }
}
