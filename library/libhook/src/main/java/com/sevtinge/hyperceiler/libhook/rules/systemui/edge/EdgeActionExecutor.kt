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
package com.sevtinge.hyperceiler.libhook.rules.systemui.edge

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.input.InputManager
import android.media.AudioManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.sevtinge.hyperceiler.common.log.XposedLog
import com.sevtinge.hyperceiler.common.utils.PrefsBridge
import com.sevtinge.hyperceiler.libhook.base.BaseHook
import com.sevtinge.hyperceiler.libhook.rules.home.gesture.edge.EdgeAction
import com.sevtinge.hyperceiler.libhook.rules.home.gesture.edge.EdgePrefs
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.Consumer

/**
 * Captures SystemUI controller singletons (`ControlCenterImpl`, `ShadeControllerImpl`,
 * `CommandQueue`, `OneHandedController`, `SoScSplitScreenController`) and executes edge gesture
 * actions cleanly inside `com.android.systemui`, including auto-collapsing open panels before
 * navigation or window transitions.
 */
object EdgeActionExecutor : BaseHook() {

    private const val HOOK_TAG = "EdgeActionExecutor"
    private const val PANEL_COLLAPSE_DELAY_MS = 150L
    private const val PANEL_SWITCH_DELAY_MS = 120L
    private const val CIRCLE_TO_SEARCH_DELAY_MS = 90L

    private val mainHandler = Handler(Looper.getMainLooper())
    private val bootstrapped = AtomicBoolean(false)
    private val torchTrackerInit = AtomicBoolean(false)

    @Volatile private var appContextRef: Context? = null
    @Volatile private var actionReceiver: BroadcastReceiver? = null
    @Volatile private var torchEnabled = false
    @Volatile private var torchCameraId: String? = null
    @Volatile private var torchCallback: CameraManager.TorchCallback? = null

    @Volatile private var controlCenterRef: WeakReference<Any>? = null
    @Volatile private var shadeControllerRef: WeakReference<Any>? = null
    @Volatile private var commandQueueRef: WeakReference<Any>? = null
    @Volatile private var oneHandedRef: WeakReference<Any>? = null
    @Volatile private var soscSplitRef: WeakReference<Any>? = null
    @Volatile private var assistManagerRef: WeakReference<Any>? = null

    override fun init() {
        installControllerHooks()

        BaseHook.registerHotReloadCleanup { cleanupOnHotReload() }

        runCatching {
            findAndChainMethod(Application::class.java, "onCreate", XposedInterface.Hooker { chain ->
                val result = chain.proceed()
                (chain.thisObject as? Context)?.let { bootstrapOnce(it) }
                result
            })
        }

        runCatching {
            chainAllMethods("com.android.systemui.statusbar.phone.CentralSurfacesImpl", "start",
                XposedInterface.Hooker { chain ->
                    val result = chain.proceed()
                    runCatching {
                        val ctx = getObjectField(chain.thisObject, "mContext") as? Context
                        if (ctx != null) {
                            bootstrapOnce(ctx)
                        }
                    }
                    result
                }
            )
        }

        XposedLog.d(HOOK_TAG, packageName, "Initialized EdgeActionExecutor hook")
    }

    private fun installControllerHooks() {
        captureSingleton("com.miui.systemui.controlcenter.ControlCenterImpl", "start") {
            controlCenterRef = WeakReference(it)
        }
        captureSingleton("com.android.systemui.shade.ShadeControllerImpl", "expandToNotifications") {
            shadeControllerRef = WeakReference(it)
        }
        captureSingleton("com.android.systemui.statusbar.CommandQueue", "toggleRecentApps") {
            commandQueueRef = WeakReference(it)
        }
        captureSingleton("com.android.wm.shell.onehanded.OneHandedController", "onInit") {
            oneHandedRef = WeakReference(it)
        }
        captureSingleton("com.android.wm.shell.sosc.SoScSplitScreenController", "onInit") {
            soscSplitRef = WeakReference(it)
        }
        captureSingleton("com.android.systemui.assist.AssistManager", "startAssist") {
            assistManagerRef = WeakReference(it)
        }
    }

    private fun captureSingleton(
        className: String,
        anchorMethod: String,
        onCaptured: (Any) -> Unit,
    ) {
        val clazz = findClassIfExists(className) ?: return
        chainAllConstructors(clazz, XposedInterface.Hooker { chain ->
            val result = chain.proceed()
            chain.thisObject?.let(onCaptured)
            result
        })
        chainAllMethods(clazz, anchorMethod, XposedInterface.Hooker { chain ->
            chain.thisObject?.let(onCaptured)
            chain.proceed()
        })
    }

    private fun bootstrapOnce(context: Context) {
        if (!bootstrapped.compareAndSet(false, true)) return
        val appContext = context.applicationContext ?: context
        appContextRef = appContext

        val runBootstrap = Runnable {
            runCatching {
                initTorchTracker(appContext)
                if (actionReceiver == null) {
                    val filter = IntentFilter(EdgePrefs.ACTION_EXECUTE_ACTION)
                    val receiver = object : BroadcastReceiver() {
                        override fun onReceive(ctx: Context?, intent: Intent?) {
                            if (!PrefsBridge.getBoolean("home_edge_gesture_enable", false)) return
                            val action = EdgeAction.fromId(intent?.getStringExtra(EdgePrefs.EXTRA_ACTION_ID))
                            if (action == EdgeAction.NONE) return
                            val appPkg = intent?.getStringExtra(EdgePrefs.EXTRA_APP_PACKAGE)
                            if (Looper.myLooper() == Looper.getMainLooper()) {
                                execute(appContext, action, appPkg)
                            } else {
                                mainHandler.post { execute(appContext, action, appPkg) }
                            }
                        }
                    }
                    ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_EXPORTED)
                    actionReceiver = receiver
                }
                XposedLog.d(HOOK_TAG, packageName, "SystemUI EdgeActionExecutor receiver active")
            }.onFailure { t ->
                XposedLog.w(HOOK_TAG, packageName, "Failed to bootstrap EdgeActionExecutor", t)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runBootstrap.run()
        } else {
            mainHandler.post(runBootstrap)
        }
    }

    private fun cleanupOnHotReload() {
        val ctx = appContextRef
        if (ctx != null) {
            unregisterTorchTracker(ctx)
            actionReceiver?.let { r -> runCatching { ctx.unregisterReceiver(r) } }
        }
        actionReceiver = null
        mainHandler.removeCallbacksAndMessages(null)
        bootstrapped.set(false)
    }

    private fun initTorchTracker(context: Context) {
        if (!torchTrackerInit.compareAndSet(false, true)) return
        runCatching {
            val cm = context.getSystemService(CameraManager::class.java) ?: return
            val id = findFlashCameraId(cm) ?: return
            torchCameraId = id
            val cb = object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                    if (cameraId == id) {
                        torchEnabled = enabled
                    }
                }
            }
            torchCallback = cb
            cm.registerTorchCallback(cb, mainHandler)
        }
    }

    private fun unregisterTorchTracker(context: Context) {
        val cb = torchCallback ?: return
        torchCallback = null
        torchTrackerInit.set(false)
        runCatching {
            context.getSystemService(CameraManager::class.java)?.unregisterTorchCallback(cb)
        }
    }

    @JvmStatic
    fun toggleControlCenter(): Boolean {
        if (controlCenterRef?.get() == null && commandQueueRef?.get() == null) {
            return false
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            performControlCenter()
        } else {
            mainHandler.post { performControlCenter() }
        }
        return true
    }

    @JvmStatic
    fun toggleNotifications(context: Context): Boolean {
        if (shadeControllerRef?.get() == null && commandQueueRef?.get() == null) {
            return false
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            performNotifications(context)
        } else {
            mainHandler.post { performNotifications(context) }
        }
        return true
    }

    @JvmStatic
    fun toggleRecents(context: Context): Boolean {
        val cq = commandQueueRef?.get() ?: return false
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runCatching { callMethod(cq, "toggleRecentApps") }
                .onFailure { performRecents(context) }
        } else {
            mainHandler.post {
                runCatching { callMethod(cq, "toggleRecentApps") }
                    .onFailure { performRecents(context) }
            }
        }
        return true
    }

    fun execute(context: Context, action: EdgeAction, appPackage: String? = null) {
        if (action == EdgeAction.NONE) return
        runCatching {
            when (action) {
                EdgeAction.NONE -> Unit
                EdgeAction.BACK -> injectKey(context, KeyEvent.KEYCODE_BACK)
                EdgeAction.HOME -> runAfterPanelCollapse { performHome(context) }
                EdgeAction.RECENTS -> runAfterPanelCollapse { performRecents(context) }
                EdgeAction.PREVIOUS_APP -> runAfterPanelCollapse { performPreviousApp(context) }
                EdgeAction.NOTIFICATIONS -> performNotifications(context)
                EdgeAction.CONTROL_CENTER -> performControlCenter()
                EdgeAction.FLOATING_WINDOW -> runAfterPanelCollapse { performFloatingWindow(context) }
                EdgeAction.ONE_HANDED -> runAfterPanelCollapse { performOneHanded() }
                EdgeAction.SPLIT_SCREEN -> runAfterPanelCollapse { performSplitScreen() }
                EdgeAction.SCREEN_OFF -> performScreenOff(context)
                EdgeAction.SCREENSHOT -> performScreenshot(context)
                EdgeAction.LAUNCH_APP -> runAfterPanelCollapse { performLaunchApp(context, appPackage) }
                EdgeAction.FLASHLIGHT -> performFlashlight(context)
                EdgeAction.PLAY_PAUSE -> dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                EdgeAction.NEXT_TRACK -> dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
                EdgeAction.PREV_TRACK -> dispatchMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                EdgeAction.VOLUME_PANEL -> performVolumePanel(context)
                EdgeAction.RINGER_MODE -> performRingerMode(context)
                EdgeAction.AUTO_ROTATE -> performAutoRotate(context)
                EdgeAction.ASSISTANT -> runAfterPanelCollapse { performAssistant(context) }
                EdgeAction.CIRCLE_TO_SEARCH -> runAfterPanelCollapse { scheduleCircleToSearch(context) }
            }
        }.onFailure { t ->
            XposedLog.w(HOOK_TAG, packageName, "Execute.${action.id} failed", t)
        }
    }

    private fun isControlCenterExpanded(): Boolean {
        val cc = controlCenterRef?.get() ?: return false
        return runCatching {
            callMethod(cc, "getExpanded") as? Boolean
        }.getOrDefault(false) ?: false
    }

    private fun isShadeExpanded(): Boolean {
        val shade = shadeControllerRef?.get() ?: return false
        return runCatching {
            callMethod(shade, "isExpandedVisible") as? Boolean
        }.getOrDefault(false) ?: false
    }

    private fun collapseControlCenterIfOpen(): Boolean {
        if (!isControlCenterExpanded()) return false
        val cc = controlCenterRef?.get() ?: return false
        return runCatching {
            callMethod(cc, "collapse", true)
            true
        }.getOrDefault(false)
    }

    private fun collapseShadeIfOpen(): Boolean {
        if (!isShadeExpanded()) return false
        val shade = shadeControllerRef?.get() ?: return false
        if (runCatching { callMethod(shade, "collapseShade") }.isSuccess) {
            return true
        }
        if (runCatching { callMethod(shade, "collapseShade", false) }.isSuccess) {
            return true
        }
        if (runCatching { callMethod(shade, "animateCollapseShade", 0, 1.0f, false, false) }.isSuccess) {
            return true
        }
        return runCatching {
            callMethod(shade, "animateCollapseShade", 0)
            true
        }.getOrDefault(false)
    }

    private fun collapseOpenPanelIfNeeded(): Boolean {
        val collapsedCc = collapseControlCenterIfOpen()
        val collapsedShade = collapseShadeIfOpen()
        return collapsedCc || collapsedShade
    }

    private fun runAfterPanelCollapse(delayMs: Long = PANEL_COLLAPSE_DELAY_MS, block: () -> Unit) {
        if (collapseOpenPanelIfNeeded()) {
            mainHandler.postDelayed({ runCatching(block) }, delayMs)
        } else {
            block()
        }
    }

    private fun performHome(context: Context) {
        if (injectKey(context, KeyEvent.KEYCODE_HOME)) return
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        context.startActivity(homeIntent)
    }

    private fun performRecents(context: Context) {
        val cq = commandQueueRef?.get()
        if (cq != null && runCatching { callMethod(cq, "toggleRecentApps") }.isSuccess) {
            return
        }
        injectKey(context, KeyEvent.KEYCODE_APP_SWITCH)
    }

    @Suppress("DEPRECATION")
    private fun performPreviousApp(context: Context) {
        val am = context.getSystemService(ActivityManager::class.java) ?: return
        val tasks = runCatching { am.getRunningTasks(8) }.getOrNull().orEmpty()
        if (tasks.size >= 2) {
            val currentPkg = tasks.firstOrNull()?.topActivity?.packageName
            val prev = tasks.drop(1).firstOrNull { info ->
                val pkg = info.topActivity?.packageName
                pkg != null &&
                    pkg != currentPkg &&
                    pkg != "com.android.systemui" &&
                    pkg != "com.miui.home" &&
                    pkg != "com.mi.android.globallauncher"
            } ?: tasks[1]

            val moved = runCatching {
                am.moveTaskToFront(prev.taskId, ActivityManager.MOVE_TASK_WITH_HOME)
            }.isSuccess
            if (moved) return
        }
        performRecents(context)
    }

    private fun performNotifications(context: Context) {
        if (collapseControlCenterIfOpen()) {
            mainHandler.postDelayed(
                { runCatching { expandNotificationsOnly(context) } },
                PANEL_SWITCH_DELAY_MS,
            )
            return
        }
        if (collapseShadeIfOpen()) return
        expandNotificationsOnly(context)
    }

    @SuppressLint("WrongConstant")
    private fun expandNotificationsOnly(context: Context) {
        val shade = shadeControllerRef?.get()
        if (shade != null && runCatching { callMethod(shade, "expandToNotifications") }.isSuccess) {
            return
        }
        val cq = commandQueueRef?.get()
        if (cq != null && runCatching { callMethod(cq, "animateExpandNotificationsPanel") }.isSuccess) {
            return
        }
        val sbm = context.getSystemService("statusbar") ?: return
        runCatching { callMethod(sbm, "expandNotificationsPanel") }
    }

    private fun performControlCenter() {
        if (collapseShadeIfOpen()) {
            mainHandler.postDelayed(
                { runCatching { expandControlCenterOnly() } },
                PANEL_SWITCH_DELAY_MS,
            )
            return
        }
        if (collapseControlCenterIfOpen()) return
        expandControlCenterOnly()
    }

    private fun expandControlCenterOnly() {
        val cc = controlCenterRef?.get()
        if (cc != null && runCatching { callMethod(cc, "expand", true) }.isSuccess) {
            return
        }
        val cq = commandQueueRef?.get() ?: return
        runCatching {
            val m = cq.javaClass.getMethod("animateExpandSettingsPanel", String::class.java)
            m.invoke(cq, *arrayOf<Any?>(null))
        }
    }

    private fun performFloatingWindow(context: Context) {
        val mwUtils = findClassIfExists("android.util.MiuiMultiWindowUtils")
            ?: runCatching { Class.forName("android.util.MiuiMultiWindowUtils") }.getOrNull()
        if (mwUtils == null) {
            XposedLog.w(HOOK_TAG, packageName, "MiuiMultiWindowUtils not found")
            return
        }
        val started = runCatching {
            callStaticMethod(mwUtils, "startSmallFreeformForControlCenter", context)
        }.isSuccess
        if (!started) {
            runCatching {
                callStaticMethod(mwUtils, "startSmallFreeform", context)
            }
        }
    }

    private fun performOneHanded() {
        val ohc = oneHandedRef?.get() ?: return
        val inOneHanded = runCatching {
            val state = getObjectField(ohc, "mState") ?: return@runCatching false
            callMethod(state, "isInOneHanded") as? Boolean
        }.getOrDefault(false) ?: false

        if (inOneHanded) {
            if (runCatching { callMethod(ohc, "stopOneHanded") }.isFailure) {
                runCatching { callMethod(ohc, "stopOneHanded", 0) }
            }
        } else {
            runCatching { callMethod(ohc, "startOneHanded") }
        }
    }

    private fun performSplitScreen() {
        val cq = commandQueueRef?.get()
        if (cq != null && runCatching { callMethod(cq, "toggleSplitScreen") }.isSuccess) {
            return
        }
        val sosc = soscSplitRef?.get() ?: return
        runCatching { callMethod(sosc, "splitPrimaryTask", 0, 0) }
    }

    private fun performScreenOff(context: Context) {
        val pm = context.getSystemService(PowerManager::class.java) ?: return
        val now = SystemClock.uptimeMillis()
        val ok = runCatching {
            callMethod(pm, "goToSleep", now)
        }.isSuccess
        if (!ok) {
            runCatching {
                callMethod(pm, "goToSleep", now, 0, 0)
            }
        }
    }

    private fun performScreenshot(context: Context) {
        val helperClass = runCatching {
            Class.forName("com.android.internal.util.ScreenshotHelper")
        }.getOrNull()
        if (helperClass != null) {
            val ok = runCatching {
                val helper = newInstance(helperClass, context)
                val takeMethod = helperClass.getMethod(
                    "takeScreenshot",
                    Int::class.javaPrimitiveType,
                    Handler::class.java,
                    Consumer::class.java,
                )
                takeMethod.invoke(helper, 1, mainHandler, null)
            }.isSuccess
            if (ok) return
        }
        injectKey(context, KeyEvent.KEYCODE_SYSRQ)
    }

    private fun performLaunchApp(context: Context, appPackage: String?) {
        if (appPackage.isNullOrBlank()) return
        val launchIntent = context.packageManager.getLaunchIntentForPackage(appPackage) ?: return
        launchIntent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        )
        context.startActivity(launchIntent)
    }

    private fun performFlashlight(context: Context) {
        val handledByController = runCatching {
            val fcCls = findClassIfExists("com.android.systemui.statusbar.policy.FlashlightController")
            val depCls = findClassIfExists("com.android.systemui.Dependency")
            if (fcCls != null && depCls != null) {
                val fc = callStaticMethod(depCls, "get", fcCls)
                if (fc != null) {
                    val isEnabled = callMethod(fc, "isEnabled") as Boolean
                    callMethod(fc, "setFlashlight", !isEnabled)
                    true
                } else {
                    false
                }
            } else {
                false
            }
        }.getOrDefault(false)
        if (handledByController) return

        val cm = context.getSystemService(CameraManager::class.java) ?: return
        val id = torchCameraId ?: findFlashCameraId(cm)?.also { torchCameraId = it } ?: return
        runCatching {
            val target = !torchEnabled
            cm.setTorchMode(id, target)
            torchEnabled = target
        }
    }

    private fun findFlashCameraId(cm: CameraManager): String? {
        val ids = runCatching { cm.cameraIdList }.getOrNull() ?: return null
        var fallbackId: String? = null
        for (id in ids) {
            val chars = runCatching { cm.getCameraCharacteristics(id) }.getOrNull() ?: continue
            val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            if (!hasFlash) continue
            if (chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK) {
                return id
            }
            if (fallbackId == null) fallbackId = id
        }
        return fallbackId
    }

    private fun dispatchMediaKey(context: Context, keyCode: Int) {
        val am = context.getSystemService(AudioManager::class.java) ?: return
        val now = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
    }

    private fun performVolumePanel(context: Context) {
        val am = context.getSystemService(AudioManager::class.java) ?: return
        am.adjustVolume(AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
    }

    private fun performRingerMode(context: Context) {
        val am = context.getSystemService(AudioManager::class.java) ?: return
        val next = when (am.ringerMode) {
            AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
            AudioManager.RINGER_MODE_VIBRATE -> AudioManager.RINGER_MODE_SILENT
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        val setOk = runCatching {
            am.ringerMode = next
            true
        }.getOrDefault(false)
        if (!setOk && next == AudioManager.RINGER_MODE_SILENT) {
            runCatching { am.ringerMode = AudioManager.RINGER_MODE_NORMAL }
        }
        runCatching {
            am.adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
        }
    }

    private fun performAutoRotate(context: Context) {
        val cr = context.contentResolver ?: return
        val current = runCatching {
            Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0)
        }.getOrDefault(0)
        val next = if (current == 1) 0 else 1
        Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, next)
    }

    private fun performAssistant(context: Context) {
        val am = assistManagerRef?.get()
        if (am != null && runCatching { callMethod(am, "startAssist", Bundle()) }.isSuccess) {
            return
        }
        val voiceService = resolveVoiceInteractionService(context)
        if (voiceService != null) {
            val ok = runCatching {
                callMethod(
                    voiceService,
                    "showSessionForActiveService",
                    Bundle(),
                    1,
                    context.attributionTag,
                    null,
                    null,
                ) as? Boolean ?: false
            }.getOrDefault(false)
            if (ok) return
        }
        runCatching {
            val intent = Intent(Intent.ACTION_VOICE_COMMAND).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    private fun scheduleCircleToSearch(context: Context) {
        mainHandler.postDelayed(
            {
                runCatching { performCircleToSearch(context) }
                    .onFailure { t -> XposedLog.w(HOOK_TAG, packageName, "CircleToSearch failed", t) }
            },
            CIRCLE_TO_SEARCH_DELAY_MS,
        )
    }

    @SuppressLint("WrongConstant")
    private fun performCircleToSearch(context: Context) {
        val csm = context.getSystemService("contextual_search")
        if (csm != null) {
            val started = runCatching {
                callMethod(csm, "startContextualSearch", 1)
                true
            }.getOrDefault(false) || runCatching {
                callMethod(csm, "startContextualSearch")
                true
            }.getOrDefault(false)
            if (started) return
        }

        val omniBundle = Bundle().apply {
            putLong("invocation_time_ms", SystemClock.elapsedRealtime())
            putInt("omni.entry_point", 1)
            putBoolean("micts_trigger", true)
        }
        val voiceService = resolveVoiceInteractionService(context)
        if (voiceService != null) {
            val fromSession7 = runCatching {
                callMethod(
                    voiceService,
                    "showSessionFromSession",
                    null,
                    omniBundle,
                    7,
                    context.attributionTag,
                ) as? Boolean ?: false
            }.getOrDefault(false)
            if (fromSession7) return

            val fromSession3 = runCatching {
                callMethod(
                    voiceService,
                    "showSessionFromSession",
                    null,
                    omniBundle,
                    3,
                    context.attributionTag,
                ) as? Boolean ?: false
            }.getOrDefault(false)
            if (fromSession3) return

            val activeOk = runCatching {
                callMethod(
                    voiceService,
                    "showSessionForActiveService",
                    omniBundle,
                    3,
                    context.attributionTag,
                    null,
                    null,
                ) as? Boolean ?: false
            }.getOrDefault(false)
            if (activeOk) return
        }

        val am = assistManagerRef?.get() ?: return
        runCatching { callMethod(am, "startAssist", omniBundle) }
    }

    @SuppressLint("PrivateApi")
    private fun resolveVoiceInteractionService(context: Context): Any? = runCatching {
        val smClass = findClassIfExists("android.os.ServiceManager", context.classLoader)
            ?: findClassIfExists("android.os.ServiceManager")
            ?: return@runCatching null
        val binder = callStaticMethod(smClass, "getService", "voiceinteraction") as? IBinder
            ?: return@runCatching null
        val stubClass = findClassIfExists(
            "com.android.internal.app.IVoiceInteractionManagerService\$Stub",
            context.classLoader,
        ) ?: findClassIfExists("com.android.internal.app.IVoiceInteractionManagerService\$Stub")
            ?: return@runCatching null
        callStaticMethod(stubClass, "asInterface", binder)
    }.getOrNull()

    private fun injectKey(context: Context, keyCode: Int): Boolean {
        val im = context.getSystemService(InputManager::class.java) ?: return false
        val now = SystemClock.uptimeMillis()
        val down = KeyEvent(
            now, now, KeyEvent.ACTION_DOWN, keyCode, 0, 0,
            KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
            KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD
        )
        val up = KeyEvent(
            now, now, KeyEvent.ACTION_UP, keyCode, 0, 0,
            KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
            KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD
        )
        return runCatching {
            val injectMethod = InputManager::class.java.getMethod(
                "injectInputEvent",
                InputEvent::class.java,
                Int::class.javaPrimitiveType,
            )
            val okDown = injectMethod.invoke(im, down, 0) as Boolean
            val okUp = injectMethod.invoke(im, up, 0) as Boolean
            okDown && okUp
        }.getOrDefault(false)
    }
}
