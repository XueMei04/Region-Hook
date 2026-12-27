package com.regionhook.app.liquidglass

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.Surface
import android.view.SurfaceControl
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.ViewParent
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XSharedPreferences
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.WeakHashMap

class ModuleLifecycleOwner : LifecycleOwner, SavedStateRegistryOwner {
    val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)

    init {
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED
    }

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateRegistryController.savedStateRegistry
}

class MainHook : IXposedHookLoadPackage {

    companion object {
        const val TAG = "LiquidGlass"
        private const val COMPOSE_VIEW_TAG = "liquid_glass_nav_bar"
        private var activeLifecycleOwner: ModuleLifecycleOwner? = null
        private var activeMainActivityRef: WeakReference<Activity>? = null
        private var activeRailSide = 0
        private var activePopupWindow: PopupWindow? = null

        fun getRailSide(activity: Activity): Int {
            return if (activeMainActivityRef?.get() === activity) activeRailSide else 0
        }
        private var activeTopPopupWindow: PopupWindow? = null
        private var activeSeekPopupWindow: PopupWindow? = null
        private var activeMainDecorView: WeakReference<View>? = null
        private val copyHandler: Handler by lazy {
            val t = android.os.HandlerThread("GlassPixelCopy", android.os.Process.THREAD_PRIORITY_DISPLAY)
            t.start()
            Handler(t.looper)
        }
        private val cachedTabBitmaps = mutableStateListOf<Bitmap?>(null, null, null, null, null)
        private val cachedProfileAvatarBitmap = mutableStateOf<Bitmap?>(null)

        fun cachedTabIcons(): List<Bitmap?> = cachedTabBitmaps.map { bmp ->
            if (bmp != null && !bmp.isRecycled) bmp else null
        }

        fun cachedProfileAvatar(): Bitmap? = cachedProfileAvatarBitmap.value?.takeIf { !it.isRecycled }
        private val stoppedActivities = java.util.Collections.synchronizedMap(WeakHashMap<Activity, Boolean>())
        private val focusedAppActivities = java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(WeakHashMap<Activity, Boolean>()))
        private val focusedAppDialogs = java.util.Collections.synchronizedSet(java.util.Collections.newSetFromMap(WeakHashMap<android.app.Dialog, Boolean>()))
        private var appWindowHooksInstalled = false
        private var wmgResolved = false
        private var wmgInstance: Any? = null
        private var wmgViewsField: java.lang.reflect.Field? = null
        private val configState = mutableStateOf(LiquidConfig())
        private var configObserver: ContentObserver? = null
        private val xprefs: XSharedPreferences by lazy {
            XSharedPreferences("com.regionhook.app.liquidglass", LiquidConfig.PREFS_NAME).apply {
                makeWorldReadable()
            }
        }
        private var lastConfigCheckTime = 0L
        private var attachRetryScheduled = false
        private var attachRetryCount = 0
        private var surfaceHooksInstalled = false
        private val scLock = Any()
        private val surfaceByControl = WeakHashMap<SurfaceControl, WeakReference<Surface>>()
        private val childControlByParent = WeakHashMap<SurfaceControl, WeakReference<SurfaceControl>>()
        private val builderParent = WeakHashMap<Any, WeakReference<SurfaceControl>>()
        private val loggedChildBindings = java.util.Collections.synchronizedSet(HashSet<Int>())
        private val loggedSurfaceCopyErrors = java.util.Collections.synchronizedSet(HashSet<Int>())

        private fun installSurfaceControlHooks() {
            if (surfaceHooksInstalled || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
            surfaceHooksInstalled = true
            try {
                val ctor = Surface::class.java.getDeclaredConstructor(SurfaceControl::class.java)
                ctor.isAccessible = true
                XposedBridge.hookMethod(ctor, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val surface = param.thisObject as? Surface ?: return
                        val sc = param.args.getOrNull(0) as? SurfaceControl ?: return
                        synchronized(scLock) {
                            surfaceByControl[sc] = WeakReference(surface)
                        }
                    }
                })
                Log.i(TAG, "Hooked Surface(SurfaceControl)")
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to hook Surface(SurfaceControl): ${t.message}")
            }

            try {
                val reparent = SurfaceControl.Transaction::class.java.getDeclaredMethod(
                    "reparent",
                    SurfaceControl::class.java,
                    SurfaceControl::class.java
                )
                reparent.isAccessible = true
                XposedBridge.hookMethod(reparent, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val sc = param.args.getOrNull(0) as? SurfaceControl ?: return
                        val newParent = param.args.getOrNull(1) as? SurfaceControl
                        synchronized(scLock) {
                            if (newParent != null) {
                                childControlByParent[newParent] = WeakReference(sc)
                            } else {
                                val it = childControlByParent.entries.iterator()
                                while (it.hasNext()) {
                                    if (it.next().value.get() === sc) {
                                        it.remove()
                                    }
                                }
                            }
                        }
                    }
                })
                Log.i(TAG, "Hooked SurfaceControl.Transaction.reparent")
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to hook Transaction.reparent: ${t.message}")
            }

            try {
                val setParent = SurfaceControl.Builder::class.java.getDeclaredMethod(
                    "setParent",
                    SurfaceControl::class.java
                )
                setParent.isAccessible = true
                XposedBridge.hookMethod(setParent, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val builder = param.thisObject ?: return
                        val parent = param.args.getOrNull(0) as? SurfaceControl
                        synchronized(scLock) {
                            if (parent != null) {
                                builderParent[builder] = WeakReference(parent)
                            } else {
                                builderParent.remove(builder)
                            }
                        }
                    }
                })
                val build = SurfaceControl.Builder::class.java.getDeclaredMethod("build")
                build.isAccessible = true
                XposedBridge.hookMethod(build, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val builder = param.thisObject ?: return
                        val built = param.result as? SurfaceControl ?: return
                        val parent = synchronized(scLock) {
                            builderParent[builder]?.get()
                        } ?: return
                        synchronized(scLock) {
                            childControlByParent[parent] = WeakReference(built)
                        }
                    }
                })
                Log.i(TAG, "Hooked SurfaceControl.Builder setParent/build")
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to hook SurfaceControl.Builder: ${t.message}")
            }
        }

        private fun installAppWindowFocusHooks() {
            if (appWindowHooksInstalled) return
            appWindowHooksInstalled = true

            try {
                val actFocus = Activity::class.java.getDeclaredMethod(
                    "onWindowFocusChanged",
                    Boolean::class.javaPrimitiveType ?: java.lang.Boolean.TYPE
                )
                actFocus.isAccessible = true
                XposedBridge.hookMethod(actFocus, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val activity = param.thisObject as? Activity ?: return
                        val hasFocus = param.args.getOrNull(0) as? Boolean ?: false
                        if (hasFocus) {
                            focusedAppActivities.add(activity)
                        } else {
                            focusedAppActivities.remove(activity)
                        }
                        activeMainDecorView?.get()?.let { decor ->
                            decor.post { decor.invalidate() }
                        }
                    }
                })
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to hook Activity.onWindowFocusChanged: ${t.message}")
            }

            try {
                val actStop = Activity::class.java.getDeclaredMethod("onStop")
                actStop.isAccessible = true
                XposedBridge.hookMethod(actStop, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val activity = param.thisObject as? Activity ?: return
                        focusedAppActivities.remove(activity)
                    }
                })
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to hook Activity.onStop: ${t.message}")
            }

            try {
                val dlgFocus = android.app.Dialog::class.java.getDeclaredMethod(
                    "onWindowFocusChanged",
                    Boolean::class.javaPrimitiveType ?: java.lang.Boolean.TYPE
                )
                dlgFocus.isAccessible = true
                XposedBridge.hookMethod(dlgFocus, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val dialog = param.thisObject as? android.app.Dialog ?: return
                        val hasFocus = param.args.getOrNull(0) as? Boolean ?: false
                        if (hasFocus) {
                            focusedAppDialogs.add(dialog)
                        } else {
                            focusedAppDialogs.remove(dialog)
                        }
                        activeMainDecorView?.get()?.let { decor ->
                            decor.post { decor.invalidate() }
                        }
                    }
                })
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to hook Dialog.onWindowFocusChanged: ${t.message}")
            }

            try {
                val dlgDismiss = android.app.Dialog::class.java.getDeclaredMethod("dismiss")
                dlgDismiss.isAccessible = true
                XposedBridge.hookMethod(dlgDismiss, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val dialog = param.thisObject as? android.app.Dialog ?: return
                        focusedAppDialogs.remove(dialog)
                        activeMainDecorView?.get()?.let { decor ->
                            decor.post { decor.invalidate() }
                        }
                    }
                })
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to hook Dialog.dismiss: ${t.message}")
            }
        }

        private fun hasOtherFocusedAppWindow(
            activity: Activity,
            mainDecor: View,
            ownPopups: Array<PopupWindow?>
        ): Boolean {
            synchronized(focusedAppDialogs) {
                val it = focusedAppDialogs.iterator()
                var anyFocused = false
                while (it.hasNext()) {
                    val d = it.next()
                    val stillFocused = try {
                        d.isShowing && d.window?.decorView?.hasWindowFocus() == true
                    } catch (_: Throwable) {
                        false
                    }
                    if (!stillFocused) {
                        it.remove()
                    } else {
                        anyFocused = true
                    }
                }
                if (anyFocused) return true
            }

            synchronized(focusedAppActivities) {
                val it = focusedAppActivities.iterator()
                var anyOther = false
                while (it.hasNext()) {
                    val a = it.next()
                    val stillFocused = try {
                        !a.isFinishing && !a.isDestroyed && a.hasWindowFocus()
                    } catch (_: Throwable) {
                        false
                    }
                    if (!stillFocused) {
                        it.remove()
                    } else if (a !== activity) {
                        anyOther = true
                    }
                }
                if (anyOther) return true
            }

            try {
                if (!wmgResolved) {
                    wmgResolved = true
                    val wmgClass = Class.forName("android.view.WindowManagerGlobal")
                    val getInstance = wmgClass.getDeclaredMethod("getInstance")
                    getInstance.isAccessible = true
                    wmgInstance = getInstance.invoke(null)
                    val f = wmgClass.getDeclaredField("mViews")
                    f.isAccessible = true
                    wmgViewsField = f
                }
                val views = wmgViewsField?.get(wmgInstance) as? List<*>
                if (views != null) {
                    for (item in views) {
                        val v = item as? View ?: continue
                        if (v === mainDecor) continue
                        var isOwn = false
                        for (pw in ownPopups) {
                            if (pw?.contentView?.rootView === v) {
                                isOwn = true
                                break
                            }
                        }
                        if (isOwn) continue
                        if (v.windowVisibility == View.VISIBLE && v.hasWindowFocus()) {
                            return true
                        }
                    }
                }
            } catch (_: Throwable) {}

            return false
        }

        private fun getActiveVideoSurface(sv: SurfaceView): Surface? {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val parentSc = try { sv.surfaceControl } catch (_: Throwable) { null }
                if (parentSc != null) {
                    val childPair = synchronized(scLock) {
                        val childSc = childControlByParent[parentSc]?.get()
                        val childSurf = if (childSc != null) surfaceByControl[childSc]?.get() else null
                        if (childSc != null && childSurf != null) Pair(childSc, childSurf) else null
                    }
                    if (childPair != null && childPair.second.isValid) {
                        val key = System.identityHashCode(childPair.first)
                        if (loggedChildBindings.add(key)) {
                            Log.i(TAG, "Bound child SurfaceControl video surface: ${childPair.first}")
                        }
                        return childPair.second
                    }
                }
            }
            return try {
                sv.holder.surface?.takeIf { it.isValid }
            } catch (_: Throwable) {
                null
            }
        }

        internal fun currentConfig(): LiquidConfig = configState.value

        internal fun updateConfigInMemory(config: LiquidConfig) {
            configState.value = config
        }

        private fun refreshConfig(context: Context? = null, force: Boolean = false) {
            if (BuildConfig.IS_NONROOT) {
                if (context != null) {
                    val local = LiquidConfig.loadLocal(context)
                    if (configState.value != local) {
                        configState.value = local
                        Log.i(TAG, "Loaded embedded local config: $local")
                    }
                }
                return
            }
            if (context != null) {
                val remote = LiquidConfig.queryRemote(context.contentResolver)
                if (remote != null) {
                    if (configState.value != remote) {
                        configState.value = remote
                        Log.i(TAG, "Loaded config via ContentProvider: $remote")
                    }
                    return
                }
            }
            try {
                if (force || xprefs.hasFileChanged()) {
                    xprefs.reload()
                    val loaded = LiquidConfig(
                        enabled = xprefs.getBoolean(LiquidConfig.KEY_ENABLED, true),
                        blurRadiusDp = xprefs.getFloat(LiquidConfig.KEY_BLUR_RADIUS, 14f).coerceIn(0f, 32f),
                        barOpacity = xprefs.getFloat(LiquidConfig.KEY_BAR_OPACITY, 0.24f).coerceIn(0.05f, 0.65f),
                        refractionIntensity = xprefs.getFloat(LiquidConfig.KEY_REFRACTION_INTENSITY, 1.0f).coerceIn(0f, 2f),
                        chromaticAberration = xprefs.getBoolean(LiquidConfig.KEY_CHROMATIC_ABERRATION, true),
                        mercuryStretch = xprefs.getBoolean(LiquidConfig.KEY_MERCURY_STRETCH, true),
                        useNativeIcons = xprefs.getBoolean(LiquidConfig.KEY_USE_NATIVE_ICONS, true),
                        useProfileAvatar = xprefs.getBoolean(LiquidConfig.KEY_USE_PROFILE_AVATAR, true),
                        bottomOffsetDp = xprefs.getFloat(LiquidConfig.KEY_BOTTOM_OFFSET, 52f).coerceIn(32f, 72f),
                        hapticFeedback = xprefs.getBoolean(LiquidConfig.KEY_HAPTIC_FEEDBACK, true),
                        badgeMode = xprefs.getInt(LiquidConfig.KEY_BADGE_MODE, LiquidConfig.BADGE_MODE_INTRO_DOT).coerceIn(0, 2),
                        badgeIntroSeconds = xprefs.getFloat(LiquidConfig.KEY_BADGE_INTRO_SECONDS, 3.0f).coerceIn(1.0f, 6.0f),
                        liquidTopBar = xprefs.getBoolean(LiquidConfig.KEY_LIQUID_TOP_BAR, false),
                        liquidSeekBar = xprefs.getBoolean(LiquidConfig.KEY_LIQUID_SEEK_BAR, true),
                        navBarPosition = xprefs.getInt(LiquidConfig.KEY_NAV_BAR_POSITION, LiquidConfig.NAV_POS_AUTO).coerceIn(0, 3)
                    )
                    if (configState.value != loaded) {
                        configState.value = loaded
                        Log.i(TAG, "Loaded config via XSharedPreferences: $loaded")
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to reload XSharedPreferences: ${t.message}")
            }
        }
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        val packageName = lpparam.packageName
        if (packageName != "com.zhiliaoapp.musically" && packageName != "com.ss.android.ugc.trill") {
            return
        }

        XposedBridge.log("[$TAG] Injected into TikTok ($packageName)!")
        Log.i(TAG, "Injected into TikTok ($packageName)!")

        installSurfaceControlHooks()
        installAppWindowFocusHooks()
        SettingsHook.install(lpparam)
        ProfileSplitHook.install(lpparam)

        val mainActivityClass = try {
            lpparam.classLoader.loadClass("com.ss.android.ugc.aweme.main.MainActivity")
        } catch (t: Throwable) {
            XposedBridge.log("[$TAG] Failed to find MainActivity: ${t.message}")
            Log.e(TAG, "Failed to find MainActivity", t)
            return
        }

        val onCreateMethod = findMethodInHierarchy(mainActivityClass, "onCreate", Bundle::class.java)
        if (onCreateMethod != null) {
            XposedBridge.hookMethod(onCreateMethod, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val activity = param.thisObject as? Activity ?: return
                    attachRetryCount = 0
                    attachRetryScheduled = false
                    Log.i(TAG, "MainActivity.onCreate called, scheduling attachLiquidBar")
                    activity.window?.decorView?.post {
                        attachLiquidBar(activity)
                    }
                }
            })
        }

        val onStartMethod = findMethodInHierarchy(mainActivityClass, "onStart")
        if (onStartMethod != null) {
            XposedBridge.hookMethod(onStartMethod, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val activity = param.thisObject as? Activity ?: return
                    stoppedActivities.remove(activity)
                    val owner = activeLifecycleOwner
                    if (owner != null && owner.lifecycleRegistry.currentState == Lifecycle.State.CREATED) {
                        owner.lifecycleRegistry.currentState = Lifecycle.State.STARTED
                    }
                    activity.window?.decorView?.let { decor ->
                        decor.post { decor.invalidate() }
                    }
                }
            })
        }

        val onResumeMethod = findMethodInHierarchy(mainActivityClass, "onResume")
        if (onResumeMethod != null) {
            XposedBridge.hookMethod(onResumeMethod, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val activity = param.thisObject as? Activity ?: return
                    stoppedActivities.remove(activity)
                    refreshConfig(activity, force = true)
                    activeLifecycleOwner?.lifecycleRegistry?.currentState = Lifecycle.State.RESUMED
                    ProfileSplitHook.attach(activity)
                    activity.window?.decorView?.post {
                        attachLiquidBar(activity)
                    }
                }
            })
        }

        val onPauseMethod = findMethodInHierarchy(mainActivityClass, "onPause")
        if (onPauseMethod != null) {
            XposedBridge.hookMethod(onPauseMethod, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    activeLifecycleOwner?.lifecycleRegistry?.currentState = Lifecycle.State.STARTED
                }
            })
        }

        val onStopMethod = findMethodInHierarchy(mainActivityClass, "onStop")
        if (onStopMethod != null) {
            XposedBridge.hookMethod(onStopMethod, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val activity = param.thisObject as? Activity ?: return
                    stoppedActivities[activity] = true
                    try { activePopupWindow?.dismiss() } catch (_: Throwable) {}
                    try { activeTopPopupWindow?.dismiss() } catch (_: Throwable) {}
                    try { activeSeekPopupWindow?.dismiss() } catch (_: Throwable) {}
                    val owner = activeLifecycleOwner
                    if (owner != null && owner.lifecycleRegistry.currentState != Lifecycle.State.DESTROYED) {
                        owner.lifecycleRegistry.currentState = Lifecycle.State.CREATED
                    }
                }
            })
        }

        val onDestroyMethod = findMethodInHierarchy(mainActivityClass, "onDestroy")
        if (onDestroyMethod != null) {
            XposedBridge.hookMethod(onDestroyMethod, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val activity = param.thisObject as? Activity
                    if (activity != null) {
                        stoppedActivities.remove(activity)
                    }
                    configObserver?.let { obs ->
                        try { activity?.contentResolver?.unregisterContentObserver(obs) } catch (_: Throwable) {}
                    }
                    configObserver = null
                    try {
                        activePopupWindow?.dismiss()
                    } catch (_: Throwable) {}
                    activePopupWindow = null
                    try {
                        activeTopPopupWindow?.dismiss()
                    } catch (_: Throwable) {}
                    activeTopPopupWindow = null
                    try {
                        activeSeekPopupWindow?.dismiss()
                    } catch (_: Throwable) {}
                    activeSeekPopupWindow = null
                    activeMainDecorView = null
                    activeLifecycleOwner?.lifecycleRegistry?.currentState = Lifecycle.State.DESTROYED
                    activeLifecycleOwner = null
                }
            })
        }

        val onWindowFocusChangedMethod = findMethodInHierarchy(mainActivityClass, "onWindowFocusChanged", Boolean::class.javaPrimitiveType ?: java.lang.Boolean.TYPE)
        if (onWindowFocusChangedMethod != null) {
            XposedBridge.hookMethod(onWindowFocusChangedMethod, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val activity = param.thisObject as? Activity ?: return
                    val hasFocus = param.args.getOrNull(0) as? Boolean ?: false
                    if (hasFocus) {
                        refreshConfig(activity, force = true)
                        activity.window?.decorView?.post {
                            attachLiquidBar(activity)
                        }
                    } else {
                        activity.window?.decorView?.let { decor ->
                            decor.post { decor.invalidate() }
                        }
                    }
                }
            })
        }
    }

    private fun centerBitmapContent(src: Bitmap): Bitmap? {
        if (src.isRecycled || src.width <= 0 || src.height <= 0) return null
        val w = src.width
        val h = src.height
        val readable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && src.config == Bitmap.Config.HARDWARE) {
            src.copy(Bitmap.Config.ARGB_8888, false) ?: return src
        } else {
            src
        }
        return try {
            val pixels = IntArray(w * h)
            readable.getPixels(pixels, 0, w, 0, 0, w, h)
            var minX = w
            var minY = h
            var maxX = -1
            var maxY = -1
            for (y in 0 until h) {
                val row = y * w
                for (x in 0 until w) {
                    val alpha = (pixels[row + x] ushr 24) and 0xFF
                    if (alpha > 16) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }
            if (maxX < minX || maxY < minY) {
                null
            } else {
                val cx = (minX + maxX) / 2f
                val cy = (minY + maxY) / 2f
                val dx = (w / 2f) - cx
                val dy = (h / 2f) - cy
                if (kotlin.math.abs(dx) <= 1f && kotlin.math.abs(dy) <= 1f) {
                    src
                } else {
                    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    out.density = readable.density
                    val canvas = android.graphics.Canvas(out)
                    canvas.drawBitmap(
                        readable,
                        Rect(0, 0, w, h),
                        RectF(dx, dy, dx + w, dy + h),
                        null
                    )
                    out
                }
            }
        } catch (_: Throwable) {
            src
        } finally {
            if (readable !== src) {
                readable.recycle()
            }
        }
    }

    private fun findMethodInHierarchy(clazz: Class<*>, methodName: String, vararg paramTypes: Class<*>): Method? {
        var current: Class<*>? = clazz
        while (current != null && current != Any::class.java) {
            try {
                val m = current.getDeclaredMethod(methodName, *paramTypes)
                m.isAccessible = true
                return m
            } catch (e: NoSuchMethodException) {
                current = current.superclass
            }
        }
        return null
    }

    private fun findFieldInHierarchy(clazz: Class<*>, fieldName: String): java.lang.reflect.Field? {
        var current: Class<*>? = clazz
        while (current != null && current != Any::class.java) {
            try {
                val f = current.getDeclaredField(fieldName)
                f.isAccessible = true
                return f
            } catch (e: NoSuchFieldException) {
                current = current.superclass
            }
        }
        return null
    }

    private fun attachLiquidBar(activity: Activity) {
        try {
            val decorView = activity.window?.decorView as? ViewGroup ?: return

            if (decorView.findViewWithTag<View>(COMPOSE_VIEW_TAG) != null) {
                return
            }

            refreshConfig(activity, force = true)
            if (!BuildConfig.IS_NONROOT && configObserver == null) {
                val obs = object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) {
                        refreshConfig(activity, force = true)
                        if (configState.value.enabled) {
                            attachLiquidBar(activity)
                        } else {
                            try { activePopupWindow?.dismiss() } catch (_: Throwable) {}
                            try { activeTopPopupWindow?.dismiss() } catch (_: Throwable) {}
                            try { activeSeekPopupWindow?.dismiss() } catch (_: Throwable) {}
                        }
                    }
                }
                configObserver = obs
                try {
                    activity.contentResolver.registerContentObserver(LiquidConfig.CONTENT_URI, true, obs)
                } catch (_: Throwable) {}
            }
            if (!configState.value.enabled) {
                Log.i(TAG, "LiquidGlass disabled in module settings")
                return
            }

            val res = activity.resources
            val pkg = activity.packageName

            fun getId(name: String): Int = try {
                res.getIdentifier(name, "id", pkg)
            } catch (e: Throwable) {
                0
            }

            val oqqId = getId("oqq")
            val oqlId = getId("oql")
            val oxrId = getId("oxr")
            val cphId = getId("cph")
            val e8pId = getId("e8p")
            val vsbIdEarly = getId("video_seek_bar")
            var hasDumpedTabIcons = false

            fun hasDescendantText(v: View, target: String): Boolean {
                if (v.contentDescription?.toString()?.equals(target, ignoreCase = true) == true) return true
                if (v is TextView && v.text?.toString()?.equals(target, ignoreCase = true) == true) return true
                if (v is ViewGroup) {
                    for (ci in 0 until v.childCount) {
                        if (hasDescendantText(v.getChildAt(ci), target)) return true
                    }
                }
                return false
            }

            fun isValidBottomBar(v: ViewGroup, allowUnlaidOut: Boolean = false): Boolean {
                if (v !is LinearLayout || v.orientation != LinearLayout.HORIZONTAL) return false
                if (v.childCount != 5) return false
                if (v.parent is android.widget.HorizontalScrollView) return false
                if (v.findViewById<View>(android.R.id.tabs) != null ||
                    v.findViewById<View>(android.R.id.tabcontent) != null ||
                    (vsbIdEarly != 0 && v.findViewById<View>(vsbIdEarly) != null)
                ) {
                    return false
                }
                if (v.height > 280) return false
                val c0 = v.getChildAt(0)
                val c4 = v.getChildAt(4)
                val matchesLabels = hasDescendantText(c0, "Home") || hasDescendantText(c4, "Profile")
                if (!matchesLabels) return false
                if (allowUnlaidOut && v.height == 0) return true
                if (v.height !in 60..280 || v.width < decorView.width / 2) return false
                if (decorView.height > 0) {
                    val loc = IntArray(2)
                    v.getLocationOnScreen(loc)
                    if (loc[1] < decorView.height / 2) return false
                }
                return true
            }

            fun findBottomBarStructural(root: View): ViewGroup? {
                if (root.javaClass.name.contains("RecyclerView") || root.javaClass.superclass?.name?.contains("RecyclerView") == true) {
                    return null
                }
                if (root is ViewGroup && isValidBottomBar(root, allowUnlaidOut = false)) {
                    return root
                }
                if (root is ViewGroup) {
                    for (ci in 0 until root.childCount) {
                        findBottomBarStructural(root.getChildAt(ci))?.let { return it }
                    }
                }
                return null
            }

            fun findOriginalBar(): ViewGroup? {
                if (oxrId != 0) decorView.findViewById<ViewGroup>(oxrId)?.takeIf { isValidBottomBar(it, allowUnlaidOut = true) }?.let { return it }
                if (oqlId != 0) decorView.findViewById<ViewGroup>(oqlId)?.takeIf { isValidBottomBar(it, allowUnlaidOut = true) }?.let { return it }
                return findBottomBarStructural(decorView)
            }

            val originalBar = findOriginalBar()
            val oqqView = if (oqqId != 0 && originalBar != null) {
                decorView.findViewById<ViewGroup>(oqqId)?.takeIf {
                    originalBar.parent === it || (originalBar.id != View.NO_ID && it.findViewById<View>(originalBar.id) === originalBar)
                }
            } else null
            val container = oqqView ?: (originalBar?.parent as? ViewGroup)

            if (originalBar == null || container == null) {
                Log.d(TAG, "attachLiquidBar: container ($container) or originalBar ($originalBar) not ready yet (retry=$attachRetryCount)")
                if (!attachRetryScheduled && attachRetryCount < 25 && !activity.isFinishing && !activity.isDestroyed) {
                    attachRetryScheduled = true
                    attachRetryCount++
                    decorView.postDelayed({
                        attachRetryScheduled = false
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            attachLiquidBar(activity)
                        }
                    }, 400L)
                }
                return
            }
            attachRetryCount = 0
            attachRetryScheduled = false
            val origBarEntry = try { res.getResourceEntryName(originalBar.id) } catch (_: Throwable) { "${originalBar.id}" }
            val containerEntry = try { res.getResourceEntryName(container.id) } catch (_: Throwable) { "${container.id}" }
            Log.i(TAG, "Matched bottom bar: $origBarEntry (${originalBar.javaClass.simpleName}, ${originalBar.width}x${originalBar.height}), container: $containerEntry (${container.javaClass.simpleName}, ${container.width}x${container.height})")

            for (i in 0 until originalBar.childCount) {
                val child = originalBar.getChildAt(i)
                val entry = try { res.getResourceEntryName(child.id) } catch (e: Exception) { "" }
                fun getChildText(v: View): String {
                    if (v is TextView && v.text?.isNotEmpty() == true) return v.text.toString()
                    if (v is ViewGroup) {
                        for (ci in 0 until v.childCount) {
                            val t = getChildText(v.getChildAt(ci))
                            if (t.isNotEmpty()) return t
                        }
                    }
                    return ""
                }
                val txt = getChildText(child)
                Log.i(TAG, "ORIGINAL TAB $i: id=$entry (${child.id}), desc='${child.contentDescription}', text='$txt', class=${child.javaClass.simpleName}")
                if (child is ViewGroup) {
                    for (j in 0 until child.childCount) {
                        val c = child.getChildAt(j)
                        val cEntry = try { res.getResourceEntryName(c.id) } catch (e: Exception) { "" }
                        Log.i(TAG, "  subchild $j: class=${c.javaClass.simpleName}, id=$cEntry, vis=${c.visibility}")
                        if (c is android.widget.ImageView) {
                            Log.i(TAG, "    ImageView drawable=${c.drawable?.javaClass?.simpleName}, w=${c.drawable?.intrinsicWidth}, h=${c.drawable?.intrinsicHeight}")
                        }
                    }
                }
            }

            // Helper to dynamically get the original TikTok tab view by index
            fun getOriginalTab(index: Int): View? {
                val bar = if (originalBar.isAttachedToWindow) originalBar else (findOriginalBar() ?: originalBar)
                if (bar != null && index in 0 until bar.childCount) {
                    return bar.getChildAt(index)
                }
                val idNames = listOf("oxj", "oxi", "oxf", "oxk", "oxl", "oqd", "oqc", "oq_", "oqe", "oqf")
                val idName = idNames.getOrNull(index) ?: return null
                val id = getId(idName)
                return if (id != 0) decorView.findViewById(id) else null
            }

            val selectedTabIndex = mutableIntStateOf(0)
            val isDarkTheme = mutableStateOf(true)
            val tabBitmaps = mutableStateListOf<Bitmap?>(null, null, null, null, null)
            val inboxBadgeState = mutableStateOf<String?>(null)
            val friendsBadgeState = mutableStateOf<String?>(null)
            val avatarCacheFile = java.io.File(activity.filesDir, "liquid_glass_avatar.png")
            val profileAvatarBitmap = mutableStateOf<Bitmap?>(
                try {
                    if (avatarCacheFile.exists()) android.graphics.BitmapFactory.decodeFile(avatarCacheFile.absolutePath) else null
                } catch (_: Throwable) { null }
            )
            cachedProfileAvatarBitmap.value = profileAvatarBitmap.value
            var lastAvatarDrawable: Drawable? = null
            var lastAvatarCheckTime = 0L
            val bq4Id = getId("bq4")
            val dvId = getId("d_v")
            val lastDrawables = arrayOfNulls<Drawable>(5)
            val lastSelected = BooleanArray(5)
            var activeComposeView: View? = null
            var popupWindow: PopupWindow? = null
            var lastPopupX = Int.MIN_VALUE
            var lastPopupY = Int.MIN_VALUE
            var lastPopupW = -1
            var lastPopupH = -1
            val densityInit = activity.resources.displayMetrics.density
            val barHeightPx = (58f * densityInit).toInt()
            val railWidthPx = (76f * densityInit).toInt()
            val railHeightPx = (324f * densityInit).toInt()
            val isVerticalBarState = mutableStateOf(false)
            val railPrefs = activity.getSharedPreferences(LiquidConfig.LOCAL_PREFS_NAME, Context.MODE_PRIVATE)
            var railYFraction = railPrefs.getFloat("glass_rail_y_fraction", 0.5f).coerceIn(0f, 1f)
            var railDragStartFraction = railYFraction
            var railDragStartRawY = 0f
            var latestTouchRawY = 0f
            var railSnappedCenter = false
            fun railSafeBounds(containerH: Int, density: Float): Triple<Int, Int, Int> {
                val topSafePx = (72f * density).toInt()
                val bottomSafePx = (156f * density).toInt()
                val availH = (containerH - railHeightPx - topSafePx - bottomSafePx).coerceAtLeast(0)
                return Triple(topSafePx, bottomSafePx, availH)
            }

            val topTabTitles = mutableStateOf<List<String>>(emptyList())
            val selectedTopTabIndex = mutableIntStateOf(0)
            val topBackgroundSnapshot = mutableStateOf<Bitmap?>(null, neverEqualPolicy())
            var topComposeView: View? = null
            var topPopupWindow: PopupWindow? = null
            var lastTopPopupX = Int.MIN_VALUE
            var lastTopPopupY = Int.MIN_VALUE
            var lastTopPopupW = -1
            val topBarHeightPx = (48f * activity.resources.displayMetrics.density).toInt()
            var activeTopTabStrip: ViewGroup? = null
            var activeSearchBtn: View? = null
            var topBmpA: Bitmap? = null
            var topBmpB: Bitmap? = null
            var topUiBmp: Bitmap? = null
            val topSvBmps = arrayOfNulls<Bitmap>(4)
            var topUseA = true
            var isTopCopying = false

            val seekProgressState = androidx.compose.runtime.mutableFloatStateOf(0f)
            val seekBackgroundSnapshot = mutableStateOf<Bitmap?>(null, neverEqualPolicy())
            var seekComposeView: View? = null
            var seekPopupWindow: PopupWindow? = null
            var lastSeekPopupX = Int.MIN_VALUE
            var lastSeekPopupY = Int.MIN_VALUE
            var lastSeekPopupW = -1
            val seekBarHeightPx = (36f * activity.resources.displayMetrics.density).toInt()
            var activeSeekBar: android.widget.SeekBar? = null
            var activeVsb: View? = null
            var isSeekScrubbing = false
            val isSeekPressedState = mutableStateOf(false)
            var hookedSeekBarClassName: String? = null
            var hookedDecorTouchClassName: String? = null
            var seekBmpA: Bitmap? = null
            var seekBmpB: Bitmap? = null
            var seekUiBmp: Bitmap? = null
            val seekSvBmps = arrayOfNulls<Bitmap>(4)
            var seekUseA = true
            var isSeekCopying = false
            var lastUserTouchTime = 0L
            var isNavInteracting = false

            fun updateIsDark(): Boolean {
                // Feed (tab 0) and Camera/Create (tab 2) are ALWAYS dark mode (white icons) like native TikTok
                if (selectedTabIndex.intValue == 0 || selectedTabIndex.intValue == 2) {
                    return true
                }
                // Other tabs (Inbox, Profile, Friends) follow system night mode
                val isNight = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
                return isNight
            }

            val va8Id = getId("va8")
            val wrapperId = getId("view_pager_layout_wrapper")
            val vpcId = getId("viewpager_container")
            val yj_Id = getId("yj_")
            val dw4Id = getId("dw4")
            val e8jId = getId("e8j")
            val xt7Id = getId("xt7")
            val cj3Id = getId("cj3")
            val cpbId = getId("cpb")
            val wxzId = getId("wxz")
            val ctnId = getId("ctn")
            val lkdId = getId("lkd")
            val lkkId = getId("lkk")
            val vsbId = getId("video_seek_bar")
            val kgdId = getId("kgd")
            val kayId = getId("kay")
            val widgetContainerId = getId("widget_container")
            val topWidgetId = getId("top_widget_container")

            // Expand video pager layout to full parent height so videos flow behind the floating bar
            var wrapperListenerAttached = false
            decorView.viewTreeObserver.addOnGlobalLayoutListener {
                if (!wrapperListenerAttached && wrapperId != 0) {
                    val wrapper = decorView.findViewById<View>(wrapperId)
                    if (wrapper != null) {
                        wrapperListenerAttached = true
                        wrapper.addOnLayoutChangeListener { v, _, top, _, bottom, _, _, _, _ ->
                            val parent = v.parent as? View ?: return@addOnLayoutChangeListener
                            val targetHeight = parent.height
                            if (targetHeight > 0 && (bottom - top) != targetHeight) {
                                v.post {
                                    val lp = v.layoutParams
                                    if (lp != null && lp.height != targetHeight) {
                                        Log.i(TAG, "Expanding video layout wrapper from ${bottom - top} to $targetHeight")
                                        lp.height = targetHeight
                                        if (lp is ViewGroup.MarginLayoutParams) {
                                            lp.bottomMargin = 0
                                        }
                                        v.layoutParams = lp
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Permanently hide original bar, its children, and divider line on every frame,
            // synchronize selected tab index, and hide compose bar when camera is active
            // Permanently block touches on original bar once (not on every pre-draw frame)
            originalBar.setOnTouchListener { _, _ -> true }

            var preDrawCount = 0
            var lastSpacerCheckTime = 0L
            var lastSpacerTabIndex = -1
            var cachedVa8: View? = null
            var lastVa8LookupTime = 0L
            var cachedWrapper: View? = null
            var lastWrapperLookupTime = 0L
            var cachedVpc: ViewGroup? = null
            var lastVpcLookupTime = 0L
            var cachedVsb: View? = null
            var lastVsbLookupTime = 0L
            var cachedSearchBtn: View? = null
            var lastSearchLookupTime = 0L
            var lastWidgetCheckTime = 0L
            var lastWidgetTabIndex = -1
            val spacerIds = intArrayOf(dw4Id, e8jId, xt7Id, cj3Id, cpbId, wxzId, ctnId).filter { it != 0 }.toIntArray()
            val rvClassCache = WeakHashMap<Class<*>, Boolean>()
            fun isRecyclerViewClass(v: View): Boolean {
                val cls = v.javaClass
                rvClassCache[cls]?.let { return it }
                var cur: Class<*>? = cls
                var matched = false
                while (cur != null && cur != Any::class.java) {
                    if (cur.name.contains("RecyclerView")) {
                        matched = true
                        break
                    }
                    cur = cur.superclass
                }
                rvClassCache[cls] = matched
                return matched
            }
            val preDrawHider = ViewTreeObserver.OnPreDrawListener {
                preDrawCount++
                if (preDrawCount % 30 == 0) refreshConfig(activity, force = true)
                val nowPreDraw = SystemClock.uptimeMillis()
                val curTabIdx = selectedTabIndex.intValue
                val isVideoFeedTab = curTabIdx == 0 || curTabIdx == 1
                // 1. Sync PopupWindow visibility & exact position with container, original bar, camera, and overlays
                val bar = if (originalBar.isAttachedToWindow) originalBar else (findOriginalBar() ?: originalBar)
                val va8 = if (va8Id != 0) {
                    val existing = cachedVa8
                    if (existing != null && existing.isAttachedToWindow) {
                        existing
                    } else if (nowPreDraw - lastVa8LookupTime >= 500L) {
                        lastVa8LookupTime = nowPreDraw
                        decorView.findViewById<View>(va8Id).also { cachedVa8 = it }
                    } else {
                        null
                    }
                } else {
                    null
                }
                val isVa8Ancestor = if (va8 != null) {
                    var p: ViewParent? = originalBar.parent
                    var found = false
                    while (p != null) {
                        if (p === va8) { found = true; break }
                        p = p.parent
                    }
                    found
                } else false
                val isCameraActive = (va8 != null && isVa8Ancestor && !va8.isShown)
                val isOriginalBarHidden = (bar == null || !bar.isAttachedToWindow || bar.visibility == View.GONE ||
                    bar.translationY > 8f || kotlin.math.abs(bar.translationX) > 8f ||
                    container.translationY > 8f || kotlin.math.abs(container.translationX) > 8f ||
                    container.alpha < 0.1f)

                val cLoc = IntArray(2)
                container.getLocationOnScreen(cLoc)
                val densityPre = activity.resources.displayMetrics.density
                val navPos = configState.value.navBarPosition
                val isSideRail = when (navPos) {
                    LiquidConfig.NAV_POS_LEFT, LiquidConfig.NAV_POS_RIGHT -> true
                    LiquidConfig.NAV_POS_BOTTOM -> false
                    else -> container.width >= (600f * densityPre).toInt() && container.width > container.height
                }
                if (isVerticalBarState.value != isSideRail) {
                    isVerticalBarState.value = isSideRail
                    Log.i(TAG, "Switched Liquid Glass nav bar layout: ${if (isSideRail) "vertical side rail" else "horizontal bottom bar"} (container=${container.width}x${container.height}, mode=$navPos)")
                }
                activeRailSide = if (!isSideRail) 0 else if (navPos == LiquidConfig.NAV_POS_RIGHT) 2 else 1
                val targetW = if (isSideRail) railWidthPx else container.width
                val targetH = if (isSideRail) railHeightPx else barHeightPx
                val sideMarginPx = (8f * densityPre).toInt()
                val targetX = if (isSideRail) {
                    if (navPos == LiquidConfig.NAV_POS_RIGHT) cLoc[0] + container.width - railWidthPx - sideMarginPx
                    else cLoc[0] + sideMarginPx
                } else {
                    cLoc[0]
                }
                val targetY = if (isSideRail) {
                    val (topSafePx, _, availH) = railSafeBounds(container.height, densityPre)
                    cLoc[1] + topSafePx + (availH * railYFraction).toInt()
                } else {
                    cLoc[1] + container.height - container.paddingBottom - barHeightPx
                }

                // Check if any visible overlay (Comments sheet, Story/Gallery picker, sub-pages) is drawn above container at the bottom bar area
                var isOccluded = false
                var occluderInfo = ""
                if (container.isShown && targetW > 0) {
                    val sibLoc = IntArray(2)
                    fun hasVisibleOverlap(v: View): Boolean {
                        if (v.visibility != View.VISIBLE || v.alpha <= 0.05f || v.width <= 0 || v.height <= 0 || v.id == vsbId) {
                            return false
                        }
                        if (isRecyclerViewClass(v)) return false
                        v.getLocationOnScreen(sibLoc)
                        val l = sibLoc[0]
                        val t = sibLoc[1]
                        val r = l + v.width
                        val b = t + v.height
                        if (r <= targetX || l >= targetX + targetW || b <= targetY || t >= targetY + targetH) {
                            return false
                        }
                        val bg = v.background
                        @Suppress("DEPRECATION")
                        if (bg != null && bg.opacity != android.graphics.PixelFormat.TRANSPARENT) {
                            val entry = try { res.getResourceEntryName(v.id) } catch (_: Throwable) { "${v.id}" }
                            occluderInfo = "${v.javaClass.simpleName}:$entry($l,$t,$r,$b)"
                            return true
                        }
                        if (v !is ViewGroup) {
                            val entry = try { res.getResourceEntryName(v.id) } catch (_: Throwable) { "${v.id}" }
                            occluderInfo = "${v.javaClass.simpleName}:$entry($l,$t,$r,$b)"
                            return true
                        }
                        for (ci in 0 until v.childCount) {
                            if (hasVisibleOverlap(v.getChildAt(ci))) return true
                        }
                        return false
                    }

                    var cur: View = container
                    var p = cur.parent as? ViewGroup
                    while (p != null && !isOccluded) {
                        val idx = p.indexOfChild(cur)
                        if (idx >= 0) {
                            for (si in idx + 1 until p.childCount) {
                                if (hasVisibleOverlap(p.getChildAt(si))) {
                                    isOccluded = true
                                    break
                                }
                            }
                        }
                        if (p === decorView) break
                        cur = p
                        p = p.parent as? ViewGroup
                    }
                }

                val isStopped = stoppedActivities[activity] == true
                val otherAppWindowFocused = if (activity.hasWindowFocus()) {
                    false
                } else {
                    hasOtherFocusedAppWindow(activity, decorView, arrayOf(popupWindow, topPopupWindow, seekPopupWindow))
                }
                val shouldShowBar = configState.value.enabled && container.isShown && decorView.windowVisibility == View.VISIBLE && !isStopped &&
                    !isCameraActive && !otherAppWindowFocused && !isOccluded &&
                    !activity.isFinishing && !activity.isDestroyed
                if (!shouldShowBar && preDrawCount % 60 == 1) {
                    Log.i(TAG, "HideBar: shown=${container.isShown} winVis=${decorView.windowVisibility} stopped=$isStopped cam=$isCameraActive origHidden=$isOriginalBarHidden(vis=${bar?.visibility},ty=${bar?.translationY},cty=${container.translationY},ca=${container.alpha}) occluded=$isOccluded[$occluderInfo] otherAppFocus=$otherAppWindowFocused focus=${activity.hasWindowFocus()}")
                }
                val pw = popupWindow
                if (pw != null) {
                    if (!shouldShowBar) {
                        if (pw.isShowing) {
                            try { pw.dismiss() } catch (_: Throwable) {}
                        }
                        if (activeComposeView?.visibility != View.GONE) {
                            activeComposeView?.visibility = View.GONE
                        }
                    } else {
                        if (activeComposeView?.visibility != View.VISIBLE) {
                            activeComposeView?.visibility = View.VISIBLE
                        }
                        if (targetW > 0 && decorView.windowToken != null) {
                            if (!pw.isShowing) {
                                try {
                                    pw.width = targetW
                                    pw.height = targetH
                                    pw.showAtLocation(decorView, Gravity.TOP or Gravity.START, targetX, targetY)
                                    lastPopupX = targetX
                                    lastPopupY = targetY
                                    lastPopupW = targetW
                                    lastPopupH = targetH
                                } catch (t: Throwable) {
                                    Log.e(TAG, "Failed to show PopupWindow", t)
                                }
                            } else if (targetX != lastPopupX || targetY != lastPopupY || targetW != lastPopupW || targetH != lastPopupH) {
                                try {
                                    pw.update(targetX, targetY, targetW, targetH)
                                    lastPopupX = targetX
                                    lastPopupY = targetY
                                    lastPopupW = targetW
                                    lastPopupH = targetH
                                } catch (_: Throwable) {}
                            }
                        }
                    }
                }

                // 2. Keep video wrapper expanded to full height (video tabs only, cached)
                if (isVideoFeedTab && wrapperId != 0) {
                    val wrapper = cachedWrapper?.takeIf { it.isAttachedToWindow } ?: run {
                        if (nowPreDraw - lastWrapperLookupTime >= 250L) {
                            lastWrapperLookupTime = nowPreDraw
                            decorView.findViewById<View>(wrapperId).also { cachedWrapper = it }
                        } else null
                    }
                    if (wrapper != null) {
                        val parent = wrapper.parent as? View
                        val targetHeight = parent?.height ?: 0
                        if (targetHeight > 0 && wrapper.height != targetHeight) {
                            val lp = wrapper.layoutParams
                            if (lp != null && lp.height != targetHeight) {
                                lp.height = targetHeight
                                if (lp is ViewGroup.MarginLayoutParams) {
                                    lp.bottomMargin = 0
                                }
                                wrapper.layoutParams = lp
                            }
                        }
                    }
                }

                // 3. Remove bottom spacer inside viewpager_container (video tabs only, cached)
                val vpc = if (isVideoFeedTab && vpcId != 0) {
                    cachedVpc?.takeIf { it.isAttachedToWindow } ?: run {
                        if (nowPreDraw - lastVpcLookupTime >= 250L) {
                            lastVpcLookupTime = nowPreDraw
                            decorView.findViewById<ViewGroup>(vpcId).also { cachedVpc = it }
                        } else null
                    }
                } else null
                if (vpc != null && vpc.childCount >= 3) {
                    val lastIdx = vpc.childCount - 1
                    val lastChild = vpc.getChildAt(lastIdx)
                    if (lastChild != null && lastChild !is ViewGroup && lastChild !is TextView && lastChild !is ImageView) {
                        if (lastChild.visibility != View.GONE) lastChild.visibility = View.GONE
                        val clp = lastChild.layoutParams
                        if (clp != null && clp.height != 0) {
                            clp.height = 0
                            lastChild.layoutParams = clp
                        }
                        if (vpc.childCount >= 4) {
                            vpc.removeView(lastChild)
                            vpc.requestLayout()
                            Log.i(TAG, "Removed child $lastIdx spacer from vpc and requested layout")
                        }
                    }
                }

                // 4. Consolidated & throttled bottom spacer collapse across all tabs (single pass, skips RecyclerView subtrees)
                val decorW = decorView.width
                val decorH = decorView.height
                val nowSpacer = SystemClock.uptimeMillis()
                val shouldCheckSpacers = (nowSpacer - lastSpacerCheckTime >= 500L) || (selectedTabIndex.intValue != lastSpacerTabIndex)
                if (shouldCheckSpacers) {
                    lastSpacerCheckTime = nowSpacer
                    lastSpacerTabIndex = selectedTabIndex.intValue
                    if (wrapperId != 0) {
                        val wrapper = decorView.findViewById<ViewGroup>(wrapperId)
                        if (wrapper != null && topWidgetId != 0) {
                            val tw = wrapper.findViewById<View>(topWidgetId)
                            if (tw != null && tw.paddingBottom != 0) {
                                tw.setPadding(tw.paddingLeft, tw.paddingTop, tw.paddingRight, 0)
                            }
                        }
                    }
                    val decScreenLoc = IntArray(2)
                    decorView.getLocationOnScreen(decScreenLoc)
                    val screenBottom = decScreenLoc[1] + decorH
                    val spacerLoc = IntArray(2)
                    fun isSpacerLike(v: View): Boolean {
                        if (v is ViewGroup && v.childCount > 0) return false
                        if (v is TextView || v is ImageView) return false
                        if (v.height !in 40..320) return false
                        if (decorW > 0 && v.width in 1 until decorW / 2) return false
                        if (decorH > 0) {
                            v.getLocationOnScreen(spacerLoc)
                            if (spacerLoc[1] < screenBottom - 360) return false
                        }
                        return true
                    }
                    fun collapseSpacersSinglePass(root: View) {
                        if (root.visibility == View.GONE) return
                        if (isRecyclerViewClass(root)) return
                        val rid = root.id
                        var matched = false
                        if (rid != View.NO_ID) {
                            for (sid in spacerIds) {
                                if (rid == sid && isSpacerLike(root)) {
                                    matched = true
                                    break
                                }
                            }
                        }
                        if (!matched &&
                            decorW > 0 && decorH > 0 &&
                            root !is ViewGroup &&
                            root !is TextView &&
                            root !is ImageView &&
                            !root.isClickable &&
                            root.visibility == View.VISIBLE &&
                            root.width >= decorW / 2 &&
                            root.height in 40..240
                        ) {
                            root.getLocationOnScreen(spacerLoc)
                            if (spacerLoc[1] >= screenBottom - 320 && spacerLoc[1] + root.height <= screenBottom + 8) {
                                matched = true
                            }
                        }
                        if (matched) {
                            if (root.visibility != View.GONE) root.visibility = View.GONE
                            val lp = root.layoutParams
                            if (lp != null && lp.height != 0) {
                                lp.height = 0
                                root.layoutParams = lp
                            }
                            return
                        }
                        if (root is ViewGroup) {
                            for (ci in 0 until root.childCount) {
                                collapseSpacersSinglePass(root.getChildAt(ci))
                            }
                        }
                    }
                    collapseSpacersSinglePass(decorView)

                    // Ensure Messages/Inbox lists flow cleanly behind the glass navbar with no bottom clip
                    if (selectedTabIndex.intValue == 3) {
                        fun unclipInboxLists(root: View) {
                            if (root.visibility != View.VISIBLE) return
                            if (isRecyclerViewClass(root) && root is ViewGroup) {
                                if (root.clipToPadding) root.clipToPadding = false
                                if (root.clipChildren) root.clipChildren = false
                                var p = root.parent as? ViewGroup
                                var depth = 0
                                while (p != null && p !== decorView && p !== container && depth < 2) {
                                    if (p.clipToPadding) p.clipToPadding = false
                                    if (p.clipChildren) p.clipChildren = false
                                    if (p.paddingBottom in 32..240) {
                                        p.setPadding(p.paddingLeft, p.paddingTop, p.paddingRight, 0)
                                    }
                                    val plp = p.layoutParams as? ViewGroup.MarginLayoutParams
                                    if (plp != null && plp.bottomMargin in 32..240) {
                                        plp.bottomMargin = 0
                                        p.layoutParams = plp
                                    }
                                    p = p.parent as? ViewGroup
                                    depth++
                                }
                                return
                            }
                            if (root is ViewGroup) {
                                for (ci in 0 until root.childCount) {
                                    unclipInboxLists(root.getChildAt(ci))
                                }
                            }
                        }
                        unclipInboxLists(decorView)
                    }
                }

                // 4c. Remove extra bottomMargin on Story progress bar containers (lkd/lkk) (video tabs only, throttled)
                val shouldCheckWidgets = isVideoFeedTab && ((nowPreDraw - lastWidgetCheckTime >= 250L) || (curTabIdx != lastWidgetTabIndex))
                if (shouldCheckWidgets) {
                    lastWidgetCheckTime = nowPreDraw
                    lastWidgetTabIndex = curTabIdx
                    for (storyBarId in intArrayOf(lkdId, lkkId)) {
                        if (storyBarId != 0) {
                            decorView.findViewById<View>(storyBarId)?.let { storyBar ->
                                if (storyBar.height in 1..120) {
                                    val lp = storyBar.layoutParams as? ViewGroup.MarginLayoutParams
                                    if (lp != null && lp.bottomMargin != 0) {
                                        lp.bottomMargin = 0
                                        storyBar.layoutParams = lp
                                    }
                                }
                            }
                        }
                    }

                    // 4d. Offset all widget_container instances above the floating navbar via bottomMargin
                    if (widgetContainerId != 0) {
                        val density = activity.resources.displayMetrics.density
                        val normalMargin = if (isSideRail) {
                            (12f * density).toInt()
                        } else {
                            ((configState.value.bottomOffsetDp + 16f) * density).toInt()
                        }
                        fun applyWidgetMargin(root: View) {
                            if (isRecyclerViewClass(root)) return
                            if (root.id == widgetContainerId) {
                                val tw = if (topWidgetId != 0) root.findViewById<View>(topWidgetId) else null
                                val internalGap = if (root.height > 0 && tw != null && tw.bottom > 0) {
                                    (root.height - tw.bottom).coerceAtLeast(0)
                                } else {
                                    0
                                }
                                val targetWidgetMargin = (normalMargin - internalGap).coerceAtLeast(0)
                                val lp = root.layoutParams as? ViewGroup.MarginLayoutParams
                                if (lp != null && lp.bottomMargin != targetWidgetMargin) {
                                    lp.bottomMargin = targetWidgetMargin
                                    root.layoutParams = lp
                                }
                            }
                            if (root is ViewGroup) {
                                for (ci in 0 until root.childCount) {
                                    applyWidgetMargin(root.getChildAt(ci))
                                }
                            }
                        }
                        applyWidgetMargin(decorView)
                    }
                }

                // 5. Lift video_seek_bar above the floating liquid navbar and host AndroidLiquidGlass LiquidSlider over it (video tabs only, cached)
                val vsb = if (isVideoFeedTab && vsbId != 0) {
                    cachedVsb?.takeIf { it.isAttachedToWindow } ?: run {
                        if (nowPreDraw - lastVsbLookupTime >= 250L) {
                            lastVsbLookupTime = nowPreDraw
                            container.findViewById<View>(vsbId).also { cachedVsb = it }
                        } else null
                    }
                } else null
                var seekShown = false
                if (vsb != null) {
                    val density = activity.resources.displayMetrics.density
                    val lp = vsb.layoutParams as? ViewGroup.MarginLayoutParams
                    val targetMargin = if (isSideRail) {
                        (8f * density).toInt()
                    } else {
                        ((configState.value.bottomOffsetDp + 4f) * density).toInt()
                    }
                    if (lp != null && lp.bottomMargin != targetMargin) {
                        lp.bottomMargin = targetMargin
                        vsb.layoutParams = lp
                    }
                    if (activeComposeView != null && container.indexOfChild(vsb) < container.indexOfChild(activeComposeView)) {
                        vsb.bringToFront()
                    }
                    fun findSeekBar(v: View): android.widget.SeekBar? {
                        if (v is android.widget.SeekBar) return v
                        if (v is ViewGroup) {
                            for (ci in 0 until v.childCount) {
                                findSeekBar(v.getChildAt(ci))?.let { return it }
                            }
                        }
                        return null
                    }
                    val seekBar = findSeekBar(vsb)
                    activeSeekBar = seekBar
                    activeVsb = vsb
                    if (hookedDecorTouchClassName != decorView.javaClass.name) {
                        hookedDecorTouchClassName = decorView.javaClass.name
                        val decorTouchMethod = findMethodInHierarchy(decorView.javaClass, "dispatchTouchEvent", MotionEvent::class.java)
                        if (decorTouchMethod != null) {
                            val touchSlop = android.view.ViewConfiguration.get(activity).scaledTouchSlop
                            val hitPadPx = 28f * activity.resources.displayMetrics.density
                            var downX = 0f
                            var downY = 0f
                            var trackingSeekTouch = false
                            XposedBridge.hookMethod(decorTouchMethod, object : XC_MethodHook() {
                                override fun beforeHookedMethod(param: MethodHookParam) {
                                    if (param.thisObject !== decorView) return
                                    val ev = param.args[0] as? MotionEvent ?: return
                                    lastUserTouchTime = SystemClock.uptimeMillis()
                                    when (ev.actionMasked) {
                                        MotionEvent.ACTION_DOWN -> {
                                            val v = activeVsb
                                            val sb = activeSeekBar
                                            if (v != null && v.isShown && sb != null && sb.max > 0) {
                                                val loc = IntArray(2)
                                                v.getLocationOnScreen(loc)
                                                val rx = ev.rawX
                                                val ry = ev.rawY
                                                if (rx >= loc[0] - hitPadPx && rx <= loc[0] + v.width + hitPadPx &&
                                                    ry >= loc[1] - hitPadPx && ry <= loc[1] + v.height + hitPadPx
                                                ) {
                                                    downX = rx
                                                    downY = ry
                                                    trackingSeekTouch = true
                                                    isSeekPressedState.value = true
                                                }
                                            }
                                        }
                                        MotionEvent.ACTION_MOVE -> {
                                            if (trackingSeekTouch) {
                                                val dx = kotlin.math.abs(ev.rawX - downX)
                                                val dy = kotlin.math.abs(ev.rawY - downY)
                                                if (dy > touchSlop && dy > dx * 1.5f) {
                                                    trackingSeekTouch = false
                                                    isSeekPressedState.value = false
                                                } else {
                                                    if (!isSeekPressedState.value) {
                                                        isSeekPressedState.value = true
                                                    }
                                                    activeSeekBar?.let { sb ->
                                                        if (sb.max > 0) {
                                                            seekProgressState.floatValue = (sb.progress.toFloat() / sb.max.toFloat()).coerceIn(0f, 1f)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                            if (trackingSeekTouch || isSeekPressedState.value) {
                                                trackingSeekTouch = false
                                                isSeekPressedState.value = false
                                            }
                                        }
                                    }
                                }
                            })
                            Log.i(TAG, "Hooked decorView.dispatchTouchEvent for seekbar press tracking")
                        }
                    }
                    if (shouldShowBar && configState.value.liquidSeekBar && vsb.isShown && seekBar != null && seekBar.max > 0) {
                        seekShown = true
                        if (vsb.alpha != 0f) vsb.alpha = 0f
                        val frac = (seekBar.progress.toFloat() / seekBar.max.toFloat()).coerceIn(0f, 1f)
                        if (kotlin.math.abs(seekProgressState.floatValue - frac) > 0.001f) {
                            seekProgressState.floatValue = frac
                        }
                        val vsbLoc = IntArray(2)
                        vsb.getLocationOnScreen(vsbLoc)
                        val seekTargetY = vsbLoc[1] + (vsb.height - seekBarHeightPx) / 2
                        val spw = seekPopupWindow
                        if (spw != null && targetW > 0 && decorView.windowToken != null) {
                            if (seekComposeView?.visibility != View.VISIBLE) {
                                seekComposeView?.visibility = View.VISIBLE
                            }
                            if (!spw.isShowing) {
                                try {
                                    spw.width = targetW
                                    spw.height = seekBarHeightPx
                                    spw.showAtLocation(decorView, Gravity.TOP or Gravity.START, targetX, seekTargetY)
                                    lastSeekPopupX = targetX
                                    lastSeekPopupY = seekTargetY
                                    lastSeekPopupW = targetW
                                } catch (t: Throwable) {
                                    Log.e(TAG, "Failed to show seekPopupWindow", t)
                                }
                            } else if (targetX != lastSeekPopupX || seekTargetY != lastSeekPopupY || targetW != lastSeekPopupW) {
                                try {
                                    spw.update(targetX, seekTargetY, targetW, seekBarHeightPx)
                                    lastSeekPopupX = targetX
                                    lastSeekPopupY = seekTargetY
                                    lastSeekPopupW = targetW
                                } catch (_: Throwable) {}
                            }
                        }
                    } else {
                        if (vsb.alpha != 1f) vsb.alpha = 1f
                    }
                }
                if (!seekShown) {
                    if (isSeekPressedState.value) {
                        Log.i(TAG, "!seekShown reset pressed=false")
                        isSeekPressedState.value = false
                    }
                    val spw = seekPopupWindow
                    if (spw != null && spw.isShowing) {
                        try { spw.dismiss() } catch (_: Throwable) {}
                    }
                    if (seekComposeView?.visibility != View.GONE) {
                        seekComposeView?.visibility = View.GONE
                    }
                }

                // 6. Host Liquid Glass Top Bar (Following / For You + Search) in topPopupWindow (Home tab only, cached)
                var hsv: android.widget.HorizontalScrollView? = null
                var searchBtn: View? = null
                var tabStrip: ViewGroup? = null
                if (shouldShowBar && configState.value.liquidTopBar && curTabIdx == 0) {
                    fun findSearchBtnStructural(root: View): View? {
                        if (isRecyclerViewClass(root)) return null
                        if (root is android.widget.ImageView &&
                            root.isShown &&
                            root.isClickable &&
                            root.contentDescription?.toString()?.equals("Search", ignoreCase = true) == true
                        ) {
                            val loc = IntArray(2)
                            root.getLocationOnScreen(loc)
                            if (loc[1] in 0..400) return root
                        }
                        if (root is ViewGroup) {
                            for (ci in 0 until root.childCount) {
                                findSearchBtnStructural(root.getChildAt(ci))?.let { return it }
                            }
                        }
                        return null
                    }
                    fun isValidSearchBtn(v: View?): Boolean =
                        v != null && v.isAttachedToWindow && v.isShown && v.contentDescription?.toString()?.equals("Search", ignoreCase = true) == true

                    searchBtn = cachedSearchBtn?.takeIf { isValidSearchBtn(it) } ?: run {
                        if (nowPreDraw - lastSearchLookupTime >= 300L) {
                            lastSearchLookupTime = nowPreDraw
                            ((if (kgdId != 0) decorView.findViewById<View>(kgdId)?.takeIf { isValidSearchBtn(it) } else null)
                                ?: (if (kayId != 0) decorView.findViewById<View>(kayId)?.takeIf { isValidSearchBtn(it) } else null)
                                ?: findSearchBtnStructural(decorView)).also { cachedSearchBtn = it }
                        } else null
                    }
                    val topParent = searchBtn?.parent as? ViewGroup
                    fun findHsv(v: View): android.widget.HorizontalScrollView? {
                        if (v is android.widget.HorizontalScrollView) return v
                        if (v is ViewGroup) {
                            for (ci in 0 until v.childCount) {
                                findHsv(v.getChildAt(ci))?.let { return it }
                            }
                        }
                        return null
                    }
                    hsv = topParent?.let { findHsv(it) }
                    tabStrip = hsv?.getChildAt(0) as? ViewGroup
                }
                activeTopTabStrip = tabStrip
                activeSearchBtn = searchBtn

                val showTopBar = shouldShowBar && configState.value.liquidTopBar &&
                    curTabIdx == 0 &&
                    searchBtn != null && searchBtn.isShown &&
                    hsv != null && hsv.isShown &&
                    tabStrip != null && tabStrip.childCount > 0

                if (showTopBar && hsv != null && searchBtn != null && tabStrip != null) {
                    if (hsv.alpha != 0f) hsv.alpha = 0f
                    if (searchBtn.alpha != 0f) searchBtn.alpha = 0f

                    val titles = ArrayList<String>(tabStrip.childCount)
                    var selTop = 0
                    for (ti in 0 until tabStrip.childCount) {
                        val tab = tabStrip.getChildAt(ti)
                        val tv = tab.findViewById<android.widget.TextView>(android.R.id.text1)
                        titles.add(tv?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() } ?: "Tab ${ti + 1}")
                        if (tab.isSelected) selTop = ti
                    }
                    if (topTabTitles.value != titles) {
                        topTabTitles.value = titles
                    }
                    if (selectedTopTabIndex.intValue != selTop) {
                        selectedTopTabIndex.intValue = selTop
                    }

                    val hsvLoc = IntArray(2)
                    hsv.getLocationOnScreen(hsvLoc)
                    val topTargetY = hsvLoc[1] + ((hsv.height - topBarHeightPx) / 2).coerceAtLeast(0)
                    val tpw = topPopupWindow
                    if (tpw != null && targetW > 0 && decorView.windowToken != null) {
                        if (topComposeView?.visibility != View.VISIBLE) {
                            topComposeView?.visibility = View.VISIBLE
                        }
                        if (!tpw.isShowing) {
                            try {
                                tpw.width = targetW
                                tpw.height = topBarHeightPx
                                tpw.showAtLocation(decorView, Gravity.TOP or Gravity.START, targetX, topTargetY)
                                lastTopPopupX = targetX
                                lastTopPopupY = topTargetY
                                lastTopPopupW = targetW
                            } catch (t: Throwable) {
                                Log.e(TAG, "Failed to show topPopupWindow", t)
                            }
                        } else if (targetX != lastTopPopupX || topTargetY != lastTopPopupY || targetW != lastTopPopupW) {
                            try {
                                tpw.update(targetX, topTargetY, targetW, topBarHeightPx)
                                lastTopPopupX = targetX
                                lastTopPopupY = topTargetY
                                lastTopPopupW = targetW
                            } catch (_: Throwable) {}
                        }
                    }
                } else {
                    if (hsv != null && hsv.alpha == 0f) hsv.alpha = 1f
                    if (searchBtn != null && searchBtn.alpha == 0f) searchBtn.alpha = 1f
                    val tpw = topPopupWindow
                    if (tpw != null && tpw.isShowing) {
                        try { tpw.dismiss() } catch (_: Throwable) {}
                    }
                    if (topComposeView?.visibility != View.GONE) {
                        topComposeView?.visibility = View.GONE
                    }
                }

                // 3. Keep original TikTok bar invisible (preserve View.GONE so we detect when TikTok hides it), zero its layout height, and sync tab selection
                if (bar != null) {
                    if (bar.visibility == View.VISIBLE) bar.visibility = View.INVISIBLE
                    if (bar.alpha != 0f) bar.alpha = 0f
                    val lp = bar.layoutParams
                    if (lp != null && lp.height != 0) {
                        lp.height = 0
                        bar.layoutParams = lp
                    }

                    // Extract & update authentic TikTok tab drawables
                    if (bar.childCount >= 5) {
                        fun hasUsableDrawable(v: ImageView): Boolean {
                            val d = v.drawable ?: return false
                            return (d is BitmapDrawable && d.bitmap != null && !d.bitmap.isRecycled) ||
                                (d.intrinsicWidth > 0 && d.intrinsicHeight > 0)
                        }
                        fun findBestImageView(root: View): ImageView? {
                            var fallback: ImageView? = null
                            fun walk(v: View): ImageView? {
                                if (v is ImageView && v.visibility == View.VISIBLE && hasUsableDrawable(v)) {
                                    if (v.javaClass == ImageView::class.java) return v
                                    if (fallback == null) fallback = v
                                }
                                if (v is ViewGroup) {
                                    for (ci in 0 until v.childCount) {
                                        walk(v.getChildAt(ci))?.let { return it }
                                    }
                                }
                                return null
                            }
                            return walk(root) ?: fallback
                        }
                        for (i in 0 until 5) {
                            val child = bar.getChildAt(i) ?: continue
                            val iv = findBestImageView(child) ?: continue
                            val d = iv.drawable ?: continue
                            val sel = child.isSelected
                            if (d !== lastDrawables[i] || sel != lastSelected[i] || tabBitmaps[i] == null) {
                                lastDrawables[i] = d
                                lastSelected[i] = sel
                                try {
                                    val rawBmp = if (d is BitmapDrawable && d.bitmap != null && !d.bitmap.isRecycled) {
                                        d.bitmap
                                    } else {
                                        val w = d.intrinsicWidth.takeIf { it > 0 } ?: 126
                                        val h = d.intrinsicHeight.takeIf { it > 0 } ?: 126
                                        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                                        val c = android.graphics.Canvas(b)
                                        val oldBounds = d.bounds
                                        d.setBounds(0, 0, w, h)
                                        d.draw(c)
                                        d.bounds = oldBounds
                                        b
                                    }
                                    val bmp = centerBitmapContent(rawBmp)
                                    if (bmp != null && tabBitmaps[i] != bmp) {
                                        tabBitmaps[i] = bmp
                                        cachedTabBitmaps[i] = bmp
                                    }
                                } catch (e: Throwable) {
                                    Log.e(TAG, "Failed to capture tab $i icon", e)
                                }
                            }
                        }
                    }

                    for (i in 0 until bar.childCount) {
                        val child = bar.getChildAt(i)
                        if (child != null) {
                            if (child.visibility != View.INVISIBLE) child.visibility = View.INVISIBLE
                            if (child.alpha != 0f) child.alpha = 0f
                            if (child.isSelected && selectedTabIndex.intValue != i) {
                                selectedTabIndex.intValue = i
                                isDarkTheme.value = updateIsDark()
                            }
                        }
                    }

                    // Extract Inbox (3) and Friends (1) notification counters / badges
                    fun extractTabBadge(tabView: View?): String? {
                        if (tabView == null) return null
                        var foundText: String? = null
                        var hasDot = false
                        fun walk(v: View) {
                            if (foundText != null) return
                            if (v.visibility == View.GONE) return
                            if (v !== tabView && v.visibility != View.VISIBLE) return
                            if (v is TextView && v.text?.isNotBlank() == true) {
                                val t = v.text.toString().trim()
                                if (t.length <= 5 && t.any { it.isDigit() }) {
                                    foundText = t
                                    return
                                }
                            }
                            if (v !== tabView && v !is ViewGroup && v !is TextView) {
                                if (v.width in 4..45 && v.height in 4..45 && (v.background != null || (v is ImageView && v.drawable != null))) {
                                    hasDot = true
                                }
                            }
                            if (v is ViewGroup) {
                                for (ci in 0 until v.childCount) walk(v.getChildAt(ci))
                            }
                        }
                        walk(tabView)
                        if (foundText != null) return foundText
                        val desc = tabView.contentDescription?.toString()
                        if (!desc.isNullOrEmpty()) {
                            val numMatch = Regex("(\\d+\\+?)").find(desc)
                            if (numMatch != null) return numMatch.value
                        }
                        return if (hasDot) "DOT" else null
                    }
                    if (bar.childCount >= 5) {
                        val newFriendsBadge = extractTabBadge(bar.getChildAt(1))
                        val newInboxBadge = extractTabBadge(bar.getChildAt(3))
                        if (friendsBadgeState.value != newFriendsBadge) {
                            friendsBadgeState.value = newFriendsBadge
                            Log.i(TAG, "Friends badge updated: '$newFriendsBadge'")
                        }
                        if (inboxBadgeState.value != newInboxBadge) {
                            inboxBadgeState.value = newInboxBadge
                            Log.i(TAG, "Inbox badge updated: '$newInboxBadge'")
                        }
                    }
                }
                for (divId in intArrayOf(cphId, e8pId)) {
                    if (divId != 0) {
                        val divider = decorView.findViewById<View>(divId)
                        if (divider != null && (divider.parent === container || divider.parent === bar || (divider.height in 1..12 && (decorW <= 0 || divider.width >= decorW / 2)))) {
                            if (divider.visibility != View.GONE) divider.visibility = View.GONE
                            if (divider.alpha != 0f) divider.alpha = 0f
                            val dlp = divider.layoutParams
                            if (dlp != null && dlp.height != 0) {
                                dlp.height = 0
                                divider.layoutParams = dlp
                            }
                        }
                    }
                }
                true
            }
            decorView.viewTreeObserver.addOnPreDrawListener(preDrawHider)

            val backgroundView = if (yj_Id != 0) container.findViewById<View>(yj_Id) else container.getChildAt(0)

            val moduleLifecycle = activeLifecycleOwner ?: ModuleLifecycleOwner().also {
                activeLifecycleOwner = it
            }

            // Set lifecycle owners across the tree to ensure resolution never fails
            decorView.setViewTreeLifecycleOwner(moduleLifecycle)
            decorView.setViewTreeSavedStateRegistryOwner(moduleLifecycle)
            container.setViewTreeLifecycleOwner(moduleLifecycle)
            container.setViewTreeSavedStateRegistryOwner(moduleLifecycle)

            val backgroundSnapshot = mutableStateOf<Bitmap?>(null, neverEqualPolicy())
            val mainHandler = Handler(Looper.getMainLooper())
            var bmpA: Bitmap? = null
            var bmpB: Bitmap? = null
            val smoothPaint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply {
                isDither = true
            }
            var uiBmp: Bitmap? = null
            val svBmps = arrayOfNulls<Bitmap>(4)
            var useA = true
            var isCopying = false
            var lastCopyTime = 0L
            var lastTopCopyTime = 0L
            var lastSeekCopyTime = 0L
            var lastSeekReleaseTime = 0L
            val compLoc = IntArray(2)
            val decLoc = IntArray(2)
            val topLoc = IntArray(2)
            val sLoc = IntArray(2)
            val svLoc = IntArray(2)
            val compositeCanvas = android.graphics.Canvas()
            val tmpSrcRect = Rect()
            val tmpDstRect = Rect()

            fun allocSmallSvBmp(existing: Bitmap?, svW: Int, svH: Int): Bitmap {
                val maxDim = 160f
                val scale = minOf(1f, maxDim / maxOf(svW, svH).coerceAtLeast(1).toFloat())
                val bw = (svW * scale).toInt().coerceAtLeast(16)
                val bh = (svH * scale).toInt().coerceAtLeast(16)
                if (existing != null && existing.width == bw && existing.height == bh && !existing.isRecycled) {
                    return existing
                }
                return Bitmap.createBitmap(bw, bh, Bitmap.Config.RGB_565)
            }

            fun backdropScaleDiv(): Int {
                val blurDp = configState.value.blurRadiusDp
                return when {
                    blurDp >= 6f -> 4
                    blurDp >= 2f -> 3
                    else -> 2
                }
            }

            val cachedSurfaceViews = ArrayList<WeakReference<SurfaceView>>(4)
            var lastSvScanTime = 0L
            var lastSvScanTab = -1

            fun scanSurfaceViews(root: View, out: MutableList<WeakReference<SurfaceView>>) {
                if (!root.isShown) return
                if (root is SurfaceView && root.width > 0 && root.height > 0) {
                    if (out.size < 4) out.add(WeakReference(root))
                    return
                }
                if (root is ViewGroup) {
                    if (isRecyclerViewClass(root)) return
                    for (ci in 0 until root.childCount) {
                        scanSurfaceViews(root.getChildAt(ci), out)
                    }
                }
            }

            fun collectIntersectingSurfaceViews(
                root: View,
                barScreenRect: Rect,
                out: MutableList<Triple<Surface, RectF, Rect>>
            ) {
                val now = SystemClock.uptimeMillis()
                val curTab = selectedTabIndex.intValue
                val cacheInvalid = cachedSurfaceViews.isEmpty() ||
                    curTab != lastSvScanTab ||
                    (now - lastSvScanTime >= 250L) ||
                    cachedSurfaceViews.any { ref ->
                        val sv = ref.get()
                        sv == null || !sv.isAttachedToWindow || !sv.isShown
                    }
                if (cacheInvalid) {
                    cachedSurfaceViews.clear()
                    scanSurfaceViews(root, cachedSurfaceViews)
                    lastSvScanTime = now
                    lastSvScanTab = curTab
                }
                for (ref in cachedSurfaceViews) {
                    val sv = ref.get() ?: continue
                    if (!sv.isShown || sv.width <= 0 || sv.height <= 0) continue
                    val targetSurface = getActiveVideoSurface(sv)
                    if (targetSurface != null && targetSurface.isValid) {
                        sv.getLocationOnScreen(svLoc)
                        val svLeft = svLoc[0]
                        val svTop = svLoc[1]
                        val svRight = svLeft + sv.width
                        val svBottom = svTop + sv.height
                        val iLeft = maxOf(barScreenRect.left, svLeft)
                        val iTop = maxOf(barScreenRect.top, svTop)
                        val iRight = minOf(barScreenRect.right, svRight)
                        val iBottom = minOf(barScreenRect.bottom, svBottom)
                        if (iLeft < iRight && iTop < iBottom && out.size < 4) {
                            val normCrop = RectF(
                                ((iLeft - svLeft).toFloat() / sv.width).coerceIn(0f, 1f),
                                ((iTop - svTop).toFloat() / sv.height).coerceIn(0f, 1f),
                                ((iRight - svLeft).toFloat() / sv.width).coerceIn(0f, 1f),
                                ((iBottom - svTop).toFloat() / sv.height).coerceIn(0f, 1f)
                            )
                            val dstRect = Rect(
                                iLeft - barScreenRect.left,
                                iTop - barScreenRect.top,
                                iRight - barScreenRect.left,
                                iBottom - barScreenRect.top
                            )
                            if (normCrop.width() > 0f && normCrop.height() > 0f && dstRect.width() > 0 && dstRect.height() > 0) {
                                out.add(Triple(targetSurface, normCrop, dstRect))
                            }
                        }
                    }
                }
            }

            fun requestVideoBackdrop(
                window: android.view.Window,
                uiRect: Rect,
                screenRect: Rect,
                targetBmp: Bitmap,
                curUiBmp: Bitmap,
                svPool: Array<Bitmap?>,
                onComplete: () -> Unit
            ) {
                val svTargets = ArrayList<Triple<Surface, RectF, Rect>>(4)
                val tabIdx = selectedTabIndex.intValue
                if (tabIdx == 0 || tabIdx == 1) {
                    collectIntersectingSurfaceViews(decorView, screenRect, svTargets)
                }

                // Fast zero-copy path when no SurfaceView intersects: PixelCopy directly into
                // the downscaled targetBmp off the main thread.
                if (svTargets.isEmpty()) {
                    try {
                        PixelCopy.request(window, uiRect, targetBmp, { _ ->
                            mainHandler.post { onComplete() }
                        }, copyHandler)
                    } catch (_: Throwable) {
                        mainHandler.post { onComplete() }
                    }
                    return
                }

                val scaleX = targetBmp.width.toFloat() / screenRect.width().coerceAtLeast(1)
                val scaleY = targetBmp.height.toFloat() / screenRect.height().coerceAtLeast(1)

                val remaining = java.util.concurrent.atomic.AtomicInteger(1 + svTargets.size)
                val uiOk = java.util.concurrent.atomic.AtomicBoolean(false)
                val svResults = arrayOfNulls<Triple<Bitmap, RectF, Rect>>(svTargets.size)

                fun finishBatchIfDone() {
                    if (remaining.decrementAndGet() == 0) {
                        compositeCanvas.setBitmap(targetBmp)
                        compositeCanvas.drawColor(android.graphics.Color.BLACK)
                        for (resTriple in svResults) {
                            if (resTriple != null) {
                                val (bmp, normCrop, dstRect) = resTriple
                                tmpSrcRect.set(
                                    (normCrop.left * bmp.width).toInt().coerceIn(0, (bmp.width - 1).coerceAtLeast(0)),
                                    (normCrop.top * bmp.height).toInt().coerceIn(0, (bmp.height - 1).coerceAtLeast(0)),
                                    (normCrop.right * bmp.width).toInt().coerceIn(1, bmp.width.coerceAtLeast(1)),
                                    (normCrop.bottom * bmp.height).toInt().coerceIn(1, bmp.height.coerceAtLeast(1))
                                )
                                if (tmpSrcRect.width() > 0 && tmpSrcRect.height() > 0) {
                                    val dLeft = (dstRect.left * scaleX).toInt()
                                    val dTop = (dstRect.top * scaleY).toInt()
                                    tmpDstRect.set(
                                        dLeft,
                                        dTop,
                                        (dstRect.right * scaleX).toInt().coerceAtLeast(dLeft + 1),
                                        (dstRect.bottom * scaleY).toInt().coerceAtLeast(dTop + 1)
                                    )
                                    compositeCanvas.drawBitmap(bmp, tmpSrcRect, tmpDstRect, smoothPaint)
                                }
                            }
                        }
                        if (uiOk.get()) {
                            compositeCanvas.drawBitmap(curUiBmp, 0f, 0f, null)
                        }
                        compositeCanvas.setBitmap(null)
                        mainHandler.post { onComplete() }
                    }
                }

                try {
                    PixelCopy.request(window, uiRect, curUiBmp, { result ->
                        if (result == PixelCopy.SUCCESS) uiOk.set(true)
                        finishBatchIfDone()
                    }, copyHandler)
                } catch (_: Throwable) {
                    copyHandler.post { finishBatchIfDone() }
                }

                for (idx in svTargets.indices) {
                    val (surface, normCrop, dstRect) = svTargets[idx]
                    val estW = (dstRect.width() / normCrop.width()).toInt().coerceAtLeast(16)
                    val estH = (dstRect.height() / normCrop.height()).toInt().coerceAtLeast(16)
                    val svBmp = allocSmallSvBmp(svPool.getOrNull(idx), estW, estH).also {
                        if (idx < svPool.size) svPool[idx] = it
                    }
                    try {
                        PixelCopy.request(surface, null, svBmp, { result ->
                            if (result == PixelCopy.SUCCESS) {
                                svResults[idx] = Triple(svBmp, normCrop, dstRect)
                            } else {
                                val errKey = System.identityHashCode(surface) * 31 + result
                                if (loggedSurfaceCopyErrors.add(errKey)) {
                                    Log.w(TAG, "PixelCopy(childSurface) failed: code=$result valid=${surface.isValid}")
                                }
                            }
                            finishBatchIfDone()
                        }, copyHandler)
                    } catch (t: Throwable) {
                        copyHandler.post { finishBatchIfDone() }
                    }
                }
            }

            lateinit var composeView: ComposeView

            var lastCopyTabIndex = -1
            var lastTabSwitchTime = 0L
            val frameCallback = object : Choreographer.FrameCallback {
                override fun doFrame(frameTimeNanos: Long) {
                    val window = activity.window
                    val isAttached = composeView.isAttachedToWindow
                    val isVisible = composeView.visibility == View.VISIBLE && composeView.isShown
                    if (isAttached && isVisible && window != null && composeView.width > 0 && composeView.height > 0) {
                        val now = SystemClock.uptimeMillis()
                        if (now - lastConfigCheckTime >= 500) {
                            lastConfigCheckTime = now
                            refreshConfig(activity, force = false)
                        }
                        val avatarIntervalMs = if (profileAvatarBitmap.value != null) 15_000L else 1000L
                        if (selectedTabIndex.intValue == 4 && configState.value.useProfileAvatar && now - lastAvatarCheckTime >= avatarIntervalMs) {
                            lastAvatarCheckTime = now
                            fun isProfileAvatarContainer(v: View?): Boolean {
                                if (v !is ViewGroup || !v.isShown) return false
                                return v.contentDescription?.toString()?.contains("Profile photo", ignoreCase = true) == true
                            }
                            fun findProfileAvatarContainer(root: View): ViewGroup? {
                                if (!root.isShown) return null
                                if (isRecyclerViewClass(root)) return null
                                if (isProfileAvatarContainer(root)) return root as ViewGroup
                                if (root is ViewGroup) {
                                    for (ci in 0 until root.childCount) {
                                        findProfileAvatarContainer(root.getChildAt(ci))?.let { return it }
                                    }
                                }
                                return null
                            }
                            val avatarBtn = (if (dvId != 0) decorView.findViewById<View>(dvId)?.takeIf { isProfileAvatarContainer(it) } else null)
                                ?: (if (bq4Id != 0) decorView.findViewById<View>(bq4Id)?.takeIf { isProfileAvatarContainer(it) } else null)
                                ?: findProfileAvatarContainer(decorView)
                            if (avatarBtn is ViewGroup && avatarBtn.isShown) {
                                var bestIv: ImageView? = null
                                var bestArea = 0
                                fun findLargestIv(v: View) {
                                    if (v is ImageView && v.isShown && v.width >= 80 && v.height >= 80 && v.drawable != null) {
                                        val area = v.width * v.height
                                        // Child 0 is story ring (wider), child 1 is the actual profile photo (252x252)
                                        if (v.contentDescription?.toString()?.contains("storyring") != true && area >= bestArea) {
                                            bestArea = area
                                            bestIv = v
                                        }
                                    }
                                    if (v is ViewGroup) {
                                        for (ci in 0 until v.childCount) findLargestIv(v.getChildAt(ci))
                                    }
                                }
                                findLargestIv(avatarBtn)
                                val iv = bestIv
                                val d = iv?.drawable
                                if (iv != null && d != null && d !== lastAvatarDrawable) {
                                    lastAvatarDrawable = d
                                    try {
                                        val outBmp = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
                                        val c = android.graphics.Canvas(outBmp)
                                        c.scale(128f / iv.width, 128f / iv.height)
                                        iv.draw(c)
                                        profileAvatarBitmap.value = outBmp
                                        cachedProfileAvatarBitmap.value = outBmp
                                        Thread {
                                            try {
                                                java.io.FileOutputStream(avatarCacheFile).use { fos ->
                                                    outBmp.compress(Bitmap.CompressFormat.PNG, 95, fos)
                                                }
                                            } catch (_: Throwable) {}
                                        }.start()
                                    } catch (t: Throwable) {
                                        Log.w(TAG, "Failed to capture profile avatar", t)
                                    }
                                }
                            }
                        }
                        val tabForCopy = selectedTabIndex.intValue
                        if (tabForCopy != lastCopyTabIndex) {
                            lastCopyTabIndex = tabForCopy
                            lastTabSwitchTime = now
                        }
                        val inSwitchBurst = (now - lastTabSwitchTime) < 450L
                        val inTouchOrFling = (now - lastUserTouchTime) < 1200L
                        val copyIntervalMs = when {
                            isNavInteracting -> 33L
                            tabForCopy == 0 || tabForCopy == 1 -> 12L
                            inSwitchBurst || inTouchOrFling -> 12L
                            tabForCopy == 4 -> 120L
                            else -> 33L
                        }
                        if ((now - lastCopyTime >= copyIntervalMs) && !isCopying) {
                            val decorW = window.decorView.width
                            val decorH = window.decorView.height
                            val density = activity.resources.displayMetrics.density
                            composeView.getLocationOnScreen(compLoc)
                            window.decorView.getLocationOnScreen(decLoc)

                            // Sample EXACTLY what is behind the capsule in activity.window (no self-capture because composeView is in a separate PopupWindow)
                            val isVert = isVerticalBarState.value
                            val padH = ((if (isVert) 8f else 16f) * density).toInt()
                            val padTop = ((if (isVert) 8f else 6f) * density).toInt()
                            val padBot = ((if (isVert) 8f else 4f) * density).toInt()
                            val navLeft = (compLoc[0] - decLoc[0] + padH).coerceIn(0, (decorW - 1).coerceAtLeast(0))
                            val navTop = (compLoc[1] - decLoc[1] + padTop).coerceIn(0, (decorH - 1).coerceAtLeast(0))
                            val navRight = (compLoc[0] - decLoc[0] + composeView.width - padH).coerceIn(navLeft + 1, decorW.coerceAtLeast(navLeft + 1))
                            val navBottom = (compLoc[1] - decLoc[1] + composeView.height - padBot).coerceIn(navTop + 1, decorH.coerceAtLeast(navTop + 1))
                            val rect = Rect(navLeft, navTop, navRight, navBottom)

                            if (rect.width() > 0 && rect.height() > 0 && decorW > 0 && decorH > 0) {
                                isCopying = true
                                lastCopyTime = now
                                val div = backdropScaleDiv()
                                val bw = (rect.width() / div).coerceAtLeast(24)
                                val bh = (rect.height() / div).coerceAtLeast(16)
                                val targetBmp = if (useA) {
                                    bmpA?.takeIf { it.width == bw && it.height == bh }
                                        ?: Bitmap.createBitmap(bw, bh, Bitmap.Config.RGB_565).also { bmpA = it }
                                } else {
                                    bmpB?.takeIf { it.width == bw && it.height == bh }
                                        ?: Bitmap.createBitmap(bw, bh, Bitmap.Config.RGB_565).also { bmpB = it }
                                }
                                val curUiBmp = uiBmp?.takeIf { it.width == bw && it.height == bh }
                                    ?: Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).also { uiBmp = it }

                                val barScreenRect = Rect(
                                    compLoc[0] + padH,
                                    compLoc[1] + padTop,
                                    compLoc[0] + composeView.width - padH,
                                    compLoc[1] + composeView.height - padBot
                                )
                                requestVideoBackdrop(
                                    window = window,
                                    uiRect = rect,
                                    screenRect = barScreenRect,
                                    targetBmp = targetBmp,
                                    curUiBmp = curUiBmp,
                                    svPool = svBmps
                                ) {
                                    isCopying = false
                                    backgroundSnapshot.value = targetBmp
                                    isDarkTheme.value = updateIsDark()
                                    useA = !useA
                                }
                            }
                        }

                        val tcv = topComposeView
                        if (topPopupWindow?.isShowing == true && tcv != null && tcv.isAttachedToWindow && tcv.isShown && !isTopCopying && (tabForCopy == 0 || tabForCopy == 1) && (now - lastTopCopyTime >= 12L)) {
                            val decorW = window.decorView.width
                            val decorH = window.decorView.height
                            val density = activity.resources.displayMetrics.density
                            tcv.getLocationOnScreen(topLoc)
                            window.decorView.getLocationOnScreen(decLoc)

                            val padV = (4f * density).toInt()
                            val tLeft = (topLoc[0] - decLoc[0]).coerceIn(0, (decorW - 1).coerceAtLeast(0))
                            val tTop = (topLoc[1] - decLoc[1] + padV).coerceIn(0, (decorH - 1).coerceAtLeast(0))
                            val tRight = (topLoc[0] - decLoc[0] + tcv.width).coerceIn(tLeft + 1, decorW.coerceAtLeast(tLeft + 1))
                            val tBottom = (topLoc[1] - decLoc[1] + tcv.height - padV).coerceIn(tTop + 1, decorH.coerceAtLeast(tTop + 1))
                            val tRect = Rect(tLeft, tTop, tRight, tBottom)

                            if (tRect.width() > 0 && tRect.height() > 0 && decorW > 0 && decorH > 0) {
                                isTopCopying = true
                                lastTopCopyTime = now
                                val div = backdropScaleDiv()
                                val tbw = (tRect.width() / div).coerceAtLeast(24)
                                val tbh = (tRect.height() / div).coerceAtLeast(16)
                                val targetTopBmp = if (topUseA) {
                                    topBmpA?.takeIf { it.width == tbw && it.height == tbh }
                                        ?: Bitmap.createBitmap(tbw, tbh, Bitmap.Config.RGB_565).also { topBmpA = it }
                                } else {
                                    topBmpB?.takeIf { it.width == tbw && it.height == tbh }
                                        ?: Bitmap.createBitmap(tbw, tbh, Bitmap.Config.RGB_565).also { topBmpB = it }
                                }
                                val curTopUiBmp = topUiBmp?.takeIf { it.width == tbw && it.height == tbh }
                                    ?: Bitmap.createBitmap(tbw, tbh, Bitmap.Config.ARGB_8888).also { topUiBmp = it }

                                val topScreenRect = Rect(
                                    topLoc[0],
                                    topLoc[1] + padV,
                                    topLoc[0] + tcv.width,
                                    topLoc[1] + tcv.height - padV
                                )
                                requestVideoBackdrop(
                                    window = window,
                                    uiRect = tRect,
                                    screenRect = topScreenRect,
                                    targetBmp = targetTopBmp,
                                    curUiBmp = curTopUiBmp,
                                    svPool = topSvBmps
                                ) {
                                    isTopCopying = false
                                    topBackgroundSnapshot.value = targetTopBmp
                                    topUseA = !topUseA
                                }
                            }
                        }

                        if (isSeekPressedState.value) {
                            lastSeekReleaseTime = now
                        }
                        val seekBackdropNeeded = isSeekPressedState.value || (now - lastSeekReleaseTime < 300L)
                        val scv = seekComposeView
                        if (seekPopupWindow?.isShowing == true && scv != null && scv.isAttachedToWindow && scv.isShown && !isSeekCopying && seekBackdropNeeded && (now - lastSeekCopyTime >= 12L)) {
                            val decorW = window.decorView.width
                            val decorH = window.decorView.height
                            val density = activity.resources.displayMetrics.density
                            scv.getLocationOnScreen(sLoc)
                            window.decorView.getLocationOnScreen(decLoc)

                            val padH = (16f * density).toInt()
                            val sLeft = (sLoc[0] - decLoc[0] + padH).coerceIn(0, (decorW - 1).coerceAtLeast(0))
                            val sTop = (sLoc[1] - decLoc[1]).coerceIn(0, (decorH - 1).coerceAtLeast(0))
                            val sRight = (sLoc[0] - decLoc[0] + scv.width - padH).coerceIn(sLeft + 1, decorW.coerceAtLeast(sLeft + 1))
                            val sBottom = (sLoc[1] - decLoc[1] + scv.height).coerceIn(sTop + 1, decorH.coerceAtLeast(sTop + 1))
                            val sRect = Rect(sLeft, sTop, sRight, sBottom)

                            if (sRect.width() > 0 && sRect.height() > 0 && decorW > 0 && decorH > 0) {
                                isSeekCopying = true
                                lastSeekCopyTime = now
                                val div = backdropScaleDiv()
                                val sbw = (sRect.width() / div).coerceAtLeast(24)
                                val sbh = (sRect.height() / div).coerceAtLeast(16)
                                val targetSeekBmp = if (seekUseA) {
                                    seekBmpA?.takeIf { it.width == sbw && it.height == sbh }
                                        ?: Bitmap.createBitmap(sbw, sbh, Bitmap.Config.RGB_565).also { seekBmpA = it }
                                } else {
                                    seekBmpB?.takeIf { it.width == sbw && it.height == sbh }
                                        ?: Bitmap.createBitmap(sbw, sbh, Bitmap.Config.RGB_565).also { seekBmpB = it }
                                }
                                val curSeekUiBmp = seekUiBmp?.takeIf { it.width == sbw && it.height == sbh }
                                    ?: Bitmap.createBitmap(sbw, sbh, Bitmap.Config.ARGB_8888).also { seekUiBmp = it }

                                val seekScreenRect = Rect(
                                    sLoc[0] + padH,
                                    sLoc[1],
                                    sLoc[0] + scv.width - padH,
                                    sLoc[1] + scv.height
                                )
                                requestVideoBackdrop(
                                    window = window,
                                    uiRect = sRect,
                                    screenRect = seekScreenRect,
                                    targetBmp = targetSeekBmp,
                                    curUiBmp = curSeekUiBmp,
                                    svPool = seekSvBmps
                                ) {
                                    isSeekCopying = false
                                    seekBackgroundSnapshot.value = targetSeekBmp
                                    seekUseA = !seekUseA
                                }
                            }
                        }
                    }
                    Choreographer.getInstance().postFrameCallback(this)
                }
            }

            composeView = ComposeView(activity).apply {
                tag = COMPOSE_VIEW_TAG
                setViewTreeLifecycleOwner(moduleLifecycle)
                setViewTreeSavedStateRegistryOwner(moduleLifecycle)

                // Disallow parent (ViewPager / Video player) from stealing touch / drag events
                setOnTouchListener { v, event ->
                    latestTouchRawY = event.rawY
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN,
                        MotionEvent.ACTION_MOVE -> {
                            v.parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        MotionEvent.ACTION_UP,
                        MotionEvent.ACTION_CANCEL -> {
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                        }
                    }
                    false
                }

                // Explicit recomposer bound to UI dispatcher
                val uiContext = AndroidUiDispatcher.CurrentThread
                val scope = CoroutineScope(uiContext + SupervisorJob())
                val recomposer = Recomposer(uiContext)
                scope.launch {
                    recomposer.runRecomposeAndApplyChanges()
                }
                setParentCompositionContext(recomposer)

                setContent {
                    LiquidGlassBar(
                        backgroundSnapshot = { backgroundSnapshot.value },
                        tabIcons = { tabBitmaps.toList() },
                        profileAvatar = { profileAvatarBitmap.value },
                        selectedTabIndex = { selectedTabIndex.intValue },
                        onTabSelected = { index: Int ->
                            if ((index == 0 || index == 1) && selectedTabIndex.intValue == index) {
                                return@LiquidGlassBar
                            }
                            selectedTabIndex.intValue = index
                            isDarkTheme.value = updateIsDark()
                            activity.runOnUiThread {
                                try {
                                    val target = getOriginalTab(index)
                                    var handled = target?.performClick() ?: false
                                    if (!handled && target != null) {
                                        handled = target.callOnClick()
                                    }
                                    if (!handled && target is ViewGroup) {
                                        for (ci in 0 until target.childCount) {
                                            val c = target.getChildAt(ci)
                                            if (c.hasOnClickListeners() && c.performClick()) {
                                                handled = true
                                                break
                                            }
                                        }
                                    }

                                    // Synthesize touch event only if click listeners didn't handle it
                                    if (!handled && target != null) {
                                        val now = SystemClock.uptimeMillis()
                                        val w = if (target.width > 0) target.width.toFloat() else 216f
                                        val h = if (target.height > 0) target.height.toFloat() else 100f
                                        val x = w / 2f
                                        val y = h / 2f
                                        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
                                        val up = MotionEvent.obtain(now, now + 30, MotionEvent.ACTION_UP, x, y, 0)
                                        target.dispatchTouchEvent(down)
                                        target.dispatchTouchEvent(up)
                                        down.recycle()
                                        up.recycle()
                                    }
                                } catch (t: Throwable) {
                                    Log.e(TAG, "Error switching tab to $index", t)
                                }
                            }
                        },
                        isDarkTheme = { isDarkTheme.value },
                        config = { configState.value },
                        inboxBadge = { inboxBadgeState.value },
                        friendsBadge = { friendsBadgeState.value },
                        isVertical = { isVerticalBarState.value },
                        onInteractingChanged = { interacting -> isNavInteracting = interacting },
                        onRailDragStart = {
                            railDragStartRawY = latestTouchRawY
                            railDragStartFraction = railYFraction
                            railSnappedCenter = kotlin.math.abs(railYFraction - 0.5f) < 0.025f
                        },
                        onRailDragMove = {
                            val c = container
                            val (topSafePx, _, availHRaw) = railSafeBounds(c.height, activity.resources.displayMetrics.density)
                            val availH = availHRaw.coerceAtLeast(1)
                            val deltaRawY = latestTouchRawY - railDragStartRawY
                            val rawFrac = (railDragStartFraction + deltaRawY / availH.toFloat()).coerceIn(0f, 1f)
                            if (kotlin.math.abs(rawFrac - 0.5f) < 0.025f) {
                                railYFraction = 0.5f
                                if (!railSnappedCenter) {
                                    railSnappedCenter = true
                                    if (configState.value.hapticFeedback) {
                                        activeComposeView?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                }
                            } else {
                                railYFraction = rawFrac
                                railSnappedCenter = false
                            }
                            lastUserTouchTime = SystemClock.uptimeMillis()
                            val pw = popupWindow
                            if (pw != null && pw.isShowing) {
                                c.getLocationOnScreen(decLoc)
                                val newY = decLoc[1] + topSafePx + (availHRaw * railYFraction).toInt()
                                if (newY != lastPopupY) {
                                    try {
                                        pw.update(lastPopupX, newY, lastPopupW, lastPopupH)
                                        lastPopupY = newY
                                    } catch (_: Throwable) {}
                                }
                            }
                        },
                        onRailDragEnd = {
                            railPrefs.edit().putFloat("glass_rail_y_fraction", railYFraction).apply()
                        }
                    )
                }
            }

            // Marker view inside container so attachLiquidBar isn't called twice
            val markerView = View(activity).apply {
                tag = COMPOSE_VIEW_TAG
                visibility = View.GONE
            }
            container.addView(markerView, FrameLayout.LayoutParams(0, 0))

            // Host ComposeView in a separate PopupWindow so PixelCopy on activity.window
            // captures EXACTLY what is behind the bar with zero self-capture feedback loop
            val pw = PopupWindow(
                composeView,
                if (container.width > 0) container.width else ViewGroup.LayoutParams.MATCH_PARENT,
                barHeightPx,
                false
            ).apply {
                isTouchable = true
                isClippingEnabled = false
                setBackgroundDrawable(null)
                animationStyle = 0
                windowLayoutType = WindowManager.LayoutParams.TYPE_APPLICATION_PANEL
                setTouchInterceptor { _, event ->
                    if (event != null) {
                        latestTouchRawY = event.rawY
                    }
                    false
                }
            }
            popupWindow = pw
            activePopupWindow = pw
            activeMainActivityRef = WeakReference(activity)
            activeMainDecorView = WeakReference(decorView)
            activeComposeView = composeView

            if (container.isShown && decorView.windowToken != null && container.width > 0) {
                val cLoc = IntArray(2)
                container.getLocationOnScreen(cLoc)
                val targetX = cLoc[0]
                val targetY = cLoc[1] + container.height - container.paddingBottom - barHeightPx
                pw.showAtLocation(decorView, Gravity.TOP or Gravity.START, targetX, targetY)
                lastPopupX = targetX
                lastPopupY = targetY
                lastPopupW = container.width
            }

            // Host Top Bar ComposeView in its own PopupWindow so PixelCopy captures video behind it
            val topCv = ComposeView(activity).apply {
                setViewTreeLifecycleOwner(moduleLifecycle)
                setViewTreeSavedStateRegistryOwner(moduleLifecycle)
                val uiContext = AndroidUiDispatcher.CurrentThread
                val scope = CoroutineScope(uiContext + SupervisorJob())
                val recomposer = Recomposer(uiContext)
                scope.launch { recomposer.runRecomposeAndApplyChanges() }
                setParentCompositionContext(recomposer)
                setContent {
                    LiquidGlassTopBar(
                        backgroundSnapshot = { topBackgroundSnapshot.value },
                        tabs = { topTabTitles.value },
                        selectedTabIndex = { selectedTopTabIndex.intValue },
                        onTabSelected = { index: Int ->
                            selectedTopTabIndex.intValue = index
                            activity.runOnUiThread {
                                try {
                                    activeTopTabStrip?.getChildAt(index)?.performClick()
                                } catch (_: Throwable) {}
                            }
                        },
                        onSearchClick = {
                            activity.runOnUiThread {
                                try {
                                    activeSearchBtn?.performClick()
                                } catch (_: Throwable) {}
                            }
                        },
                        isDarkTheme = { isDarkTheme.value },
                        config = { configState.value }
                    )
                }
            }
            topComposeView = topCv
            topPopupWindow = PopupWindow(
                topCv,
                if (container.width > 0) container.width else ViewGroup.LayoutParams.MATCH_PARENT,
                topBarHeightPx,
                false
            ).apply {
                isTouchable = true
                isClippingEnabled = false
                setBackgroundDrawable(null)
                animationStyle = 0
                windowLayoutType = WindowManager.LayoutParams.TYPE_APPLICATION_PANEL
            }
            activeTopPopupWindow = topPopupWindow

            // Host AndroidLiquidGlass LiquidSlider in its own PopupWindow over video_seek_bar
            // Host LiquidGlassSeekBar as a pass-through glass overlay over TikTok's native video_seek_bar
            // while hooked SeekBar.onTouchEvent drives 1:1 progress & glass droplet press state
            val seekCv = ComposeView(activity).apply {
                setViewTreeLifecycleOwner(moduleLifecycle)
                setViewTreeSavedStateRegistryOwner(moduleLifecycle)
                val uiContext = AndroidUiDispatcher.CurrentThread
                val scope = CoroutineScope(uiContext + SupervisorJob())
                val recomposer = Recomposer(uiContext)
                scope.launch { recomposer.runRecomposeAndApplyChanges() }
                setParentCompositionContext(recomposer)
                setContent {
                    LiquidGlassSeekBar(
                        backgroundSnapshot = { seekBackgroundSnapshot.value },
                        progress = { seekProgressState.floatValue },
                        isPressed = { isSeekPressedState.value },
                        isDarkTheme = { isDarkTheme.value }
                    )
                }
            }
            seekComposeView = seekCv
            seekPopupWindow = PopupWindow(
                seekCv,
                if (container.width > 0) container.width else ViewGroup.LayoutParams.MATCH_PARENT,
                seekBarHeightPx,
                false
            ).apply {
                isTouchable = false
                isClippingEnabled = false
                setBackgroundDrawable(null)
                animationStyle = 0
                windowLayoutType = WindowManager.LayoutParams.TYPE_APPLICATION_PANEL
            }
            activeSeekPopupWindow = seekPopupWindow

            Choreographer.getInstance().postFrameCallback(frameCallback)
            XposedBridge.log("[$TAG] Successfully attached Liquid Glass Nav Bar (PopupWindow) to TikTok!")
            Log.i(TAG, "Successfully attached Liquid Glass Nav Bar (PopupWindow) to TikTok!")

        } catch (t: Throwable) {
            XposedBridge.log("[$TAG] Error attaching Liquid Glass: ${t.message}")
            Log.e(TAG, "Error attaching Liquid Glass", t)
        }
    }
}
