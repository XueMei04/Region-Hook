package com.regionhook.app.liquidglass

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.text.TextUtils
import android.util.Log
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.reflect.Method
import java.net.URL
import java.util.WeakHashMap
import java.util.concurrent.Executors

object ProfileSplitHook {
    private const val SPLIT_ROOT_TAG = "liquid_profile_split_root"
    private const val LISTENER_DEBOUNCE_MS = 200L
    private const val LISTENER_IDLE_DEBOUNCE_MS = 1500L
    private const val SYNC_DEBOUNCE_MS = 300L

    private var installed = false
    private val listenerAttached = WeakHashMap<View, Boolean>()
    private val lastCheckTime = WeakHashMap<View, Long>()
    private val lastDecorSize = WeakHashMap<View, Long>()
    private val splitStates = WeakHashMap<View, SplitState>()
    private val loggedSkip = WeakHashMap<View, Boolean>()
    private var cachedTextNavId = -1

    private val bannerUrlByAnchor = WeakHashMap<View, String>()
    @Volatile private var lastKnownMyBannerUrl: String? = null
    @Volatile private var loggedEmptyBanner = false
    private val bannerBitmapCache = LruCache<String, Bitmap>(8)
    private val bannerExecutor = Executors.newFixedThreadPool(2)
    private val urlRegex = Regex("""https?://[^"\\\s]+""")
    @Volatile private var cachedBgUrlGetter: Method? = null
    @Volatile private var cachedBgUrlGetterResolved = false

    private val profileBannerIntOverrides = mapOf(
        "profile_bg_in_allow_list" to 1,
        "profile_bg_enable_consumption_group" to 3,
        "tux_profile_icon_update" to 1,
        "profile_left_align" to 1,
        "profile_left_align_ab_group" to 11,
        "profile_left_align_avatar_and_info_merge" to 1,
        "profile_left_align_pronouns" to 1,
        "profile_left_align_recommend_card" to 1
    )

    private val profileBannerBoolOverrides = setOf(
        "profile_left_align_avatar_opt",
        "profile_left_align_avatar_at_right_opt",
        "profile_left_align_right_avatar_nickname_opt_v2",
        "enable_profile_left_align_second_line_two_lines_show",
        "profile_left_align_relation_info_font_size_opt",
        "profile_left_align_right_avatar_large_font_opt",
        "profile_left_align_bio_style_opt",
        "profile_left_align_cta_style_opt",
        "profile_left_align_advance_feature_style_opt",
        "profile_left_align_right_avatar_nickname_wordbreak_opt"
    )

    private class RadialBannerFadeView(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val matrix = Matrix()
        private var currentColor: Int = Color.BLACK
        private var shaderW: Int = -1
        private var shaderH: Int = -1
        private var shaderColor: Int = 0
        private var shaderValid: Boolean = false

        fun setFadeColor(color: Int) {
            if (currentColor != color) {
                currentColor = color
                shaderValid = false
                invalidate()
            }
        }

        private fun ensureShader(w: Int, h: Int) {
            if (shaderValid && w == shaderW && h == shaderH && currentColor == shaderColor) return
            shaderW = w
            shaderH = h
            shaderColor = currentColor
            shaderValid = true
            val rgb = currentColor and 0x00FFFFFF
            val cx = w * 0.50f
            val cy = 0f
            val rx = (w * 0.50f).coerceAtLeast(1f)
            val ry = (h * 0.98f).coerceAtLeast(1f)
            val colors = intArrayOf(
                rgb,
                (0x10 shl 24) or rgb,
                (0x78 shl 24) or rgb,
                (0xD8 shl 24) or rgb,
                (0xFF shl 24) or rgb
            )
            val stops = floatArrayOf(0.0f, 0.50f, 0.75f, 0.92f, 1.0f)
            val gradient = RadialGradient(cx, cy, rx, colors, stops, Shader.TileMode.CLAMP)
            matrix.reset()
            matrix.setScale(1f, ry / rx, cx, cy)
            gradient.setLocalMatrix(matrix)
            paint.shader = gradient
        }

        override fun onDraw(canvas: Canvas) {
            val w = width
            val h = height
            if (w <= 0 || h <= 0) return
            ensureShader(w, h)
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        }
    }

    private data class SidebarTabRow(
        val row: LinearLayout,
        val iconView: ImageView,
        val labelView: TextView,
        val nativeTab: View,
        var lastSelected: Boolean? = null,
        var lastDark: Boolean? = null
    )

    private data class SplitState(
        val scrollableParent: LinearLayout,
        val hostParent: ViewGroup,
        val outerHost: ViewGroup,
        val headerChildren: List<View>,
        val allOriginalChildren: List<View>,
        val originalLayoutParams: Map<View, ViewGroup.LayoutParams?>,
        val leftPane: ScrollView,
        val leftContent: LinearLayout,
        val sidebarTabsContainer: LinearLayout,
        val navView: View,
        val splitRoot: LinearLayout,
        val divider: View,
        val rightPane: LinearLayout,
        val bannerContainer: FrameLayout,
        val bannerImageView: ImageView,
        val bannerRadialFade: RadialBannerFadeView,
        val toolbarView: View? = null,
        val toolbarReparented: Boolean = false,
        val origToolbarParent: ViewGroup? = null,
        val origToolbarIndex: Int = -1,
        val origToolbarLp: ViewGroup.LayoutParams? = null,
        val origToolbarWidth: Int = ViewGroup.LayoutParams.MATCH_PARENT,
        val origToolbarLeftMargin: Int = 0,
        val statusSpacer: View? = null,
        val origSpacerHeight: Int = 0,
        var nativeBannerView: View? = null,
        var origNativeBannerVis: Int = View.VISIBLE,
        val origOuterTopPad: Int = 0,
        val origHeaderBgs: Map<View, android.graphics.drawable.Drawable?> = emptyMap(),
        var loadedBannerUrl: String? = null,
        var lastBannerDark: Boolean? = null,
        var rows: MutableList<SidebarTabRow> = ArrayList(),
        var lastSyncTime: Long = 0L,
        var lastTabCount: Int = -1
    )

    fun install(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (installed) return
        installed = true

        try {
            val onResume = Activity::class.java.getDeclaredMethod("onResume")
            onResume.isAccessible = true
            XposedBridge.hookMethod(onResume, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val activity = param.thisObject as? Activity ?: return
                    attach(activity)
                }
            })
        } catch (t: Throwable) {
            Log.w(MainHook.TAG, "ProfileSplitHook: failed to hook Activity.onResume: ${t.message}")
        }

        try {
            val onConfigChanged = Activity::class.java.getDeclaredMethod(
                "onConfigurationChanged",
                Configuration::class.java
            )
            onConfigChanged.isAccessible = true
            XposedBridge.hookMethod(onConfigChanged, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val activity = param.thisObject as? Activity ?: return
                    attach(activity)
                }
            })
        } catch (t: Throwable) {
            Log.w(MainHook.TAG, "ProfileSplitHook: failed to hook Activity.onConfigurationChanged: ${t.message}")
        }

        installBannerHooks(lpparam)
    }

    private fun extractFirstUrl(obj: Any?): String? {
        if (obj == null) return null
        if (obj is String) {
            val trimmed = obj.trim()
            if (trimmed.startsWith("http://") || trimmed.startsWith("https://") || trimmed.startsWith("file://")) {
                return trimmed
            }
            return null
        }
        if (obj is List<*>) {
            for (item in obj) {
                val u = extractFirstUrl(item)
                if (u != null) return u
            }
            return null
        }
        try {
            val getUrlList = obj.javaClass.methods.firstOrNull {
                it.name == "getUrlList" && it.parameterTypes.isEmpty()
            }
            if (getUrlList != null) {
                return extractFirstUrl(getUrlList.invoke(obj))
            }
        } catch (_: Throwable) {}
        return null
    }

    private fun readFieldInHierarchy(obj: Any, fieldName: String): Any? {
        var cur: Class<*>? = obj.javaClass
        while (cur != null && cur != Any::class.java) {
            try {
                val f = cur.getDeclaredField(fieldName)
                f.isAccessible = true
                return f.get(obj)
            } catch (_: Throwable) {}
            cur = cur.superclass
        }
        return null
    }

    private fun getBannerUrlFromUser(user: Any?): String? {
        if (user == null) return null
        try {
            if (!cachedBgUrlGetterResolved) {
                cachedBgUrlGetterResolved = true
                cachedBgUrlGetter = user.javaClass.methods.firstOrNull {
                    it.name == "getProfileBackgroundImageUrlList" && it.parameterTypes.isEmpty()
                }
            }
            val getter = cachedBgUrlGetter ?: user.javaClass.methods.firstOrNull {
                it.name == "getProfileBackgroundImageUrlList" && it.parameterTypes.isEmpty()
            }
            extractFirstUrl(getter?.invoke(user))?.let { return it }
            extractFirstUrl(readFieldInHierarchy(user, "profileBackgroundImageUrlList"))?.let { return it }
            val getCoverUrls = user.javaClass.methods.firstOrNull {
                it.name == "getCoverUrls" && it.parameterTypes.isEmpty()
            }
            extractFirstUrl(getCoverUrls?.invoke(user))?.let { return it }
            extractFirstUrl(readFieldInHierarchy(user, "coverUrls"))?.let { return it }
            return null
        } catch (_: Throwable) {
            return null
        }
    }

    private fun findAvatarViewField(instance: Any): View? {
        var cur: Class<*>? = instance.javaClass
        while (cur != null && cur != Any::class.java) {
            for (f in cur.declaredFields) {
                try {
                    if (f.type.name.contains("AvatarComponentView")) {
                        f.isAccessible = true
                        return f.get(instance) as? View
                    }
                } catch (_: Throwable) {}
            }
            cur = cur.superclass
        }
        return null
    }

    private fun notifyBannerUpdated() {
        val url = lastKnownMyBannerUrl ?: return
        val snapshot = synchronized(splitStates) { splitStates.values.toList() }
        for (state in snapshot) {
            state.bannerContainer.post {
                try {
                    val act = state.bannerContainer.context as? Activity ?: return@post
                    updateBannerForSplit(act, state, act.resources.displayMetrics.density)
                } catch (_: Throwable) {}
            }
        }
    }

    private fun extractUrlFromComponents(comp: Any?, depth: Int = 0): String? {
        if (comp == null || depth > 5) return null
        try {
            val bizData = readFieldInHierarchy(comp, "bizData")?.toString()
            if (!bizData.isNullOrBlank()) {
                val match = urlRegex.find(bizData)?.value?.replace("\\/", "/")
                if (match != null) return match
            }
            val children = readFieldInHierarchy(comp, "components") as? List<*>
            if (children != null) {
                for (c in children) {
                    extractUrlFromComponents(c, depth + 1)?.let { return it }
                }
            }
        } catch (_: Throwable) {}
        return null
    }

    private fun installBannerHooks(lpparam: XC_LoadPackage.LoadPackageParam) {
        val cl = lpparam.classLoader

        // Hook -1: Hushfeed FeatureGateLabRuntime int/boolean overrides for profile_banner & profile_left_align
        try {
            val fglClass = cl.loadClass("app.morphe.extension.tiktok.featuregatelab.FeatureGateLabRuntime")
            val overrideInt = fglClass.declaredMethods.firstOrNull {
                it.name == "overrideInt" && it.parameterTypes.size == 2 &&
                    it.parameterTypes[0] == String::class.java &&
                    (it.parameterTypes[1] == Int::class.javaPrimitiveType || it.parameterTypes[1] == java.lang.Integer.TYPE)
            }
            if (overrideInt != null) {
                overrideInt.isAccessible = true
                XposedBridge.hookMethod(overrideInt, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val key = param.args.getOrNull(0) as? String ?: return
                        profileBannerIntOverrides[key]?.let { param.result = it }
                    }
                })
            }
            val overrideBool = fglClass.declaredMethods.firstOrNull {
                it.name == "overrideBoolean" && it.parameterTypes.size == 2 &&
                    it.parameterTypes[0] == String::class.java &&
                    (it.parameterTypes[1] == Boolean::class.javaPrimitiveType || it.parameterTypes[1] == java.lang.Boolean.TYPE)
            }
            if (overrideBool != null) {
                overrideBool.isAccessible = true
                XposedBridge.hookMethod(overrideBool, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val key = param.args.getOrNull(0) as? String ?: return
                        if (key in profileBannerBoolOverrides) {
                            param.result = true
                        }
                    }
                })
            }
            Log.i(MainHook.TAG, "ProfileSplitHook: hooked FeatureGateLabRuntime for profile banner & layout")
        } catch (t: Throwable) {
            Log.w(MainHook.TAG, "ProfileSplitHook: failed to hook FeatureGateLabRuntime: ${t.message}")
        }

        // Hook 0: Hushfeed ProfileBackground.allowList(int) -> 1 and openGate(boolean) -> true
        try {
            val pbClass = cl.loadClass("app.morphe.extension.tiktok.profile.ProfileBackground")
            val allowList = pbClass.declaredMethods.firstOrNull {
                it.name == "allowList" && it.parameterTypes.size == 1 &&
                    (it.parameterTypes[0] == Int::class.javaPrimitiveType || it.parameterTypes[0] == java.lang.Integer.TYPE)
            }
            if (allowList != null) {
                allowList.isAccessible = true
                XposedBridge.hookMethod(allowList, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val orig = param.args.getOrNull(0)
                        param.result = 1
                        Log.i(MainHook.TAG, "ProfileSplitHook: ProfileBackground.allowList($orig) -> 1")
                    }
                })
                Log.i(MainHook.TAG, "ProfileSplitHook: hooked ProfileBackground.allowList -> 1")
            }
            val openGate = pbClass.declaredMethods.firstOrNull {
                it.name == "openGate" && it.parameterTypes.size == 1 &&
                    (it.parameterTypes[0] == Boolean::class.javaPrimitiveType || it.parameterTypes[0] == java.lang.Boolean.TYPE)
            }
            if (openGate != null) {
                openGate.isAccessible = true
                XposedBridge.hookMethod(openGate, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        param.result = true
                    }
                })
                Log.i(MainHook.TAG, "ProfileSplitHook: hooked ProfileBackground.openGate -> true")
            }
        } catch (t: Throwable) {
            Log.w(MainHook.TAG, "ProfileSplitHook: ProfileBackground hooks failed: ${t.message}")
        }

        // Hook 0b: User.getProfileBackgroundImageUrlList() and setProfileBackgroundImageUrlList(List)
        try {
            val userClass = cl.loadClass("com.ss.android.ugc.aweme.profile.model.User")
            userClass.methods.firstOrNull {
                it.name == "getProfileBackgroundImageUrlList" && it.parameterTypes.isEmpty()
            }?.let { m ->
                m.isAccessible = true
                XposedBridge.hookMethod(m, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val url = extractFirstUrl(param.result) ?: return
                        if (lastKnownMyBannerUrl != url) {
                            lastKnownMyBannerUrl = url
                            Log.i(MainHook.TAG, "ProfileSplitHook: captured banner URL from User.get (url=${url.take(64)}...)")
                            notifyBannerUpdated()
                        }
                    }
                })
            }
            userClass.methods.firstOrNull {
                it.name == "setProfileBackgroundImageUrlList" && it.parameterTypes.size == 1
            }?.let { m ->
                m.isAccessible = true
                XposedBridge.hookMethod(m, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val url = extractFirstUrl(param.args.getOrNull(0)) ?: return
                        if (lastKnownMyBannerUrl != url) {
                            lastKnownMyBannerUrl = url
                            Log.i(MainHook.TAG, "ProfileSplitHook: captured banner URL from User.set (url=${url.take(64)}...)")
                            notifyBannerUpdated()
                        }
                    }
                })
            }
            Log.i(MainHook.TAG, "ProfileSplitHook: hooked User background URL getter/setter")
        } catch (t: Throwable) {
            Log.w(MainHook.TAG, "ProfileSplitHook: failed to hook User background URL: ${t.message}")
        }

        // Hook 1: ProfileAvatarAssem (also catches MyProfileAvatarAssem subclass)
        try {
            val avatarAssemClass = cl.loadClass("com.ss.android.ugc.profile.business.avatar.ProfileAvatarAssem")
            val userClass = cl.loadClass("com.ss.android.ugc.aweme.profile.model.User")
            val bindMethod = avatarAssemClass.declaredMethods.firstOrNull {
                it.returnType == Void.TYPE &&
                    it.parameterTypes.size == 1 &&
                    it.parameterTypes[0] == userClass
            }
            if (bindMethod != null) {
                bindMethod.isAccessible = true
                XposedBridge.hookMethod(bindMethod, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val instance = param.thisObject ?: return
                        val user = param.args.getOrNull(0) ?: return
                        val url = getBannerUrlFromUser(user)
                        val avatarView = findAvatarViewField(instance)
                        val isMyProfile = instance.javaClass.name.contains("MyProfile")
                        if (url != null) {
                            if (avatarView != null) {
                                bannerUrlByAnchor[avatarView] = url
                            }
                            if (isMyProfile || lastKnownMyBannerUrl == null) {
                                lastKnownMyBannerUrl = url
                            }
                            Log.i(MainHook.TAG, "ProfileSplitHook: captured banner URL from ProfileAvatarAssem (my=$isMyProfile, anchor=${avatarView != null}, url=${url.take(64)}...)")
                            avatarView?.post { avatarView.invalidate() }
                        } else {
                            if (!loggedEmptyBanner) {
                                loggedEmptyBanner = true
                                val fBg = try { readFieldInHierarchy(user, "profileBackgroundImageUrlList")?.toString()?.take(80) } catch (_: Throwable) { "err" }
                                val fMt = try { readFieldInHierarchy(user, "profileBackgroundMediaType")?.toString() } catch (_: Throwable) { "err" }
                                Log.i(MainHook.TAG, "ProfileSplitHook: empty banner in ProfileAvatarAssem (my=$isMyProfile, bgField=$fBg, mediaType=$fMt)")
                            }
                            if (avatarView != null) {
                                bannerUrlByAnchor.remove(avatarView)
                            }
                        }
                    }
                })
                Log.i(MainHook.TAG, "ProfileSplitHook: hooked ProfileAvatarAssem.${bindMethod.name}")
            }
        } catch (t: Throwable) {
            Log.w(MainHook.TAG, "ProfileSplitHook: failed to hook ProfileAvatarAssem: ${t.message}")
        }

        // Hook 2: ProfileBgInfo.getImageUrlList()
        try {
            val bgInfoClass = cl.loadClass("com.ss.android.ugc.profile.platform.base.data.ProfileBgInfo")
            val getUrls = bgInfoClass.declaredMethods.firstOrNull {
                it.name == "getImageUrlList" && it.parameterTypes.isEmpty()
            }
            if (getUrls != null) {
                getUrls.isAccessible = true
                XposedBridge.hookMethod(getUrls, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val url = extractFirstUrl(param.result) ?: return
                        if (lastKnownMyBannerUrl != url) {
                            lastKnownMyBannerUrl = url
                            Log.i(MainHook.TAG, "ProfileSplitHook: captured banner URL from ProfileBgInfo (url=${url.take(64)}...)")
                        }
                    }
                })
            }
        } catch (t: Throwable) {
            Log.w(MainHook.TAG, "ProfileSplitHook: failed to hook ProfileBgInfo: ${t.message}")
        }

        // Hook 3: ProfileRootBaseComponent slot reader for "profile_background"
        try {
            val rootCompClass = cl.loadClass("com.ss.android.ugc.profile.platform.base.assemble.ProfileRootBaseComponent")
            val componentsClass = cl.loadClass("com.ss.android.ugc.profile.platform.base.data.ProfileComponents")
            val slotReader = rootCompClass.declaredMethods.firstOrNull {
                it.returnType == componentsClass &&
                    it.parameterTypes.size == 1 &&
                    it.parameterTypes[0] == String::class.java
            }
            if (slotReader != null) {
                slotReader.isAccessible = true
                XposedBridge.hookMethod(slotReader, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val slot = param.args.getOrNull(0) as? String ?: return
                        if (slot != "profile_background") return
                        val res = param.result
                        val foundUrl = extractUrlFromComponents(res)
                        Log.i(MainHook.TAG, "ProfileSplitHook: slot reader profile_background res=${res != null} url=${foundUrl?.take(64)}")
                        if (foundUrl != null && lastKnownMyBannerUrl != foundUrl) {
                            lastKnownMyBannerUrl = foundUrl
                            notifyBannerUpdated()
                        }
                    }
                })
                Log.i(MainHook.TAG, "ProfileSplitHook: hooked ProfileRootBaseComponent")
            }
        } catch (t: Throwable) {
            Log.w(MainHook.TAG, "ProfileSplitHook: failed to hook ProfileRootBaseComponent: ${t.message}")
        }

        // Hook 4: Hushfeed ProfileShortcuts.onProfileData(ProfileUser, Class) — receives every fresh server ProfileUser
        try {
            val psClass = cl.loadClass("app.morphe.extension.tiktok.profile.ProfileShortcuts")
            val onProfileData = psClass.declaredMethods.firstOrNull {
                it.name == "onProfileData" && it.parameterTypes.size == 2
            }
            if (onProfileData != null) {
                onProfileData.isAccessible = true
                var loggedBgSample = false
                XposedBridge.hookMethod(onProfileData, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val profileUser = param.args.getOrNull(0) ?: return
                        val bg = readFieldInHierarchy(profileUser, "profileBackground")
                        val url = extractUrlFromComponents(bg) ?: extractFirstUrl(bg)
                        Log.i(MainHook.TAG, "ProfileSplitHook: onProfileData bg=${bg != null} url=${url?.take(64)}")
                        if (bg != null && url == null && !loggedBgSample) {
                            loggedBgSample = true
                            val biz = try { readFieldInHierarchy(bg, "bizData")?.toString()?.take(180) } catch (_: Throwable) { "err" }
                            Log.i(MainHook.TAG, "ProfileSplitHook: profileBackground sample class=${bg.javaClass.simpleName} biz=$biz")
                        }
                        if (url != null) {
                            val isMine = try {
                                val signedInClass = cl.loadClass("app.morphe.extension.tiktok.SignedInUser")
                                val idMethod = signedInClass.getDeclaredMethod("id")
                                idMethod.isAccessible = true
                                val myId = idMethod.invoke(null) as? String
                                val common = readFieldInHierarchy(profileUser, "common")
                                val commonUid = common?.let {
                                    readFieldInHierarchy(it, "userId") ?: readFieldInHierarchy(it, "uid")
                                }?.toString()
                                val directUid = readFieldInHierarchy(profileUser, "uid")?.toString()
                                myId != null && (myId == commonUid || myId == directUid)
                            } catch (_: Throwable) {
                                false
                            }
                            if (isMine || lastKnownMyBannerUrl == null) {
                                lastKnownMyBannerUrl = url
                                Log.i(MainHook.TAG, "ProfileSplitHook: captured banner URL from onProfileData (isMine=$isMine, url=${url.take(64)}...)")
                                notifyBannerUpdated()
                            }
                        }
                    }
                })
                Log.i(MainHook.TAG, "ProfileSplitHook: hooked ProfileShortcuts.onProfileData")
            }
        } catch (t: Throwable) {
            Log.w(MainHook.TAG, "ProfileSplitHook: failed to hook ProfileShortcuts.onProfileData: ${t.message}")
        }
    }

    fun attach(activity: Activity) {
        val decorView = activity.window?.decorView ?: return
        if (listenerAttached[decorView] != true) {
            listenerAttached[decorView] = true
            decorView.viewTreeObserver.addOnGlobalLayoutListener(
                ViewTreeObserver.OnGlobalLayoutListener {
                    val now = SystemClock.uptimeMillis()
                    val prev = lastCheckTime[decorView] ?: 0L
                    val packedSize = (decorView.width.toLong() shl 32) or (decorView.height.toLong() and 0xFFFFFFFFL)
                    val prevSize = lastDecorSize[decorView]
                    val sizeChanged = prevSize == null || prevSize != packedSize
                    val debounce = if (!sizeChanged && splitStates.isNotEmpty()) LISTENER_IDLE_DEBOUNCE_MS else LISTENER_DEBOUNCE_MS
                    if (now - prev >= debounce) {
                        lastCheckTime[decorView] = now
                        lastDecorSize[decorView] = packedSize
                        applyOrRestoreProfileSplits(activity, decorView)
                    }
                }
            )
        }
        decorView.post {
            if (!activity.isFinishing && !activity.isDestroyed) {
                lastCheckTime[decorView] = SystemClock.uptimeMillis()
                applyOrRestoreProfileSplits(activity, decorView)
            }
        }
    }

    private fun findSplitRootAncestor(view: View): LinearLayout? {
        var cur: View? = view.parent as? View
        var depth = 0
        while (cur != null && depth < 4) {
            if (cur is LinearLayout && cur.tag == SPLIT_ROOT_TAG) {
                return cur
            }
            cur = cur.parent as? View
            depth++
        }
        return null
    }

    private fun hasSuperclassNamed(clazz: Class<*>, needle: String): Boolean {
        var c: Class<*>? = clazz
        while (c != null && c != Any::class.java) {
            if (c.name.contains(needle)) return true
            c = c.superclass
        }
        return false
    }

    private fun containsViewPager(view: View): Boolean {
        if (hasSuperclassNamed(view.javaClass, "ViewPager")) return true
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (containsViewPager(view.getChildAt(i))) return true
            }
        }
        return false
    }

    private fun collectTextNavViews(root: View, textNavId: Int, out: MutableList<HorizontalScrollView>) {
        if (root is HorizontalScrollView && root.id == textNavId) {
            out.add(root)
            return
        }
        if (hasSuperclassNamed(root.javaClass, "RecyclerView")) return
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                collectTextNavViews(root.getChildAt(i), textNavId, out)
            }
        }
    }

    private fun removeFromParent(view: View) {
        val parent = view.parent as? ViewGroup ?: return
        parent.removeView(view)
    }

    private fun countVisibleActionWidgets(root: View): Int {
        if (root.visibility != View.VISIBLE) return 0
        var count = 0
        if (root is ImageView || root is Button) {
            count++
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                count += countVisibleActionWidgets(root.getChildAt(i))
            }
        }
        return count
    }

    private fun hasVisibleTextOrImage(root: View): Boolean {
        if (root.visibility != View.VISIBLE) return false
        if (root is ImageView || (root is TextView && !root.text.isNullOrBlank())) return true
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                if (hasVisibleTextOrImage(root.getChildAt(i))) return true
            }
        }
        return false
    }

    private fun computeNeededTopInset(decorView: View, profileRoot: ViewGroup): Int {
        val statusTop = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            decorView.rootWindowInsets?.getInsets(WindowInsets.Type.statusBars())?.top ?: 0
        } else {
            @Suppress("DEPRECATION")
            decorView.rootWindowInsets?.systemWindowInsetTop ?: 0
        }
        val rootLoc = IntArray(2)
        profileRoot.getLocationInWindow(rootLoc)
        return (statusTop - rootLoc[1]).coerceAtLeast(0)
    }

    private fun updateToolbarBounds(toolbar: View, leftWidthPx: Int, padLeft: Int) {
        val lp = toolbar.layoutParams ?: return
        var changed = false
        if (lp.width != leftWidthPx) {
            lp.width = leftWidthPx
            changed = true
        }
        if (lp is ViewGroup.MarginLayoutParams) {
            if (lp.leftMargin != padLeft || lp.marginStart != padLeft) {
                lp.leftMargin = padLeft
                lp.marginStart = padLeft
                changed = true
            }
        }
        if (changed) {
            toolbar.layoutParams = lp
            toolbar.requestLayout()
        }
    }

    private fun enableHighlightsFade(root: View, density: Float) {
        if (hasSuperclassNamed(root.javaClass, "RecyclerView")) {
            if (root.canScrollHorizontally(1) || root.canScrollHorizontally(-1) ||
                (root.width > 0 && root.height > 0 && root.width > root.height * 2)
            ) {
                root.isHorizontalFadingEdgeEnabled = true
                root.setFadingEdgeLength((56f * density).toInt())
                root.overScrollMode = View.OVER_SCROLL_NEVER
                return
            }
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                enableHighlightsFade(root.getChildAt(i), density)
            }
        }
    }

    private fun findFirstTextView(root: View): TextView? {
        if (root is TextView && !root.text.isNullOrBlank()) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findFirstTextView(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun isProfileDark(activity: Activity, headerChildren: List<View>): Boolean {
        for (hc in headerChildren) {
            val tv = findFirstTextView(hc)
            if (tv != null) {
                val c = tv.currentTextColor
                val r = Color.red(c) / 255f
                val g = Color.green(c) / 255f
                val b = Color.blue(c) / 255f
                val lum = 0.299f * r + 0.587f * g + 0.114f * b
                return lum > 0.5f
            }
        }
        val mode = activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return mode == Configuration.UI_MODE_NIGHT_YES
    }

    private fun findBannerUrlInView(root: View): String? {
        bannerUrlByAnchor[root]?.let { return it }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findBannerUrlInView(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun hasTextEquals(root: View, target: String): Boolean {
        if (root is TextView && root.text?.toString()?.trim() == target) return true
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                if (hasTextEquals(root.getChildAt(i), target)) return true
            }
        }
        return false
    }

    private fun findNativeBannerContainer(outerHost: ViewGroup, toolbarView: View?, density: Float): View? {
        val minW = (600f * density).toInt()
        val minH = (100f * density).toInt()
        val maxTop = (140f * density).toInt()
        val profileRoot = outerHost.parent as? ViewGroup ?: return null
        val containers = listOfNotNull(profileRoot, profileRoot.parent as? ViewGroup)
        for (parent in containers) {
            for (i in 0 until parent.childCount) {
                val sib = parent.getChildAt(i)
                if (sib === outerHost || sib === profileRoot || sib === toolbarView) continue
                if (sib is ViewGroup &&
                    sib.width >= minW &&
                    sib.height >= minH &&
                    sib.top <= maxTop &&
                    findFirstImageView(sib) != null
                ) {
                    return sib
                }
            }
        }
        return null
    }

    private fun updateBannerForSplit(activity: Activity, state: SplitState, density: Float) {
        val dark = isProfileDark(activity, state.headerChildren)
        if (state.lastBannerDark != dark) {
            state.lastBannerDark = dark
            val bgColor = if (dark) Color.BLACK else Color.WHITE
            state.bannerRadialFade.setFadeColor(bgColor)
            state.rightPane.setBackgroundColor(bgColor)
        }

        if (state.nativeBannerView == null) {
            findNativeBannerContainer(state.outerHost, state.toolbarView, density)?.let { nb ->
                state.nativeBannerView = nb
                state.origNativeBannerVis = nb.visibility
            }
        }

        var url: String? = null
        for (hc in state.headerChildren) {
            url = findBannerUrlInView(hc)
            if (url != null) break
        }
        if (url == null && lastKnownMyBannerUrl != null) {
            val isMy = state.headerChildren.any { hasTextEquals(it, "Edit") || hasTextEquals(it, "TikTok Studio") }
            if (isMy) {
                url = lastKnownMyBannerUrl
            }
        }

        // Zero-network fallback: if TikTok already loaded a banner drawable into its native dl5 container, mirror it
        val nativeDrawable = state.nativeBannerView?.let { findFirstImageView(it)?.drawable }
        if (url == null && nativeDrawable == null) {
            if (state.bannerContainer.visibility != View.GONE) {
                state.bannerContainer.visibility = View.GONE
            }
            return
        }

        if (state.bannerContainer.visibility != View.VISIBLE) {
            state.bannerContainer.visibility = View.VISIBLE
        }
        // Clear any opaque background on headerChildren (e.g. uuy) so the banner shows behind avatar/name
        for (hc in state.headerChildren) {
            val bg = hc.background
            @Suppress("DEPRECATION")
            if (bg != null && bg.opacity != android.graphics.PixelFormat.TRANSPARENT) {
                hc.background = null
            }
        }
        state.nativeBannerView?.let { nb ->
            if (nb.visibility != View.GONE) {
                nb.visibility = View.GONE
            }
        }

        if (url == null) {
            if (state.bannerImageView.drawable !== nativeDrawable) {
                state.bannerImageView.setImageDrawable(nativeDrawable)
            }
            return
        }

        if (state.loadedBannerUrl == url) return
        state.loadedBannerUrl = url

        val cached = bannerBitmapCache.get(url)
        if (cached != null && !cached.isRecycled) {
            state.bannerImageView.setImageBitmap(cached)
            return
        }

        bannerExecutor.execute {
            try {
                val bmp: Bitmap? = if (url.startsWith("file://")) {
                    val path = Uri.parse(url).path
                    if (path != null) BitmapFactory.decodeFile(path) else null
                } else {
                    val conn = URL(url).openConnection().apply {
                        connectTimeout = 8000
                        readTimeout = 8000
                    }
                    conn.getInputStream().use { stream ->
                        BitmapFactory.decodeStream(stream)
                    }
                }
                if (bmp != null) {
                    bannerBitmapCache.put(url, bmp)
                    state.bannerImageView.post {
                        if (state.loadedBannerUrl == url) {
                            state.bannerImageView.setImageBitmap(bmp)
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.w(MainHook.TAG, "ProfileSplitHook: failed to load banner bitmap: ${t.message}")
            }
        }
    }

    private fun findFirstImageView(root: View): ImageView? {
        if (root is ImageView && root.drawable != null) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findFirstImageView(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun extractTabLabel(nativeTab: View, index: Int): String {
        val own = nativeTab.contentDescription?.toString()?.trim()
        if (!own.isNullOrEmpty()) return own
        if (nativeTab is ViewGroup) {
            for (i in 0 until nativeTab.childCount) {
                val childDesc = nativeTab.getChildAt(i).contentDescription?.toString()?.trim()
                if (!childDesc.isNullOrEmpty()) return childDesc
            }
        }
        val ivDesc = findFirstImageView(nativeTab)?.contentDescription?.toString()?.trim()
        if (!ivDesc.isNullOrEmpty()) return ivDesc
        return "Tab ${index + 1}"
    }

    private fun isTabSelected(nativeTab: View): Boolean {
        if (nativeTab.isSelected) return true
        if (nativeTab is ViewGroup) {
            for (i in 0 until nativeTab.childCount) {
                if (nativeTab.getChildAt(i).isSelected) return true
            }
        }
        return false
    }

    private fun syncSidebarTabsFast(activity: Activity, state: SplitState, density: Float) {
        val strip = (state.navView as? ViewGroup)?.getChildAt(0) as? ViewGroup ?: return
        val count = strip.childCount
        if (count != state.lastTabCount || state.rows.isEmpty()) {
            syncSidebarTabs(activity, state, density)
            return
        }
        var selectionChanged = false
        for (entry in state.rows) {
            if (isTabSelected(entry.nativeTab) != entry.lastSelected) {
                selectionChanged = true
                break
            }
        }
        if (selectionChanged) {
            syncSidebarTabs(activity, state, density)
        }
    }

    private fun syncSidebarTabs(activity: Activity, state: SplitState, density: Float) {
        val strip = (state.navView as? ViewGroup)?.getChildAt(0) as? ViewGroup ?: return
        val count = strip.childCount
        val dark = isProfileDark(activity, state.headerChildren)

        if (count != state.lastTabCount || state.rows.isEmpty()) {
            state.lastTabCount = count
            state.sidebarTabsContainer.removeAllViews()
            state.rows.clear()

            for (i in 0 until count) {
                val nativeTab = strip.getChildAt(i)
                if (nativeTab.visibility == View.GONE) continue

                val label = extractTabLabel(nativeTab, i)
                val nativeIv = findFirstImageView(nativeTab)

                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    isClickable = true
                    isFocusable = true
                    val hPad = (14f * density).toInt()
                    setPadding(hPad, 0, hPad, 0)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (44f * density).toInt()
                    ).apply {
                        val vM = (2f * density).toInt()
                        topMargin = vM
                        bottomMargin = vM
                    }
                }

                val iconView = ImageView(activity).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageDrawable(nativeIv?.drawable)
                    layoutParams = LinearLayout.LayoutParams(
                        (22f * density).toInt(),
                        (22f * density).toInt()
                    ).apply {
                        marginEnd = (14f * density).toInt()
                    }
                }

                val labelView = TextView(activity).apply {
                    text = label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        1f
                    )
                }

                row.addView(iconView)
                row.addView(labelView)
                row.setOnClickListener {
                    try {
                        if (!nativeTab.performClick()) {
                            (nativeTab as? ViewGroup)?.getChildAt(0)?.performClick()
                        }
                    } catch (t: Throwable) {
                        Log.w(MainHook.TAG, "ProfileSplitHook: failed to click native tab $i: ${t.message}")
                    }
                    row.postDelayed({
                        try {
                            syncSidebarTabs(activity, state, density)
                        } catch (_: Throwable) {}
                    }, 50L)
                }

                state.sidebarTabsContainer.addView(row)
                state.rows.add(SidebarTabRow(row, iconView, labelView, nativeTab))
            }
        }

        val activeBgColor = if (dark) 0x1AFFFFFF else 0x12000000
        val activeTextColor = if (dark) Color.WHITE else 0xFF161823.toInt()
        val inactiveTextColor = if (dark) 0x99FFFFFF.toInt() else 0x99161823.toInt()

        for (entry in state.rows) {
            val sel = isTabSelected(entry.nativeTab)
            val nativeIv = findFirstImageView(entry.nativeTab)
            if (nativeIv?.drawable != null && entry.iconView.drawable !== nativeIv.drawable) {
                entry.iconView.setImageDrawable(nativeIv.drawable)
            }
            if (entry.lastSelected != sel || entry.lastDark != dark) {
                entry.lastSelected = sel
                entry.lastDark = dark
                if (sel) {
                    entry.row.background = GradientDrawable().apply {
                        cornerRadius = 12f * density
                        setColor(activeBgColor)
                    }
                    entry.labelView.setTextColor(activeTextColor)
                    entry.labelView.setTypeface(null, Typeface.BOLD)
                    entry.iconView.alpha = 1.0f
                } else {
                    entry.row.background = null
                    entry.labelView.setTextColor(inactiveTextColor)
                    entry.labelView.setTypeface(null, Typeface.NORMAL)
                    entry.iconView.alpha = 0.55f
                }
            }
        }
    }

    private fun applyOrRestoreProfileSplits(activity: Activity, decorView: View) {
        try {
            if (decorView.width <= 0 || decorView.height <= 0) return
            val density = activity.resources.displayMetrics.density
            val widthDp = decorView.width / density
            val shouldSplit = decorView.width > decorView.height && widthDp >= 600f

            if (cachedTextNavId == -1) {
                cachedTextNavId = activity.resources.getIdentifier("text_navigation", "id", activity.packageName)
            }
            val textNavId = cachedTextNavId
            if (textNavId == 0) return

            val navViews = ArrayList<HorizontalScrollView>(2)
            collectTextNavViews(decorView, textNavId, navViews)
            if (navViews.isEmpty()) return

            val railSide = MainHook.getRailSide(activity)
            val railClearancePx = (80f * density).toInt()
            val topPadPx = (52f * density).toInt()
            val padLeft = if (railSide == 1) railClearancePx else 0
            val padRight = if (railSide == 2) railClearancePx else 0

            for (textNav in navViews) {
                val existingRoot = findSplitRootAncestor(textNav)
                if (existingRoot != null) {
                    val state = splitStates[textNav]
                    if (!shouldSplit) {
                        if (state != null) {
                            restoreSplit(state)
                            splitStates.remove(textNav)
                        }
                    } else if (state != null) {
                        val root = state.splitRoot
                        if (root.paddingLeft != padLeft || root.paddingRight != padRight) {
                            root.setPadding(padLeft, 0, padRight, 0)
                        }
                        val hostW = state.outerHost.width.takeIf { it > 0 } ?: decorView.width
                        val availW = (hostW - padLeft - padRight).coerceAtLeast(1)
                        val desiredLeftW = (availW * 0.36f).toInt()
                            .coerceIn((340f * density).toInt(), (540f * density).toInt())
                        val leftLp = state.leftPane.layoutParams as? LinearLayout.LayoutParams
                        if (leftLp != null && leftLp.width != desiredLeftW) {
                            leftLp.width = desiredLeftW
                            state.leftPane.layoutParams = leftLp
                            state.splitRoot.requestLayout()
                        }
                        val desiredContentLPad = (12f * density).toInt()
                        if (state.leftContent.paddingLeft != desiredContentLPad) {
                            state.leftContent.setPadding(
                                desiredContentLPad,
                                state.leftContent.paddingTop,
                                state.leftContent.paddingRight,
                                state.leftContent.paddingBottom
                            )
                        }
                        if (!state.toolbarReparented) {
                            state.toolbarView?.let { tb ->
                                updateToolbarBounds(tb, desiredLeftW, padLeft)
                            }
                        }
                        state.statusSpacer?.let { sp ->
                            val profileRoot = state.outerHost.parent as? ViewGroup
                            if (profileRoot != null) {
                                val neededTop = computeNeededTopInset(decorView, profileRoot)
                                val slp = sp.layoutParams
                                if (slp != null && slp.height != neededTop) {
                                    slp.height = neededTop
                                    sp.layoutParams = slp
                                }
                            }
                        }
                        syncSidebarTabsFast(activity, state, density)
                    }
                    continue
                }

                if (!shouldSplit) continue

                val scrollableParent = textNav.parent as? LinearLayout
                if (scrollableParent == null) {
                    if (loggedSkip[textNav] != true) {
                        loggedSkip[textNav] = true
                        Log.i(MainHook.TAG, "ProfileSplitHook skip: parent=${textNav.parent?.javaClass?.name}")
                    }
                    continue
                }
                val hostParent = scrollableParent.parent as? ViewGroup
                if (hostParent == null || hostParent.width < (600f * density).toInt()) {
                    if (loggedSkip[textNav] != true) {
                        loggedSkip[textNav] = true
                        Log.i(MainHook.TAG, "ProfileSplitHook skip: hostParent=${hostParent?.javaClass?.name} hostW=${hostParent?.width}")
                    }
                    continue
                }

                val navIdx = scrollableParent.indexOfChild(textNav)
                if (navIdx < 1 || navIdx >= scrollableParent.childCount - 1) {
                    if (loggedSkip[textNav] != true) {
                        loggedSkip[textNav] = true
                        Log.i(MainHook.TAG, "ProfileSplitHook skip: navIdx=$navIdx childCount=${scrollableParent.childCount}")
                    }
                    continue
                }

                val allChildren = ArrayList<View>(scrollableParent.childCount)
                val origLps = HashMap<View, ViewGroup.LayoutParams?>(scrollableParent.childCount)
                for (i in 0 until scrollableParent.childCount) {
                    val child = scrollableParent.getChildAt(i)
                    allChildren.add(child)
                    origLps[child] = child.layoutParams
                }
                val headerChildren = allChildren.subList(0, navIdx)
                val afterChildren = allChildren.subList(navIdx + 1, allChildren.size)

                val pagerIdx = afterChildren.indexOfFirst { containsViewPager(it) }
                if (pagerIdx == -1) {
                    if (loggedSkip[textNav] != true) {
                        loggedSkip[textNav] = true
                        val classes = afterChildren.joinToString { it.javaClass.name + "->" + (it.javaClass.superclass?.name ?: "") }
                        Log.i(MainHook.TAG, "ProfileSplitHook skip: pagerIdx=-1 navIdx=$navIdx childCount=${scrollableParent.childCount} hostW=${hostParent.width} after=[$classes]")
                    }
                    continue
                }

                val outerHost = (hostParent.parent as? ViewGroup) ?: hostParent
                val hostW = outerHost.width.takeIf { it > 0 } ?: hostParent.width
                val availW = (hostW - padLeft - padRight).coerceAtLeast(1)
                val leftWidthPx = (availW * 0.36f).toInt()
                    .coerceIn((340f * density).toInt(), (540f * density).toInt())

                // Detach all original children while keeping scrollableParent inside hostParent (SpringLayout only allows 1 child)
                scrollableParent.removeAllViews()
                scrollableParent.visibility = View.GONE
                if (outerHost !== hostParent) {
                    hostParent.visibility = View.GONE
                }

                val rootLp: ViewGroup.LayoutParams = if (
                    outerHost is LinearLayout &&
                    outerHost.orientation == LinearLayout.VERTICAL &&
                    outerHost.childCount > 1
                ) {
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        0,
                        1f
                    )
                } else {
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }

                val splitRoot = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    tag = SPLIT_ROOT_TAG
                    setPadding(padLeft, 0, padRight, 0)
                    layoutParams = rootLp
                }

                val leftContent = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    val lPad = (12f * density).toInt()
                    val bPad = (24f * density).toInt()
                    // 0px right padding so Highlights run right up to the video edge and fade smoothly
                    setPadding(lPad, topPadPx, 0, bPad)
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
                for (hc in headerChildren) {
                    removeFromParent(hc)
                    leftContent.addView(
                        hc,
                        LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        )
                    )
                    enableHighlightsFade(hc, density)
                }

                val hDivider = View(activity).apply {
                    setBackgroundColor(0x22808080)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (1f * density).toInt().coerceAtLeast(1)
                    ).apply {
                        topMargin = (8f * density).toInt()
                        marginEnd = (12f * density).toInt()
                    }
                }
                leftContent.addView(hDivider)

                val sidebarTabsContainer = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(
                        0,
                        (10f * density).toInt(),
                        (12f * density).toInt(),
                        (8f * density).toInt()
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
                leftContent.addView(sidebarTabsContainer)

                val bannerContainer = FrameLayout(activity).apply {
                    visibility = View.GONE
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (175f * density).toInt()
                    )
                }
                val bannerImageView = ImageView(activity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
                val topScrim = View(activity).apply {
                    background = GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        intArrayOf(0x66000000, 0x00000000)
                    )
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        (60f * density).toInt(),
                        Gravity.TOP
                    )
                }
                val bannerRadialFade = RadialBannerFadeView(activity).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
                bannerContainer.addView(bannerImageView)
                bannerContainer.addView(topScrim)
                bannerContainer.addView(bannerRadialFade)

                val leftWrapper = FrameLayout(activity).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    addView(bannerContainer)
                    addView(leftContent)
                }

                val leftPane = ScrollView(activity).apply {
                    isFillViewport = true
                    isVerticalScrollBarEnabled = false
                    overScrollMode = View.OVER_SCROLL_NEVER
                    layoutParams = LinearLayout.LayoutParams(
                        leftWidthPx,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    addView(leftWrapper)
                }

                val divider = View(activity).apply {
                    setBackgroundColor(0x22808080)
                    layoutParams = LinearLayout.LayoutParams(
                        (1f * density).toInt().coerceAtLeast(1),
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }

                val rightPane = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, 0, 0, 0)
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        1f
                    )
                }
                // Keep native textNav attached inside rightPane (height=0, GONE) so TikTok's tab/pager binding stays alive
                removeFromParent(textNav)
                textNav.visibility = View.GONE
                rightPane.addView(
                    textNav,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        0
                    )
                )

                for (i in afterChildren.indices) {
                    val ac = afterChildren[i]
                    removeFromParent(ac)
                    if (i == pagerIdx) {
                        rightPane.addView(
                            ac,
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                0,
                                1f
                            )
                        )
                    } else {
                        val origH = origLps[ac]?.height ?: 1
                        val h = if (origH == ViewGroup.LayoutParams.MATCH_PARENT) 1 else origH
                        rightPane.addView(
                            ac,
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                h
                            )
                        )
                    }
                }

                val origOuterTopPad = outerHost.paddingTop
                if (origOuterTopPad != 0) {
                    outerHost.setPadding(outerHost.paddingLeft, 0, outerHost.paddingRight, outerHost.paddingBottom)
                }

                var matchedToolbar: View? = null
                var toolbarReparented = false
                var origTbParent: ViewGroup? = null
                var origTbIndex = -1
                var origTbLp: ViewGroup.LayoutParams? = null
                var origTbWidth = ViewGroup.LayoutParams.MATCH_PARENT
                var origTbLeftMargin = 0
                var matchedSpacer: View? = null
                var origSpacerH = 0
                var matchedNativeBanner: View? = null
                var origNativeBannerVis = View.VISIBLE
                val profileRoot = outerHost.parent as? ViewGroup
                if (profileRoot != null) {
                    val neededTop = computeNeededTopInset(decorView, profileRoot)
                    val maxSpacerH = (100f * density).toInt()
                    val minTbH = (32f * density).toInt()
                    val maxTbH = (96f * density).toInt()
                    val minTbW = (600f * density).toInt()
                    val maxTbTop = outerHost.top + (20f * density).toInt()

                    for (i in 0 until profileRoot.childCount) {
                        val sib = profileRoot.getChildAt(i)
                        if (sib === outerHost) continue
                        if (matchedSpacer == null &&
                            sib.height in 1..maxSpacerH &&
                            sib.top == 0 &&
                            sib.bottom <= outerHost.top + 4 &&
                            !sib.isClickable &&
                            !hasVisibleTextOrImage(sib)
                        ) {
                            matchedSpacer = sib
                            origSpacerH = sib.layoutParams?.height ?: sib.height
                            val slp = sib.layoutParams
                            if (slp != null && slp.height != neededTop) {
                                slp.height = neededTop
                                sib.layoutParams = slp
                                sib.requestLayout()
                            }
                        } else if (matchedToolbar == null &&
                            sib is ViewGroup &&
                            sib.visibility == View.VISIBLE &&
                            sib.height in minTbH..maxTbH &&
                            sib.width >= minTbW &&
                            sib.top <= maxTbTop &&
                            countVisibleActionWidgets(sib) >= 2
                        ) {
                            matchedToolbar = sib
                            origTbParent = profileRoot
                            origTbIndex = i
                            origTbLp = sib.layoutParams
                            origTbWidth = origTbLp?.width ?: ViewGroup.LayoutParams.MATCH_PARENT
                            origTbLeftMargin = (origTbLp as? ViewGroup.MarginLayoutParams)?.leftMargin ?: 0
                            if (profileRoot is LinearLayout && profileRoot.orientation == LinearLayout.VERTICAL) {
                                // profile_left_align layout: reparent toolbar into leftWrapper so it floats over banner
                                // and doesn't push the right-pane video grid down
                                toolbarReparented = true
                            } else {
                                updateToolbarBounds(sib, leftWidthPx, padLeft)
                            }
                        } else if (matchedNativeBanner == null &&
                            sib is ViewGroup &&
                            sib.width >= minTbW &&
                            sib.height >= (120f * density).toInt() &&
                            sib.top <= maxTbTop &&
                            findFirstImageView(sib) != null
                        ) {
                            matchedNativeBanner = sib
                            origNativeBannerVis = sib.visibility
                        }
                    }

                    // Also check profileRoot.parent (uuv) for native banner dl5 in profile_left_align layout
                    if (matchedNativeBanner == null) {
                        val grandParent = profileRoot.parent as? ViewGroup
                        if (grandParent != null) {
                            for (i in 0 until grandParent.childCount) {
                                val sib = grandParent.getChildAt(i)
                                if (sib === profileRoot) continue
                                if (sib is ViewGroup &&
                                    sib.width >= minTbW &&
                                    sib.height >= (120f * density).toInt() &&
                                    sib.top <= maxTbTop &&
                                    findFirstImageView(sib) != null
                                ) {
                                    matchedNativeBanner = sib
                                    origNativeBannerVis = sib.visibility
                                    break
                                }
                            }
                        }
                    }

                    if (toolbarReparented && matchedToolbar != null) {
                        removeFromParent(matchedToolbar)
                        leftWrapper.addView(
                            matchedToolbar,
                            FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                Gravity.TOP
                            )
                        )
                    }
                }

                splitRoot.addView(leftPane)
                splitRoot.addView(divider)
                splitRoot.addView(rightPane)
                val insertIdx = if (outerHost !== hostParent) {
                    outerHost.indexOfChild(hostParent).coerceAtLeast(0)
                } else {
                    outerHost.childCount
                }
                outerHost.addView(splitRoot, insertIdx)

                val origHeaderBgs = HashMap<View, android.graphics.drawable.Drawable?>(headerChildren.size)
                for (hc in headerChildren) {
                    origHeaderBgs[hc] = hc.background
                }

                val state = SplitState(
                    scrollableParent = scrollableParent,
                    hostParent = hostParent,
                    outerHost = outerHost,
                    headerChildren = headerChildren,
                    allOriginalChildren = allChildren,
                    originalLayoutParams = origLps,
                    leftPane = leftPane,
                    leftContent = leftContent,
                    sidebarTabsContainer = sidebarTabsContainer,
                    navView = textNav,
                    splitRoot = splitRoot,
                    divider = divider,
                    rightPane = rightPane,
                    bannerContainer = bannerContainer,
                    bannerImageView = bannerImageView,
                    bannerRadialFade = bannerRadialFade,
                    toolbarView = matchedToolbar,
                    toolbarReparented = toolbarReparented,
                    origToolbarParent = origTbParent,
                    origToolbarIndex = origTbIndex,
                    origToolbarLp = origTbLp,
                    origToolbarWidth = origTbWidth,
                    origToolbarLeftMargin = origTbLeftMargin,
                    statusSpacer = matchedSpacer,
                    origSpacerHeight = origSpacerH,
                    nativeBannerView = matchedNativeBanner,
                    origNativeBannerVis = origNativeBannerVis,
                    origOuterTopPad = origOuterTopPad,
                    origHeaderBgs = origHeaderBgs
                )
                splitStates[textNav] = state

                splitRoot.viewTreeObserver.addOnPreDrawListener {
                    val now = SystemClock.uptimeMillis()
                    if (now - state.lastSyncTime >= SYNC_DEBOUNCE_MS) {
                        state.lastSyncTime = now
                        try {
                            syncSidebarTabsFast(activity, state, density)
                        } catch (_: Throwable) {}
                    }
                    true
                }

                splitRoot.requestLayout()
                textNav.post {
                    try {
                        for (hc in state.headerChildren) {
                            enableHighlightsFade(hc, density)
                        }
                        updateBannerForSplit(activity, state, density)
                        syncSidebarTabs(activity, state, density)
                    } catch (_: Throwable) {}
                }
                splitRoot.postDelayed({
                    try {
                        for (hc in state.headerChildren) {
                            enableHighlightsFade(hc, density)
                        }
                    } catch (_: Throwable) {}
                }, 600L)
                splitRoot.postDelayed({
                    try {
                        updateBannerForSplit(activity, state, density)
                    } catch (_: Throwable) {}
                }, 1200L)
                Log.i(
                    MainHook.TAG,
                    "Applied split-pane profile layout: left=${leftWidthPx}px, host=${hostW}px, outer=${outerHost.javaClass.simpleName}, railSide=$railSide, tb=${matchedToolbar != null}, spacer=${matchedSpacer != null}"
                )
            }
        } catch (t: Throwable) {
            Log.e(MainHook.TAG, "ProfileSplitHook: error updating profile split", t)
        }
    }

    private fun restoreSplit(state: SplitState) {
        try {
            state.outerHost.removeView(state.splitRoot)
            state.outerHost.setPadding(
                state.outerHost.paddingLeft,
                state.origOuterTopPad,
                state.outerHost.paddingRight,
                state.outerHost.paddingBottom
            )
            state.statusSpacer?.let { sp ->
                sp.layoutParams?.let { slp ->
                    slp.height = state.origSpacerHeight
                    sp.layoutParams = slp
                }
            }
            state.toolbarView?.let { tb ->
                if (state.toolbarReparented && state.origToolbarParent != null) {
                    removeFromParent(tb)
                    val idx = state.origToolbarIndex.coerceIn(0, state.origToolbarParent.childCount)
                    val lp = state.origToolbarLp
                    if (lp != null) {
                        state.origToolbarParent.addView(tb, idx, lp)
                    } else {
                        state.origToolbarParent.addView(tb, idx)
                    }
                } else {
                    updateToolbarBounds(tb, state.origToolbarWidth, state.origToolbarLeftMargin)
                }
            }
            state.nativeBannerView?.let { nb ->
                nb.visibility = state.origNativeBannerVis
            }
            for ((view, bg) in state.origHeaderBgs) {
                view.background = bg
            }
            state.navView.visibility = View.VISIBLE
            val sp = state.scrollableParent
            for (child in state.allOriginalChildren) {
                removeFromParent(child)
                val lp = state.originalLayoutParams[child]
                if (lp != null) {
                    sp.addView(child, lp)
                } else {
                    sp.addView(child)
                }
            }
            sp.visibility = View.VISIBLE
            state.hostParent.visibility = View.VISIBLE
            sp.requestLayout()
            Log.i(MainHook.TAG, "Restored stacked profile layout")
        } catch (t: Throwable) {
            Log.e(MainHook.TAG, "ProfileSplitHook: error restoring profile split", t)
        }
    }
}
