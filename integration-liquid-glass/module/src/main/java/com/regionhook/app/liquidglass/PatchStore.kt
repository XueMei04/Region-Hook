package com.regionhook.app.liquidglass

import android.app.Activity
import android.content.Context
import android.preference.EditTextPreference
import android.preference.ListPreference
import android.preference.Preference
import android.preference.PreferenceScreen
import android.preference.SwitchPreference
import android.util.Log
import java.lang.reflect.Method

internal enum class GlassIconType {
    GLASS,
    FEED,
    PLAYBACK,
    PRIVACY,
    APPEARANCE,
    BEHAVIOR,
    DIAGNOSTICS,
    GITHUB,
    SEARCH,
    BACK,
    CHEVRON,
    RESET,
    LINK,
    INFO
}

internal data class GlassSubSection(
    val id: String,
    val title: String
)

internal data class GlassCategoryDef(
    val id: String,
    val title: String,
    val iconType: GlassIconType,
    val subSections: List<GlassSubSection>
)

internal data class GlassChecklistEntry(
    val key: String,
    val label: String,
    val checked: Boolean
)

@Suppress("DEPRECATION")
internal sealed class GlassSettingItem {
    abstract val key: String
    abstract val title: String
    abstract val summary: String
    abstract val enabled: Boolean

    data class Toggle(
        override val key: String,
        override val title: String,
        override val summary: String,
        val checked: Boolean,
        override val enabled: Boolean,
        val pref: SwitchPreference?
    ) : GlassSettingItem()

    data class Choice(
        override val key: String,
        override val title: String,
        override val summary: String,
        val entries: List<String>,
        val entryValues: List<String>,
        val currentValue: String,
        val isSlider: Boolean,
        override val enabled: Boolean,
        val pref: ListPreference?
    ) : GlassSettingItem()

    data class Checklist(
        override val key: String,
        override val title: String,
        override val summary: String,
        val items: List<GlassChecklistEntry>,
        override val enabled: Boolean
    ) : GlassSettingItem()

    data class TextInput(
        override val key: String,
        override val title: String,
        override val summary: String,
        val currentValue: String,
        val isNumber: Boolean,
        val minValue: Int?,
        val maxValue: Int?,
        override val enabled: Boolean,
        val pref: EditTextPreference?
    ) : GlassSettingItem()

    data class Action(
        override val key: String,
        override val title: String,
        override val summary: String,
        override val enabled: Boolean,
        val pref: Preference?,
        val screen: PreferenceScreen?,
        val customActionId: String? = null
    ) : GlassSettingItem()
}

internal data class GlassSettingGroup(
    val title: String?,
    val items: List<GlassSettingItem>
)

internal data class GlassSearchHit(
    val categoryDef: GlassCategoryDef,
    val subSection: GlassSubSection,
    val item: GlassSettingItem
)

/**
 * Thin facade over the bundled `app.morphe.extension.tiktok.settings.GlassPatches` API
 * compiled directly inside the bundled `patches-core/`.
 */
@Suppress("DEPRECATION", "UNCHECKED_CAST")
internal object PatchStore {
    private const val TAG = MainHook.TAG
    private const val FACADE_CLASS = "app.morphe.extension.tiktok.settings.GlassPatches"

    @Volatile private var cachedClassLoader: ClassLoader? = null
    @Volatile private var facadeClass: Class<*>? = null
    @Volatile private var getCategoriesMethod: Method? = null
    @Volatile private var loadSubSectionMethod: Method? = null
    @Volatile private var setToggleMethod: Method? = null
    @Volatile private var setChoiceMethod: Method? = null
    @Volatile private var setChecklistMethod: Method? = null
    @Volatile private var setTextInputMethod: Method? = null
    @Volatile private var exportBackupMethod: Method? = null
    @Volatile private var importBackupMethod: Method? = null
    @Volatile private var undoBackupMethod: Method? = null
    @Volatile private var resetAllBackupsMethod: Method? = null
    @Volatile private var triggerActionMethod: Method? = null
    @Volatile private var buildSearchIndexMethod: Method? = null

    fun setClassLoader(cl: ClassLoader?) {
        if (cl != null && cl !== cachedClassLoader) {
            cachedClassLoader = cl
            facadeClass = null
        }
    }

    private fun resolveFacade(context: Context? = null, classLoader: ClassLoader? = null): Class<*>? {
        facadeClass?.let { return it }
        val cl = classLoader ?: cachedClassLoader ?: SettingsHook.hushfeedClassLoader ?: context?.classLoader ?: return null
        return try {
            val cls = cl.loadClass(FACADE_CLASS)
            getCategoriesMethod = cls.getMethod("getAvailableCategories")
            loadSubSectionMethod = cls.getMethod("loadSubSection", Activity::class.java, String::class.java)
            setToggleMethod = cls.getMethod(
                "setToggle",
                String::class.java,
                SwitchPreference::class.java,
                Boolean::class.javaPrimitiveType
            )
            setChoiceMethod = cls.getMethod(
                "setChoice",
                String::class.java,
                ListPreference::class.java,
                String::class.java
            )
            setChecklistMethod = cls.getMethod("setChecklist", List::class.java, List::class.java)
            setTextInputMethod = cls.getMethod(
                "setTextInput",
                String::class.java,
                EditTextPreference::class.java,
                String::class.java
            )
            exportBackupMethod = cls.getMethod("exportBackupJson")
            importBackupMethod = cls.getMethod("importBackupJson", Activity::class.java, String::class.java)
            undoBackupMethod = cls.getMethod("undoBackup", Activity::class.java)
            resetAllBackupsMethod = cls.getMethod("resetAllBackups", Activity::class.java)
            triggerActionMethod = cls.getMethod(
                "triggerAction",
                Preference::class.java,
                PreferenceScreen::class.java,
                String::class.java
            )
            buildSearchIndexMethod = cls.getMethod("buildSearchIndex", Activity::class.java)
            cachedClassLoader = cl
            facadeClass = cls
            cls
        } catch (_: Throwable) {
            null
        }
    }

    fun isAvailable(context: Context? = null, classLoader: ClassLoader? = null): Boolean =
        resolveFacade(context, classLoader) != null

    private fun parseIcon(name: String?): GlassIconType = when (name) {
        "FEED" -> GlassIconType.FEED
        "PLAYBACK" -> GlassIconType.PLAYBACK
        "PRIVACY" -> GlassIconType.PRIVACY
        "APPEARANCE" -> GlassIconType.APPEARANCE
        "BEHAVIOR" -> GlassIconType.BEHAVIOR
        "DIAGNOSTICS" -> GlassIconType.DIAGNOSTICS
        else -> GlassIconType.GLASS
    }

    private fun parseCategory(map: Map<String, Any?>): GlassCategoryDef {
        val rawSubs = map["subSections"] as? List<Map<String, Any?>> ?: emptyList()
        val subs = rawSubs.map {
            GlassSubSection(
                id = it["id"] as? String ?: "",
                title = it["title"] as? String ?: ""
            )
        }
        return GlassCategoryDef(
            id = map["id"] as? String ?: "",
            title = map["title"] as? String ?: "",
            iconType = parseIcon(map["icon"] as? String),
            subSections = subs
        )
    }

    private fun parseItem(map: Map<String, Any?>): GlassSettingItem {
        val key = map["key"] as? String ?: ""
        val title = map["title"] as? String ?: ""
        val summary = map["summary"] as? String ?: ""
        val enabled = map["enabled"] as? Boolean ?: true
        return when (map["type"] as? String) {
            "toggle" -> GlassSettingItem.Toggle(
                key = key,
                title = title,
                summary = summary,
                checked = map["checked"] as? Boolean ?: false,
                enabled = enabled,
                pref = map["pref"] as? SwitchPreference
            )
            "choice" -> GlassSettingItem.Choice(
                key = key,
                title = title,
                summary = summary,
                entries = (map["entries"] as? List<String>).orEmpty(),
                entryValues = (map["entryValues"] as? List<String>).orEmpty(),
                currentValue = map["value"] as? String ?: "",
                isSlider = map["isSlider"] as? Boolean ?: false,
                enabled = enabled,
                pref = map["pref"] as? ListPreference
            )
            "checklist" -> {
                val rawItems = map["items"] as? List<Map<String, Any?>> ?: emptyList()
                GlassSettingItem.Checklist(
                    key = key,
                    title = title,
                    summary = summary,
                    items = rawItems.map { ci ->
                        GlassChecklistEntry(
                            key = ci["key"] as? String ?: "",
                            label = ci["label"] as? String ?: "",
                            checked = ci["checked"] as? Boolean ?: false
                        )
                    },
                    enabled = enabled
                )
            }
            "text_input" -> GlassSettingItem.TextInput(
                key = key,
                title = title,
                summary = summary,
                currentValue = map["value"] as? String ?: "",
                isNumber = map["isNumber"] as? Boolean ?: false,
                minValue = (map["minValue"] as? Number)?.toInt(),
                maxValue = (map["maxValue"] as? Number)?.toInt(),
                enabled = enabled,
                pref = map["pref"] as? EditTextPreference
            )
            else -> GlassSettingItem.Action(
                key = key,
                title = title,
                summary = summary,
                enabled = enabled,
                pref = map["pref"] as? Preference,
                screen = map["screen"] as? PreferenceScreen,
                customActionId = map["customActionId"] as? String
            )
        }
    }

    fun getAvailableCategories(activity: Activity): List<GlassCategoryDef> {
        if (resolveFacade(activity) == null) return emptyList()
        return try {
            val raw = getCategoriesMethod?.invoke(null) as? List<Map<String, Any?>> ?: return emptyList()
            raw.map(::parseCategory)
        } catch (t: Throwable) {
            Log.w(TAG, "PatchStore: getAvailableCategories failed: ${t.message}")
            emptyList()
        }
    }

    fun loadSubSection(activity: Activity, subSection: GlassSubSection): List<GlassSettingGroup> {
        if (resolveFacade(activity) == null) return emptyList()
        return try {
            val rawGroups = loadSubSectionMethod?.invoke(null, activity, subSection.id) as? List<Map<String, Any?>>
                ?: return emptyList()
            rawGroups.map { gm ->
                val rawItems = gm["items"] as? List<Map<String, Any?>> ?: emptyList()
                GlassSettingGroup(
                    title = gm["title"] as? String,
                    items = rawItems.map(::parseItem)
                )
            }
        } catch (t: Throwable) {
            Log.w(TAG, "PatchStore: loadSubSection(${subSection.id}) failed: ${t.message}")
            emptyList()
        }
    }

    fun setToggle(item: GlassSettingItem.Toggle, newValue: Boolean): Boolean {
        return try {
            (setToggleMethod?.invoke(null, item.key, item.pref, newValue) as? Boolean) ?: false
        } catch (t: Throwable) {
            Log.w(TAG, "PatchStore: setToggle(${item.key}) failed: ${t.message}")
            false
        }
    }

    fun setChoice(item: GlassSettingItem.Choice, newValue: String): Boolean {
        return try {
            (setChoiceMethod?.invoke(null, item.key, item.pref, newValue) as? Boolean) ?: false
        } catch (t: Throwable) {
            Log.w(TAG, "PatchStore: setChoice(${item.key}) failed: ${t.message}")
            false
        }
    }

    fun setChecklist(keys: List<String>, values: List<Boolean>): Boolean {
        return try {
            (setChecklistMethod?.invoke(null, keys, values) as? Boolean) ?: false
        } catch (t: Throwable) {
            Log.w(TAG, "PatchStore: setChecklist failed: ${t.message}")
            false
        }
    }

    fun setTextInput(item: GlassSettingItem.TextInput, newValue: String): Boolean {
        return try {
            (setTextInputMethod?.invoke(null, item.key, item.pref, newValue) as? Boolean) ?: false
        } catch (t: Throwable) {
            Log.w(TAG, "PatchStore: setTextInput(${item.key}) failed: ${t.message}")
            false
        }
    }

    fun exportBackupJson(activity: Activity): String {
        if (resolveFacade(activity) == null) return ""
        return try {
            (exportBackupMethod?.invoke(null) as? String).orEmpty()
        } catch (t: Throwable) {
            Log.w(TAG, "PatchStore: exportBackupJson failed: ${t.message}")
            ""
        }
    }

    fun importBackupJson(activity: Activity, json: String): String {
        if (resolveFacade(activity) == null) return "Unavailable"
        return try {
            (importBackupMethod?.invoke(null, activity, json) as? String) ?: "Import failed"
        } catch (t: Throwable) {
            t.message ?: "Import failed"
        }
    }

    fun undoBackup(activity: Activity): String {
        if (resolveFacade(activity) == null) return "Unavailable"
        return try {
            (undoBackupMethod?.invoke(null, activity) as? String) ?: "Undo failed"
        } catch (t: Throwable) {
            t.message ?: "Undo failed"
        }
    }

    fun resetAllBackups(activity: Activity): String {
        if (resolveFacade(activity) == null) return "Unavailable"
        return try {
            (resetAllBackupsMethod?.invoke(null, activity) as? String) ?: "Reset failed"
        } catch (t: Throwable) {
            t.message ?: "Reset failed"
        }
    }

    fun triggerAction(item: GlassSettingItem.Action) {
        try {
            triggerActionMethod?.invoke(null, item.pref, item.screen, item.customActionId)
        } catch (t: Throwable) {
            Log.w(TAG, "PatchStore: triggerAction(${item.key}) failed: ${t.message}")
        }
    }

    fun buildSearchIndex(activity: Activity): List<GlassSearchHit> {
        if (resolveFacade(activity) == null) return emptyList()
        return try {
            val raw = buildSearchIndexMethod?.invoke(null, activity) as? List<Map<String, Any?>> ?: return emptyList()
            raw.mapNotNull { hm ->
                val catMap = hm["category"] as? Map<String, Any?> ?: return@mapNotNull null
                val subMap = hm["subSection"] as? Map<String, Any?> ?: return@mapNotNull null
                val itemMap = hm["item"] as? Map<String, Any?> ?: return@mapNotNull null
                GlassSearchHit(
                    categoryDef = parseCategory(catMap),
                    subSection = GlassSubSection(
                        id = subMap["id"] as? String ?: "",
                        title = subMap["title"] as? String ?: ""
                    ),
                    item = parseItem(itemMap)
                )
            }
        } catch (t: Throwable) {
            Log.w(TAG, "PatchStore: buildSearchIndex failed: ${t.message}")
            emptyList()
        }
    }
}
