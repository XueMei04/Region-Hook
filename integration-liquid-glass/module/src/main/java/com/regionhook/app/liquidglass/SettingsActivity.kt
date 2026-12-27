package com.regionhook.app.liquidglass

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

class SettingsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val context = LocalContext.current
            LiquidSettingsScreen(
                initialConfig = LiquidConfig.load(context),
                onConfigChange = { LiquidConfig.save(context, it) },
                onBackClick = null,
                useDrawablePreview = true
            )
        }
    }
}

private data class GlassPalette(
    val bg: Color,
    val card: Color,
    val cardPressed: Color,
    val text: Color,
    val subText: Color,
    val accent: Color,
    val onAccent: Color,
    val outline: Color,
    val chipUnselected: Color,
    val scrim: Color
)

private val GlassDarkPalette = GlassPalette(
    bg = Color(0xFF121816),
    card = Color(0xFF1E2623),
    cardPressed = Color(0xFF26302C),
    text = Color(0xFFE6F2EE),
    subText = Color(0xFF97ABA4),
    accent = Color(0xFF8AEBD3),
    onAccent = Color(0xFF13382F),
    outline = Color(0xFF6A7E77),
    chipUnselected = Color(0xFF212B27),
    scrim = Color(0xAA000000)
)

private val GlassLightPalette = GlassPalette(
    bg = Color(0xFFF3FBF8),
    card = Color(0xFFE4F2ED),
    cardPressed = Color(0xFFD6EAE3),
    text = Color(0xFF16231F),
    subText = Color(0xFF526A63),
    accent = Color(0xFF2E6A5C),
    onAccent = Color(0xFFD6FFF5),
    outline = Color(0xFF7A948C),
    chipUnselected = Color(0xFFDCEBE5),
    scrim = Color(0x66000000)
)

private sealed class GlassPage {
    data object Home : GlassPage()
    data object LiquidGlass : GlassPage()
    data class HushfeedCategory(val category: GlassCategoryDef) : GlassPage()
    data object About : GlassPage()
}

private data class ChoiceDialogState(
    val title: String,
    val entries: List<String>,
    val entryValues: List<String>,
    val selectedValue: String,
    val onSelect: (String) -> Unit
)

private sealed class GlassModalState {
    data class Checklist(
        val item: GlassSettingItem.Checklist
    ) : GlassModalState()

    data class TextInput(
        val item: GlassSettingItem.TextInput
    ) : GlassModalState()

    data class BackupExport(
        val json: String
    ) : GlassModalState()

    data object BackupImport : GlassModalState()

    data class Confirm(
        val title: String,
        val message: String,
        val confirmLabel: String,
        val onConfirm: () -> Unit
    ) : GlassModalState()
}

private fun segmentedShape(index: Int, count: Int): RoundedCornerShape {
    val outer = 20.dp
    val inner = 4.dp
    return when {
        count <= 1 -> RoundedCornerShape(outer)
        index == 0 -> RoundedCornerShape(
            topStart = outer, topEnd = outer,
            bottomStart = inner, bottomEnd = inner
        )
        index == count - 1 -> RoundedCornerShape(
            topStart = inner, topEnd = inner,
            bottomStart = outer, bottomEnd = outer
        )
        else -> RoundedCornerShape(inner)
    }
}

@Composable
internal fun LiquidSettingsScreen(
    initialConfig: LiquidConfig,
    onConfigChange: (LiquidConfig) -> Unit,
    onBackClick: (() -> Unit)? = null,
    useDrawablePreview: Boolean = true,
    previewTabIcons: () -> List<Bitmap?> = { emptyList() },
    previewProfileAvatar: () -> Bitmap? = { null },
    @Suppress("UNUSED_PARAMETER")
    onOpenHushfeed: (() -> Unit)? = null,
    onRegisterBackHandler: ((() -> Boolean) -> Unit)? = null
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val dark = isSystemInDarkTheme()
    val palette = if (dark) GlassDarkPalette else GlassLightPalette

    var config by remember { mutableStateOf(initialConfig) }
    var currentPage by remember { mutableStateOf<GlassPage>(GlassPage.Home) }
    var selectedSplitPage by remember { mutableStateOf<GlassPage>(GlassPage.LiquidGlass) }
    var isSplitLayout by remember { mutableStateOf(false) }
    val splitPrefs = remember(context) {
        context.getSharedPreferences(LiquidConfig.LOCAL_PREFS_NAME, Context.MODE_PRIVATE)
    }
    var splitFraction by remember {
        mutableFloatStateOf(splitPrefs.getFloat("lume_settings_split_ratio", 0.30f).coerceIn(0.18f, 0.58f))
    }
    var isDraggingSplit by remember { mutableStateOf(false) }
    fun saveSplitRatio(ratio: Float) {
        splitPrefs.edit().putFloat("lume_settings_split_ratio", ratio).apply()
    }
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var choiceDialog by remember { mutableStateOf<ChoiceDialogState?>(null) }
    var activeModal by remember { mutableStateOf<GlassModalState?>(null) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }

    val hushfeedCategories = remember(activity) {
        if (activity != null && PatchStore.isAvailable(activity)) {
            PatchStore.getAvailableCategories(activity)
        } else {
            emptyList()
        }
    }

    var searchIndex by remember { mutableStateOf<List<GlassSearchHit>?>(null) }
    var searchLoading by remember { mutableStateOf(false) }
    val toggleOverrides = remember { mutableStateMapOf<String, Boolean>() }
    val choiceOverrides = remember { mutableStateMapOf<String, String>() }

    fun updateConfig(transform: (LiquidConfig) -> LiquidConfig) {
        val next = transform(config)
        config = next
        onConfigChange(next)
    }

    fun openUrl(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (_: Throwable) {}
    }

    fun handleCustomAction(actionId: String) {
        val act = activity ?: return
        when (actionId) {
            "BACKUP_EXPORT" -> {
                val json = PatchStore.exportBackupJson(act)
                if (json.isEmpty()) {
                    statusBanner = "Could not export settings."
                } else {
                    activeModal = GlassModalState.BackupExport(json)
                }
            }
            "BACKUP_IMPORT" -> {
                activeModal = GlassModalState.BackupImport
            }
            "BACKUP_UNDO" -> {
                activeModal = GlassModalState.Confirm(
                    title = "Undo Last Restore",
                    message = "Revert your settings back to before the most recent backup import?",
                    confirmLabel = "Undo",
                    onConfirm = {
                        val res = PatchStore.undoBackup(act)
                        statusBanner = if (res == "OK") "Restored previous settings." else res
                        toggleOverrides.clear()
                        choiceOverrides.clear()
                        refreshTick++
                    }
                )
            }
            "BACKUP_RESET" -> {
                activeModal = GlassModalState.Confirm(
                    title = "Reset All Patch Settings",
                    message = "Restore every patch setting back to its default value? You can undo this afterwards.",
                    confirmLabel = "Reset",
                    onConfirm = {
                        val res = PatchStore.resetAllBackups(act)
                        statusBanner = if (res == "OK") "All patch settings reset to defaults." else res
                        toggleOverrides.clear()
                        choiceOverrides.clear()
                        refreshTick++
                    }
                )
            }
        }
    }

    // Load unified search index lazily the first time Search opens
    LaunchedEffect(searchOpen, activity, hushfeedCategories) {
        if (searchOpen && searchIndex == null && !searchLoading && activity != null && hushfeedCategories.isNotEmpty()) {
            searchLoading = true
            val built = withContext(Dispatchers.Default) {
                PatchStore.buildSearchIndex(activity)
            }
            searchIndex = built
            searchLoading = false
        }
    }

    LaunchedEffect(statusBanner) {
        if (statusBanner != null) {
            kotlinx.coroutines.delay(2600L)
            statusBanner = null
        }
    }

    // Register back navigation handler with SettingsHook
    DisposableEffect(onRegisterBackHandler) {
        val handler: () -> Boolean = {
            when {
                choiceDialog != null -> {
                    choiceDialog = null
                    true
                }
                activeModal != null -> {
                    activeModal = null
                    true
                }
                searchOpen -> {
                    searchOpen = false
                    searchQuery = ""
                    true
                }
                !isSplitLayout && currentPage != GlassPage.Home -> {
                    currentPage = GlassPage.Home
                    true
                }
                else -> false
            }
        }
        onRegisterBackHandler?.invoke(handler)
        onDispose {}
    }

    val modalsContent: @Composable () -> Unit = {
        choiceDialog?.let { state ->
            GlassChoicePickerOverlay(
                palette = palette,
                state = state,
                onDismiss = { choiceDialog = null }
            )
        }
        when (val modal = activeModal) {
            is GlassModalState.Checklist -> GlassChecklistOverlay(
                palette = palette,
                item = modal.item,
                onSave = { keys, values ->
                    PatchStore.setChecklist(keys, values)
                    activeModal = null
                    refreshTick++
                    searchIndex = null
                },
                onDismiss = { activeModal = null }
            )
            is GlassModalState.TextInput -> GlassTextInputOverlay(
                palette = palette,
                item = modal.item,
                onSave = { newVal ->
                    PatchStore.setTextInput(modal.item, newVal)
                    activeModal = null
                    refreshTick++
                    searchIndex = null
                },
                onDismiss = { activeModal = null }
            )
            is GlassModalState.BackupExport -> GlassBackupExportOverlay(
                palette = palette,
                json = modal.json,
                onCopy = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("Region Hook Settings Backup", modal.json))
                    statusBanner = "Copied backup JSON to clipboard."
                    activeModal = null
                },
                onShare = {
                    try {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "application/json"
                            putExtra(Intent.EXTRA_TEXT, modal.json)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(Intent.createChooser(send, "Share Region Hook Backup").apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        })
                    } catch (_: Throwable) {}
                    activeModal = null
                },
                onDismiss = { activeModal = null }
            )
            GlassModalState.BackupImport -> GlassBackupImportOverlay(
                palette = palette,
                onPasteFromClipboard = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                },
                onImport = { text ->
                    val act = activity ?: return@GlassBackupImportOverlay "Unavailable"
                    val res = PatchStore.importBackupJson(act, text)
                    if (res == "OK") {
                        statusBanner = "Settings imported successfully."
                        toggleOverrides.clear()
                        choiceOverrides.clear()
                        refreshTick++
                        searchIndex = null
                        activeModal = null
                    }
                    res
                },
                onDismiss = { activeModal = null }
            )
            is GlassModalState.Confirm -> GlassConfirmOverlay(
                palette = palette,
                title = modal.title,
                message = modal.message,
                confirmLabel = modal.confirmLabel,
                onConfirm = {
                    modal.onConfirm()
                    activeModal = null
                },
                onDismiss = { activeModal = null }
            )
            null -> {}
        }
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.bg)
            .safeDrawingPadding()
    ) {
        val split = maxWidth >= 720.dp
        if (isSplitLayout != split) isSplitLayout = split

        if (split) {
            val density = LocalDensity.current
            val minLeftDp = 260.dp
            val maxLeftDp = (maxWidth - 380.dp).coerceAtLeast(minLeftDp).coerceAtMost(maxWidth * 0.58f)
            val leftPaneWidth = (maxWidth * splitFraction).coerceIn(minLeftDp, maxLeftDp)
            val totalWidthPx = with(density) { maxWidth.toPx().coerceAtLeast(1f) }
            val minLeftPx = with(density) { minLeftDp.toPx() }
            val maxLeftPx = with(density) { maxLeftDp.toPx() }
            val currentLeftPx by rememberUpdatedState(with(density) { leftPaneWidth.toPx() })

            val handleW by animateDpAsState(
                targetValue = if (isDraggingSplit) 5.dp else 4.dp,
                animationSpec = tween(140),
                label = "splitHandleW"
            )
            val handleH by animateDpAsState(
                targetValue = if (isDraggingSplit) 56.dp else 44.dp,
                animationSpec = tween(140),
                label = "splitHandleH"
            )
            val handleColor by animateColorAsState(
                targetValue = if (isDraggingSplit) palette.accent else palette.outline.copy(alpha = 0.65f),
                animationSpec = tween(140),
                label = "splitHandleColor"
            )
            val hairlineColor by animateColorAsState(
                targetValue = if (isDraggingSplit) palette.accent.copy(alpha = 0.55f) else palette.outline.copy(alpha = 0.22f),
                animationSpec = tween(140),
                label = "splitHairlineColor"
            )

            Row(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .width(leftPaneWidth)
                        .fillMaxHeight()
                ) {
                    GlassHomeScreen(
                        palette = palette,
                        hasHushfeed = hushfeedCategories.isNotEmpty(),
                        hushfeedCategories = hushfeedCategories,
                        selectedPage = if (searchOpen) null else selectedSplitPage,
                        onBackClick = onBackClick,
                        onSearchClick = {
                            choiceDialog = null
                            activeModal = null
                            searchOpen = true
                        },
                        onOpenLiquidGlass = {
                            choiceDialog = null
                            activeModal = null
                            searchOpen = false
                            searchQuery = ""
                            selectedSplitPage = GlassPage.LiquidGlass
                        },
                        onOpenCategory = { cat ->
                            choiceDialog = null
                            activeModal = null
                            searchOpen = false
                            searchQuery = ""
                            selectedSplitPage = GlassPage.HushfeedCategory(cat)
                        },
                        onOpenAbout = {
                            choiceDialog = null
                            activeModal = null
                            searchOpen = false
                            searchQuery = ""
                            selectedSplitPage = GlassPage.About
                        },
                        onOpenUrl = ::openUrl
                    )
                }

                Box(
                    modifier = Modifier
                        .width(16.dp)
                        .fillMaxHeight()
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onDoubleTap = {
                                    splitFraction = 0.30f
                                    saveSplitRatio(0.30f)
                                }
                            )
                        }
                        .pointerInput(totalWidthPx, minLeftPx, maxLeftPx) {
                            detectHorizontalDragGestures(
                                onDragStart = { isDraggingSplit = true },
                                onDragEnd = {
                                    isDraggingSplit = false
                                    saveSplitRatio(splitFraction)
                                },
                                onDragCancel = {
                                    isDraggingSplit = false
                                    saveSplitRatio(splitFraction)
                                },
                                onHorizontalDrag = { change, dragAmount ->
                                    change.consume()
                                    val nextLeftPx = (currentLeftPx + dragAmount).coerceIn(minLeftPx, maxLeftPx)
                                    splitFraction = (nextLeftPx / totalWidthPx).coerceIn(0.18f, 0.58f)
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .fillMaxHeight()
                            .background(hairlineColor)
                    )
                    Box(
                        modifier = Modifier
                            .size(width = handleW, height = handleH)
                            .clip(CircleShape)
                            .background(handleColor)
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    if (searchOpen) {
                        GlassSearchScreen(
                            palette = palette,
                            query = searchQuery,
                            onQueryChange = { searchQuery = it },
                            onBack = {
                                searchOpen = false
                                searchQuery = ""
                            },
                            config = config,
                            onUpdateConfig = ::updateConfig,
                            hushfeedHits = searchIndex,
                            isLoadingHushfeed = searchLoading,
                            toggleOverrides = toggleOverrides,
                            choiceOverrides = choiceOverrides,
                            onOpenChoice = { choiceDialog = it },
                            onOpenModal = { activeModal = it },
                            onCustomAction = ::handleCustomAction,
                            onOpenLiquidGlass = {
                                searchOpen = false
                                searchQuery = ""
                                selectedSplitPage = GlassPage.LiquidGlass
                            },
                            onOpenCategory = { cat ->
                                searchOpen = false
                                searchQuery = ""
                                selectedSplitPage = GlassPage.HushfeedCategory(cat)
                            },
                            onActionTriggered = {
                                refreshTick++
                                searchIndex = null
                            }
                        )
                    } else {
                        when (val page = selectedSplitPage) {
                            GlassPage.LiquidGlass -> GlassLiquidGlassScreen(
                                palette = palette,
                                dark = dark,
                                config = config,
                                useDrawablePreview = useDrawablePreview,
                                previewTabIcons = previewTabIcons,
                                previewProfileAvatar = previewProfileAvatar,
                                onBack = null,
                                onUpdateConfig = ::updateConfig,
                                onOpenChoice = { choiceDialog = it }
                            )
                            is GlassPage.HushfeedCategory -> GlassHushfeedCategoryScreen(
                                palette = palette,
                                activity = activity,
                                category = page.category,
                                refreshTick = refreshTick,
                                toggleOverrides = toggleOverrides,
                                choiceOverrides = choiceOverrides,
                                onBack = null,
                                onOpenChoice = { choiceDialog = it },
                                onOpenModal = { activeModal = it },
                                onCustomAction = ::handleCustomAction,
                                onActionTriggered = { refreshTick++ }
                            )
                            GlassPage.About -> GlassAboutScreen(
                                palette = palette,
                                hasBundledPatches = hushfeedCategories.isNotEmpty(),
                                onBack = null,
                                onOpenUrl = ::openUrl
                            )
                            GlassPage.Home -> GlassLiquidGlassScreen(
                                palette = palette,
                                dark = dark,
                                config = config,
                                useDrawablePreview = useDrawablePreview,
                                previewTabIcons = previewTabIcons,
                                previewProfileAvatar = previewProfileAvatar,
                                onBack = null,
                                onUpdateConfig = ::updateConfig,
                                onOpenChoice = { choiceDialog = it }
                            )
                        }
                    }
                    // Render dialogs right inside the detail pane in split mode
                    modalsContent()
                }
            }
        } else {
            if (searchOpen) {
                GlassSearchScreen(
                    palette = palette,
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                    onBack = {
                        searchOpen = false
                        searchQuery = ""
                    },
                    config = config,
                    onUpdateConfig = ::updateConfig,
                    hushfeedHits = searchIndex,
                    isLoadingHushfeed = searchLoading,
                    toggleOverrides = toggleOverrides,
                    choiceOverrides = choiceOverrides,
                    onOpenChoice = { choiceDialog = it },
                    onOpenModal = { activeModal = it },
                    onCustomAction = ::handleCustomAction,
                    onOpenLiquidGlass = {
                        searchOpen = false
                        searchQuery = ""
                        currentPage = GlassPage.LiquidGlass
                    },
                    onOpenCategory = { cat ->
                        searchOpen = false
                        searchQuery = ""
                        currentPage = GlassPage.HushfeedCategory(cat)
                    },
                    onActionTriggered = {
                        refreshTick++
                        searchIndex = null
                    }
                )
            } else {
                when (val page = currentPage) {
                    GlassPage.Home -> GlassHomeScreen(
                        palette = palette,
                        hasHushfeed = hushfeedCategories.isNotEmpty(),
                        hushfeedCategories = hushfeedCategories,
                        selectedPage = null,
                        onBackClick = onBackClick,
                        onSearchClick = { searchOpen = true },
                        onOpenLiquidGlass = { currentPage = GlassPage.LiquidGlass },
                        onOpenCategory = { currentPage = GlassPage.HushfeedCategory(it) },
                        onOpenAbout = { currentPage = GlassPage.About },
                        onOpenUrl = ::openUrl
                    )
                    GlassPage.LiquidGlass -> GlassLiquidGlassScreen(
                        palette = palette,
                        dark = dark,
                        config = config,
                        useDrawablePreview = useDrawablePreview,
                        previewTabIcons = previewTabIcons,
                        previewProfileAvatar = previewProfileAvatar,
                        onBack = { currentPage = GlassPage.Home },
                        onUpdateConfig = ::updateConfig,
                        onOpenChoice = { choiceDialog = it }
                    )
                    is GlassPage.HushfeedCategory -> GlassHushfeedCategoryScreen(
                        palette = palette,
                        activity = activity,
                        category = page.category,
                        refreshTick = refreshTick,
                        toggleOverrides = toggleOverrides,
                        choiceOverrides = choiceOverrides,
                        onBack = { currentPage = GlassPage.Home },
                        onOpenChoice = { choiceDialog = it },
                        onOpenModal = { activeModal = it },
                        onCustomAction = ::handleCustomAction,
                        onActionTriggered = { refreshTick++ }
                    )
                    GlassPage.About -> GlassAboutScreen(
                        palette = palette,
                        hasBundledPatches = hushfeedCategories.isNotEmpty(),
                        onBack = { currentPage = GlassPage.Home },
                        onOpenUrl = ::openUrl
                    )
                }
            }
        }

        // Render full-screen modals in single-pane phone mode
        if (!split) {
            modalsContent()
        }

        // Transient status pill
        statusBanner?.let { msg ->
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 24.dp, start = 24.dp, end = 24.dp)
                    .clip(CircleShape)
                    .background(palette.accent)
                    .padding(horizontal = 20.dp, vertical = 10.dp)
            ) {
                BasicText(
                    text = msg,
                    style = TextStyle(
                        color = palette.onAccent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                )
            }
        }
    }
}

@Composable
private fun GlassTopBar(
    palette: GlassPalette,
    title: String? = null,
    onBackClick: (() -> Unit)? = null,
    onSearchClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBackClick != null) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onBackClick),
                contentAlignment = Alignment.Center
            ) {
                GlassVectorIcon(
                    type = GlassIconType.BACK,
                    color = palette.text,
                    modifier = Modifier.size(22.dp)
                )
            }
        } else {
            Spacer(Modifier.size(44.dp))
        }

        if (title != null) {
            BasicText(
                text = title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = TextStyle(
                    color = palette.text,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center
                ),
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp)
            )
        } else {
            Spacer(Modifier.weight(1f))
        }

        if (onSearchClick != null) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onSearchClick),
                contentAlignment = Alignment.Center
            ) {
                GlassVectorIcon(
                    type = GlassIconType.SEARCH,
                    color = palette.text,
                    modifier = Modifier.size(21.dp)
                )
            }
        } else {
            Spacer(Modifier.size(44.dp))
        }
    }
}

@Composable
private fun GlassHomeScreen(
    palette: GlassPalette,
    hasHushfeed: Boolean,
    hushfeedCategories: List<GlassCategoryDef>,
    selectedPage: GlassPage?,
    onBackClick: (() -> Unit)?,
    onSearchClick: () -> Unit,
    onOpenLiquidGlass: () -> Unit,
    onOpenCategory: (GlassCategoryDef) -> Unit,
    onOpenAbout: () -> Unit,
    onOpenUrl: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        GlassTopBar(
            palette = palette,
            onBackClick = onBackClick,
            onSearchClick = onSearchClick
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(10.dp))

            // Centered Hero matching reference screenshot
            GlassLogoBadge(
                modifier = Modifier.size(84.dp),
                circular = true
            )
            Spacer(Modifier.height(16.dp))
            BasicText(
                text = "Region Hook",
                style = TextStyle(
                    color = palette.text,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.Bold
                )
            )
            Spacer(Modifier.height(4.dp))
            BasicText(
                text = BuildConfig.VERSION_NAME,
                style = TextStyle(
                    color = palette.subText,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            )

            Spacer(Modifier.height(28.dp))

            // Categories Section
            GlassSectionHeader("Categories", palette)
            val totalCats = 2 + hushfeedCategories.size
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                GlassCategoryRow(
                    palette = palette,
                    icon = GlassIconType.GLASS,
                    title = "Liquid Glass",
                    selected = selectedPage == GlassPage.LiquidGlass,
                    index = 0,
                    count = totalCats,
                    onClick = onOpenLiquidGlass
                )
                hushfeedCategories.forEachIndexed { idx, cat ->
                    val isSelected = (selectedPage as? GlassPage.HushfeedCategory)?.category?.id == cat.id
                    GlassCategoryRow(
                        palette = palette,
                        icon = cat.iconType,
                        title = cat.title,
                        selected = isSelected,
                        index = idx + 1,
                        count = totalCats,
                        onClick = { onOpenCategory(cat) }
                    )
                }
                GlassCategoryRow(
                    palette = palette,
                    icon = GlassIconType.INFO,
                    title = "About",
                    selected = selectedPage == GlassPage.About,
                    index = totalCats - 1,
                    count = totalCats,
                    onClick = onOpenAbout
                )
            }

            Spacer(Modifier.height(22.dp))

            // Links Section
            GlassSectionHeader("Links", palette)
            val linkCount = if (hasHushfeed) 2 else 1
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                GlassLinkRow(
                    palette = palette,
                    icon = GlassIconType.GITHUB,
                    title = "Source Code",
                    value = "GitHub",
                    index = 0,
                    count = linkCount,
                    onClick = { onOpenUrl("https://github.com/XueMei04/Region-Hook") }
                )
                if (hasHushfeed) {
                    GlassLinkRow(
                        palette = palette,
                        icon = GlassIconType.LINK,
                        title = "Hushfeed",
                        value = "GitHub",
                        index = 1,
                        count = linkCount,
                        onClick = { onOpenUrl("https://github.com/SysAdminDoc/hushfeed") }
                    )
                }
            }

            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun GlassLiquidGlassScreen(
    palette: GlassPalette,
    dark: Boolean,
    config: LiquidConfig,
    useDrawablePreview: Boolean,
    previewTabIcons: () -> List<Bitmap?> = { emptyList() },
    previewProfileAvatar: () -> Bitmap? = { null },
    onBack: (() -> Unit)?,
    onUpdateConfig: ((LiquidConfig) -> LiquidConfig) -> Unit,
    onOpenChoice: (ChoiceDialogState) -> Unit
) {
    var scrollEnabled by remember { mutableStateOf(true) }
    var previewTab by remember { mutableIntStateOf(0) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 760.dp)
    ) {
        GlassTopBar(
            palette = palette,
            title = "Liquid Glass",
            onBackClick = onBack
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState(), enabled = scrollEnabled)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(6.dp))

            // Compact Live Preview Card
            val previewBackdrop = rememberLayerBackdrop()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(152.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(palette.card)
                    .lockParentScroll { scrollEnabled = !it }
            ) {
                if (useDrawablePreview) {
                    Image(
                        painter = painterResource(id = R.drawable.sample_preview),
                        contentDescription = "Sample Preview",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxSize()
                            .layerBackdrop(previewBackdrop)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .layerBackdrop(previewBackdrop)
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        Color(0xFF0E2924),
                                        Color(0xFF1A3A3A),
                                        Color(0xFF123047),
                                        Color(0xFF1A1530)
                                    ),
                                    start = Offset.Zero,
                                    end = Offset(900f, 420f)
                                )
                            )
                    ) {
                        Box(
                            Modifier
                                .align(Alignment.TopStart)
                                .padding(start = 18.dp, top = 8.dp)
                                .size(110.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.radialGradient(
                                        listOf(Color(0xFFFE2C55).copy(alpha = 0.65f), Color.Transparent)
                                    )
                                )
                        )
                        Box(
                            Modifier
                                .align(Alignment.CenterEnd)
                                .padding(end = 22.dp)
                                .size(130.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.radialGradient(
                                        listOf(Color(0xFF8AEBD3).copy(alpha = 0.60f), Color.Transparent)
                                    )
                                )
                        )
                        Box(
                            Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 16.dp)
                                .size(120.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.radialGradient(
                                        listOf(Color(0xFF9C6BFF).copy(alpha = 0.55f), Color.Transparent)
                                    )
                                )
                        )
                    }
                }
                LiquidGlassBar(
                    externalBackdrop = previewBackdrop,
                    tabIcons = previewTabIcons,
                    profileAvatar = previewProfileAvatar,
                    selectedTabIndex = { previewTab },
                    onTabSelected = { previewTab = it },
                    isDarkTheme = { dark },
                    config = { config },
                    modifier = Modifier
                        .widthIn(max = 400.dp)
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 10.dp)
                )
            }

            Spacer(Modifier.height(22.dp))

            // General Group
            GlassSectionHeader("General", palette)
            val generalCount = 9
            val posLabels = listOf("Auto", "Bottom", "Left", "Right")
            val posValues = listOf("0", "1", "2", "3")
            val curPosLabel = posLabels.getOrElse(config.navBarPosition) { "Auto" }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                GlassToggleRow(
                    palette = palette,
                    title = "Enable Liquid Nav Bar",
                    subtitle = "Restart TikTok if toggled off",
                    checked = config.enabled,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(enabled = v) } },
                    index = 0,
                    count = generalCount
                )
                GlassChoiceRow(
                    palette = palette,
                    title = "Bar Position",
                    valueLabel = curPosLabel,
                    index = 1,
                    count = generalCount,
                    onClick = {
                        onOpenChoice(
                            ChoiceDialogState(
                                title = "Bar Position",
                                entries = posLabels,
                                entryValues = posValues,
                                selectedValue = config.navBarPosition.toString(),
                                onSelect = { valStr ->
                                    val pos = valStr.toIntOrNull() ?: LiquidConfig.NAV_POS_AUTO
                                    onUpdateConfig { it.copy(navBarPosition = pos) }
                                }
                            )
                        )
                    }
                )
                GlassToggleRow(
                    palette = palette,
                    title = "Authentic TikTok Icons",
                    subtitle = "Extract native icons from TikTok",
                    checked = config.useNativeIcons,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(useNativeIcons = v) } },
                    index = 2,
                    count = generalCount
                )
                GlassToggleRow(
                    palette = palette,
                    title = "Profile Picture Icon",
                    subtitle = "Use your avatar for the Profile tab",
                    checked = config.useProfileAvatar,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(useProfileAvatar = v) } },
                    index = 3,
                    count = generalCount
                )
                GlassToggleRow(
                    palette = palette,
                    title = "Chromatic Aberration",
                    subtitle = "Rainbow dispersion along glass edges",
                    checked = config.chromaticAberration,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(chromaticAberration = v) } },
                    index = 4,
                    count = generalCount
                )
                GlassToggleRow(
                    palette = palette,
                    title = "Mercury Stretch",
                    subtitle = "Elastic stretch during tab slides",
                    checked = config.mercuryStretch,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(mercuryStretch = v) } },
                    index = 5,
                    count = generalCount
                )
                GlassToggleRow(
                    palette = palette,
                    title = "Liquid Top Bar",
                    subtitle = "Glass capsule behind Following / For You",
                    checked = config.liquidTopBar,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(liquidTopBar = v) } },
                    index = 6,
                    count = generalCount
                )
                GlassToggleRow(
                    palette = palette,
                    title = "Glass Seek Bar",
                    subtitle = "Frosted glass video scrubber pill",
                    checked = config.liquidSeekBar,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(liquidSeekBar = v) } },
                    index = 7,
                    count = generalCount
                )
                GlassToggleRow(
                    palette = palette,
                    title = "Haptic Feedback",
                    subtitle = "Subtle ticks when sliding tabs",
                    checked = config.hapticFeedback,
                    onCheckedChange = { v -> onUpdateConfig { it.copy(hapticFeedback = v) } },
                    index = 8,
                    count = generalCount
                )
            }

            Spacer(Modifier.height(22.dp))

            // Notifications Badge Group
            GlassSectionHeader("Notifications Badge", palette)
            val badgeLabels = listOf("Intro → Dot", "Counter", "Dot")
            val badgeValues = listOf("0", "1", "2")
            val badgeCount = if (config.badgeMode == LiquidConfig.BADGE_MODE_INTRO_DOT) 2 else 1
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                GlassChoiceRow(
                    palette = palette,
                    title = "Badge Style",
                    valueLabel = badgeLabels.getOrElse(config.badgeMode) { "Intro → Dot" },
                    index = 0,
                    count = badgeCount,
                    onClick = {
                        onOpenChoice(
                            ChoiceDialogState(
                                title = "Badge Style",
                                entries = badgeLabels,
                                entryValues = badgeValues,
                                selectedValue = config.badgeMode.toString(),
                                onSelect = { valStr ->
                                    val mode = valStr.toIntOrNull() ?: LiquidConfig.BADGE_MODE_INTRO_DOT
                                    onUpdateConfig { it.copy(badgeMode = mode) }
                                }
                            )
                        )
                    }
                )
                if (config.badgeMode == LiquidConfig.BADGE_MODE_INTRO_DOT) {
                    GlassSliderRow(
                        palette = palette,
                        title = "Counter Intro Duration",
                        valueText = "${String.format("%.1f", config.badgeIntroSeconds)} s",
                        value = config.badgeIntroSeconds,
                        valueRange = 1.0f..6.0f,
                        onValueChange = { v -> onUpdateConfig { it.copy(badgeIntroSeconds = v) } },
                        onInteractingChange = { scrollEnabled = !it },
                        index = 1,
                        count = badgeCount
                    )
                }
            }

            Spacer(Modifier.height(22.dp))

            // Optics & Layout Group
            GlassSectionHeader("Optics & Layout", palette)
            val opticsCount = 4
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                GlassSliderRow(
                    palette = palette,
                    title = "Blur Radius",
                    valueText = "${config.blurRadiusDp.roundToInt()} dp",
                    value = config.blurRadiusDp,
                    valueRange = 0f..32f,
                    onValueChange = { v -> onUpdateConfig { it.copy(blurRadiusDp = v) } },
                    onInteractingChange = { scrollEnabled = !it },
                    index = 0,
                    count = opticsCount
                )
                GlassSliderRow(
                    palette = palette,
                    title = "Refraction Intensity",
                    valueText = "${(config.refractionIntensity * 100).roundToInt()}%",
                    value = config.refractionIntensity,
                    valueRange = 0f..2f,
                    onValueChange = { v -> onUpdateConfig { it.copy(refractionIntensity = v) } },
                    onInteractingChange = { scrollEnabled = !it },
                    index = 1,
                    count = opticsCount
                )
                GlassSliderRow(
                    palette = palette,
                    title = "Bar Tint Opacity",
                    valueText = "${(config.barOpacity * 100).roundToInt()}%",
                    value = config.barOpacity,
                    valueRange = 0.05f..0.65f,
                    onValueChange = { v -> onUpdateConfig { it.copy(barOpacity = v) } },
                    onInteractingChange = { scrollEnabled = !it },
                    index = 2,
                    count = opticsCount
                )
                GlassSliderRow(
                    palette = palette,
                    title = "Feed Bottom Offset",
                    valueText = "${config.bottomOffsetDp.roundToInt()} dp",
                    value = config.bottomOffsetDp,
                    valueRange = 32f..72f,
                    onValueChange = { v -> onUpdateConfig { it.copy(bottomOffsetDp = v) } },
                    onInteractingChange = { scrollEnabled = !it },
                    index = 3,
                    count = opticsCount
                )
            }

            Spacer(Modifier.height(22.dp))

            // Reset
            GlassSectionHeader("Reset", palette)
            GlassActionRow(
                palette = palette,
                title = "Reset to Defaults",
                summary = "Restore all Liquid Glass options",
                index = 0,
                count = 1,
                onClick = { onUpdateConfig { LiquidConfig() } }
            )

            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun GlassHushfeedCategoryScreen(
    palette: GlassPalette,
    activity: Activity?,
    category: GlassCategoryDef,
    refreshTick: Int,
    toggleOverrides: MutableMap<String, Boolean>,
    choiceOverrides: MutableMap<String, String>,
    onBack: (() -> Unit)?,
    onOpenChoice: (ChoiceDialogState) -> Unit,
    onOpenModal: (GlassModalState) -> Unit,
    onCustomAction: (String) -> Unit,
    onActionTriggered: () -> Unit
) {
    var selectedSubIdx by remember(category.id) { mutableIntStateOf(0) }
    val activeSub = category.subSections.getOrElse(selectedSubIdx) { category.subSections.first() }
    var scrollEnabled by remember { mutableStateOf(true) }

    val groups = remember(activity, activeSub.id, refreshTick) {
        if (activity != null) PatchStore.loadSubSection(activity, activeSub) else emptyList()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 760.dp)
    ) {
        GlassTopBar(
            palette = palette,
            title = category.title,
            onBackClick = onBack
        )

        if (category.subSections.size > 1) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                category.subSections.forEachIndexed { idx, sub ->
                    val selected = idx == selectedSubIdx
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (selected) palette.accent else palette.chipUnselected)
                            .clickable { selectedSubIdx = idx }
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        BasicText(
                            text = sub.title,
                            style = TextStyle(
                                color = if (selected) palette.onAccent else palette.text,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                            )
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState(), enabled = scrollEnabled)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(6.dp))

            if (groups.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(palette.card)
                        .padding(20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    BasicText(
                        text = "No options available in this section.",
                        style = TextStyle(color = palette.subText, fontSize = 14.sp)
                    )
                }
            } else {
                groups.forEachIndexed { gIdx, group ->
                    if (!group.title.isNullOrEmpty()) {
                        if (gIdx > 0) Spacer(Modifier.height(20.dp))
                        GlassSectionHeader(group.title, palette)
                    } else if (gIdx > 0) {
                        Spacer(Modifier.height(14.dp))
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        group.items.forEachIndexed { iIdx, item ->
                            RenderHushfeedItem(
                                palette = palette,
                                item = item,
                                index = iIdx,
                                count = group.items.size,
                                toggleOverrides = toggleOverrides,
                                choiceOverrides = choiceOverrides,
                                onOpenChoice = onOpenChoice,
                                onOpenModal = onOpenModal,
                                onCustomAction = onCustomAction,
                                onInteractingChange = { scrollEnabled = !it },
                                onActionTriggered = onActionTriggered
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun RenderHushfeedItem(
    palette: GlassPalette,
    item: GlassSettingItem,
    index: Int,
    count: Int,
    toggleOverrides: MutableMap<String, Boolean>,
    choiceOverrides: MutableMap<String, String>,
    onOpenChoice: (ChoiceDialogState) -> Unit,
    onOpenModal: (GlassModalState) -> Unit,
    onCustomAction: (String) -> Unit,
    onInteractingChange: (Boolean) -> Unit,
    onActionTriggered: () -> Unit
) {
    when (item) {
        is GlassSettingItem.Toggle -> {
            val checked = toggleOverrides[item.key] ?: item.checked
            GlassToggleRow(
                palette = palette,
                title = item.title,
                subtitle = item.summary,
                checked = checked,
                enabled = item.enabled,
                onCheckedChange = { v ->
                    toggleOverrides[item.key] = v
                    PatchStore.setToggle(item, v)
                },
                index = index,
                count = count
            )
        }
        is GlassSettingItem.Choice -> {
            val curValue = choiceOverrides[item.key] ?: item.currentValue
            val curIdx = item.entryValues.indexOf(curValue).coerceAtLeast(0)
            val curLabel = item.entries.getOrElse(curIdx) { curValue }

            if (item.isSlider && item.entryValues.size >= 2) {
                val maxIdx = (item.entryValues.size - 1).toFloat()
                GlassSliderRow(
                    palette = palette,
                    title = item.title,
                    valueText = curLabel,
                    value = curIdx.toFloat(),
                    valueRange = 0f..maxIdx,
                    stepLabels = if (item.entries.size in 2..4) item.entries else null,
                    enabled = item.enabled,
                    onValueChange = { fv ->
                        val snapped = fv.roundToInt().coerceIn(0, item.entryValues.lastIndex)
                        val newVal = item.entryValues[snapped]
                        if (newVal != curValue) {
                            choiceOverrides[item.key] = newVal
                            PatchStore.setChoice(item, newVal)
                        }
                    },
                    onInteractingChange = onInteractingChange,
                    index = index,
                    count = count
                )
            } else {
                GlassChoiceRow(
                    palette = palette,
                    title = item.title,
                    valueLabel = curLabel,
                    subtitle = item.summary.takeIf { it.isNotEmpty() && it != curLabel },
                    enabled = item.enabled,
                    index = index,
                    count = count,
                    onClick = {
                        onOpenChoice(
                            ChoiceDialogState(
                                title = item.title,
                                entries = item.entries,
                                entryValues = item.entryValues,
                                selectedValue = curValue,
                                onSelect = { newVal ->
                                    choiceOverrides[item.key] = newVal
                                    PatchStore.setChoice(item, newVal)
                                }
                            )
                        )
                    }
                )
            }
        }
        is GlassSettingItem.Checklist -> {
            GlassActionRow(
                palette = palette,
                title = item.title,
                summary = item.summary,
                enabled = item.enabled,
                index = index,
                count = count,
                onClick = { onOpenModal(GlassModalState.Checklist(item)) }
            )
        }
        is GlassSettingItem.TextInput -> {
            val preview = item.currentValue.takeIf { it.isNotEmpty() }
            GlassActionRow(
                palette = palette,
                title = item.title,
                summary = item.summary.ifEmpty { preview.orEmpty() },
                enabled = item.enabled,
                index = index,
                count = count,
                onClick = { onOpenModal(GlassModalState.TextInput(item)) }
            )
        }
        is GlassSettingItem.Action -> {
            GlassActionRow(
                palette = palette,
                title = item.title,
                summary = item.summary,
                enabled = item.enabled,
                index = index,
                count = count,
                onClick = {
                    val customId = item.customActionId
                    if (!customId.isNullOrEmpty()) {
                        onCustomAction(customId)
                    } else {
                        PatchStore.triggerAction(item)
                        onActionTriggered()
                    }
                }
            )
        }
    }
}

@Composable
private fun GlassSearchScreen(
    palette: GlassPalette,
    query: String,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    config: LiquidConfig,
    onUpdateConfig: ((LiquidConfig) -> LiquidConfig) -> Unit,
    hushfeedHits: List<GlassSearchHit>?,
    isLoadingHushfeed: Boolean,
    toggleOverrides: MutableMap<String, Boolean>,
    choiceOverrides: MutableMap<String, String>,
    onOpenChoice: (ChoiceDialogState) -> Unit,
    onOpenModal: (GlassModalState) -> Unit,
    onCustomAction: (String) -> Unit,
    onOpenLiquidGlass: () -> Unit,
    onOpenCategory: (GlassCategoryDef) -> Unit,
    onActionTriggered: () -> Unit
) {
    val q = query.trim().lowercase()
    var scrollEnabled by remember { mutableStateOf(true) }

    val glassItems = remember(q, config) {
        val all = listOf(
            "Enable Liquid Nav Bar" to "Replaces TikTok's bottom bar",
            "Bar Position" to "Auto, Bottom, Left, or Right rail",
            "Authentic TikTok Icons" to "Extract native icons from TikTok",
            "Profile Picture Icon" to "Use your avatar for the Profile tab",
            "Chromatic Aberration" to "Rainbow dispersion along glass edges",
            "Mercury Stretch" to "Elastic stretch during tab slides",
            "Liquid Top Bar" to "Glass capsule behind Following / For You",
            "Glass Seek Bar" to "Frosted glass video scrubber pill",
            "Haptic Feedback" to "Subtle ticks when sliding tabs",
            "Notifications Badge" to "Intro -> Dot, Counter, or Dot",
            "Blur Radius" to "Adjust backdrop glass blur",
            "Refraction Intensity" to "Adjust lens refraction strength",
            "Bar Tint Opacity" to "Adjust frosted glass tint",
            "Feed Bottom Offset" to "Bottom spacing on video feed"
        )
        if (q.isEmpty()) emptyList()
        else all.filter { (t, s) -> t.lowercase().contains(q) || s.lowercase().contains(q) }
    }

    val matchedHushfeed = remember(q, hushfeedHits) {
        if (q.isEmpty() || hushfeedHits == null) emptyList()
        else hushfeedHits.filter { hit ->
            hit.item.title.lowercase().contains(q) ||
                hit.item.summary.lowercase().contains(q) ||
                hit.categoryDef.title.lowercase().contains(q) ||
                hit.subSection.title.lowercase().contains(q)
        }.take(60)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 760.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(60.dp)
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                GlassVectorIcon(
                    type = GlassIconType.BACK,
                    color = palette.text,
                    modifier = Modifier.size(22.dp)
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
                    .height(42.dp)
                    .clip(RoundedCornerShape(21.dp))
                    .background(palette.card)
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (query.isEmpty()) {
                    BasicText(
                        text = "Search all Region Hook settings...",
                        maxLines = 1,
                        style = TextStyle(color = palette.subText, fontSize = 14.sp)
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(color = palette.text, fontSize = 14.sp),
                    cursorBrush = SolidColor(palette.accent),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState(), enabled = scrollEnabled)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(Modifier.height(8.dp))

            if (q.isEmpty()) {
                BasicText(
                    text = if (isLoadingHushfeed) "Indexing settings..." else "Type to search across all settings.",
                    style = TextStyle(color = palette.subText, fontSize = 14.sp),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp)
                )
            } else {
                if (glassItems.isNotEmpty()) {
                    GlassSectionHeader("Liquid Glass", palette)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        glassItems.forEachIndexed { idx, (title, sub) ->
                            GlassActionRow(
                                palette = palette,
                                title = title,
                                summary = sub,
                                index = idx,
                                count = glassItems.size,
                                onClick = onOpenLiquidGlass
                            )
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                }

                if (isLoadingHushfeed) {
                    BasicText(
                        text = "Loading settings...",
                        style = TextStyle(color = palette.subText, fontSize = 14.sp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
                    )
                } else if (matchedHushfeed.isNotEmpty()) {
                    GlassSectionHeader("Settings (${matchedHushfeed.size})", palette)
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        matchedHushfeed.forEachIndexed { idx, hit ->
                            RenderHushfeedItem(
                                palette = palette,
                                item = hit.item,
                                index = idx,
                                count = matchedHushfeed.size,
                                toggleOverrides = toggleOverrides,
                                choiceOverrides = choiceOverrides,
                                onOpenChoice = onOpenChoice,
                                onOpenModal = onOpenModal,
                                onCustomAction = onCustomAction,
                                onInteractingChange = { scrollEnabled = !it },
                                onActionTriggered = onActionTriggered
                            )
                        }
                    }
                } else if (glassItems.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(palette.card)
                            .padding(20.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        BasicText(
                            text = "No matching settings for \"$query\".",
                            style = TextStyle(color = palette.subText, fontSize = 14.sp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun GlassSectionHeader(title: String, palette: GlassPalette) {
    BasicText(
        text = title,
        style = TextStyle(
            color = palette.accent,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, bottom = 8.dp)
    )
}

@Composable
private fun GlassCategoryRow(
    palette: GlassPalette,
    icon: GlassIconType,
    title: String,
    selected: Boolean = false,
    index: Int,
    count: Int,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(58.dp)
            .clip(segmentedShape(index, count))
            .background(if (selected) palette.accent.copy(alpha = 0.16f) else palette.card)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GlassVectorIcon(
            type = icon,
            color = palette.accent,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(18.dp))
        BasicText(
            text = title,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                color = if (selected) palette.accent else palette.text,
                fontSize = 16.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun GlassLinkRow(
    palette: GlassPalette,
    icon: GlassIconType,
    title: String,
    value: String,
    index: Int,
    count: Int,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(segmentedShape(index, count))
            .background(palette.card)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        GlassVectorIcon(
            type = icon,
            color = palette.accent,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(18.dp))
        BasicText(
            text = title,
            style = TextStyle(
                color = palette.text,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium
            ),
            modifier = Modifier.weight(1f)
        )
        BasicText(
            text = value,
            style = TextStyle(
                color = palette.accent,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
        )
    }
}

@Composable
private fun GlassToggleRow(
    palette: GlassPalette,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit,
    index: Int,
    count: Int
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(segmentedShape(index, count))
            .background(palette.card)
            .alpha(if (enabled) 1f else 0.5f)
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 14.dp)
        ) {
            BasicText(
                text = title,
                style = TextStyle(
                    color = palette.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium
                )
            )
            if (subtitle.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                BasicText(
                    text = subtitle,
                    style = TextStyle(
                        color = palette.subText,
                        fontSize = 13.sp,
                        lineHeight = 17.sp
                    )
                )
            }
        }
        GlassExpressiveSwitch(
            palette = palette,
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange
        )
    }
}

@Composable
private fun GlassChoiceRow(
    palette: GlassPalette,
    title: String,
    valueLabel: String,
    subtitle: String? = null,
    enabled: Boolean = true,
    index: Int,
    count: Int,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(segmentedShape(index, count))
            .background(palette.card)
            .alpha(if (enabled) 1f else 0.5f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            BasicText(
                text = title,
                style = TextStyle(
                    color = palette.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium
                )
            )
            if (!subtitle.isNullOrEmpty()) {
                Spacer(Modifier.height(2.dp))
                BasicText(
                    text = subtitle,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(
                        color = palette.subText,
                        fontSize = 12.sp
                    )
                )
            }
        }
        BasicText(
            text = valueLabel,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(
                color = palette.accent,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium
            )
        )
    }
}

@Composable
private fun GlassActionRow(
    palette: GlassPalette,
    title: String,
    summary: String,
    enabled: Boolean = true,
    index: Int,
    count: Int,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(segmentedShape(index, count))
            .background(palette.card)
            .alpha(if (enabled) 1f else 0.5f)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            BasicText(
                text = title,
                style = TextStyle(
                    color = palette.text,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium
                )
            )
            if (summary.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                BasicText(
                    text = summary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = TextStyle(
                        color = palette.subText,
                        fontSize = 13.sp,
                        lineHeight = 17.sp
                    )
                )
            }
        }
        GlassVectorIcon(
            type = GlassIconType.CHEVRON,
            color = palette.subText,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
private fun GlassExpressiveSwitch(
    palette: GlassPalette,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val trackColor by animateColorAsState(
        targetValue = if (checked) palette.accent else Color.Transparent,
        animationSpec = tween(160),
        label = "track"
    )
    val borderColor by animateColorAsState(
        targetValue = if (checked) palette.accent else palette.outline,
        animationSpec = tween(160),
        label = "border"
    )
    val thumbColor by animateColorAsState(
        targetValue = if (checked) palette.onAccent else palette.outline,
        animationSpec = tween(160),
        label = "thumb"
    )
    val thumbSize by animateDpAsState(
        targetValue = if (checked) 22.dp else 16.dp,
        animationSpec = tween(160),
        label = "thumbSize"
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 26.dp else 7.dp,
        animationSpec = tween(160),
        label = "thumbOffset"
    )

    Box(
        modifier = Modifier
            .size(width = 52.dp, height = 30.dp)
            .clip(CircleShape)
            .background(trackColor)
            .border(width = 2.dp, color = borderColor, shape = CircleShape)
            .clickable(enabled = enabled) { onCheckedChange(!checked) },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .padding(start = thumbOffset)
                .size(thumbSize)
                .clip(CircleShape)
                .background(thumbColor)
        )
    }
}

@Composable
private fun GlassSliderRow(
    palette: GlassPalette,
    title: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    stepLabels: List<String>? = null,
    enabled: Boolean = true,
    onValueChange: (Float) -> Unit,
    onInteractingChange: (Boolean) -> Unit,
    index: Int,
    count: Int
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(segmentedShape(index, count))
            .background(palette.card)
            .alpha(if (enabled) 1f else 0.5f)
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        if (stepLabels != null && stepLabels.size >= 2) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                stepLabels.forEach { lbl ->
                    val isActive = lbl == valueText
                    BasicText(
                        text = lbl,
                        style = TextStyle(
                            color = if (isActive) palette.text else palette.subText,
                            fontSize = 13.sp,
                            fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal
                        )
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicText(
                    text = title,
                    style = TextStyle(
                        color = palette.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium
                    )
                )
                BasicText(
                    text = valueText,
                    style = TextStyle(
                        color = palette.accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
        val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
        var trackWidthPx by remember { mutableIntStateOf(1) }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .onSizeChanged { trackWidthPx = it.width.coerceAtLeast(1) }
                .lockParentScroll(onInteractingChange)
                .pointerInput(enabled, valueRange) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { offset ->
                        val f = (offset.x / trackWidthPx).coerceIn(0f, 1f)
                        onValueChange(valueRange.start + f * span)
                    }
                }
                .pointerInput(enabled, valueRange) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { onInteractingChange(true) },
                        onDragEnd = { onInteractingChange(false) },
                        onDragCancel = { onInteractingChange(false) },
                        onHorizontalDrag = { change, _ ->
                            val f = (change.position.x / trackWidthPx).coerceIn(0f, 1f)
                            onValueChange(valueRange.start + f * span)
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val trackH = 8.dp.toPx()
                val cy = size.height / 2f
                val gap = 6.dp.toPx()
                val thumbW = 4.dp.toPx()
                val thumbH = 22.dp.toPx()
                val thumbX = (size.width - thumbW) * fraction + thumbW / 2f
                val activeEnd = (thumbX - thumbW / 2f - gap).coerceAtLeast(0f)
                val inactiveStart = (thumbX + thumbW / 2f + gap).coerceAtMost(size.width)

                if (activeEnd > 0f) {
                    drawRoundRect(
                        color = palette.accent,
                        topLeft = Offset(0f, cy - trackH / 2f),
                        size = Size(activeEnd, trackH),
                        cornerRadius = CornerRadius(trackH / 2f, trackH / 2f)
                    )
                }
                if (inactiveStart < size.width) {
                    drawRoundRect(
                        color = palette.outline.copy(alpha = 0.45f),
                        topLeft = Offset(inactiveStart, cy - trackH / 2f),
                        size = Size(size.width - inactiveStart, trackH),
                        cornerRadius = CornerRadius(trackH / 2f, trackH / 2f)
                    )
                }
                drawRoundRect(
                    color = palette.accent,
                    topLeft = Offset(thumbX - thumbW / 2f, cy - thumbH / 2f),
                    size = Size(thumbW, thumbH),
                    cornerRadius = CornerRadius(thumbW / 2f, thumbW / 2f)
                )
            }
        }
    }
}

@Composable
private fun GlassAboutScreen(
    palette: GlassPalette,
    hasBundledPatches: Boolean,
    onBack: (() -> Unit)?,
    onOpenUrl: (String) -> Unit
) {
    val context = LocalContext.current
    val hostVersion = remember(context) {
        try {
            val pi = context.packageManager.getPackageInfo("com.zhiliaoapp.musically", 0)
            "TikTok ${pi.versionName ?: "Unknown"}"
        } catch (_: Throwable) {
            "TikTok"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 760.dp)
    ) {
        GlassTopBar(
            palette = palette,
            title = "About",
            onBackClick = onBack
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(10.dp))

            // Hero Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(palette.card)
                    .padding(vertical = 26.dp, horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                BasicText(
                    text = "Region Hook",
                    style = TextStyle(
                        color = palette.text,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold
                    )
                )
                Spacer(Modifier.height(4.dp))
                BasicText(
                    text = "Liquid Glass UI & patches for TikTok",
                    style = TextStyle(
                        color = palette.subText,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center
                    )
                )
            }

            Spacer(Modifier.height(22.dp))

            // App & Build Info
            GlassSectionHeader("App & Build", palette)
            val infoRows = listOf(
                "Version" to BuildConfig.VERSION_NAME,
                "Mode" to if (BuildConfig.IS_NONROOT) "Embedded (Non-Root)" else "Xposed / LSPosed",
                "Host App" to hostVersion,
                "Patches" to if (hasBundledPatches) "Bundled" else "Liquid Glass Only"
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                infoRows.forEachIndexed { idx, (label, value) ->
                    GlassChoiceRow(
                        palette = palette,
                        title = label,
                        valueLabel = value,
                        enabled = true,
                        index = idx,
                        count = infoRows.size,
                        onClick = {}
                    )
                }
            }

            Spacer(Modifier.height(22.dp))

            // Credits & Open Source
            GlassSectionHeader("Credits & Open Source", palette)
            val credits = emptyList<Triple<String, String, String>>()
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                credits.forEachIndexed { idx, (title, value, url) ->
                    GlassLinkRow(
                        palette = palette,
                        icon = if (idx == 0) GlassIconType.GITHUB else GlassIconType.LINK,
                        title = title,
                        value = value,
                        index = idx,
                        count = credits.size,
                        onClick = { onOpenUrl(url) }
                    )
                }
            }

            Spacer(Modifier.height(32.dp))
        }
    }
}

@Composable
private fun GlassModalCard(
    palette: GlassPalette,
    title: String,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
    actions: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.scrim)
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(palette.bg)
                .border(1.dp, palette.outline.copy(alpha = 0.22f), RoundedCornerShape(28.dp))
                .clickable(enabled = false) {}
                .padding(22.dp)
        ) {
            BasicText(
                text = title,
                style = TextStyle(
                    color = palette.text,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
            )
            Spacer(Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
            ) {
                content()
            }
            Spacer(Modifier.height(18.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically
            ) {
                actions()
            }
        }
    }
}

@Composable
private fun GlassPillButton(
    palette: GlassPalette,
    label: String,
    primary: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (primary) palette.accent else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        BasicText(
            text = label,
            style = TextStyle(
                color = if (primary) palette.onAccent else palette.accent,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold
            )
        )
    }
}

@Composable
private fun GlassChoicePickerOverlay(
    palette: GlassPalette,
    state: ChoiceDialogState,
    onDismiss: () -> Unit
) {
    GlassModalCard(
        palette = palette,
        title = state.title,
        onDismiss = onDismiss,
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                state.entries.forEachIndexed { idx, label ->
                    val value = state.entryValues.getOrElse(idx) { label }
                    val selected = value == state.selectedValue
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(segmentedShape(idx, state.entries.size))
                            .background(if (selected) palette.cardPressed else palette.card)
                            .clickable {
                                state.onSelect(value)
                                onDismiss()
                            }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(20.dp)
                                .border(
                                    width = 2.dp,
                                    color = if (selected) palette.accent else palette.outline,
                                    shape = CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            if (selected) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(palette.accent)
                                )
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        BasicText(
                            text = label,
                            style = TextStyle(
                                color = palette.text,
                                fontSize = 15.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        )
                    }
                }
            }
        },
        actions = {
            GlassPillButton(palette, "Cancel", primary = false, onClick = onDismiss)
        }
    )
}

@Composable
private fun GlassChecklistOverlay(
    palette: GlassPalette,
    item: GlassSettingItem.Checklist,
    onSave: (List<String>, List<Boolean>) -> Unit,
    onDismiss: () -> Unit
) {
    val states = remember(item.key) {
        mutableStateMapOf<String, Boolean>().apply {
            item.items.forEach { put(it.key, it.checked) }
        }
    }
    GlassModalCard(
        palette = palette,
        title = item.title,
        onDismiss = onDismiss,
        content = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                item.items.forEachIndexed { idx, entry ->
                    val checked = states[entry.key] ?: entry.checked
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(segmentedShape(idx, item.items.size))
                            .background(palette.card)
                            .clickable { states[entry.key] = !checked }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BasicText(
                            text = entry.label,
                            style = TextStyle(
                                color = palette.text,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp)
                        )
                        GlassExpressiveSwitch(
                            palette = palette,
                            checked = checked,
                            enabled = true,
                            onCheckedChange = { states[entry.key] = it }
                        )
                    }
                }
            }
        },
        actions = {
            GlassPillButton(palette, "Cancel", primary = false, onClick = onDismiss)
            GlassPillButton(
                palette,
                "Save",
                primary = true,
                onClick = {
                    val keys = item.items.map { it.key }
                    val vals = item.items.map { states[it.key] ?: it.checked }
                    onSave(keys, vals)
                }
            )
        }
    )
}

@Composable
private fun GlassTextInputOverlay(
    palette: GlassPalette,
    item: GlassSettingItem.TextInput,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var text by remember(item.key) { mutableStateOf(item.currentValue) }
    var errorMsg by remember(item.key) { mutableStateOf<String?>(null) }

    GlassModalCard(
        palette = palette,
        title = item.title,
        onDismiss = onDismiss,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (item.summary.isNotEmpty()) {
                    BasicText(
                        text = item.summary,
                        style = TextStyle(color = palette.subText, fontSize = 13.sp, lineHeight = 18.sp)
                    )
                }
                if (item.isNumber && item.minValue != null && item.maxValue != null) {
                    BasicText(
                        text = "Range: ${item.minValue} – ${item.maxValue}",
                        style = TextStyle(color = palette.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(palette.card)
                        .border(1.dp, palette.outline.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    BasicTextField(
                        value = text,
                        onValueChange = {
                            text = it
                            errorMsg = null
                        },
                        textStyle = TextStyle(color = palette.text, fontSize = 15.sp),
                        cursorBrush = SolidColor(palette.accent),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                errorMsg?.let { err ->
                    BasicText(
                        text = err,
                        style = TextStyle(color = Color(0xFFFF8A93), fontSize = 12.sp)
                    )
                }
            }
        },
        actions = {
            GlassPillButton(palette, "Cancel", primary = false, onClick = onDismiss)
            GlassPillButton(
                palette,
                "Save",
                primary = true,
                onClick = {
                    val trimmed = text.trim()
                    if (item.isNumber) {
                        val n = trimmed.toIntOrNull()
                        val min = item.minValue
                        val max = item.maxValue
                        if (n == null || (min != null && n < min) || (max != null && n > max)) {
                            errorMsg = "Enter a valid number" +
                                if (min != null && max != null) " between $min and $max." else "."
                            return@GlassPillButton
                        }
                    }
                    onSave(trimmed)
                }
            )
        }
    )
}

@Composable
private fun GlassBackupExportOverlay(
    palette: GlassPalette,
    json: String,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onDismiss: () -> Unit
) {
    GlassModalCard(
        palette = palette,
        title = "Export Settings",
        onDismiss = onDismiss,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BasicText(
                    text = "Copy or share this JSON backup to save your current configuration.",
                    style = TextStyle(color = palette.subText, fontSize = 13.sp, lineHeight = 18.sp)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(palette.card)
                        .border(1.dp, palette.outline.copy(alpha = 0.25f), RoundedCornerShape(16.dp))
                        .verticalScroll(rememberScrollState())
                        .padding(14.dp)
                ) {
                    BasicText(
                        text = json.take(4000) + if (json.length > 4000) "\n…" else "",
                        style = TextStyle(color = palette.text, fontSize = 12.sp, lineHeight = 16.sp)
                    )
                }
            }
        },
        actions = {
            GlassPillButton(palette, "Close", primary = false, onClick = onDismiss)
            GlassPillButton(palette, "Share", primary = false, onClick = onShare)
            GlassPillButton(palette, "Copy JSON", primary = true, onClick = onCopy)
        }
    )
}

@Composable
private fun GlassBackupImportOverlay(
    palette: GlassPalette,
    onPasteFromClipboard: () -> String,
    onImport: (String) -> String,
    onDismiss: () -> Unit
) {
    var json by remember { mutableStateOf("") }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    GlassModalCard(
        palette = palette,
        title = "Import Settings",
        onDismiss = onDismiss,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BasicText(
                    text = "Paste an exported Region Hook settings JSON backup below.",
                    style = TextStyle(color = palette.subText, fontSize = 13.sp, lineHeight = 18.sp)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(160.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(palette.card)
                        .border(1.dp, palette.outline.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                        .padding(14.dp)
                ) {
                    if (json.isEmpty()) {
                        BasicText(
                            text = "{ ... }",
                            style = TextStyle(color = palette.subText.copy(alpha = 0.6f), fontSize = 13.sp)
                        )
                    }
                    BasicTextField(
                        value = json,
                        onValueChange = {
                            json = it
                            errorMsg = null
                        },
                        textStyle = TextStyle(color = palette.text, fontSize = 12.sp, lineHeight = 16.sp),
                        cursorBrush = SolidColor(palette.accent),
                        modifier = Modifier.fillMaxSize()
                    )
                }
                errorMsg?.let { err ->
                    BasicText(
                        text = err,
                        style = TextStyle(color = Color(0xFFFF8A93), fontSize = 12.sp)
                    )
                }
            }
        },
        actions = {
            GlassPillButton(palette, "Cancel", primary = false, onClick = onDismiss)
            GlassPillButton(
                palette,
                "Paste",
                primary = false,
                onClick = {
                    val pasted = onPasteFromClipboard()
                    if (pasted.isNotEmpty()) {
                        json = pasted
                        errorMsg = null
                    }
                }
            )
            GlassPillButton(
                palette,
                "Import",
                primary = true,
                onClick = {
                    if (json.isBlank()) {
                        errorMsg = "Paste a backup JSON first."
                        return@GlassPillButton
                    }
                    val res = onImport(json.trim())
                    if (res != "OK") errorMsg = res
                }
            )
        }
    )
}

@Composable
private fun GlassConfirmOverlay(
    palette: GlassPalette,
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    GlassModalCard(
        palette = palette,
        title = title,
        onDismiss = onDismiss,
        content = {
            BasicText(
                text = message,
                style = TextStyle(color = palette.subText, fontSize = 14.sp, lineHeight = 20.sp)
            )
        },
        actions = {
            GlassPillButton(palette, "Cancel", primary = false, onClick = onDismiss)
            GlassPillButton(palette, confirmLabel, primary = true, onClick = onConfirm)
        }
    )
}

@Composable
private fun GlassLogoBadge(
    modifier: Modifier = Modifier,
    circular: Boolean = false
) {
    val path = remember {
        PathParser().parsePathString(
            "M331.874,156.84C356.912,132.368 393.105,123.112 426.818,132.56L657.108,197.096C690.821,206.544 716.934,233.26 725.608,267.18L784.862,498.884C793.537,532.804 783.456,568.777 758.418,593.249L587.384,760.417C562.345,784.89 526.152,794.146 492.438,784.698L262.149,720.162C228.436,710.715 202.324,683.998 193.649,650.077L134.394,418.373C125.72,384.453 135.801,348.482 160.84,324.009L331.874,156.84ZM460,267C353.961,267 268,352.962 268,459C268,565.039 353.961,651 460,651C566.038,651 652,565.039 652,459C652,352.962 566.038,267 460,267ZM460,311C541.738,311 608,377.262 608,459C608,540.738 541.738,607 460,607C378.262,607 312,540.738 312,459C312,377.262 378.262,311 460,311Z"
        ).toPath().apply {
            fillType = PathFillType.EvenOdd
        }
    }
    Box(
        modifier = modifier
            .clip(if (circular) CircleShape else RoundedCornerShape(12.dp))
            .background(Color(0xFFD6FFF5))
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val s = minOf(size.width, size.height) / 919f
            scale(scaleX = s, scaleY = s, pivot = Offset.Zero) {
                drawPath(path = path, color = Color(0xFF36645A))
            }
        }
    }
}

@Composable
private fun GlassVectorIcon(
    type: GlassIconType,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val sw = (minOf(w, h) * 0.085f).coerceAtLeast(1.6f)
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)

        when (type) {
            GlassIconType.BACK -> {
                val p = Path().apply {
                    moveTo(w * 0.60f, h * 0.20f)
                    lineTo(w * 0.26f, h * 0.50f)
                    lineTo(w * 0.60f, h * 0.80f)
                    moveTo(w * 0.28f, h * 0.50f)
                    lineTo(w * 0.84f, h * 0.50f)
                }
                drawPath(p, color = color, style = stroke)
            }
            GlassIconType.CHEVRON -> {
                val p = Path().apply {
                    moveTo(w * 0.34f, h * 0.20f)
                    lineTo(w * 0.68f, h * 0.50f)
                    lineTo(w * 0.34f, h * 0.80f)
                }
                drawPath(p, color = color, style = stroke)
            }
            GlassIconType.SEARCH -> {
                drawCircle(color, radius = w * 0.30f, center = Offset(w * 0.44f, h * 0.44f), style = stroke)
                drawLine(color, Offset(w * 0.66f, h * 0.66f), Offset(w * 0.88f, h * 0.88f), strokeWidth = sw, cap = StrokeCap.Round)
            }
            GlassIconType.GLASS -> {
                // Rounded 2x2 grid like Screenshot 1 "General" icon / glass panes
                val r = w * 0.08f
                val s = w * 0.34f
                val cr = CornerRadius(r, r)
                drawRoundRect(color, Offset(w * 0.12f, h * 0.12f), Size(s, s), cr, stroke)
                drawRoundRect(color, Offset(w * 0.54f, h * 0.12f), Size(s, s), cr, stroke)
                drawRoundRect(color, Offset(w * 0.12f, h * 0.54f), Size(s, s), cr, stroke)
                drawRoundRect(color, Offset(w * 0.54f, h * 0.54f), Size(s, s), cr, stroke)
            }
            GlassIconType.FEED -> {
                val p = Path().apply {
                    moveTo(w * 0.18f, h * 0.26f)
                    lineTo(w * 0.82f, h * 0.26f)
                    moveTo(w * 0.26f, h * 0.50f)
                    lineTo(w * 0.74f, h * 0.50f)
                    moveTo(w * 0.36f, h * 0.74f)
                    lineTo(w * 0.64f, h * 0.74f)
                }
                drawPath(p, color, style = stroke)
            }
            GlassIconType.PLAYBACK -> {
                drawCircle(color, radius = w * 0.38f, center = Offset(w * 0.5f, h * 0.5f), style = stroke)
                val tri = Path().apply {
                    moveTo(w * 0.43f, h * 0.35f)
                    lineTo(w * 0.66f, h * 0.50f)
                    lineTo(w * 0.43f, h * 0.65f)
                    close()
                }
                drawPath(tri, color, style = stroke)
            }
            GlassIconType.PRIVACY -> {
                val shield = Path().apply {
                    moveTo(w * 0.50f, h * 0.12f)
                    lineTo(w * 0.82f, h * 0.25f)
                    lineTo(w * 0.82f, h * 0.50f)
                    cubicTo(w * 0.82f, h * 0.70f, w * 0.67f, h * 0.83f, w * 0.50f, h * 0.89f)
                    cubicTo(w * 0.33f, h * 0.83f, w * 0.18f, h * 0.70f, w * 0.18f, h * 0.50f)
                    lineTo(w * 0.18f, h * 0.25f)
                    close()
                }
                drawPath(shield, color, style = stroke)
            }
            GlassIconType.APPEARANCE -> {
                drawCircle(color, radius = w * 0.38f, center = Offset(w * 0.5f, h * 0.5f), style = stroke)
                drawCircle(color, radius = w * 0.06f, center = Offset(w * 0.36f, h * 0.42f))
                drawCircle(color, radius = w * 0.06f, center = Offset(w * 0.52f, h * 0.34f))
                drawCircle(color, radius = w * 0.06f, center = Offset(w * 0.64f, h * 0.46f))
                drawCircle(color, radius = w * 0.06f, center = Offset(w * 0.42f, h * 0.60f))
            }
            GlassIconType.BEHAVIOR -> {
                drawCircle(color, radius = w * 0.38f, center = Offset(w * 0.5f, h * 0.5f), style = stroke)
                val hands = Path().apply {
                    moveTo(w * 0.50f, h * 0.28f)
                    lineTo(w * 0.50f, h * 0.52f)
                    lineTo(w * 0.68f, h * 0.62f)
                }
                drawPath(hands, color, style = stroke)
            }
            GlassIconType.DIAGNOSTICS -> {
                val pulse = Path().apply {
                    moveTo(w * 0.12f, h * 0.52f)
                    lineTo(w * 0.32f, h * 0.52f)
                    lineTo(w * 0.43f, h * 0.24f)
                    lineTo(w * 0.57f, h * 0.78f)
                    lineTo(w * 0.68f, h * 0.52f)
                    lineTo(w * 0.88f, h * 0.52f)
                }
                drawPath(pulse, color, style = stroke)
            }
            GlassIconType.GITHUB, GlassIconType.LINK -> {
                drawCircle(color, radius = w * 0.38f, center = Offset(w * 0.5f, h * 0.5f), style = stroke)
                drawLine(color, Offset(w * 0.14f, h * 0.50f), Offset(w * 0.86f, h * 0.50f), strokeWidth = sw * 0.85f)
                drawOval(
                    color = color,
                    topLeft = Offset(w * 0.33f, h * 0.12f),
                    size = Size(w * 0.34f, h * 0.76f),
                    style = Stroke(width = sw * 0.85f)
                )
            }
            GlassIconType.RESET -> {
                drawCircle(color, radius = w * 0.35f, center = Offset(w * 0.5f, h * 0.5f), style = stroke)
            }
            GlassIconType.INFO -> {
                drawCircle(color, radius = w * 0.38f, center = Offset(w * 0.5f, h * 0.5f), style = stroke)
                drawCircle(color, radius = w * 0.055f, center = Offset(w * 0.5f, h * 0.31f))
                drawLine(color, Offset(w * 0.5f, h * 0.45f), Offset(w * 0.5f, h * 0.70f), strokeWidth = sw, cap = StrokeCap.Round)
            }
        }
    }
}

private fun Modifier.lockParentScroll(onInteractingChange: (Boolean) -> Unit): Modifier =
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val anyDown = event.changes.any { it.pressed }
                onInteractingChange(anyDown)
            }
        }
    }
