package com.thelightphone.toolmanager

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Devices.DESKTOP
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.thelightphone.filemanager.HttpRemote
import com.thelightphone.filemanager.Remote
import com.thelightphone.toolmanager.composeapp.generated.resources.Res
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpResponseValidator
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds


// We can't distribute akkurat with the source on current license
// pull it in if you have it locally, otherwise fallback
@Composable
private fun rememberAppFontFamily(): FontFamily? {
    var fontFamily by remember { mutableStateOf<FontFamily?>(null) }
    LaunchedEffect(Unit) {
        fontFamily = runCatching {
            val regular = Res.readBytes("files/font/akkuratll_regular.ttf")
            val light = Res.readBytes("files/font/akkuratll_light.ttf")
            val bold = Res.readBytes("files/font/akkuratpro_bold.otf")
            check(regular.isNotEmpty() && light.isNotEmpty() && bold.isNotEmpty())
            val fonts = listOfNotNull(
                fontFromBytes("Akkurat-Regular", regular, FontWeight.Normal),
                fontFromBytes("Akkurat-Light", light, FontWeight.Light),
                fontFromBytes("Akkurat-Bold", bold, FontWeight.Bold),
            )
            check(fonts.isNotEmpty())
            FontFamily(fonts)
        }.getOrNull()
    }
    return fontFamily
}

private fun Typography.withFontFamily(fontFamily: FontFamily) = Typography(
    displayLarge = displayLarge.copy(fontFamily = fontFamily),
    displayMedium = displayMedium.copy(fontFamily = fontFamily),
    displaySmall = displaySmall.copy(fontFamily = fontFamily),
    headlineLarge = headlineLarge.copy(fontFamily = fontFamily),
    headlineMedium = headlineMedium.copy(fontFamily = fontFamily),
    headlineSmall = headlineSmall.copy(fontFamily = fontFamily),
    titleLarge = titleLarge.copy(fontFamily = fontFamily),
    titleMedium = titleMedium.copy(fontFamily = fontFamily),
    titleSmall = titleSmall.copy(fontFamily = fontFamily),
    bodyLarge = bodyLarge.copy(fontFamily = fontFamily),
    bodyMedium = bodyMedium.copy(fontFamily = fontFamily),
    bodySmall = bodySmall.copy(fontFamily = fontFamily),
    labelLarge = labelLarge.copy(fontFamily = fontFamily),
    labelMedium = labelMedium.copy(fontFamily = fontFamily),
    labelSmall = labelSmall.copy(fontFamily = fontFamily),
)

val InnerColumnWidth = 600.dp

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val bgGrey = Color(0xff222222)
    val colorScheme = darkColorScheme(
        background = bgGrey,
        surface = bgGrey,
        onBackground = Color.White,
        onSurface = Color.White,
        primary = Color(0xffd9d9d9),
        onPrimary = bgGrey,
        secondary = Color(0xFFB2ACACAC),
        onSecondary = bgGrey
    )
    val customFontFamily = rememberAppFontFamily()
    val typography = remember(customFontFamily) {
        customFontFamily?.let { Typography().withFontFamily(it) } ?: Typography()
    }
    MaterialTheme(colorScheme = colorScheme, typography = typography) {
        CompositionLocalProvider(LocalContentColor provides colorScheme.onBackground) {
            content()
        }
    }
}

private val globalAlertsFlow = MutableStateFlow<List<ToolManagerAlert>>(emptyList())

// Pushing an id already in the queue replaces that entry in place
fun pushGlobalAlert(alert: ToolManagerAlert) {
    val current = globalAlertsFlow.value
    globalAlertsFlow.value = if (current.any { it.id == alert.id }) {
        current.map { if (it.id == alert.id) alert else it }
    } else {
        current + alert
    }
}

fun dismissGlobalAlert(id: String) {
    globalAlertsFlow.value = globalAlertsFlow.value.filterNot { it.id == id }
}

private const val ServerDisconnectedAlertId = "server-disconnected"

private val ConnectedPollInterval = 6.seconds
private val DisconnectedPollInterval = 2.seconds

// If the server disapppears, how long to wait before we go back to the Dashboard
private val ReturnDelay = 5.seconds

@Composable
fun App() {
    AppTheme {
        // null = at the true top-level root, otherwise the page we're on. The composable
        // rendered is dispatched off this spec's sealed type.
        var currentSpec by remember { mutableStateOf<DataViewSpec?>(null) }

        var backStack by remember { mutableStateOf<List<DataViewSpec?>>(emptyList()) }

        // Every spec navigated to this session, keyed by its pushed path string, so a browser
        // back/forward event can be resolved to a spec.
        var visitedSpecs by remember { mutableStateOf<Map<String, DataViewSpec>>(emptyMap()) }

        // (specPath, jobId) of a job-callback redirect landing us back on that job's screen (see
        // consumeResumeJobParams/JobCallbackPath). Cleared once JobScreen has picked it up and
        // started polling, so navigating away and back doesn't re-trigger the resume.
        var pendingResumeJob by remember { mutableStateOf<Pair<String, String>?>(null) }

        val apiKey = remember { getApiKey() }
        val returnUrl = remember { getReturnUrl() }
        val backUrl = remember { getBackUrl() }

        var openedViaDeepLink by remember { mutableStateOf(false) }
        // Whether the last ping reached the server successfully:
        var serverConnected by remember { mutableStateOf(true) }

        val remote: Remote = remember(apiKey) {
            HttpRemote(
                HttpClient {
                    install(ContentNegotiation) {
                        json()
                    }
                    install(HttpTimeout) {
                        requestTimeoutMillis = 10000
                        connectTimeoutMillis = 5000
                    }
                    // throw same exception for all auth issues so client displays consistent messaging
                    HttpResponseValidator {
                        validateResponse { response ->
                            if (response.status == HttpStatusCode.Unauthorized) throw AuthenticationException()
                        }
                    }
                    if (apiKey != null) {
                        installRequestSigning(apiKey)
                    }
                },
                apiKey
            )
        }

        fun navigateTo(spec: DataViewSpec, pushState: Boolean = true) {
            backStack = backStack + currentSpec
            currentSpec = spec
            visitedSpecs = visitedSpecs + (spec.path to spec)
            if (pushState) pushBrowserState(spec.path)
        }

        fun navigateToRoot(pushState: Boolean = true) {
            backStack = emptyList()
            currentSpec = null
            if (pushState) pushBrowserState(null)
        }

        fun navigateBack() {
            val previous = backStack.lastOrNull()
            backStack = backStack.dropLast(1)
            currentSpec = previous
            pushBrowserState(previous?.path)
        }

        // A LeafViewSpec's own fields (buttonText, headerText, etc) only exist as part of its
        // parent branch's children listing - there's no "get me the spec at this exact path"
        // endpoint - so resuming into one means re-fetching its parent's children and picking it
        // back out, the same way normal browsing discovers it in the first place.
        suspend fun resolveSpec(path: String): DataViewSpec? {
            val parentPath = path.substringBeforeLast('/', missingDelimiterValue = "")
            return remote.treeAt(parentPath).getOrNull()?.firstOrNull { it.path == path }
        }

        // Specs for each ancestor of path (inclusive), or null if any fails to resolve.
        suspend fun resolveChain(path: String): List<DataViewSpec>? =
            pathChain(path).map { resolveSpec(it) ?: return null }

        // Check the tree first, then the server's fallback. Null if neither has anything.
        suspend fun resolveDeepLink(path: String): List<DataViewSpec>? =
            resolveChain(path) ?: remote.fallbackView(path).getOrNull()?.let { listOf(it) }

        fun showChain(chain: List<DataViewSpec>) {
            visitedSpecs = visitedSpecs + chain.associateBy { it.path }
            backStack = listOf<DataViewSpec?>(null) + chain.dropLast(1)
            currentSpec = chain.last()
        }

        val scope = rememberCoroutineScope()
        LaunchedEffect(Unit) {
            // Back/forward, or the user editing the URL fragment on a loaded page.
            var resolveJob: Job? = null
            onBrowserBack { pathString ->
                resolveJob?.cancel()
                val target = pathString?.let { visitedSpecs[it] }
                when {
                    target != null -> {
                        currentSpec = target
                        backStack = listOf<DataViewSpec?>(null) +
                            pathChain(target.path).dropLast(1).mapNotNull { visitedSpecs[it] }
                    }

                    // Never visited this session: resolve it like an initial deep link.
                    pathString != null -> resolveJob = scope.launch {
                        val chain = resolveDeepLink(pathString)
                        if (chain != null) {
                            // fallback spec may carry a different path than the one typed
                            replaceBrowserState(chain.last().path)
                            showChain(chain)
                        } else {
                            navigateToRoot(pushState = false)
                        }
                    }

                    else -> navigateToRoot(pushState = false)
                }
            }
        }

        // A job-callback redirect takes priority over a deep link in the URL fragment.
        LaunchedEffect(Unit) {
            val resume = consumeResumeJobParams()
            if (resume != null) {
                val (path, jobId) = resume
                val spec = resolveSpec(path)
                if (spec != null) {
                    navigateTo(spec, pushState = false)
                    pendingResumeJob = path to jobId
                }
                return@LaunchedEffect
            }

            // handle normal deep link, return/stay at root if nothing resolves
            val initialPath = getInitialDeepLinkPath() ?: return@LaunchedEffect
            val chain = resolveDeepLink(initialPath) ?: return@LaunchedEffect
            replaceBrowserState(null)
            chain.forEach { pushBrowserState(it.path) }
            showChain(chain)
            openedViaDeepLink = true
        }

        // ping server continuously
        LaunchedEffect(Unit) {
            while (true) {
                val delayAmount = if (serverConnected) {
                    ConnectedPollInterval
                } else {
                    DisconnectedPollInterval
                }

                delay(delayAmount)

                val success = remote.ping().getOrDefault(false)

                if (success != serverConnected) {
                    serverConnected = success

                    if (success) {
                        dismissGlobalAlert(ServerDisconnectedAlertId)
                    } else {
                        val message = if (returnUrl != null) {
                            "Disconnected from your phone. Returning you to reconnect..."
                        } else {
                            "Error: Server Disconnected"
                        }

                        pushGlobalAlert(
                            ToolManagerAlert(
                                message,
                                id = ServerDisconnectedAlertId,
                                duration = Duration.INFINITE,
                                dismissable = false
                            )
                        )
                    }
                }
            }
        }

        // once the server is gone we should navigate back to whatever URL sent
        // us here (ie, the Dashboard)
        if (!serverConnected && returnUrl != null) {
            LaunchedEffect(returnUrl) {
                delay(ReturnDelay)
                navigateToUrl(returnUrl)
            }
        }

        val alerts by globalAlertsFlow.collectAsState()

        val isAtRootMenu = backStack.isEmpty()
        val isAtDeepLinkedPage = openedViaDeepLink && backStack == listOf(null)

        val onBackPressed: (() -> Unit)? = when {
            !isAtRootMenu && !isAtDeepLinkedPage -> ::navigateBack
            backUrl != null -> ({ navigateToUrl(backUrl) })
            isAtRootMenu -> null
            else -> ::navigateBack
        }

        ToolManagerScreen(
            onBackPressed = onBackPressed,
            title = currentSpec?.label ?: "Tool Manager",
            alerts = alerts,
            onDismissAlert = ::dismissGlobalAlert
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                return@Column when (val spec = currentSpec) {
                    null -> RootScreen(
                        remote = remote,
                        spec = null,
                        onPageClick = { navigateTo(it) },
                    )

                    is RootViewSpec -> RootScreen(
                        remote = remote,
                        spec = spec,
                        onPageClick = { navigateTo(it) },
                    )

                    is FileBrowserSpec -> EntriesScreen(
                        remote = remote,
                        spec = spec,
                    )

                    is UploadSpec -> UploadScreen(
                        remote = remote,
                        spec = spec,
                    )

                    is FormSpec -> FormScreen(
                        remote = remote,
                        spec = spec,
                        onSubmitted = { navigateToRoot() },
                    )

                    is DownloadSpec -> DownloadScreen(
                        remote = remote,
                        spec = spec
                    )

                    is JobSpec -> JobScreen(
                        remote = remote,
                        spec = spec,
                        onNavigateBack = ::navigateBack,
                        resumeJobId = pendingResumeJob?.takeIf { it.first == spec.path }?.second,
                        onResumeConsumed = { pendingResumeJob = null },
                    )

                    is TextSpec -> TextScreen(spec)

                    is CustomSpec -> { /*Do not render anything for custom specs */ }
                }
            }
        }
    }
}


fun Modifier.dashedBorder(
    width: Dp,
    color: Color,
    dashLength: Dp = 8.dp,
    gapLength: Dp = 4.dp,
) = drawBehind {
    val strokeWidth = width.toPx()
    drawRect(
        color = color,
        topLeft = Offset(strokeWidth / 2, strokeWidth / 2),
        size = Size(size.width - strokeWidth, size.height - strokeWidth),
        style = Stroke(
            width = strokeWidth,
            pathEffect = PathEffect.dashPathEffect(
                floatArrayOf(dashLength.toPx(), gapLength.toPx()),
                phase = 0f
            )
        )
    )
}

val DisabledColor @Composable get() = MaterialTheme.colorScheme.secondary
val EnabledColor @Composable get() = MaterialTheme.colorScheme.onSurface

private const val TweenAnimDurationMillis = 100

// text only, no border (like on root "toolbox" menu)
@Composable
fun TextLink(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    color: Color = EnabledColor,
    hoverColor: Color = EnabledColor.copy(alpha = 0.75f),
    fontSize: TextUnit = TextUnit.Unspecified,
    textAlign: TextAlign? = null,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val animatedColor by animateColorAsState(
        targetValue = if (hovered) hoverColor else color,
        animationSpec = tween(durationMillis = TweenAnimDurationMillis),
        label = "textLinkColor",
    )
    Text(
        text = text,
        color = animatedColor,
        fontSize = fontSize,
        textAlign = textAlign,
        modifier = modifier
            .pointerHoverIcon(PointerIcon.Hand) // finger cursor on web/desktop hover
            .clickable(
                interactionSource = interactionSource,
                indication = null, // suppresses the default highlight box
                role = Role.Button,
                onClick = onClick,
            )
            .padding(contentPadding), // inside clickable so padding is part of the hit target
    )
}

@Composable
fun TextButton(
    enabled: Boolean,
    text: String,
    dashed: Boolean = false,
    showProgress: Boolean = false,
    onClick: () -> Unit
) {
    val borderColor = if (!enabled) DisabledColor else MaterialTheme.colorScheme.onSurface
    val borderWidth = 2.dp
    val borderMod: Modifier.() -> Modifier = if (dashed) {
        { dashedBorder(borderWidth, dashLength = 4.dp, color = borderColor) }
    } else {
        { border(borderWidth, borderColor) }
    }

    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val hoverActive = enabled && hovered
    val animatedContainerColor by animateColorAsState(
        targetValue = if (hoverActive) EnabledColor else Color.Transparent,
        animationSpec = tween(durationMillis = TweenAnimDurationMillis),
        label = "textButtonContainer",
    )
    val animatedContentColor by animateColorAsState(
        targetValue = if (hoverActive) MaterialTheme.colorScheme.background else EnabledColor,
        animationSpec = tween(durationMillis = TweenAnimDurationMillis),
        label = "textButtonContent",
    )

    Button(
        enabled = enabled,
        onClick = onClick,
        shape = RectangleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = animatedContainerColor,
            contentColor = animatedContentColor,
            disabledContentColor = DisabledColor
        ),
        elevation = null,
        interactionSource = interactionSource,
        contentPadding = PaddingValues(
            horizontal = if (dashed) 24.dp else 12.dp,
        ),
        modifier = Modifier
            .pointerHoverIcon(if (enabled) PointerIcon.Hand else PointerIcon.Default)
            .borderMod()
            .height(44.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            // Text stays in layout (keeping the button's size) but is hidden while progress shows
            Text(
                text,
                textAlign = TextAlign.Center,
                modifier = Modifier.alpha(if (showProgress) 0f else 1f)
            )
            if (showProgress) {
                CircularProgressIndicator(
                    color = if (enabled) EnabledColor else DisabledColor,
                    modifier = Modifier.height(26.dp).width(26.dp),
                    strokeWidth = 3.dp
                )
            }
        }
    }
}

@Preview(device = DESKTOP)
@Composable
private fun TextButtonPreview() {
    AppTheme {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(enabled = true, text = "enabled") { }
            TextButton(enabled = false, text = "disabled") { }
            TextButton(enabled = true, text = "dashed enabled", dashed = true) { }
            TextButton(enabled = false, text = "dashed disabled", dashed = true) { }
            TextButton(enabled = false, text = "progress", dashed = true, showProgress = true) { }
            TextButton(enabled = true, text = "progress", dashed = false, showProgress = true) { }
        }
    }
}

@Preview(device = DESKTOP)
@Composable
private fun TextLinkPreview() {
    AppTheme {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TextLink(text = "plain link", onClick = { })
            TextLink(text = "with font size", fontSize = 24.sp, onClick = { })
            TextLink(text = "centered link", textAlign = TextAlign.Center, onClick = { }, modifier = Modifier.width(180.dp))
        }
    }
}
