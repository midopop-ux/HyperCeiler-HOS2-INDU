/*
 * This file is part of HyperCeiler.
 *
 * HyperCeiler is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Affero General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Affero General Public License for more details.
 *
 * You should have received a copy of the GNU Affero General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * Copyright (C) 2023-2026 HyperCeiler Contributions
 */
package com.sevtinge.hyperceiler.libhook.rules.home.gesture.edge

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Region
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.sevtinge.hyperceiler.common.log.XposedLog
import com.sevtinge.hyperceiler.common.utils.PrefsBridge
import com.sevtinge.hyperceiler.libhook.base.BaseHook
import com.sevtinge.hyperceiler.libhook.rules.home.gesture.edge.GestureEngine.GestureEvent
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Native 3-direction edge swipe gesture host inside HyperOS / POCO Launcher's `GestureStubView`
 * (`GestureStubLeft` / `GestureStubRight`).
 */
object EdgeSwipeGestures : BaseHook() {

    private const val HOOK_TAG = "EdgeSwipeGestures"
    private const val CLS_GESTURE_STUB_VIEW = "com.miui.home.recents.GestureStubView"
    private const val CLS_TOUCH_PROCESSOR = "com.miui.home.recents.GesturesBackTouchProcessor"
    private const val CLS_REDIRECTION_HELPER = "com.miui.home.recents.RedirectionHelper"

    private const val SWIPE_STATUS_BREAK = 1
    private const val SWIPE_STATUS_NONE = 4

    private val gestureEngine = GestureEngine()
    private val bootstrapped = AtomicBoolean(false)

    @Volatile private var currentConfig = EdgeConfig()
    @Volatile private var appContextRef: Context? = null
    @Volatile private var launcherClassLoader: ClassLoader? = null
    @Volatile private var stubLooper: Looper? = null
    @Volatile private var stubHandler: Handler? = null
    @Volatile private var windowManager: WindowManager? = null
    @Volatile private var indicatorView: EdgeGestureIndicatorView? = null
    @Volatile private var handlePreviewView: EdgeHandlePreviewView? = null
    @Volatile private var leftStubRef: WeakReference<View>? = null
    @Volatile private var rightStubRef: WeakReference<View>? = null
    @Volatile private var redirectionHelperClass: Class<*>? = null
    @Volatile private var navObserver: ContentObserver? = null
    @Volatile private var prefListener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    // Touch stream state accessed strictly on stubLooper.
    private var handlingCurrentStream = false
    private var hapticFiredInStream = false
    private var longHapticFiredInStream = false
    private var savedDownEvent: MotionEvent? = null

    override fun init() {
        val stubClass = findClassIfExists(CLS_GESTURE_STUB_VIEW)
        val processorClass = findClassIfExists(CLS_TOUCH_PROCESSOR)
        if (stubClass == null || processorClass == null) {
            XposedLog.w(HOOK_TAG, packageName, "GestureStubView or GesturesBackTouchProcessor not found; skipping")
            return
        }
        launcherClassLoader = stubClass.classLoader
        redirectionHelperClass = findClassIfExists(CLS_REDIRECTION_HELPER)
        currentConfig = runCatching { EdgeConfig.fromPrefsBridge() }.getOrElse { EdgeConfig() }

        BaseHook.registerHotReloadCleanup { cleanupOnHotReload() }

        chainAllMethods(stubClass, "onAttachedToWindow", XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            runCatching {
                val view = chain.thisObject as? View ?: return@runCatching
                trackStubView(view)
                bootstrapOnce(view)
                if (!SystemGestureGuard.isSystemGestureNavEnabled(view.context)) return@runCatching
                val cfg = refreshConfig()
                refreshStubLayoutAndRegion(view, cfg)
            }.onFailure { t ->
                XposedLog.w(HOOK_TAG, packageName, "onAttachedToWindow hook failed", t)
            }
            result
        })

        chainAllMethods(stubClass, "getGestureStubWindowParam", XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            runCatching {
                val stubView = chain.thisObject as? View ?: return@runCatching
                if (!SystemGestureGuard.isSystemGestureNavEnabled(stubView.context)) return@runCatching
                val lp = result as? WindowManager.LayoutParams ?: return@runCatching
                val side = resolveSide(stubView) ?: return@runCatching
                val config = refreshConfig()
                val dm = stubView.resources.displayMetrics
                val isLandscape =
                    stubView.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                val nativeWidth = readIntFieldOrDefault(stubView, "mGestureStubSize", lp.width)
                lp.width = StubRegionCalculator.computeDesiredWindowWidthPx(
                    nativeStubWidthPx = nativeWidth,
                    handle = config.handleFor(side),
                    masterEnabled = config.masterEnabled,
                    isLandscape = isLandscape,
                    disableInLandscape = config.disableInLandscape,
                    density = dm.density,
                )
            }.onFailure { t ->
                XposedLog.w(HOOK_TAG, packageName, "getGestureStubWindowParam hook failed", t)
            }
            result
        })

        chainAllMethods(stubClass, "updateTouchRegion", XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            runCatching {
                val stubView = chain.thisObject as? View ?: return@runCatching
                if (!SystemGestureGuard.isSystemGestureNavEnabled(stubView.context)) return@runCatching
                val insetsInfo = chain.args.getOrNull(0) ?: return@runCatching
                val side = resolveSide(stubView) ?: return@runCatching
                val lastRegion = runCatching {
                    getObjectField(stubView, "mLastTouchableRegion") as? Region
                }.getOrNull()
                val natBounds = lastRegion?.bounds
                val nativeWidth = readIntFieldOrDefault(stubView, "mGestureStubSize", stubView.width)
                val res = stubView.resources
                val dm = res.displayMetrics
                val (_, screenH) = currentScreenSize(stubView)
                val natTop = natBounds?.top ?: 0
                val natBottom = natBounds?.bottom?.takeIf { it > natTop } ?: screenH
                val isLandscape = res.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                val config = currentConfig
                val rects = StubRegionCalculator.computeTouchableRects(
                    side = side,
                    windowLeft = stubView.left,
                    windowWidth = stubView.width,
                    screenHeight = screenH,
                    nativeStubWidthPx = nativeWidth,
                    nativeTop = natTop,
                    nativeBottom = natBottom,
                    handle = config.handleFor(side),
                    masterEnabled = config.masterEnabled,
                    isLandscape = isLandscape,
                    disableInLandscape = config.disableInLandscape,
                    density = dm.density,
                )
                val customRegion = Region()
                for (r in rects) {
                    customRegion.op(r.left, r.top, r.right, r.bottom, Region.Op.UNION)
                }
                callMethod(insetsInfo, "setTouchableInsets", 3)
                callMethod(insetsInfo, "setTouchableRegion", customRegion)
            }.onFailure { t ->
                XposedLog.w(HOOK_TAG, packageName, "updateTouchRegion hook failed", t)
            }
            result
        })

        runCatching {
            val notesCls = findClassIfExists("com.miui.launcher.utils.NotesGestureCompat")
            if (notesCls != null) {
                chainAllMethods(notesCls, "supportsGestureHeightExpansion", XposedInterface.Hooker { false })
            }
        }

        chainAllMethods(stubClass, "shouldRedirectEvent", XposedInterface.Hooker { chain ->
            val event = chain.args.getOrNull(0) as? MotionEvent
            val view = chain.thisObject as? View
            if (event != null &&
                event.actionMasked == MotionEvent.ACTION_DOWN &&
                view != null &&
                SystemGestureGuard.isSystemGestureNavEnabled(view.context) &&
                !isYInAllowedEdgeZone(view, event.rawY, currentConfig)
            ) {
                return@Hooker java.lang.Boolean.TRUE
            }
            chain.proceed()
        })

        chainAllMethods(stubClass, "onTouchEvent", XposedInterface.Hooker { chain ->
            val event = chain.args.getOrNull(0) as? MotionEvent
            val view = chain.thisObject as? View
            if (event != null &&
                event.actionMasked == MotionEvent.ACTION_DOWN &&
                view != null &&
                SystemGestureGuard.isSystemGestureNavEnabled(view.context) &&
                !isYInAllowedEdgeZone(view, event.rawY, currentConfig)
            ) {
                runCatching { callMethod(view, "redirectEvent", event) }
                return@Hooker java.lang.Boolean.TRUE
            }
            chain.proceed()
        })

        chainAllMethods(processorClass, "processPointerEvent", XposedInterface.Hooker { chain ->
            var skipOriginal = false
            runCatching {
                val event = chain.args.getOrNull(0) as? MotionEvent ?: return@runCatching
                val stubView = chain.args.getOrNull(1) as? View ?: return@runCatching
                if (!SystemGestureGuard.isSystemGestureNavEnabled(stubView.context)) {
                    handlingCurrentStream = false
                    hapticFiredInStream = false
                    longHapticFiredInStream = false
                    gestureEngine.reset()
                    recycleSavedDown()
                    return@runCatching
                }
                val processor = chain.thisObject ?: return@runCatching
                val action = event.actionMasked
                val (screenW, screenH) = currentScreenSize(stubView)
                val res = stubView.resources
                val density = res.displayMetrics.density
                val isLandscape = res.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

                if (action == MotionEvent.ACTION_DOWN) {
                    recycleSavedDown()
                    hapticFiredInStream = false
                    longHapticFiredInStream = false
                    val config = refreshConfig()
                    val side = resolveSide(stubView)
                    if (!shouldHandleEdgeSwipe(
                            side = side,
                            rawX = event.rawX,
                            rawY = event.rawY,
                            screenWidthPx = screenW,
                            screenHeightPx = screenH,
                            density = density,
                            isLandscape = isLandscape,
                            config = config,
                        )
                    ) {
                        handlingCurrentStream = false
                        hapticFiredInStream = false
                        longHapticFiredInStream = false
                        gestureEngine.reset()
                        val sideActive = side != null && StubRegionCalculator.isEdgeActiveOnSide(
                            handle = config.handleFor(side),
                            masterEnabled = config.masterEnabled,
                            isLandscape = isLandscape,
                            disableInLandscape = config.disableInLandscape,
                        )
                        if (sideActive || !isYInAllowedEdgeZone(stubView, event.rawY, config)) {
                            requestRedirect(event)
                            setIntField(processor, "mSwipeStatus", SWIPE_STATUS_BREAK)
                            setIntField(processor, "mDragDirection", -1)
                            skipOriginal = true
                        }
                        return@runCatching
                    }

                    handlingCurrentStream = true
                    hapticFiredInStream = false
                    longHapticFiredInStream = false
                    savedDownEvent = MotionEvent.obtain(event)
                    setIntField(processor, "mSwipeStatus", SWIPE_STATUS_BREAK)
                    setIntField(processor, "mDragDirection", -1)
                    skipOriginal = true

                    gestureEngine.onMotionEvent(
                        actionMasked = action,
                        pointerCount = event.pointerCount,
                        x = event.rawX,
                        y = event.rawY,
                        screenWidthPx = screenW,
                        screenHeightPx = screenH,
                        density = density,
                        isLandscape = isLandscape,
                        config = config,
                        downTimeMs = event.downTime,
                        eventTimeMs = event.eventTime,
                    )
                    return@runCatching
                }

                if (!handlingCurrentStream) return@runCatching

                val config = currentConfig
                skipOriginal = true
                when (action) {
                    MotionEvent.ACTION_MOVE -> {
                        val result = gestureEngine.onMotionEvent(
                            actionMasked = action,
                            pointerCount = event.pointerCount,
                            x = event.rawX,
                            y = event.rawY,
                            screenWidthPx = screenW,
                            screenHeightPx = screenH,
                            density = density,
                            isLandscape = isLandscape,
                            config = config,
                            downTimeMs = event.downTime,
                            eventTimeMs = event.eventTime,
                        )
                        if (!gestureEngine.isTrackingOrActive()) {
                            requestRedirect(savedDownEvent)
                            handlingCurrentStream = false
                            hapticFiredInStream = false
                            longHapticFiredInStream = false
                            recycleSavedDown()
                            setIntField(processor, "mSwipeStatus", SWIPE_STATUS_NONE)
                            setIntField(processor, "mDragDirection", -1)
                            runOnStubThread { indicatorView?.dismiss() }
                            return@runCatching
                        }
                        when (result) {
                            is GestureEvent.PilferAndStart -> {
                                val triggerPx = screenW * (config.triggerDistancePercent / 100f)
                                runOnStubThread {
                                    indicatorView?.updateGesture(
                                        side = result.side,
                                        downY = result.downY,
                                        direction = result.direction,
                                        action = result.action,
                                        effectiveOffsetPx = result.effectiveOffsetPx,
                                        armed = false,
                                        showBadge = config.showActionBadge,
                                        appPackage = result.appPackage,
                                        triggerDistancePx = triggerPx,
                                    )
                                }
                            }
                            is GestureEvent.Update -> {
                                val appCtx = appContextRef ?: stubView.context.applicationContext ?: stubView.context
                                if (result.justEnteredLong && config.hapticEnabled && !longHapticFiredInStream) {
                                    longHapticFiredInStream = true
                                    hapticFiredInStream = true
                                    runOnStubThread {
                                        SystemHapticFeedback.performGestureHandUp(appCtx, launcherClassLoader)
                                    }
                                } else if (result.justArmed && config.hapticEnabled && !hapticFiredInStream) {
                                    hapticFiredInStream = true
                                    runOnStubThread {
                                        SystemHapticFeedback.performGestureReady(appCtx, stubView, launcherClassLoader)
                                    }
                                }
                                val longActive = result.swipeLength == SwipeLength.LONG
                                val triggerPx = screenW * (config.triggerDistancePercent / 100f)
                                runOnStubThread {
                                    indicatorView?.updateGesture(
                                        side = result.side,
                                        downY = result.downY,
                                        direction = result.direction,
                                        action = result.action,
                                        effectiveOffsetPx = result.effectiveOffsetPx,
                                        armed = result.armed,
                                        showBadge = config.showActionBadge,
                                        appPackage = result.appPackage,
                                        isLongSwipe = longActive,
                                        triggerDistancePx = triggerPx,
                                    )
                                }
                            }
                            GestureEvent.Cancel -> runOnStubThread { indicatorView?.dismiss() }
                            GestureEvent.None, is GestureEvent.Commit -> Unit
                        }
                    }

                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val alreadyFiredHaptic = hapticFiredInStream
                        handlingCurrentStream = false
                        hapticFiredInStream = false
                        longHapticFiredInStream = false
                        recycleSavedDown()
                        setIntField(processor, "mSwipeStatus", SWIPE_STATUS_NONE)
                        setIntField(processor, "mDragDirection", -1)

                        val result = gestureEngine.onMotionEvent(
                            actionMasked = action,
                            pointerCount = event.pointerCount,
                            x = event.rawX,
                            y = event.rawY,
                            screenWidthPx = screenW,
                            screenHeightPx = screenH,
                            density = density,
                            isLandscape = isLandscape,
                            config = config,
                            downTimeMs = event.downTime,
                            eventTimeMs = event.eventTime,
                        )
                        runOnStubThread { indicatorView?.dismiss() }
                        if (result is GestureEvent.Commit) {
                            if (config.hapticEnabled && !alreadyFiredHaptic) {
                                val appCtx = appContextRef ?: stubView.context.applicationContext ?: stubView.context
                                runOnStubThread {
                                    SystemHapticFeedback.performGestureHandUp(appCtx, launcherClassLoader)
                                }
                            }
                            executeAction(stubView, result.action, result.appPackage)
                        }
                    }
                }
            }.onFailure { t ->
                handlingCurrentStream = false
                hapticFiredInStream = false
                longHapticFiredInStream = false
                gestureEngine.reset()
                recycleSavedDown()
                XposedLog.w(HOOK_TAG, packageName, "processPointerEvent hook failed", t)
            }
            if (skipOriginal) null else chain.proceed()
        })

        XposedLog.d(HOOK_TAG, packageName, "Initialized EdgeSwipeGestures hook")
    }

    private fun refreshConfig(): EdgeConfig {
        val cfg = runCatching { EdgeConfig.fromPrefsBridge() }.getOrElse { currentConfig }
        if (cfg != currentConfig) {
            currentConfig = cfg
            val navEnabled = appContextRef?.let { SystemGestureGuard.isSystemGestureNavEnabled(it) } ?: true
            runOnStubThread {
                if (navEnabled) {
                    handlePreviewView?.applyConfig(cfg)
                } else {
                    handlePreviewView?.visibility = View.GONE
                }
            }
        }
        return cfg
    }

    private fun cleanupOnHotReload() {
        appContextRef?.let { ctx ->
            navObserver?.let { obs -> runCatching { ctx.contentResolver?.unregisterContentObserver(obs) } }
        }
        navObserver = null
        prefListener?.let { listener ->
            runCatching { PrefsBridge.getSharedPreferences()?.unregisterOnSharedPreferenceChangeListener(listener) }
        }
        prefListener = null

        val wm = windowManager
        val ind = indicatorView
        val prv = handlePreviewView
        indicatorView = null
        handlePreviewView = null
        handlingCurrentStream = false
        hapticFiredInStream = false
        longHapticFiredInStream = false
        recycleSavedDown()
        SystemHapticFeedback.release()
        bootstrapped.set(false)

        if (wm != null && (ind != null || prv != null)) {
            val looper = stubLooper
            val handler = stubHandler
            if (looper != null && handler != null && Looper.myLooper() != looper) {
                val latch = CountDownLatch(1)
                handler.post {
                    runCatching {
                        ind?.detach(wm)
                        prv?.detach(wm)
                    }
                    latch.countDown()
                }
                runCatching { latch.await(250L, TimeUnit.MILLISECONDS) }
            } else {
                ind?.detach(wm)
                prv?.detach(wm)
            }
        }
    }

    private fun trackStubView(view: View) {
        when (resolveSide(view)) {
            EdgeSide.LEFT -> leftStubRef = WeakReference(view)
            EdgeSide.RIGHT -> rightStubRef = WeakReference(view)
            null -> Unit
        }
    }

    private fun bootstrapOnce(view: View) {
        val looper = view.handler?.looper ?: Looper.myLooper() ?: Looper.getMainLooper()
        val appCtx = view.context.applicationContext ?: view.context
        if (!bootstrapped.compareAndSet(false, true)) return

        val handler = Handler(looper)
        appContextRef = appCtx
        stubLooper = looper
        stubHandler = handler

        val cfg = runCatching { EdgeConfig.fromPrefsBridge() }.getOrElse { EdgeConfig() }
        currentConfig = cfg
        windowManager = appCtx.getSystemService(WindowManager::class.java)

        runOnStubThread {
            runCatching {
                val targetWm = windowManager ?: return@runCatching
                val indicator = EdgeGestureIndicatorView(appCtx).also { it.attachIfNeeded(targetWm) }
                val preview = EdgeHandlePreviewView(appCtx).also {
                    it.attachIfNeeded(targetWm)
                    if (SystemGestureGuard.isSystemGestureNavEnabled(appCtx)) {
                        it.applyConfig(cfg)
                    }
                }
                indicatorView = indicator
                handlePreviewView = preview
            }.onFailure { t ->
                XposedLog.w(HOOK_TAG, packageName, "Failed to attach edge overlays", t)
            }
        }

        registerPrefChangeListener(appCtx)
        registerGestureNavObserver(appCtx, handler)
        XposedLog.d(HOOK_TAG, packageName, "Launcher native GestureStub host active")
    }

    private fun registerPrefChangeListener(appCtx: Context) {
        runCatching {
            val prefs = PrefsBridge.getSharedPreferences() ?: return
            val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key != null && key.startsWith("prefs_key_home_edge_")) {
                    val newConfig = EdgeConfig.fromPrefsBridge()
                    currentConfig = newConfig
                    runOnStubThread {
                        if (SystemGestureGuard.isSystemGestureNavEnabled(appCtx)) {
                            handlePreviewView?.applyConfig(newConfig)
                        } else {
                            handlePreviewView?.visibility = View.GONE
                        }
                        refreshAllStubs(newConfig)
                    }
                }
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            prefListener = listener
        }
    }

    private fun registerGestureNavObserver(appCtx: Context, handler: Handler) {
        runCatching {
            val cr = appCtx.contentResolver ?: return
            val observer = object : ContentObserver(handler) {
                override fun onChange(selfChange: Boolean) {
                    val enabled = SystemGestureGuard.isSystemGestureNavEnabled(appCtx)
                    if (!enabled) {
                        handlePreviewView?.visibility = View.GONE
                    } else {
                        val cfg = refreshConfig()
                        handlePreviewView?.applyConfig(cfg)
                        refreshAllStubs(cfg)
                    }
                }
            }
            cr.registerContentObserver(
                Settings.Global.getUriFor(SystemGestureGuard.KEY_FORCE_FSG_NAV_BAR),
                false,
                observer,
            )
            navObserver = observer
        }
    }

    private fun runOnStubThread(block: () -> Unit) {
        val looper = stubLooper
        val handler = stubHandler
        if (looper == null || handler == null || Looper.myLooper() == looper) {
            block()
        } else {
            handler.post {
                runCatching(block).onFailure { t ->
                    XposedLog.w(HOOK_TAG, packageName, "Stub thread task failed", t)
                }
            }
        }
    }

    private fun refreshAllStubs(config: EdgeConfig) {
        leftStubRef?.get()?.let { refreshStubLayoutAndRegion(it, config) }
        rightStubRef?.get()?.let { refreshStubLayoutAndRegion(it, config) }
    }

    private fun refreshStubLayoutAndRegion(stubView: View, config: EdgeConfig) {
        if (!stubView.isAttachedToWindow) return
        val renderFullScreen = runCatching {
            getBooleanField(stubView, "mRenderFullScreen")
        }.getOrDefault(false)
        if (renderFullScreen) return

        val side = resolveSide(stubView) ?: return
        val res = stubView.resources
        val isLandscape = res.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val nativeWidth = readIntFieldOrDefault(stubView, "mGestureStubSize", stubView.width)
        val desiredWidth = StubRegionCalculator.computeDesiredWindowWidthPx(
            nativeStubWidthPx = nativeWidth,
            handle = config.handleFor(side),
            masterEnabled = config.masterEnabled,
            isLandscape = isLandscape,
            disableInLandscape = config.disableInLandscape,
            density = res.displayMetrics.density,
        )

        val lp = runCatching {
            getObjectField(stubView, "mGestureStubParams") as? WindowManager.LayoutParams
        }.getOrNull()
        if (lp != null && lp.width != desiredWidth) {
            lp.width = desiredWidth
            val wm = runCatching {
                getObjectField(stubView, "mWindowManager") as? WindowManager
            }.getOrNull() ?: windowManager
            runCatching { wm?.updateViewLayout(stubView, lp) }
        }

        stubView.requestLayout()
        runCatching { callMethod(stubView, "tryRequestTransparentRegionForParent") }
    }

    private fun isYInAllowedEdgeZone(stubView: View, rawY: Float, config: EdgeConfig): Boolean {
        val (_, screenH) = currentScreenSize(stubView)
        if (screenH <= 0) return true
        val isLandscape = stubView.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val side = resolveSide(stubView)
        if (side != null && StubRegionCalculator.isEdgeActiveOnSide(
                config.handleFor(side),
                config.masterEnabled,
                isLandscape,
                config.disableInLandscape,
            )
        ) {
            val (top, bottom) = config.handleFor(side).computeVerticalBoundsPx(screenH)
            return rawY in top..bottom
        }
        return rawY in (screenH / 3f)..(screenH * 2f / 3f)
    }

    private fun shouldHandleEdgeSwipe(
        side: EdgeSide?,
        rawX: Float,
        rawY: Float,
        screenWidthPx: Int,
        screenHeightPx: Int,
        density: Float,
        isLandscape: Boolean,
        config: EdgeConfig,
    ): Boolean = EdgeHitTest.isPointInActiveHandle(
        side = side,
        x = rawX,
        y = rawY,
        screenWidthPx = screenWidthPx,
        screenHeightPx = screenHeightPx,
        density = density,
        isLandscape = isLandscape,
        config = config,
    )

    private fun executeAction(stubView: View, action: EdgeAction, appPackage: String?) {
        if (action == EdgeAction.NONE) return
        if (action == EdgeAction.BACK) {
            val handledNatively = runCatching {
                callMethod(stubView, "injectBackKeyEvent", false)
            }.isSuccess
            if (handledNatively) return
        }
        val appCtx = stubView.context.applicationContext ?: stubView.context
        val intent = Intent(EdgePrefs.ACTION_EXECUTE_ACTION).apply {
            setPackage(EdgePrefs.PKG_SYSTEMUI)
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            putExtra(EdgePrefs.EXTRA_ACTION_ID, action.id)
            if (!appPackage.isNullOrBlank()) {
                putExtra(EdgePrefs.EXTRA_APP_PACKAGE, appPackage)
            }
        }
        appCtx.sendBroadcast(intent)
    }

    private fun requestRedirect(downEvent: MotionEvent?) {
        if (downEvent == null) return
        val helperCls = redirectionHelperClass ?: return
        runCatching {
            val instance = getStaticObjectField(helperCls, "INSTANCE") ?: return
            callMethod(instance, "requestRedirect", downEvent)
        }
    }

    private fun recycleSavedDown() {
        savedDownEvent?.recycle()
        savedDownEvent = null
    }

    private fun currentScreenSize(stubView: View): Pair<Int, Int> {
        val dm = stubView.resources.displayMetrics
        val bounds = windowManager?.currentWindowMetrics?.bounds
        val w = bounds?.width()?.takeIf { it > 0 } ?: dm.widthPixels
        val h = bounds?.height()?.takeIf { it > 0 } ?: dm.heightPixels
        return w to h
    }

    private fun resolveSide(stubView: View): EdgeSide? {
        val pos = runCatching { getIntField(stubView, "mGestureStubPos") }.getOrNull() ?: return null
        val suffix = runCatching {
            callMethod(stubView, "getPosStringSuffix", pos) as? String
        }.getOrNull()
        return when {
            suffix?.contains("Left", ignoreCase = true) == true -> EdgeSide.LEFT
            suffix?.contains("Right", ignoreCase = true) == true -> EdgeSide.RIGHT
            pos == 0 -> EdgeSide.LEFT
            pos == 1 -> EdgeSide.RIGHT
            else -> null
        }
    }

    private fun readIntFieldOrDefault(target: Any, fieldName: String, fallback: Int): Int =
        runCatching { getIntField(target, fieldName) }.getOrDefault(fallback)
}
