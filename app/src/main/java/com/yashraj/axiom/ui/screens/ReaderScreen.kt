package com.yashraj.axiom.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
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
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.yashraj.axiom.ai.KokoroTtsEngine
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
import com.yashraj.axiom.data.AiChatSession
import com.yashraj.axiom.data.AiResponseMode
import com.yashraj.axiom.data.AiTargetModel
import com.yashraj.axiom.data.AxiomLogger
import com.yashraj.axiom.data.CircledSelection
import com.yashraj.axiom.ui.components.AiAssistantSheet
import com.yashraj.axiom.ui.components.CircleToAskOverlay
import com.yashraj.axiom.ui.components.DraggableAiOrb
import com.yashraj.axiom.ui.theme.subjectAccentColor
import com.yashraj.axiom.ui.viewmodel.ActiveSession
import com.yashraj.axiom.ui.viewmodel.AxiomUiState
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ReaderScreen(
    session: ActiveSession,
    state: AxiomUiState,
    kokoroTtsEngine: KokoroTtsEngine,
    interceptRequest: (Uri) -> WebResourceResponse?,
    onLoadChapterProgress: (String) -> String,
    onSaveChapterProgress: (String, String) -> Unit,
    onStartPracticeSession: (String, Int) -> Unit,
    onRecordQuestionAttempt: (String, String) -> Unit,
    onEndPracticeSession: (String, String?) -> Unit,
    onUpdatePageMetadata: (String, String) -> Unit,
    onSelectResponseMode: (AiResponseMode) -> Unit,
    onSelectTargetModel: (AiTargetModel) -> Unit,
    onSetCircledSelection: (CircledSelection?) -> Unit,
    onSendAiPrompt: (String) -> Unit,
    onStopGeneration: () -> Unit,
    onNewAiSession: () -> Unit,
    onOpenPastAiSession: (AiChatSession) -> Unit,
    onDeletePastAiSession: (String) -> Unit,
    onBack: () -> Unit
) {
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var headerHeightPx by remember { mutableIntStateOf(0) }
    var showAiModal by remember { mutableStateOf(false) }
    var isCircleMode by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var cachedPageStateJson by remember { mutableStateOf<String?>(null) }
    var wasUnloadedForAi by remember { mutableStateOf(false) }

    val accent = subjectAccentColor(session.chapter.subject)
    val lifecycleOwner = LocalLifecycleOwner.current

    fun pauseTtsForAppEvent(reason: String) {
        kokoroTtsEngine.pauseForApp(reason)
        val escapedReason = JSONObject.quote(reason)
        webViewRef?.post {
            webViewRef?.evaluateJavascript(
                "try { if (window.onAxiomTtsAppPause) window.onAxiomTtsAppPause($escapedReason); } catch(e){}",
                null
            )
        }
    }

    DisposableEffect(lifecycleOwner, kokoroTtsEngine) {
        kokoroTtsEngine.setEventListener { eventJson ->
            val escaped = JSONObject.quote(eventJson)
            webViewRef?.post {
                webViewRef?.evaluateJavascript(
                    "try { if (window.onAxiomTtsCueEvent) window.onAxiomTtsCueEvent($escaped); } catch(e){}",
                    null
                )
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                pauseTtsForAppEvent("background")
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            kokoroTtsEngine.setEventListener(null)
            kokoroTtsEngine.stop()
        }
    }

    fun flushAndExit() {
        pauseTtsForAppEvent("back")
        kokoroTtsEngine.stop()
        val wv = webViewRef
        if (wv != null) {
            val flushJs = """
                (function(){
                  try {
                    if (window.__axiomFlushPracticeSession) window.__axiomFlushPracticeSession();
                    if (window.AxiomProgressSync && window.AxiomProgressSync.getPendingPayload) {
                      var p = window.AxiomProgressSync.getPendingPayload();
                      if (p) return JSON.stringify(p);
                    }
                  } catch(e){}
                  return '';
                })()
            """.trimIndent()
            wv.evaluateJavascript(flushJs) { raw ->
                val cleaned = decodeJsString(raw)
                if (cleaned.isNotBlank() && cleaned != "null") {
                    onSaveChapterProgress(session.chapter.id, cleaned)
                }
                onBack()
            }
        } else {
            onBack()
        }
    }

    BackHandler { flushAndExit() }

    fun pauseAndCacheWebViewForAi(wv: WebView?, onReady: () -> Unit) {
        pauseTtsForAppEvent("ai_open")
        if (wv == null) {
            onReady()
            return
        }
        val snapshotJs = """
            (function(){
              try {
                var activeTopic = '';
                var activeSub = '';
                var activeTabId = '';
                var pill = document.querySelector('.topic-pill.active, [data-topic].active, .tab-btn.active');
                if (pill) {
                  activeTopic = (pill.innerText || pill.getAttribute('data-topic') || '').trim();
                  activeTabId = pill.getAttribute('data-topic') || pill.getAttribute('data-target') || pill.id || '';
                }
                var h2 = document.querySelector('section.active h2, .section.active h2, h2');
                if (!activeTopic && h2) activeTopic = (h2.innerText || '').trim();
                var h3 = document.querySelector('section.active h3, .section.active h3, h3');
                if (h3) activeSub = (h3.innerText || '').trim();
                return JSON.stringify({
                  scrollX: window.scrollX || 0,
                  scrollY: window.scrollY || 0,
                  hash: window.location.hash || '',
                  activeTabId: activeTabId,
                  topic: activeTopic,
                  subtopic: activeSub
                });
              } catch(e) { return ''; }
            })()
        """.trimIndent()

        wv.evaluateJavascript(snapshotJs) { raw ->
            val snap = decodeJsString(raw)
            if (snap.isNotBlank()) {
                cachedPageStateJson = snap
                runCatching {
                    val obj = JSONObject(snap)
                    onUpdatePageMetadata(obj.optString("topic", ""), obj.optString("subtopic", ""))
                }
            }
            wv.onPause()
            wv.pauseTimers()
            if (state.settings.unloadWebViewForLocalAi && !state.isApiActive) {
                AxiomLogger.v("WebViewShell", "Unloading WebView to about:blank to give 100% CPU/RAM to local AI")
                wasUnloadedForAi = true
                wv.loadUrl("about:blank")
                wv.clearCache(false)
            } else {
                AxiomLogger.v("WebViewShell", "Paused background WebView animations/timers for AI session")
                wasUnloadedForAi = false
            }
            onReady()
        }
    }

    fun resumeWebViewAfterAi() {
        val wv = webViewRef ?: return
        wv.onResume()
        wv.resumeTimers()
        if (wasUnloadedForAi) {
            AxiomLogger.v("WebViewShell", "Reloading chapter & restoring cached state snapshot after AI close")
            wasUnloadedForAi = false
            wv.loadUrl(session.url)
        } else {
            AxiomLogger.v("WebViewShell", "Resumed WebView seamlessly in place")
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onSizeChanged { containerSize = it }
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Reader Header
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
                    IconButton(onClick = { flushAndExit() }) {
                        Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = MaterialTheme.colorScheme.onSurface)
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
                            Text(session.chapter.subject, style = MaterialTheme.typography.labelMedium, color = accent)
                            Spacer(Modifier.width(8.dp))
                            Surface(shape = RoundedCornerShape(999.dp), color = accent.copy(alpha = 0.16f)) {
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
                        Icon(Icons.Rounded.Refresh, contentDescription = "Reload page", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            // Offline HTML Shell WebView
            AndroidView(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                factory = { context ->
                    WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.cacheMode = WebSettings.LOAD_DEFAULT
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
                                fun getChapterId(): String = session.chapter.id

                                @JavascriptInterface
                                fun saveChapterProgress(chapterId: String, jsonStr: String) {
                                    onSaveChapterProgress(chapterId, jsonStr)
                                }

                                @JavascriptInterface
                                fun loadChapterProgress(chapterId: String): String {
                                    return onLoadChapterProgress(chapterId.ifBlank { session.chapter.id })
                                }

                                @JavascriptInterface
                                fun startPracticeSession(chapterId: String, totalQuestions: Int) {
                                    onStartPracticeSession(chapterId, totalQuestions)
                                }

                                @JavascriptInterface
                                fun recordQuestionAttempt(chapterId: String, attemptJson: String) {
                                    onRecordQuestionAttempt(chapterId, attemptJson)
                                }

                                @JavascriptInterface
                                fun endPracticeSession(chapterId: String, summaryJson: String) {
                                    onEndPracticeSession(chapterId, summaryJson)
                                }

                                @JavascriptInterface
                                fun updatePageMetadata(topic: String, subtopic: String) {
                                    onUpdatePageMetadata(topic, subtopic)
                                }

                                @JavascriptInterface
                                fun onContextChanged(contextJson: String) {
                                    runCatching {
                                        val obj = JSONObject(contextJson)
                                        onUpdatePageMetadata(
                                            obj.optString("topic", ""),
                                            obj.optString("subtopic", "")
                                        )
                                    }
                                }
                            },
                            "AxiomBridge"
                        )

                        addJavascriptInterface(
                            object {
                                @JavascriptInterface
                                fun speak(cueId: String, text: String, configJson: String?) {
                                    kokoroTtsEngine.speak(cueId, text, configJson)
                                }

                                @JavascriptInterface
                                fun updateConfig(configJson: String?) {
                                    kokoroTtsEngine.updateConfig(configJson)
                                }

                                @JavascriptInterface
                                fun pause() {
                                    kokoroTtsEngine.pause()
                                }

                                @JavascriptInterface
                                fun resume() {
                                    kokoroTtsEngine.resume()
                                }

                                @JavascriptInterface
                                fun stop() {
                                    kokoroTtsEngine.stop()
                                }

                                @JavascriptInterface
                                fun listModels(): String = kokoroTtsEngine.listModelsJson()

                                @JavascriptInterface
                                fun listVoices(modelId: String?): String = kokoroTtsEngine.listVoicesJson(modelId)

                                @JavascriptInterface
                                fun getState(): String = kokoroTtsEngine.getStateJson()
                            },
                            "AxiomTts"
                        )

                        webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                if (consoleMessage != null) {
                                    val msg = "${consoleMessage.message()} (${consoleMessage.sourceId()}:${consoleMessage.lineNumber()})"
                                    when (consoleMessage.messageLevel()) {
                                        ConsoleMessage.MessageLevel.ERROR -> AxiomLogger.e("WebJS", msg)
                                        ConsoleMessage.MessageLevel.WARNING -> AxiomLogger.w("WebJS", msg)
                                        else -> AxiomLogger.v("WebJS", msg)
                                    }
                                }
                                return super.onConsoleMessage(consoleMessage)
                            }
                        }

                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                                val uri = request?.url ?: return null
                                return interceptRequest(uri)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                if (url == null || url == "about:blank") return

                                // 1. Auto-sync any pending localStorage progress (AxiomProgressSync) into the native app
                                val syncJs = """
                                    (function(){
                                      try {
                                        if (window.AxiomProgressSync && window.AxiomProgressSync.getAllLocalProgress) {
                                          var all = window.AxiomProgressSync.getAllLocalProgress();
                                          if (all && typeof all === 'object') {
                                            Object.keys(all).forEach(function(cid){
                                              window.AxiomBridge.saveChapterProgress(cid, JSON.stringify(all[cid]));
                                              if (window.AxiomProgressSync.markSynced) window.AxiomProgressSync.markSynced(cid);
                                            });
                                          }
                                        }
                                      } catch(e) {}
                                    })();
                                """.trimIndent()
                                view?.evaluateJavascript(syncJs, null)

                                // 2. Extract lightweight Topic + Subtopic metadata (never dumps bulky page text!)
                                val metaJs = """
                                    (function(){
                                      var t = '';
                                      var s = '';
                                      var p = document.querySelector('.topic-pill.active, [data-topic].active, h1, h2');
                                      if (p) t = (p.innerText || '').trim().slice(0, 100);
                                      var h3 = document.querySelector('section.active h3, h3');
                                      if (h3) s = (h3.innerText || '').trim().slice(0, 100);
                                      return JSON.stringify({topic: t, subtopic: s});
                                    })()
                                """.trimIndent()
                                view?.evaluateJavascript(metaJs) { raw ->
                                    val decoded = decodeJsString(raw)
                                    runCatching {
                                        val obj = JSONObject(decoded)
                                        onUpdatePageMetadata(obj.optString("topic", ""), obj.optString("subtopic", ""))
                                    }
                                }

                                // 3. Restore cached state snapshot if returning from an unloaded AI session
                                val snap = cachedPageStateJson
                                if (!snap.isNullOrBlank()) {
                                    val escaped = JSONObject.quote(snap)
                                    val restoreJs = """
                                        (function(){
                                          try {
                                            var st = JSON.parse($escaped);
                                            if (st.activeTabId) {
                                              var btn = document.querySelector('[data-topic="'+st.activeTabId+'"], [data-target="'+st.activeTabId+'"], #'+st.activeTabId);
                                              if (btn && btn.click) btn.click();
                                            }
                                            setTimeout(function(){
                                              window.scrollTo(st.scrollX || 0, st.scrollY || 0);
                                            }, 120);
                                          } catch(e){}
                                        })();
                                    """.trimIndent()
                                    view?.evaluateJavascript(restoreJs, null)
                                    cachedPageStateJson = null
                                }
                            }
                        }

                        loadUrl(session.url)
                        webViewRef = this
                    }
                },
                update = { view ->
                    if (!wasUnloadedForAi && view.url != session.url && view.url != "about:blank") {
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
                onClick = {
                    pauseAndCacheWebViewForAi(webViewRef) {
                        showAiModal = true
                    }
                },
                onLongClick = {
                    pauseTtsForAppEvent("ai_open")
                    isCircleMode = true
                }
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
                              return out.join(' | ').slice(0, 800);
                            })()
                        """.trimIndent()

                        wv.evaluateJavascript(js) { raw ->
                            val extracted = decodeJsString(raw)
                            onSetCircledSelection(CircledSelection(extractedText = extracted, pngBytes = pngBytes))
                            pauseAndCacheWebViewForAi(wv) {
                                showAiModal = true
                            }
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
                pageMetadata = state.pageMetadata,
                activeEngineLabel = state.activeEngineLabel,
                isApiActive = state.isApiActive,
                ragChunkCount = state.ragChunkCount,
                responseMode = state.settings.aiResponseMode,
                targetModel = state.settings.aiTargetModel,
                primaryCloudModelName = state.settings.apiModelId,
                fallbackCloudModelName = state.settings.fallbackApiModelId,
                circledSelection = state.circledSelection,
                messages = state.chatMessages,
                pastSessions = state.aiSessions,
                isGenerating = state.isGenerating,
                generationStage = state.generationStage,
                generationProgressPct = state.generationProgressPct,
                onSelectResponseMode = onSelectResponseMode,
                onSelectTargetModel = onSelectTargetModel,
                onClearCircledSelection = { onSetCircledSelection(null) },
                onSendPrompt = onSendAiPrompt,
                onStopGeneration = onStopGeneration,
                onNewSession = onNewAiSession,
                onOpenPastSession = onOpenPastAiSession,
                onDeletePastSession = onDeletePastAiSession,
                onDismiss = {
                    showAiModal = false
                    resumeWebViewAfterAi()
                }
            )
        }
    }
}

private fun decodeJsString(raw: String?): String {
    if (raw.isNullOrBlank() || raw == "null") return ""
    return runCatching {
        JSONObject("{\"v\":$raw}").optString("v", "")
    }.getOrElse {
        raw.trim('"').replace("\\n", "\n").replace("\\\"", "\"")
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
