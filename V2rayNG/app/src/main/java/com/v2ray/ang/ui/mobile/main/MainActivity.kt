package com.v2ray.ang.ui.mobile.main

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import com.v2ray.ang.AppConfig
import com.v2ray.ang.CryptoPhotoKey
import com.v2ray.ang.core.LauncherManager
import com.v2ray.ang.enums.PermissionType
import com.v2ray.ang.handler.AngConfigManager
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.ui.mobile.base.HelperBaseComponentActivity
import com.v2ray.ang.vm.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : HelperBaseComponentActivity() {

    companion object {
        private const val CODE_UNLOCK_YOUTUBE = "18349276"
        private const val CODE_IMPORT_KEY = "67294381"
        private const val ACTION_SHORTCUT_SEARCH = "com.video.ytplayer.SHORTCUT_SEARCH"
        private const val YOUTUBE_HOME_URL = "https://m.youtube.com"
        private const val MODE_PROXY_ONLY = "Proxy only"
    }

    private val mainViewModel: MainViewModel by viewModels {
        MainViewModel.Factory(application)
    }

    private var hasProfileState by mutableStateOf(false)
    private var isSearchOpenState by mutableStateOf(false)
    private var searchQueryState by mutableStateOf("")
    private var isUnlockedState by mutableStateOf(false)
    private var isProxyReadyForWebView by mutableStateOf(false)

    private var activeWebView: WebView? = null
    private var customVideoView: View? = null
    private var customVideoCallback: WebChromeClient.CustomViewCallback? = null
    private var fullscreenContainer: FrameLayout? = null

    private val pickPhotoKeyLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                importPhotoKeyAsync(uri)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        checkAndRequestPermission(PermissionType.POST_NOTIFICATIONS) {}
        MmkvManager.encodeSettings(AppConfig.PREF_MODE, MODE_PROXY_ONLY)
        handleShortcutIntent(intent)
        loadSavedProfileStateAsync()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShortcutIntent(intent)
    }

    private fun handleShortcutIntent(intent: Intent?) {
        if (intent?.action == ACTION_SHORTCUT_SEARCH && !isUnlockedState) {
            isSearchOpenState = true
        }
    }

    private fun loadSavedProfileStateAsync() {
        lifecycleScope.launch(Dispatchers.IO) {
            val selectedGuid = MmkvManager.getSelectServer()
            val allServers = MmkvManager.decodeAllServerList()
            val targetGuid = when {
                !selectedGuid.isNullOrEmpty() && MmkvManager.decodeServerConfig(selectedGuid) != null -> selectedGuid
                allServers.isNotEmpty() -> {
                    val first = allServers.first()
                    MmkvManager.setSelectServer(first)
                    first
                }
                else -> null
            }

            withContext(Dispatchers.Main) {
                hasProfileState = targetGuid != null
                if (targetGuid != null) {
                    mainViewModel.updateSelectedGuid(targetGuid)
                }
            }
        }
    }

    private fun importPhotoKeyAsync(uri: Uri) {
        lifecycleScope.launch(Dispatchers.IO) {
            val bytes = try {
                contentResolver.openInputStream(uri)?.use { it.readBytes() }
            } catch (_: Exception) {
                null
            }

            if (bytes == null) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, "Ошибка чтения файла", Toast.LENGTH_SHORT).show()
                }
                return@launch
            }

            val decrypted = CryptoPhotoKey.extractAndDecrypt(bytes)
            decrypted.fold(
                onSuccess = { decoded ->
                    MmkvManager.removeAllServer()
                    val (count, _) = AngConfigManager.importBatchConfig(
                        decoded.configForImport,
                        "",
                        false
                    )
                    val targetGuid = MmkvManager.decodeAllServerList().firstOrNull()
                    if (count > 0 && targetGuid != null) {
                        MmkvManager.setSelectServer(targetGuid)
                        MmkvManager.encodeSettings(AppConfig.PREF_MODE, MODE_PROXY_ONLY)
                        val wasRunning = mainViewModel.uiState.value.isRunning
                        withContext(Dispatchers.Main) {
                            mainViewModel.updateSelectedGuid(targetGuid)
                            hasProfileState = true
                            Toast.makeText(
                                this@MainActivity,
                                "Ключ обновлён: ${decoded.profileName}",
                                Toast.LENGTH_SHORT
                            ).show()
                            if (wasRunning) {
                                LauncherManager.restartService(this@MainActivity)
                            }
                        }
                    } else {
                        withContext(Dispatchers.Main) {
                            Toast.makeText(this@MainActivity, "Ошибка импорта", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onFailure = {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@MainActivity, "Неверная картинка-ключ", Toast.LENGTH_SHORT).show()
                    }
                }
            )
        }
    }

    private fun handleSearchSubmit(rawQuery: String) {
        val q = rawQuery.trim()
        searchQueryState = ""
        isSearchOpenState = false

        when (q) {
            CODE_IMPORT_KEY -> {
                pickPhotoKeyLauncher.launch(arrayOf("image/png", "image/*"))
            }

            CODE_UNLOCK_YOUTUBE -> {
                // Если ключ ещё не загружен — никаких подсказок, остаётся бесконечная загрузка
                if (!hasProfileState) return

                val targetGuid = MmkvManager.getSelectServer()
                    ?: MmkvManager.decodeAllServerList().firstOrNull()
                if (targetGuid.isNullOrEmpty()) {
                    hasProfileState = false
                    return
                }

                MmkvManager.encodeSettings(AppConfig.PREF_MODE, MODE_PROXY_ONLY)
                MmkvManager.setSelectServer(targetGuid)
                mainViewModel.updateSelectedGuid(targetGuid)
                isUnlockedState = true

                if (!mainViewModel.uiState.value.isRunning) {
                    LauncherManager.startService(this, targetGuid)
                }
            }

            else -> {
                // Обычный запрос: остаёмся на бесконечной загрузке (алиби)
            }
        }
    }

    private fun applyWebViewProxy(onReady: () -> Unit) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            val proxyConfig = ProxyConfig.Builder()
                .addProxyRule("http://127.0.0.1:${CryptoPhotoKey.WEBVIEW_HTTP_PORT}")
                .build()
            ProxyController.getInstance().setProxyOverride(
                proxyConfig,
                { runnable -> runnable.run() },
                { onReady() }
            )
        } else {
            onReady()
        }
    }

    private fun clearWebViewProxy() {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            try {
                ProxyController.getInstance().clearProxyOverride({ it.run() }, {})
            } catch (_: Exception) {}
        }
    }

    private fun shutdownAndExit() {
        isUnlockedState = false
        isProxyReadyForWebView = false
        customVideoCallback?.onCustomViewHidden()
        customVideoCallback = null
        customVideoView = null
        activeWebView?.apply {
            stopLoading()
            destroy()
        }
        activeWebView = null
        clearWebViewProxy()
        LauncherManager.stopService(this)
        finishAndRemoveTask()
    }

    override fun onDestroy() {
        if (isFinishing) {
            clearWebViewProxy()
            LauncherManager.stopService(this)
        }
        activeWebView?.destroy()
        activeWebView = null
        super.onDestroy()
    }

    @Composable
    override fun ScreenContent() {
        val uiState by mainViewModel.uiState.collectAsStateWithLifecycle()
        val isRunning = uiState.isRunning

        LaunchedEffect(isUnlockedState, isRunning) {
            if (isUnlockedState && isRunning && !isProxyReadyForWebView) {
                applyWebViewProxy {
                    isProxyReadyForWebView = true
                }
            } else if (isUnlockedState && !isRunning && isProxyReadyForWebView) {
                // Если прокси упал (например, пропал Wi-Fi Kill-Switch)
                isUnlockedState = false
                isProxyReadyForWebView = false
                clearWebViewProxy()
            }
        }

        BackHandler {
            if (customVideoView != null) {
                customVideoCallback?.onCustomViewHidden()
                return@BackHandler
            }
            val wv = activeWebView
            if (isUnlockedState && wv != null && wv.canGoBack()) {
                wv.goBack()
                return@BackHandler
            }
            if (isSearchOpenState) {
                isSearchOpenState = false
                searchQueryState = ""
                return@BackHandler
            }
            shutdownAndExit()
        }

        if (isUnlockedState && isProxyReadyForWebView) {
            YouTubeWebViewScreen()
        } else {
            FakeYouTubeLoadingScreen(
                isSearchOpen = isSearchOpenState,
                searchQuery = searchQueryState,
                onSearchOpen = { isSearchOpenState = true },
                onSearchClose = {
                    isSearchOpenState = false
                    searchQueryState = ""
                },
                onQueryChange = { searchQueryState = it },
                onSubmit = ::handleSearchSubmit
            )
        }
    }

    @Composable
    private fun FakeYouTubeLoadingScreen(
        isSearchOpen: Boolean,
        searchQuery: String,
        onSearchOpen: () -> Unit,
        onSearchClose: () -> Unit,
        onQueryChange: (String) -> Unit,
        onSubmit: (String) -> Unit
    ) {
        val bgDark = Color(0xFF0F0F0F)
        val focusRequester = remember { FocusRequester() }
        val keyboard = LocalSoftwareKeyboardController.current

        LaunchedEffect(isSearchOpen) {
            if (isSearchOpen) {
                focusRequester.requestFocus()
                keyboard?.show()
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(bgDark)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Верхняя шапка в стиле YouTube
            if (isSearchOpen) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Стрелка Назад
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onSearchClose() },
                        contentAlignment = Alignment.Center
                    ) {
                        Canvas(modifier = Modifier.size(20.dp)) {
                            val stroke = 2.dp.toPx()
                            drawLine(
                                color = Color.White,
                                start = Offset(size.width * 0.2f, size.height / 2),
                                end = Offset(size.width * 0.85f, size.height / 2),
                                strokeWidth = stroke,
                                cap = StrokeCap.Round
                            )
                            drawLine(
                                color = Color.White,
                                start = Offset(size.width * 0.2f, size.height / 2),
                                end = Offset(size.width * 0.5f, size.height * 0.2f),
                                strokeWidth = stroke,
                                cap = StrokeCap.Round
                            )
                            drawLine(
                                color = Color.White,
                                start = Offset(size.width * 0.2f, size.height / 2),
                                end = Offset(size.width * 0.5f, size.height * 0.8f),
                                strokeWidth = stroke,
                                cap = StrokeCap.Round
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0xFF272727))
                            .padding(horizontal = 16.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "Поиск на YouTube",
                                color = Color(0xFFAAAAAA),
                                fontSize = 15.sp
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = onQueryChange,
                            singleLine = true,
                            textStyle = TextStyle(
                                color = Color.White,
                                fontSize = 15.sp
                            ),
                            cursorBrush = SolidColor(Color.White),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    keyboard?.hide()
                                    onSubmit(searchQuery)
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    // Кнопка подтверждения поиска (лупа)
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                keyboard?.hide()
                                onSubmit(searchQuery)
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        SearchIcon()
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        YouTubeLogoBadge()
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "YouTube",
                            color = Color.White,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.5).sp
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { onSearchOpen() },
                        contentAlignment = Alignment.Center
                    ) {
                        SearchIcon()
                    }
                }
            }

            // Полоска чипсов-заглушек как на главной YouTube
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("Все", "Музыка", "Новости", "Видео").forEachIndexed { idx, label ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (idx == 0) Color.White else Color(0xFF272727))
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = label,
                            color = if (idx == 0) Color.Black else Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            // Центр экрана: бесконечная загрузка без подсказок
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = Color(0xFFAAAAAA),
                    strokeWidth = 3.dp,
                    modifier = Modifier.size(42.dp)
                )
            }
        }
    }

    @Composable
    private fun YouTubeLogoBadge() {
        Canvas(modifier = Modifier.size(width = 30.dp, height = 22.dp)) {
            drawRoundRect(
                color = Color(0xFFFF0033),
                topLeft = Offset.Zero,
                size = size,
                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
            )
            val path = Path().apply {
                moveTo(size.width * 0.40f, size.height * 0.27f)
                lineTo(size.width * 0.68f, size.height * 0.50f)
                lineTo(size.width * 0.40f, size.height * 0.73f)
                close()
            }
            drawPath(path = path, color = Color.White)
        }
    }

    @Composable
    private fun SearchIcon() {
        Canvas(modifier = Modifier.size(22.dp)) {
            val stroke = 2.dp.toPx()
            val radius = size.minDimension * 0.34f
            val center = Offset(size.width * 0.42f, size.height * 0.42f)
            drawCircle(
                color = Color.White,
                radius = radius,
                center = center,
                style = Stroke(width = stroke)
            )
            drawLine(
                color = Color.White,
                start = Offset(center.x + radius * 0.72f, center.y + radius * 0.72f),
                end = Offset(size.width * 0.90f, size.height * 0.90f),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    private fun YouTubeWebViewScreen() {
        DisposableEffect(Unit) {
            onDispose {
                activeWebView?.stopLoading()
            }
        }

        AndroidView(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0F0F0F))
                .statusBarsPadding()
                .navigationBarsPadding(),
            factory = { ctx ->
                val root = FrameLayout(ctx).apply {
                    setBackgroundColor(AndroidColor.parseColor("#0F0F0F"))
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }

                val fsContainer = FrameLayout(ctx).apply {
                    setBackgroundColor(AndroidColor.BLACK)
                    visibility = View.GONE
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                }
                fullscreenContainer = fsContainer

                val webView = WebView(ctx).apply {
                    setBackgroundColor(AndroidColor.parseColor("#0F0F0F"))
                    layoutParams = FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        mediaPlaybackRequiresUserGesture = false
                        loadsImagesAutomatically = true
                        builtInZoomControls = false
                        displayZoomControls = false
                        setSupportMultipleWindows(false)
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    }

                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val uri = request?.url ?: return true
                            val scheme = uri.scheme?.lowercase().orEmpty()
                            if (scheme != "https" && scheme != "http") {
                                // Блокируем intent://, vnd.youtube://, market:// и выход в браузер
                                return true
                            }
                            val host = uri.host?.lowercase().orEmpty()
                            val allowed = host == "youtube.com" ||
                                host.endsWith(".youtube.com") ||
                                host == "youtu.be" ||
                                host == "youtube-nocookie.com" ||
                                host.endsWith(".youtube-nocookie.com")
                            // Любые сторонние ссылки блокируются намертво
                            return !allowed
                        }
                    }

                    webChromeClient = object : WebChromeClient() {
                        override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                            if (view == null) {
                                callback?.onCustomViewHidden()
                                return
                            }
                            if (customVideoView != null) {
                                callback?.onCustomViewHidden()
                                return
                            }
                            customVideoView = view
                            customVideoCallback = callback
                            fsContainer.addView(
                                view,
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            )
                            fsContainer.visibility = View.VISIBLE
                        }

                        override fun onHideCustomView() {
                            val view = customVideoView ?: return
                            fsContainer.removeView(view)
                            fsContainer.visibility = View.GONE
                            customVideoView = null
                            customVideoCallback?.onCustomViewHidden()
                            customVideoCallback = null
                        }
                    }

                    loadUrl(YOUTUBE_HOME_URL)
                }

                activeWebView = webView
                root.addView(webView)
                root.addView(fsContainer)
                root
            }
        )
    }
}