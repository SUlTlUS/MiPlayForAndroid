package com.suitius.dlnacast

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.CircularProgressIndicator
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.suitius.dlnacast.audio.AudioChannelRoute
import com.suitius.dlnacast.audio.CaptureSourceCatalog
import com.suitius.dlnacast.model.DlnaRenderer
import com.suitius.dlnacast.network.SsdpDiscovery
import com.suitius.dlnacast.service.CastPreferences
import com.suitius.dlnacast.service.CastProtocol
import com.suitius.dlnacast.service.CastService
import com.suitius.dlnacast.service.CastStateStore
import com.suitius.dlnacast.service.CastStatus
import com.suitius.dlnacast.service.activeRendererIds
import com.suitius.dlnacast.service.controlFor
import com.suitius.dlnacast.service.displayVolume
import com.suitius.dlnacast.service.receiverControls
import com.suitius.dlnacast.systemui.CastUiSync
import com.suitius.dlnacast.systemui.SystemUiBridgeProvider
import com.suitius.dlnacast.systemui.SystemUiCastPreferences
import com.suitius.dlnacast.systemui.stableRendererOrder
import com.suitius.dlnacast.systemui.systemUiRenderers
import com.suitius.dlnacast.systemui.systemUiStartIntent
import com.suitius.dlnacast.ui.template.AppAppearanceHost
import com.suitius.dlnacast.ui.template.AppListTypography
import com.suitius.dlnacast.ui.template.AppPageTheme
import com.suitius.dlnacast.ui.template.AppTab
import com.suitius.dlnacast.ui.template.ConfigureSystemBars
import com.suitius.dlnacast.ui.template.LocalAppAppearance
import com.suitius.dlnacast.ui.template.MaterialStyle
import com.suitius.dlnacast.ui.template.NativeOptionPopupMenu
import com.suitius.dlnacast.ui.template.OptionPopupRow
import com.suitius.dlnacast.ui.template.OptionPopupValue
import com.suitius.dlnacast.ui.template.TemplateInspectorSheet
import com.suitius.dlnacast.ui.template.TemplateListRows
import com.suitius.dlnacast.ui.template.TemplatePageScaffold
import com.suitius.dlnacast.ui.template.TemplateSlider
import com.suitius.dlnacast.ui.template.TemplateSwitchRow
import com.suitius.dlnacast.ui.template.TemplateTabPageTransition
import dev.liquidglass.GlassBackdropProvider
import dev.liquidglass.GlassMenuAction
import dev.liquidglass.GlassMenuMaterialScope
import dev.liquidglass.GlassMorphMenu
import dev.liquidglass.currentGlassHighlight
import dev.liquidglass.ios27.Ios27ListRow
import dev.liquidglass.ios27.Ios27ListSection
import dev.liquidglass.ios27.Ios27PageContent
import dev.liquidglass.ios27.Ios27PageHeader
import dev.liquidglass.ios27.Ios27Tokens
import dev.liquidglass.ios27.LocalIos27ListTypography
import dev.liquidglass.ios27.LocalIos27PageColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    private data class PendingCastRequest(
        val renderers: List<DlnaRenderer>,
        val captureUid: Int?,
        val channelRoutes: List<AudioChannelRoute>,
    )

    private var pendingCastRequest: PendingCastRequest? = null

    private val mediaProjectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val req = pendingCastRequest ?: return@registerForActivityResult
        pendingCastRequest = null
        val data = result.data
        if (result.resultCode == RESULT_OK && data != null) {
            ContextCompat.startForegroundService(
                this,
                CastService.startIntent(
                    context = this,
                    renderers = req.renderers,
                    protocol = CastProtocol.MIPLAY,
                    projectionResultCode = result.resultCode,
                    projectionData = data,
                    captureUid = req.captureUid,
                    channelRoutes = req.channelRoutes,
                ),
            )
        } else {
            CastStateStore.update(CastStatus.Idle())
        }
    }

    private val runtimePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val req = pendingCastRequest ?: return@registerForActivityResult
        val recordGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (!recordGranted) {
            pendingCastRequest = null
            CastStateStore.update(CastStatus.Error("需要授予录音权限才能捕获系统音频"))
            return@registerForActivityResult
        }
        launchMediaProjectionPrompt(req)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.isForceDarkAllowed = false
        setContent {
            AppAppearanceHost(this) {
                CompositionLocalProvider(LocalIos27ListTypography provides AppListTypography) {
                    CastMainScreen(
                        activity = this,
                        onStartCast = ::requestCastPermissions,
                        onStopCast = { startService(CastService.stopIntent(this)) },
                        onPauseCast = { startService(CastService.pauseIntent(this)) },
                        onResumeCast = { startService(CastService.resumeIntent(this)) },
                        onSetVolume = { volume, rendererId ->
                            startService(CastService.setVolumeIntent(this, volume, rendererId))
                        },
                        onAddRenderer = { renderer, route ->
                            startService(CastService.addRendererIntent(this, renderer, channelRoute = route))
                        },
                        onRemoveRenderer = { rendererId ->
                            startService(CastService.removeRendererIntent(this, rendererId))
                        },
                        onSetCaptureUid = { uid ->
                            startService(CastService.setCaptureUidIntent(this, uid))
                        },
                        onOpenSettings = {
                            startActivity(Intent(this, SystemUiSettingsActivity::class.java))
                        },
                        onOpenLiquidGlassAppearance = {
                            startActivity(Intent(this, LiquidGlassAppearanceActivity::class.java))
                        },
                    )
                }
            }
        }
        handleSystemUiSelection(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSystemUiSelection(intent)
    }

    private fun handleSystemUiSelection(intent: Intent?) {
        if (intent?.action != SystemUiBridgeProvider.ACTION_SYSTEM_UI_SELECTION) return
        val renderer = SystemUiBridgeProvider.consumePendingSelection(
            intent.getStringExtra(SystemUiBridgeProvider.EXTRA_NONCE),
        ) ?: rendererFromSystemUiIntent(intent) ?: return
        val serviceIntent = systemUiStartIntent(this, renderer) ?: return
        ContextCompat.startForegroundService(this, serviceIntent)
    }

    private fun rendererFromSystemUiIntent(intent: Intent): DlnaRenderer? {
        val id = intent.getStringExtra(SystemUiBridgeProvider.EXTRA_RENDERER_ID) ?: return null
        val name = intent.getStringExtra(SystemUiBridgeProvider.EXTRA_RENDERER_NAME) ?: return null
        val host = intent.getStringExtra(SystemUiBridgeProvider.EXTRA_RENDERER_HOST) ?: return null
        return DlnaRenderer(
            id = id,
            name = name,
            descriptionUrl = "miplay://$host",
            host = host,
            avTransportControlUrl = "",
            renderingControlUrl = null,
            connectionManagerControlUrl = null,
        )
    }

    private fun requestCastPermissions(
        renderers: List<DlnaRenderer>,
        captureUid: Int?,
        channelRoutes: List<AudioChannelRoute>,
    ) {
        lifecycleScope.launch {
            val useRoot = captureUid == null && withContext(Dispatchers.IO) { isRootAvailable() }
            if (useRoot) {
                ContextCompat.startForegroundService(
                    this@MainActivity,
                    CastService.rootStartIntent(
                        context = this@MainActivity,
                        renderers = renderers,
                        channelRoutes = channelRoutes,
                    ),
                )
            } else {
                val request = PendingCastRequest(renderers, captureUid, channelRoutes)
                pendingCastRequest = request
                val missing = buildList {
                    if (ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.RECORD_AUDIO,
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        add(Manifest.permission.RECORD_AUDIO)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.POST_NOTIFICATIONS,
                        ) != PackageManager.PERMISSION_GRANTED
                    ) {
                        add(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                if (missing.isEmpty()) {
                    launchMediaProjectionPrompt(request)
                } else {
                    runtimePermissionLauncher.launch(missing.toTypedArray())
                }
            }
        }
    }

    private fun launchMediaProjectionPrompt(request: PendingCastRequest) {
        pendingCastRequest = request
        val projectionManager = getSystemService(MediaProjectionManager::class.java)
        mediaProjectionLauncher.launch(projectionManager.createScreenCaptureIntent())
    }

    private fun isRootAvailable(): Boolean = runCatching {
        val process = ProcessBuilder("su", "-c", "id -u")
            .redirectErrorStream(true)
            .start()
        val finished = process.waitFor(1_500, TimeUnit.MILLISECONDS)
        if (!finished) {
            process.destroyForcibly()
            return@runCatching false
        }
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        process.exitValue() == 0 && output == "0"
    }.getOrDefault(false)
}

private const val MAX_MIPLAY_RECEIVERS = 63

@Composable
private fun CastMainScreen(
    activity: MainActivity,
    onStartCast: (List<DlnaRenderer>, Int?, List<AudioChannelRoute>) -> Unit,
    onStopCast: () -> Unit,
    onPauseCast: () -> Unit,
    onResumeCast: () -> Unit,
    onSetVolume: (Int, String?) -> Unit,
    onAddRenderer: (DlnaRenderer, AudioChannelRoute?) -> Unit,
    onRemoveRenderer: (String) -> Unit,
    onSetCaptureUid: (Int?) -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLiquidGlassAppearance: () -> Unit,
) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val appearance = LocalAppAppearance.current
    val scope = rememberCoroutineScope()
    val discovery = remember(context) { SsdpDiscovery(context) }
    val preferences = remember(context) { CastPreferences(context) }
    val systemUiPrefs = remember(context) { SystemUiCastPreferences(context) }
    val castStatus by CastStateStore.status.collectAsStateWithLifecycle()

    var renderers by remember { mutableStateOf<List<DlnaRenderer>>(emptyList()) }
    var selectedRendererIds by rememberSaveable {
        mutableStateOf(
            if (CastStateStore.status.value is CastStatus.Streaming ||
                CastStateStore.status.value is CastStatus.Preparing
            ) {
                preferences.rendererIds
            } else {
                emptyList()
            },
        )
    }
    var scanning by remember { mutableStateOf(false) }
    var discoveryError by remember { mutableStateOf<String?>(null) }
    val captureSources = remember(context) { CaptureSourceCatalog.load(context) }
    var selectedCaptureUid by rememberSaveable { mutableStateOf(preferences.captureUid) }
    var channelRoute by rememberSaveable { mutableStateOf(preferences.channelRoute) }
    var stereoSplit by rememberSaveable { mutableStateOf(preferences.stereoSplit) }
    var leftRendererIds by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var rightRendererIds by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }

    var tab by rememberSaveable { mutableIntStateOf(0) }
    val activeTab = tab.coerceIn(0, AppTab.entries.lastIndex)

    var captureSheetVisible by rememberSaveable { mutableStateOf(false) }
    var materialMenuOpen by remember { mutableStateOf(false) }
    var materialMenuMounted by remember { mutableStateOf(false) }
    var anchorRect by remember { mutableStateOf(Rect.Zero) }
    var anchorView by remember { mutableStateOf<View?>(null) }
    var modalOrigin by remember { mutableStateOf(Offset.Zero) }

    val castScroll = rememberScrollState()
    val audioScroll = rememberScrollState()
    val settingsScroll = rememberScrollState()

    val selectTab = rememberUpdatedState<(Int) -> Unit> { index ->
        materialMenuOpen = false
        materialMenuMounted = false
        if (index != tab) {
            tab = index
            activity.window.decorView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }
    val onTabSelected = remember { { index: Int -> selectTab.value(index) } }

    fun discover() {
        if (scanning) return
        scanning = true
        discoveryError = null
        scope.launch {
            runCatching { discovery.discover() }
                .onSuccess { found ->
                    renderers = stableRendererOrder(
                        renderers,
                        systemUiRenderers(
                            found,
                            castStatus,
                            castStatus.activeRendererIds().toSet(),
                            true,
                        ),
                    )
                }
                .onFailure { discoveryError = it.message ?: "搜索失败，请确认手机已连接 Wi-Fi" }
            if (renderers.isEmpty() && discoveryError == null) discoveryError = discovery.lastDiagnostics
            scanning = false
        }
    }

    LaunchedEffect(Unit) { discover() }
    LaunchedEffect(captureSources) {
        if (captureSources.none { it.uid == selectedCaptureUid }) selectedCaptureUid = null
    }
    LaunchedEffect(appearance.native) {
        if (appearance.native != null) materialMenuMounted = false
    }
    LaunchedEffect(castStatus, renderers) {
        if (castStatus is CastStatus.Idle) {
            selectedRendererIds = emptyList()
            leftRendererIds = emptyList()
            rightRendererIds = emptyList()
        } else {
            val activeControls = castStatus.receiverControls()
                .filter { it.connectionState != "disconnected" }
            val activeIds = activeControls.map { it.rendererId }
            if (activeIds.isNotEmpty()) {
                val mappedIds = activeControls.map { ctrl ->
                    val match = renderers.firstOrNull {
                        it.id == ctrl.rendererId ||
                            (ctrl.rendererHost.isNotBlank() && it.host == ctrl.rendererHost)
                    }
                    (match?.id ?: ctrl.rendererId) to ctrl.channelRoute
                }
                selectedRendererIds = mappedIds.map { it.first }
                if (stereoSplit || mappedIds.any {
                        it.second == AudioChannelRoute.LeftAsMono || it.second == AudioChannelRoute.RightAsMono
                    }
                ) {
                    val leftFromActive = mappedIds.filter { it.second == AudioChannelRoute.LeftAsMono }.map { it.first }
                    val rightFromActive = mappedIds.filter { it.second == AudioChannelRoute.RightAsMono }.map { it.first }
                    if (leftFromActive.isNotEmpty() || rightFromActive.isNotEmpty()) {
                        leftRendererIds = leftFromActive
                        rightRendererIds = rightFromActive
                    }
                }
            } else if (castStatus is CastStatus.Error) {
                selectedRendererIds = emptyList()
                leftRendererIds = emptyList()
                rightRendererIds = emptyList()
            }
        }
    }
    LaunchedEffect(
        selectedCaptureUid,
        channelRoute,
        selectedRendererIds,
        stereoSplit,
    ) {
        preferences.save(
            selectedCaptureUid,
            channelRoute,
            selectedRendererIds,
            stereoSplit,
        )
    }

    fun startSelection(rendererIds: List<String>) {
        val selected = rendererIds.mapNotNull { id -> renderers.firstOrNull { it.id == id } }
        if (selected.isEmpty()) {
            onStopCast()
            return
        }
        onStartCast(
            selected,
            selectedCaptureUid,
            if (stereoSplit && selected.size == 2) {
                listOf(AudioChannelRoute.LeftAsMono, AudioChannelRoute.RightAsMono)
            } else {
                List(selected.size) { channelRoute }
            },
        )
    }

    fun startStereoSplitCast(leftIds: List<String>, rightIds: List<String>) {
        val leftList = leftIds.mapNotNull { id -> renderers.firstOrNull { it.id == id } }
        val rightList = rightIds.mapNotNull { id -> renderers.firstOrNull { it.id == id } }
        if (leftList.isEmpty() && rightList.isEmpty()) {
            onStopCast()
            return
        }
        if (leftList.isEmpty() || rightList.isEmpty()) return
        val combined = leftList + rightList
        val routes = List(leftList.size) { AudioChannelRoute.LeftAsMono } +
            List(rightList.size) { AudioChannelRoute.RightAsMono }
        onStartCast(combined, selectedCaptureUid, routes)
    }

    fun toggleStereoChannel(renderer: DlnaRenderer, targetRoute: AudioChannelRoute) {
        if (castStatus is CastStatus.Preparing) return
        val isLeft = targetRoute == AudioChannelRoute.LeftAsMono
        val inLeft = renderer.id in leftRendererIds
        val inRight = renderer.id in rightRendererIds
        val removing = (isLeft && inLeft) || (!isLeft && inRight)
        val newLeft = when {
            isLeft && inLeft -> leftRendererIds - renderer.id
            isLeft -> (leftRendererIds + renderer.id).distinct()
            else -> leftRendererIds - renderer.id
        }
        val newRight = when {
            !isLeft && inRight -> rightRendererIds - renderer.id
            !isLeft -> (rightRendererIds + renderer.id).distinct()
            else -> rightRendererIds - renderer.id
        }
        leftRendererIds = newLeft
        rightRendererIds = newRight
        selectedRendererIds = (newLeft + newRight).distinct()

        val status = castStatus
        if (status is CastStatus.Streaming && status.supportsPlaybackControl) {
            when {
                removing -> {
                    if (selectedRendererIds.isEmpty()) {
                        onStopCast()
                    } else {
                        onRemoveRenderer(status.controlFor(renderer.id, renderer.host)?.rendererId ?: renderer.id)
                    }
                }
                !inLeft && !inRight -> onAddRenderer(renderer, targetRoute)
                else -> startStereoSplitCast(newLeft, newRight) // Switched L <-> R on an active speaker
            }
        } else {
            startStereoSplitCast(newLeft, newRight)
        }
    }

    fun toggleRenderer(renderer: DlnaRenderer) {
        if (castStatus is CastStatus.Preparing) return
        val selected = renderer.id in selectedRendererIds
        val status = castStatus
        if (status is CastStatus.Streaming && status.supportsPlaybackControl) {
            if (selected) {
                if (selectedRendererIds.size <= 1) {
                    selectedRendererIds = emptyList()
                    onStopCast()
                } else {
                    selectedRendererIds = selectedRendererIds - renderer.id
                    onRemoveRenderer(status.controlFor(renderer.id, renderer.host)?.rendererId ?: renderer.id)
                }
            } else {
                selectedRendererIds += renderer.id
                onAddRenderer(renderer, channelRoute)
            }
            return
        }
        val updated = when {
            selected -> selectedRendererIds - renderer.id
            selectedRendererIds.size < MAX_MIPLAY_RECEIVERS -> selectedRendererIds + renderer.id
            else -> selectedRendererIds.drop(1) + renderer.id
        }
        selectedRendererIds = updated
        startSelection(updated)
    }

    val selectedSource = captureSources.firstOrNull { it.uid == selectedCaptureUid }
        ?: CaptureSourceCatalog.systemWide
    val sessionActive = castStatus is CastStatus.Streaming || castStatus is CastStatus.Preparing

    AppPageTheme(dark) {
        ConfigureSystemBars(activity, dark)
        TemplatePageScaffold(
            scrollState = when (activeTab) {
                0 -> castScroll
                1 -> audioScroll
                else -> settingsScroll
            },
            dark = dark,
            selectedTabIndex = activeTab,
            onTabSelected = onTabSelected,
            onQuickAction = ::discover,
            modalContent = { backdrop ->
                TemplateInspectorSheet(
                    title = "音频来源",
                    visible = captureSheetVisible,
                    dark = dark,
                    backdrop = backdrop,
                    onDismiss = { captureSheetVisible = false },
                ) {
                    val colors = LocalIos27PageColors.current
                    Ios27ListSection {
                        TemplateListRows(captureSources) { source ->
                            val checked = source.uid == selectedCaptureUid
                            Ios27ListRow(
                                title = source.label,
                                detail = source.packageName,
                                modifier = Modifier.semantics { selected = checked },
                                disclosure = false,
                                onClick = {
                                    selectedCaptureUid = source.uid
                                    if ((castStatus as? CastStatus.Streaming)?.supportsCaptureSwitch == true) {
                                        onSetCaptureUid(source.uid)
                                    }
                                    captureSheetVisible = false
                                },
                                trailing = {
                                    if (checked) {
                                        Icon(
                                            Icons.Rounded.Check,
                                            contentDescription = "已选择",
                                            tint = colors.accent,
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                },
                            )
                        }
                    }
                }

                Box(Modifier.fillMaxSize().onGloballyPositioned { modalOrigin = it.positionInWindow() }) {
                    val currentMaterial = appearance.material
                    val onSelectMaterial: (MaterialStyle) -> Unit = { style ->
                        appearance.onMaterialChange(style)
                    }
                    if (appearance.native != null) {
                        NativeOptionPopupMenu(
                            expanded = materialMenuOpen,
                            anchorView = anchorView,
                            options = MaterialStyle.entries.map { it.title },
                            selectedIndex = MaterialStyle.entries.indexOf(currentMaterial),
                            onSelect = { id -> MaterialStyle.entries.getOrNull(id)?.let(onSelectMaterial) },
                            onDismissRequest = { materialMenuOpen = false },
                        )
                    } else {
                        val colors = LocalIos27PageColors.current
                        val actions = MaterialStyle.entries.map { candidate ->
                            GlassMenuAction(
                                text = candidate.title,
                                selected = candidate == currentMaterial,
                                onClick = {
                                    onSelectMaterial(candidate)
                                    materialMenuOpen = false
                                },
                            )
                        }
                        GlassBackdropProvider(backdrop) {
                            GlassMenuMaterialScope {
                                GlassMorphMenu(
                                    expanded = materialMenuOpen && anchorRect != Rect.Zero,
                                    anchor = anchorRect.translate(-modalOrigin),
                                    actions = actions,
                                    dark = dark,
                                    onDismiss = { materialMenuOpen = false },
                                    onReturnComplete = { if (!materialMenuOpen) materialMenuMounted = false },
                                    highlightStyle = currentGlassHighlight(),
                                    sourceSurface = { OptionPopupValue(currentMaterial.title, colors.secondaryLabel) },
                                    sourceContent = { OptionPopupValue(currentMaterial.title, colors.secondaryLabel) },
                                )
                            }
                        }
                    }
                }
            },
        ) { topPadding ->
            TemplateTabPageTransition(activeTab, Modifier.fillMaxSize()) { page ->
                Ios27PageContent(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(
                            when (page) {
                                0 -> castScroll
                                1 -> audioScroll
                                else -> settingsScroll
                            },
                        )
                        .padding(top = topPadding, bottom = 108.dp),
                ) {
                    Ios27PageHeader(AppTab.entries[page].title, compact = false)
                    when (page) {
                        0 -> CastTabContent(
                            castStatus = castStatus,
                            renderers = renderers,
                            selectedRendererIds = selectedRendererIds,
                            leftRendererIds = leftRendererIds,
                            rightRendererIds = rightRendererIds,
                            stereoSplit = stereoSplit,
                            scanning = scanning,
                            discoveryError = discoveryError,
                            onRefresh = ::discover,
                            onToggleRenderer = ::toggleRenderer,
                            onToggleStereoChannel = ::toggleStereoChannel,
                            onPauseCast = onPauseCast,
                            onResumeCast = onResumeCast,
                            onStopCast = onStopCast,
                            onSetVolume = onSetVolume,
                        )
                        1 -> AudioTabContent(
                            sessionActive = sessionActive,
                            stereoSplit = stereoSplit,
                            channelRoute = channelRoute,
                            selectedSourceLabel = selectedSource.label,
                            onStereoSplitChange = {
                                stereoSplit = it
                                if (!it) {
                                    leftRendererIds = emptyList()
                                    rightRendererIds = emptyList()
                                }
                            },
                            onChannelRouteChange = { channelRoute = it },
                            onOpenCaptureSheet = { captureSheetVisible = true },
                        )
                        else -> SettingsTabContent(
                            material = appearance.material,
                            tintLevel = appearance.tintLevel,
                            sysUiEnabled = systemUiPrefs.load().enabled,
                            hideMaterialValue = appearance.native == null && materialMenuMounted,
                            onAnchorRect = { anchorRect = it },
                            onAnchorView = { anchorView = it },
                            onAnchorViewRelease = { if (anchorView === it) anchorView = null },
                            onOpenMaterialMenu = {
                                if (appearance.native == null && anchorRect != Rect.Zero) {
                                    materialMenuMounted = true
                                }
                                materialMenuOpen = true
                            },
                            onOpenLiquidGlassAppearance = onOpenLiquidGlassAppearance,
                            onOpenSystemUiSettings = onOpenSettings,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CastTabContent(
    castStatus: CastStatus,
    renderers: List<DlnaRenderer>,
    selectedRendererIds: List<String>,
    leftRendererIds: List<String>,
    rightRendererIds: List<String>,
    stereoSplit: Boolean,
    scanning: Boolean,
    discoveryError: String?,
    onRefresh: () -> Unit,
    onToggleRenderer: (DlnaRenderer) -> Unit,
    onToggleStereoChannel: (DlnaRenderer, AudioChannelRoute) -> Unit,
    onPauseCast: () -> Unit,
    onResumeCast: () -> Unit,
    onStopCast: () -> Unit,
    onSetVolume: (Int, String?) -> Unit,
) {
    val colors = LocalIos27PageColors.current
    val dark = isSystemInDarkTheme()
    val streaming = castStatus as? CastStatus.Streaming

    val stereoHint = if (stereoSplit && streaming == null && castStatus !is CastStatus.Preparing) {
        when {
            leftRendererIds.isNotEmpty() && rightRendererIds.isEmpty() -> "请为右声道再选择至少一台音箱"
            rightRendererIds.isNotEmpty() && leftRendererIds.isEmpty() -> "请为左声道再选择至少一台音箱"
            else -> null
        }
    } else null

    CastStatusCard(
        castStatus = castStatus,
        stereoSplit = stereoSplit,
        stereoHint = stereoHint,
        leftCount = leftRendererIds.size,
        rightCount = rightRendererIds.size,
        dark = dark,
        onPauseCast = onPauseCast,
        onResumeCast = onResumeCast,
        onStopCast = onStopCast,
        onSetVolume = onSetVolume,
    )

    val visibleRenderers = systemUiRenderers(renderers, castStatus, castStatus.activeRendererIds().toSet(), true)

    Ios27ListSection(
        title = "播放设备",
        footer = when {
            stereoSplit -> "立体声拆分已开启：点按音箱右侧「左 / 右」分别分配声道，左右各至少一台即可开始播放。"
            castStatus is CastStatus.Streaming && castStatus.supportsPlaybackControl ->
                "MiPlay 播放中更改勾选会在当前会话动态加入或移除音箱。"
            castStatus is CastStatus.Streaming -> "更改勾选会按新设备组合重启投送。"
            else -> "把手机正在播放的声音投到同一 Wi-Fi 下的音箱；点击右下角刷新按钮可重新搜索。"
        },
    ) {
        if (visibleRenderers.isEmpty()) {
            TemplateListRows(listOf(0, 1)) { row ->
                when (row) {
                    0 -> Ios27ListRow(
                        title = when {
                            scanning -> "正在搜索音箱…"
                            discoveryError != null -> discoveryError
                            else -> "没有找到音箱，请确认在同一 Wi-Fi"
                        },
                        disclosure = false,
                        trailing = if (scanning) {
                            {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = colors.accent,
                                )
                            }
                        } else null,
                    )
                    1 -> Ios27ListRow(
                        title = "刷新设备列表",
                        disclosure = false,
                        onClick = onRefresh,
                    )
                }
            }
        } else {
            TemplateListRows(visibleRenderers) { renderer ->
                val inLeft = renderer.id in leftRendererIds
                val inRight = renderer.id in rightRendererIds
                val isSelected = if (stereoSplit) (inLeft || inRight) else (renderer.id in selectedRendererIds)
                val receiver = castStatus.controlFor(renderer.id, renderer.host)
                val channelLabel = when {
                    stereoSplit && inLeft -> "左声道"
                    stereoSplit && inRight -> "右声道"
                    else -> null
                }
                val canControlVolume = receiver?.displayVolume != null &&
                    receiver.volume != null &&
                    receiver.connectionState == "connected"

                Column(Modifier.fillMaxWidth()) {
                    Ios27ListRow(
                        title = renderer.name,
                        detail = listOfNotNull(channelLabel, renderer.host).joinToString(" · "),
                        disclosure = false,
                        modifier = Modifier.semantics { selected = isSelected },
                        onClick = if (stereoSplit) null else ({ onToggleRenderer(renderer) }),
                        trailing = {
                            if (stereoSplit) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    ChannelChip(
                                        label = "左",
                                        active = inLeft,
                                        enabled = castStatus !is CastStatus.Preparing,
                                        onClick = { onToggleStereoChannel(renderer, AudioChannelRoute.LeftAsMono) },
                                    )
                                    ChannelChip(
                                        label = "右",
                                        active = inRight,
                                        enabled = castStatus !is CastStatus.Preparing,
                                        onClick = { onToggleStereoChannel(renderer, AudioChannelRoute.RightAsMono) },
                                    )
                                }
                            } else if (isSelected) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = "已选择",
                                    tint = colors.accent,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        },
                    )
                    if (canControlVolume) {
                        ReceiverVolumeRow(
                            volume = receiver.volume!!,
                            pending = receiver.pendingVolume,
                            revision = castStatus.revision,
                            sessionId = castStatus.sessionId,
                            label = "音量",
                            enabled = castStatus !is CastStatus.Preparing && isSelected,
                            onSetVolume = { volume ->
                                onSetVolume(volume, receiver.rendererId.ifBlank { renderer.id })
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChannelChip(
    label: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalIos27PageColors.current
    val bg = if (active) colors.accent else colors.page.copy(alpha = 0.72f)
    val fg = if (active) Color.White else colors.secondaryLabel
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .border(
                width = if (active) 0.dp else 0.7.dp,
                color = if (active) Color.Transparent else colors.separator,
                shape = RoundedCornerShape(10.dp),
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) fg else fg.copy(alpha = 0.45f),
        )
    }
}

@Composable
private fun CastStatusCard(
    castStatus: CastStatus,
    stereoSplit: Boolean,
    stereoHint: String?,
    leftCount: Int,
    rightCount: Int,
    dark: Boolean,
    onPauseCast: () -> Unit,
    onResumeCast: () -> Unit,
    onStopCast: () -> Unit,
    onSetVolume: (Int, String?) -> Unit,
) {
    val colors = LocalIos27PageColors.current
    val streaming = castStatus as? CastStatus.Streaming
    val isActiveAudio = streaming != null && !streaming.receiverPaused
    val accentGreen = Color(if (dark) 0xFF30D158 else 0xFF34C759)
    val errorRed = Color(if (dark) 0xFFFF453A else 0xFFFF3B30)
    val pillBg = colors.page.copy(alpha = if (dark) 0.55f else 0.75f)

    var elapsedSeconds by remember(streaming?.sessionId, streaming?.startedAtElapsedMs) {
        mutableLongStateOf(0L)
    }
    LaunchedEffect(streaming?.sessionId, streaming?.startedAtElapsedMs) {
        val origin = streaming?.startedAtElapsedMs ?: 0L
        if (origin <= 0L) {
            elapsedSeconds = 0L
            return@LaunchedEffect
        }
        while (true) {
            elapsedSeconds = ((SystemClock.elapsedRealtime() - origin) / 1000L).coerceAtLeast(0L)
            delay(1_000L)
        }
    }

    val durationText = "%02d:%02d".format(elapsedSeconds / 60L, elapsedSeconds % 60L)
    val protocolBadge = when (streaming) {
        null -> "自动路由"
        else -> listOf(streaming.protocolLabel, streaming.codecLabel)
            .filter { it.isNotBlank() }
            .joinToString(" · ")
    }
    val stateLabel = when {
        castStatus is CastStatus.Error -> "异常"
        isActiveAudio -> "正在播放"
        streaming?.receiverPaused == true -> "已暂停"
        castStatus is CastStatus.Preparing -> "正在连接"
        else -> "空闲"
    }

    Ios27ListSection(title = "投送状态") {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Header row with live state + duration & protocol badges
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(
                                color = when {
                                    castStatus is CastStatus.Error -> errorRed
                                    isActiveAudio -> accentGreen
                                    streaming?.receiverPaused == true -> colors.accent
                                    castStatus is CastStatus.Preparing -> colors.accent
                                    else -> colors.secondaryLabel.copy(alpha = 0.45f)
                                },
                                shape = CircleShape,
                            ),
                    )
                    Text(
                        text = stateLabel,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.secondaryLabel,
                    )
                }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (streaming != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(pillBg)
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = durationText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            fontFamily = FontFamily.Monospace,
                            color = colors.secondaryLabel,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(pillBg)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (streaming?.mediaEncrypted == true) {
                        Icon(
                            Icons.Rounded.Lock,
                            contentDescription = "已加密",
                            tint = accentGreen,
                            modifier = Modifier.size(11.dp),
                        )
                    }
                    Text(
                        text = protocolBadge,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.secondaryLabel,
                    )
                }
            }
        }

        // Hero row: circular status glyph + title/subtitle + 5-bar waveform
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(
                        when {
                            castStatus is CastStatus.Error -> errorRed.copy(alpha = 0.14f)
                            isActiveAudio -> colors.accent.copy(alpha = 0.14f)
                            else -> pillBg
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    castStatus is CastStatus.Preparing -> CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = colors.accent,
                    )
                    castStatus is CastStatus.Error -> Icon(
                        Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = errorRed,
                        modifier = Modifier.size(22.dp),
                    )
                    streaming != null && !streaming.receiverPaused -> PauseGlyph(
                        color = colors.accent,
                        modifier = Modifier.size(16.dp),
                    )
                    else -> Icon(
                        Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        tint = if (streaming != null) colors.accent else colors.secondaryLabel,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = when (castStatus) {
                        is CastStatus.Idle -> "未在投送"
                        is CastStatus.Preparing -> "正在连接…"
                        is CastStatus.Streaming -> castStatus.rendererName
                        is CastStatus.Error -> "投送失败"
                    },
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.label,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = when {
                        stereoHint != null -> stereoHint
                        castStatus is CastStatus.Idle -> "在下方选择音箱即可开始"
                        castStatus is CastStatus.Preparing -> castStatus.message
                        castStatus is CastStatus.Streaming ->
                            if (castStatus.receiverPaused) "已暂停" else "正在无线播放"
                        castStatus is CastStatus.Error -> castStatus.message
                        else -> ""
                    },
                    fontSize = 12.sp,
                    color = if (castStatus is CastStatus.Error) errorRed else colors.secondaryLabel,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            StatusWaveformBars(
                active = isActiveAudio,
                color = if (isActiveAudio) colors.accent else colors.secondaryLabel.copy(alpha = 0.35f),
            )
        }

        // 4-tile live telemetry grid (Windows-style)
        if (streaming != null) {
            val speakersValue = if (stereoSplit && (leftCount > 0 || rightCount > 0)) {
                "L$leftCount·R$rightCount"
            } else {
                "${streaming.receiverControls.count { it.connectionState == "connected" }.coerceAtLeast(1)} 台"
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MetricTile("音箱", speakersValue, pillBg, Modifier.weight(1f))
                MetricTile("缓冲", "${streaming.bufferedMs} ms", pillBg, Modifier.weight(1f))
                MetricTile(
                    "延迟",
                    if (streaming.receiverLatencyMs > 0) "${streaming.receiverLatencyMs} ms" else "--",
                    pillBg,
                    Modifier.weight(1f),
                )
                MetricTile("丢帧", "${streaming.overruns}", pillBg, Modifier.weight(1f))
            }
        }

        // Action buttons
        if (streaming != null || castStatus is CastStatus.Preparing) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (streaming != null && streaming.supportsPlaybackControl) {
                    val paused = streaming.receiverPaused
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(colors.accent.copy(alpha = 0.14f))
                            .clickable(onClick = if (paused) onResumeCast else onPauseCast)
                            .padding(vertical = 11.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (paused) {
                            Icon(
                                Icons.Rounded.PlayArrow,
                                contentDescription = null,
                                tint = colors.accent,
                                modifier = Modifier.size(18.dp),
                            )
                        } else {
                            PauseGlyph(color = colors.accent, modifier = Modifier.size(13.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (paused) "继续播放" else "暂停音箱",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.accent,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(14.dp))
                        .background(errorRed.copy(alpha = 0.12f))
                        .clickable(onClick = onStopCast)
                        .padding(vertical = 11.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(RoundedCornerShape(2.5.dp))
                            .background(errorRed),
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = if (castStatus is CastStatus.Preparing) "取消连接" else "停止投送",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = errorRed,
                    )
                }
            }
        }

        // Group volume slider for multi-speaker sessions
        if (streaming != null && streaming.receiverVolume != null && streaming.receiverControls.size > 1) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.6.dp)
                    .background(colors.separator.copy(alpha = 0.6f)),
            )
            ReceiverVolumeRow(
                volume = streaming.receiverControls.mapNotNull { it.volume }.maxOrNull() ?: 0,
                pending = if (streaming.receiverControls.any { it.pendingVolume != null }) {
                    streaming.receiverControls.mapNotNull { it.displayVolume }.maxOrNull()
                } else null,
                revision = streaming.revision,
                sessionId = streaming.sessionId,
                label = "全部音箱音量",
                enabled = streaming.receiverControls.all {
                    it.connectionState == "connected" && it.volume != null
                },
                onSetVolume = { volume -> onSetVolume(volume, null) },
            )
        }
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    background: Color,
    modifier: Modifier = Modifier,
) {
    val colors = LocalIos27PageColors.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            fontSize = 10.sp,
            color = colors.secondaryLabel,
            maxLines = 1,
        )
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
            color = colors.label,
            maxLines = 1,
        )
    }
}

@Composable
private fun PauseGlyph(color: Color, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(4.dp).height(14.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Box(Modifier.width(4.dp).height(14.dp).clip(RoundedCornerShape(2.dp)).background(color))
    }
}

@Composable
private fun StatusWaveformBars(active: Boolean, color: Color) {
    val transition = rememberInfiniteTransition(label = "cast_wave")
    val barHeights = if (active) {
        val phases = listOf(0, 140, 280, 190, 90)
        val peaks = listOf(0.55f, 0.92f, 1.0f, 0.78f, 0.48f)
        phases.mapIndexed { idx, delayMs ->
            val anim by transition.animateFloat(
                initialValue = 0.22f,
                targetValue = peaks[idx],
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 480 + idx * 55, delayMillis = delayMs, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse,
                ),
                label = "wave_$idx",
            )
            anim
        }
    } else {
        listOf(0.28f, 0.50f, 0.78f, 0.50f, 0.28f)
    }
    Row(
        modifier = Modifier.height(28.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        barHeights.forEach { fraction ->
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height((26f * fraction).dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(color),
            )
        }
    }
}

@Composable
private fun ReceiverVolumeRow(
    volume: Int,
    pending: Int?,
    revision: Long,
    sessionId: String?,
    label: String,
    enabled: Boolean,
    onSetVolume: (Int) -> Unit,
) {
    val edit = remember(sessionId) { CastUiSync.VolumeEdit() }
    var displayed by remember(sessionId) { mutableFloatStateOf((pending ?: volume).toFloat()) }
    var submission by remember(sessionId) { mutableIntStateOf(0) }
    LaunchedEffect(volume, pending, revision, submission, sessionId) {
        displayed = edit.resolve(volume, pending ?: -1, revision, SystemClock.elapsedRealtime()).toFloat()
        delay(CastUiSync.VolumeEdit.ACK_TIMEOUT_MS + 50)
        displayed = edit.resolve(volume, pending ?: -1, revision, SystemClock.elapsedRealtime()).toFloat()
    }
    TemplateSlider(
        title = "$label · ${displayed.toInt()}",
        value = displayed,
        valueRange = 0f..100f,
        steps = 99,
        enabled = enabled,
        onValueChange = {
            displayed = it
            edit.preview(it.toInt())
        },
        onValueChangeFinished = {
            edit.commit(revision, SystemClock.elapsedRealtime())
            submission++
            onSetVolume(displayed.toInt())
        },
    )
}

@Composable
private fun AudioTabContent(
    sessionActive: Boolean,
    stereoSplit: Boolean,
    channelRoute: AudioChannelRoute,
    selectedSourceLabel: String,
    onStereoSplitChange: (Boolean) -> Unit,
    onChannelRouteChange: (AudioChannelRoute) -> Unit,
    onOpenCaptureSheet: () -> Unit,
) {
    val colors = LocalIos27PageColors.current
    Ios27ListSection(title = "声道设置") {
        val channelItems = buildList<AudioChannelRoute?> {
            add(null)
            if (!stereoSplit) {
                add(AudioChannelRoute.Stereo)
                add(AudioChannelRoute.LeftAsMono)
                add(AudioChannelRoute.RightAsMono)
            }
        }
        TemplateListRows(channelItems) { route ->
            if (route == null) {
                TemplateSwitchRow(
                    title = "立体声拆分",
                    checked = stereoSplit,
                    enabled = !sessionActive,
                    onCheckedChange = onStereoSplitChange,
                )
            } else {
                val checked = channelRoute == route
                val label = when (route) {
                    AudioChannelRoute.Stereo -> "立体声"
                    AudioChannelRoute.LeftAsMono -> "左声道"
                    AudioChannelRoute.RightAsMono -> "右声道"
                }
                Ios27ListRow(
                    title = label,
                    disclosure = false,
                    modifier = Modifier.semantics { selected = checked },
                    onClick = if (!sessionActive) ({ onChannelRouteChange(route) }) else null,
                    trailing = {
                        if (checked) {
                            Icon(
                                Icons.Rounded.Check,
                                contentDescription = "已选择",
                                tint = colors.accent,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    },
                )
            }
        }
    }

    Ios27ListSection(
        title = "音频来源",
        footer = "Android 只允许捕获同意被录制的媒体/游戏音频；DRM 内容、通话和部分应用会保持静音。",
    ) {
        Ios27ListRow(
            title = "捕获来源",
            detail = selectedSourceLabel,
            disclosure = true,
            onClick = onOpenCaptureSheet,
        )
    }
}

@Composable
private fun SettingsTabContent(
    material: MaterialStyle,
    tintLevel: Float,
    sysUiEnabled: Boolean,
    hideMaterialValue: Boolean,
    onAnchorRect: (Rect) -> Unit,
    onAnchorView: (View) -> Unit,
    onAnchorViewRelease: (View) -> Unit,
    onOpenMaterialMenu: () -> Unit,
    onOpenLiquidGlassAppearance: () -> Unit,
    onOpenSystemUiSettings: () -> Unit,
) {
    val colors = LocalIos27PageColors.current
    val tintLabel = when {
        tintLevel <= 0.1f -> "清透"
        tintLevel >= 0.9f -> "着墨"
        else -> "均衡"
    }
    Ios27ListSection(title = "外观") {
        TemplateListRows(listOf(0, 1)) { row ->
            when (row) {
                0 -> OptionPopupRow(
                    title = "界面材质",
                    valueText = material.title,
                    hideValue = hideMaterialValue,
                    onAnchorRect = onAnchorRect,
                    onAnchorView = onAnchorView,
                    onAnchorViewRelease = onAnchorViewRelease,
                    onClick = onOpenMaterialMenu,
                )
                else -> Ios27ListRow(
                    title = "Liquid Glass",
                    detail = tintLabel,
                    disclosure = true,
                    onClick = onOpenLiquidGlassAppearance,
                )
            }
        }
    }

    Ios27ListSection(
        title = "SystemUI 投送",
        footer = "在系统媒体输出面板显示并直接控制小爱音箱；需要 LSPosed 激活并勾选系统界面。",
    ) {
        Ios27ListRow(
            title = "SystemUI 模块设置",
            detail = if (sysUiEnabled) "已开启" else "已关闭",
            disclosure = true,
            onClick = onOpenSystemUiSettings,
        )
    }

    Ios27ListSection(title = "关于") {
        TemplateListRows(listOf(0, 1)) { row ->
            when (row) {
                0 -> Ios27ListRow(
                    title = "版本",
                    disclosure = false,
                    trailing = {
                        Text(
                            BuildConfig.VERSION_NAME,
                            style = Ios27Tokens.Type.Body,
                            color = colors.secondaryLabel,
                        )
                    },
                )
                1 -> Ios27ListRow(
                    title = "Android SDK",
                    disclosure = false,
                    trailing = {
                        Text(
                            "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
                            style = Ios27Tokens.Type.Body,
                            color = colors.secondaryLabel,
                        )
                    },
                )
            }
        }
    }
}
