package com.yashraj.axiom.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.yashraj.axiom.data.AiResponseMode
import com.yashraj.axiom.data.CircledSelection
import com.yashraj.axiom.ui.components.AiAssistantSheet
import com.yashraj.axiom.ui.components.CircleToAskOverlay
import com.yashraj.axiom.ui.components.DraggableAiOrb
import com.yashraj.axiom.ui.theme.subjectAccentColor
import com.yashraj.axiom.ui.viewmodel.ActiveSession
import com.yashraj.axiom.ui.viewmodel.AxiomUiState
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ReaderScreen(
    session: ActiveSession,
    state: AxiomUiState,
    interceptRequest: (Uri) -> WebResourceResponse?,
    onPageContextExtracted: (String) -> Unit,
    onTogglePageContext: (Boolean) -> Unit,
    onSelectResponseMode: (AiResponseMode) -> Unit,
    onSetCircledSelection: (CircledSelection?) -> Unit,
    onSendAiPrompt: (String) -> Unit,
    onStopGeneration: () -> Unit,
    onClearChat: () -> Unit,
    onBack: () -> Unit
) {
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var headerHeightPx by remember { mutableIntStateOf(0) }
    var showAiModal by remember { mutableStateOf(false) }
    var isCircleMode by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    val accent = subjectAccentColor(session.chapter.subject)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onSizeChanged { containerSize = it }
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Sleek Reader Header
            Surface(
                color = MaterialTheme.colorScheme.surface,
                tonalElevation = 2.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .onSizeChanged { headerHeightPx = it.height }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = session.chapter.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = session.chapter.subject,
                                style = MaterialTheme.typography.labelMedium,
                                color = accent
                            )
                            Spacer(Modifier.width(8.dp))
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = accent.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = session.mode.badgeLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = accent,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }

                    IconButton(onClick = { webViewRef?.reload() }) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Reload page",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Offline HTML WebView
            AndroidView(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                factory = { context ->
                    WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.cacheMode = WebSettings.LOAD_NO_CACHE
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true

                        addJavascriptInterface(
                            object {
                                @JavascriptInterface
                                fun getStartMode(): String = session.mode.id

                                @JavascriptInterface
                                fun getChapterTitle(): String = session.chapter.title

                                @JavascriptInterface
                                fun sendContextToAi(text: String) {
                                    onPageContextExtracted(text)
                                }
                            },
                            "AxiomBridge"
                        )

                        webChromeClient = WebChromeClient()
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?
                            ): WebResourceResponse? {
                                val uri = request?.url ?: return null
                                return interceptRequest(uri)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                view?.evaluateJavascript(
                                    "(function(){ return (document.body && document.body.innerText) ? document.body.innerText.slice(0, 2200) : ''; })()"
                                ) { raw ->
                                    val cleaned = raw
                                        ?.trim('"')
                                        ?.replace("\\n", "\n")
                                        ?.replace("\\t", " ")
                                        .orEmpty()
                                    if (cleaned.isNotBlank()) {
                                        onPageContextExtracted(cleaned)
                                    }
                                }
                            }
                        }

                        loadUrl(session.url)
                        webViewRef = this
                    }
                },
                update = { view ->
                    if (view.url != session.url) {
                        view.loadUrl(session.url)
                    }
                }
            )
        }

        // Hovering Draggable AI Button (Tap = Chat, Long-Press = Circle to Ask)
        if (!isCircleMode) {
            DraggableAiOrb(
                containerSize = containerSize,
                isAiReady = state.isApiActive || state.loadedModelName != null,
                isApiActive = state.isApiActive,
                onClick = { showAiModal = true },
                onLongClick = { isCircleMode = true }
            )
        }

        // Circle-to-Ask Overlay
        if (isCircleMode) {
            CircleToAskOverlay(
                onCancel = { isCircleMode = false },
                onRegionCircled = { screenRect ->
                    isCircleMode = false
                    val wv = webViewRef
                    if (wv != null && wv.width > 0 && wv.height > 0) {
                        val localTop = (screenRect.top - headerHeightPx).coerceIn(0f, wv.height.toFloat())
                        val localBottom = (screenRect.bottom - headerHeightPx).coerceIn(0f, wv.height.toFloat())
                        val localLeft = screenRect.left.coerceIn(0f, wv.width.toFloat())
                        val localRight = screenRect.right.coerceIn(0f, wv.width.toFloat())

                        val cropRect = Rect(localLeft, localTop, localRight, localBottom)
                        val pngBytes = captureWebViewCropPng(wv, cropRect)

                        // Also extract DOM text & SVG titles inside the circled box via JS (for offline Qwen 3B!)
                        val density = wv.resources.displayMetrics.density
                        val cssL = (localLeft / density).roundToInt()
                        val cssT = (localTop / density).roundToInt()
                        val cssR = (localRight / density).roundToInt()
                        val cssB = (localBottom / density).roundToInt()

                        val js = """
                            (function(){
                              var l=$cssL, t=$cssT, r=$cssR, b=$cssB;
                              var out = [];
                              var seen = new Set();
                              var nodes = document.querySelectorAll('h1,h2,h3,h4,p,li,div.formula,div.trap,svg,img,span,td,th');
                              for (var i=0; i<nodes.length; i++) {
                                var el = nodes[i];
                                var rect = el.getBoundingClientRect();
                                if (rect.width <= 0 || rect.height <= 0) continue;
                                var overlaps = !(rect.right < l || rect.left > r || rect.bottom < t || rect.top > b);
                                if (!overlaps) continue;
                                var txt = (el.getAttribute('aria-label') || el.getAttribute('alt') || el.innerText || '').trim();
                                if (txt && !seen.has(txt)) {
                                  seen.add(txt);
                                  out.push(txt);
                                }
                              }
                              return out.join(' | ').slice(0, 1200);
                            })()
                        """.trimIndent()

                        wv.evaluateJavascript(js) { raw ->
                            val extracted = raw
                                ?.trim('"')
                                ?.replace("\\n", " ")
                                ?.replace("\\t", " ")
                                .orEmpty()
                            onSetCircledSelection(
                                CircledSelection(
                                    extractedText = extracted,
                                    pngBytes = pngBytes
                                )
                            )
                            showAiModal = true
                        }
                    } else {
                        showAiModal = true
                    }
                }
            )
        }

        if (showAiModal) {
            AiAssistantSheet(
                chapterTitle = session.chapter.title,
                activeEngineLabel = state.activeEngineLabel,
                isApiActive = state.isApiActive,
                ragChunkCount = state.ragChunkCount,
                responseMode = state.settings.aiResponseMode,
                usePageContext = state.usePageContextInAi,
                circledSelection = state.circledSelection,
                messages = state.chatMessages,
                isGenerating = state.isGenerating,
                onSelectResponseMode = onSelectResponseMode,
                onTogglePageContext = onTogglePageContext,
                onClearCircledSelection = { onSetCircledSelection(null) },
                onSendPrompt = onSendAiPrompt,
                onStopGeneration = onStopGeneration,
                onClearChat = onClearChat,
                onDismiss = { showAiModal = false }
            )
        }
    }
}

private fun captureWebViewCropPng(webView: WebView, rect: Rect): ByteArray? {
    return runCatching {
        val full = Bitmap.createBitmap(webView.width, webView.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(full)
        webView.draw(canvas)

        val x = rect.left.roundToInt().coerceIn(0, (full.width - 1).coerceAtLeast(0))
        val y = rect.top.roundToInt().coerceIn(0, (full.height - 1).coerceAtLeast(0))
        val w = (rect.width.roundToInt()).coerceIn(1, (full.width - x).coerceAtLeast(1))
        val h = (rect.height.roundToInt()).coerceIn(1, (full.height - y).coerceAtLeast(1))

        val cropped = Bitmap.createBitmap(full, x, y, w, h)
        full.recycle()

        // Scale down if wider than 1024px to keep API uploads fast and token-efficient
        val maxDim = 1024
        val finalBmp = if (cropped.width > maxDim || cropped.height > maxDim) {
            val scale = maxDim.toFloat() / maxOf(cropped.width, cropped.height).toFloat()
            val scaled = Bitmap.createScaledBitmap(
                cropped,
                (cropped.width * scale).roundToInt().coerceAtLeast(1),
                (cropped.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
            cropped.recycle()
            scaled
        } else {
            cropped
        }

        val out = ByteArrayOutputStream()
        finalBmp.compress(Bitmap.CompressFormat.PNG, 90, out)
        finalBmp.recycle()
        out.toByteArray()
    }.getOrNull()
}
