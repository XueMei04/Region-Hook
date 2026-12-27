package com.regionhook.app.liquidglass

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

object SettingsHook {
    private const val TAG = MainHook.TAG
    private const val PATCHES_BADGE_TAG = "liquid_glass_patches_entry"
    private const val SETTINGS_ACTIVITY_CLASS = "com.ss.android.ugc.aweme.setting.ui.SettingContainerActivity"

    private var installed = false
    private var activeOverlayView: View? = null
    private var activeOverlayLifecycle: ModuleLifecycleOwner? = null
    private var activeBackHandler: (() -> Boolean)? = null
    private var hushfeedHookClass: Class<*>? = null
    internal var hushfeedClassLoader: ClassLoader? = null
    private var hushfeedHooksInstalled = false
    private var backPressHooked = false

    internal fun isHushfeedAvailable(): Boolean = hushfeedHookClass != null

    fun install(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (installed) return
        installed = true

        installHushfeedHooks(lpparam.classLoader)

        val targetClass = try {
            lpparam.classLoader.loadClass(SETTINGS_ACTIVITY_CLASS)
        } catch (t: Throwable) {
            Log.w(TAG, "SettingContainerActivity not found directly: ${t.message}")
            null
        }

        if (targetClass != null) {
            hookActivityLifecycle(targetClass)
            Log.i(TAG, "Hooked $SETTINGS_ACTIVITY_CLASS for Patches entry")
        } else {
            hookActivityLifecycle(Activity::class.java)
            Log.i(TAG, "Hooked Activity.onResume fallback for Patches entry")
        }
    }

    private fun installHushfeedHooks(classLoader: ClassLoader) {
        if (hushfeedHooksInstalled) return
        val hookCls = try {
            classLoader.loadClass("app.morphe.extension.tiktok.settings.TikTokActivityHook")
        } catch (_: Throwable) {
            return
        }
        hushfeedHooksInstalled = true
        hushfeedHookClass = hookCls
        hushfeedClassLoader = classLoader
        PatchStore.setClassLoader(classLoader)
        Log.i(TAG, "Detected bundled patches extension")

        // Ensure the duplicate row stays hidden from TikTok's Settings and privacy list
        try {
            val showRow = hookCls.getDeclaredMethod("showSettingsRow")
            showRow.isAccessible = true
            XposedBridge.hookMethod(showRow, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    param.result = false
                }
            })
        } catch (_: Throwable) {}
    }

    private class LiquidGlassBackdropDrawable(private val dark: Boolean) : Drawable() {
        private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val orb1Paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val orb2Paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var lastW = -1
        private var lastH = -1

        private fun ensureShaders(w: Float, h: Float) {
            if (w <= 0f || h <= 0f) return
            if (w.toInt() == lastW && h.toInt() == lastH) return
            lastW = w.toInt()
            lastH = h.toInt()
            basePaint.shader = LinearGradient(
                0f, 0f, w, h,
                if (dark) intArrayOf(0xFF0E1324.toInt(), 0xFF28123B.toInt(), 0xFF123047.toInt(), 0xFF0B1018.toInt())
                else intArrayOf(0xFFDCEBFF.toInt(), 0xFFF7D8EE.toInt(), 0xFFD5F4F0.toInt(), 0xFFEDF2FA.toInt()),
                null,
                Shader.TileMode.CLAMP
            )
            orb1Paint.shader = RadialGradient(
                w * 0.85f, h * 0.14f, maxOf(w, h) * 0.42f,
                if (dark) 0x73FE2C55 else 0x59FE2C55,
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
            orb2Paint.shader = RadialGradient(
                w * 0.15f, h * 0.52f, maxOf(w, h) * 0.48f,
                if (dark) 0x5925F4EE else 0x4D25F4EE,
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat()
            val h = b.height().toFloat()
            ensureShaders(w, h)
            canvas.save()
            canvas.translate(b.left.toFloat(), b.top.toFloat())
            canvas.drawRect(0f, 0f, w, h, basePaint)
            canvas.drawRect(0f, 0f, w, h, orb1Paint)
            canvas.drawRect(0f, 0f, w, h, orb2Paint)
            canvas.restore()
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.OPAQUE
    }

    private fun hookActivityLifecycle(clazz: Class<*>) {
        var current: Class<*>? = clazz
        var onResumeFound = false
        while (current != null && current != Any::class.java && !onResumeFound) {
            try {
                val onResume = current.getDeclaredMethod("onResume")
                onResume.isAccessible = true
                XposedBridge.hookMethod(onResume, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val activity = param.thisObject as? Activity ?: return
                        if (clazz === Activity::class.java &&
                            !activity.javaClass.name.contains("Setting", ignoreCase = true)
                        ) {
                            return
                        }
                        activity.window?.decorView?.post {
                            attachPatchesEntry(activity)
                        }
                    }
                })
                onResumeFound = true
            } catch (_: NoSuchMethodException) {
                current = current.superclass
            }
        }

        current = clazz
        var onDestroyFound = false
        while (current != null && current != Any::class.java && !onDestroyFound) {
            try {
                val onDestroy = current.getDeclaredMethod("onDestroy")
                onDestroy.isAccessible = true
                XposedBridge.hookMethod(onDestroy, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        dismissOverlay()
                    }
                })
                onDestroyFound = true
            } catch (_: NoSuchMethodException) {
                current = current.superclass
            }
        }
    }

    private fun attachPatchesEntry(activity: Activity) {
        try {
            val decorView = activity.window?.decorView as? FrameLayout ?: return
            val host = activity.findViewById<FrameLayout>(android.R.id.content) ?: decorView
            if (host.findViewWithTag<View>(PATCHES_BADGE_TAG) != null) return

            val density = activity.resources.displayMetrics.density
            val isNight = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

            val pillBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 20f * density
                setColor(if (isNight) Color.parseColor("#2A2A2E") else Color.parseColor("#EFEFF2"))
                setStroke(
                    (1f * density).toInt().coerceAtLeast(1),
                    if (isNight) Color.parseColor("#44FFFFFF") else Color.parseColor("#22000000")
                )
            }

            val row = LinearLayout(activity).apply {
                tag = PATCHES_BADGE_TAG
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pillBg
                elevation = 8f * density
                translationZ = 32f * density
                val padH = (12f * density).toInt()
                val padV = (7f * density).toInt()
                setPadding(padH, padV, padH, padV)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    openPatchesSettings(activity)
                }
            }

            // Small TikTok-accent status dot
            val dot = View(activity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#FE2C55"))
                }
            }
            val dotSize = (7f * density).toInt()
            row.addView(dot, LinearLayout.LayoutParams(dotSize, dotSize).apply {
                rightMargin = (7f * density).toInt()
            })

            val label = TextView(activity).apply {
                text = "Region Hook"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTextColor(if (isNight) Color.WHITE else Color.parseColor("#161823"))
                typeface = android.graphics.Typeface.DEFAULT_BOLD
            }
            row.addView(label)

            val chevron = TextView(activity).apply {
                text = "  ›"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTextColor(if (isNight) Color.parseColor("#B0FFFFFF") else Color.parseColor("#88161823"))
            }
            row.addView(chevron)

            fun computeTopMargin(): Int {
                val insets = ViewCompat.getRootWindowInsets(decorView)
                val statusTop = insets?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0
                val captionTop = insets?.getInsets(WindowInsetsCompat.Type.captionBar())?.top ?: 0
                val systemTop = maxOf(statusTop, captionTop)
                val effectiveTop = if (systemTop > 0) systemTop else getStatusBarHeightFallback(activity)
                val hostLoc = IntArray(2)
                host.getLocationInWindow(hostLoc)
                val relativeTop = (effectiveTop - hostLoc[1]).coerceAtLeast(0)
                return relativeTop + (8f * density).toInt()
            }

            val lp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            ).apply {
                topMargin = computeTopMargin()
                rightMargin = (16f * density).toInt()
            }

            host.addView(row, lp)
            row.bringToFront()

            val updateInsets = {
                val nextTop = computeTopMargin()
                val curLp = row.layoutParams as? FrameLayout.LayoutParams
                if (curLp != null && curLp.topMargin != nextTop) {
                    curLp.topMargin = nextTop
                    row.layoutParams = curLp
                }
                row.bringToFront()
            }
            row.post(updateInsets)
            ViewCompat.setOnApplyWindowInsetsListener(host) { _, windowInsets ->
                row.post(updateInsets)
                windowInsets
            }
            Log.i(TAG, "Injected Patches entry into ${activity.javaClass.simpleName} (host=${host.javaClass.simpleName}, top=${lp.topMargin})")
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to inject Patches entry: ${t.message}", t)
        }
    }

    private fun getStatusBarHeightFallback(activity: Activity): Int {
        val resId = activity.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (resId > 0) activity.resources.getDimensionPixelSize(resId) else (36f * activity.resources.displayMetrics.density).toInt()
    }

    private fun openPatchesSettings(activity: Activity) {
        showInAppSettingsOverlay(activity)
    }

    private fun installBackPressHook(activity: Activity) {
        if (backPressHooked) return
        backPressHooked = true
        try {
            @Suppress("DEPRECATION")
            val onBack = Activity::class.java.getDeclaredMethod("onBackPressed")
            onBack.isAccessible = true
            XposedBridge.hookMethod(onBack, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val act = param.thisObject as? Activity ?: return
                    val overlay = activeOverlayView ?: return
                    if (overlay.context === act) {
                        val handled = activeBackHandler?.invoke() ?: false
                        if (!handled) {
                            dismissOverlay()
                        }
                        param.result = null
                    }
                }
            })
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to hook Activity.onBackPressed: ${t.message}")
        }
    }

    private fun showInAppSettingsOverlay(activity: Activity) {
        dismissOverlay()
        installBackPressHook(activity)
        val contentRoot = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val lifecycleOwner = ModuleLifecycleOwner().also {
            activeOverlayLifecycle = it
        }

        val container = object : FrameLayout(activity) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    val handled = activeBackHandler?.invoke() ?: false
                    if (!handled) {
                        dismissOverlay()
                    }
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            setBackgroundColor(Color.TRANSPARENT)
            elevation = 200f * activity.resources.displayMetrics.density
        }

        val composeView = ComposeView(activity).apply {
            setViewTreeLifecycleOwner(lifecycleOwner)
            setViewTreeSavedStateRegistryOwner(lifecycleOwner)
            val uiContext = AndroidUiDispatcher.CurrentThread
            val scope = CoroutineScope(uiContext + SupervisorJob())
            val recomposer = Recomposer(uiContext)
            scope.launch { recomposer.runRecomposeAndApplyChanges() }
            setParentCompositionContext(recomposer)
            setContent {
                val initial = if (BuildConfig.IS_NONROOT) {
                    LiquidConfig.loadLocal(activity)
                } else {
                    LiquidConfig.queryRemote(activity.contentResolver) ?: MainHook.currentConfig()
                }
                LiquidSettingsScreen(
                    initialConfig = initial,
                    onConfigChange = { next ->
                        MainHook.updateConfigInMemory(next)
                        if (BuildConfig.IS_NONROOT) {
                            LiquidConfig.saveLocal(activity, next)
                        } else if (!LiquidConfig.saveRemote(activity.contentResolver, next)) {
                            LiquidConfig.saveLocal(activity, next)
                        }
                    },
                    onBackClick = { dismissOverlay() },
                    useDrawablePreview = false,
                    previewTabIcons = { MainHook.cachedTabIcons() },
                    previewProfileAvatar = { MainHook.cachedProfileAvatar() },
                    onRegisterBackHandler = { handler ->
                        activeBackHandler = handler
                    }
                )
            }
        }

        container.addView(
            composeView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        activeOverlayView = container
        contentRoot.addView(
            container,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        container.requestFocus()
        Log.i(TAG, "Opened unified in-app settings overlay")
    }

    private fun dismissOverlay() {
        val v = activeOverlayView
        if (v != null) {
            try {
                (v.parent as? ViewGroup)?.removeView(v)
            } catch (_: Throwable) {}
        }
        activeOverlayView = null
        activeBackHandler = null
        activeOverlayLifecycle?.lifecycleRegistry?.currentState = Lifecycle.State.DESTROYED
        activeOverlayLifecycle = null
    }
}
