package com.lantai.reader.net

import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import com.lantai.reader.local.LocalStore
import com.lantai.reader.model.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.net.URLDecoder

class NativeBridge(
    private val onReport: (String) -> Unit,
    private val onProgress: (String) -> Unit,
    private val onExit: () -> Unit,
    private val onUi: (String) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun report(json: String) {
        main.post {
            try {
                onReport(json)
                onUi(json)
            } catch (e: Throwable) {
            }
        }
    }

    @JavascriptInterface
    fun post(method: String, path: String, body: String) {
        val payload = if (body.isEmpty() || body == "null") null else body
        scope.launch {
            if (isLocal(path, payload)) {
                keepLocal(path, payload ?: "")
                onProgress(path)
                return@launch
            }
            val incognito = Store.readerIncognito
            val status = try {
                Store.session.verbs(method, path, payload, incognito).status
            } catch (e: Throwable) {
                ProgressOutbox.enqueue(method, path, payload ?: "", incognito)
                onProgress(path)
                return@launch
            }
            if (status >= 500) {
                ProgressOutbox.enqueue(method, path, payload ?: "", incognito)
            }
            onProgress(path)
        }
    }

    @JavascriptInterface
    fun exit() {
        main.post {
            try {
                onExit()
            } catch (e: Throwable) {
            }
        }
    }

    @JavascriptInterface
    fun ttsStart(json: String) {
        TtsService.start(json)
    }

    @JavascriptInterface
    fun ttsSeek(idx: Int) {
        TtsService.seek(idx)
    }

    @JavascriptInterface
    fun ttsPause() {
        TtsService.pause()
    }

    @JavascriptInterface
    fun ttsResume() {
        TtsService.resume()
    }

    @JavascriptInterface
    fun ttsStop() {
        TtsService.stop()
    }

    @JavascriptInterface
    fun ttsOnce(text: String, params: String) {
        TtsService.once(text, params)
    }

    @JavascriptInterface
    fun ttsVoices(): String = TtsService.voicesJson()

    @JavascriptInterface
    fun ttsTone(n: Int) {
        TtsService.setTone(n)
    }

    @JavascriptInterface
    fun ttsToneNow(): String = TtsService.toneNow()

    @JavascriptInterface
    fun ttsLoadVoices() {
        TtsService.loadVoices()
    }

    private fun isLocal(path: String, body: String?): Boolean {
        if (path.contains("local:")) return true
        return body != null && body.contains("\"local:")
    }

    private fun keepLocal(path: String, body: String) {
        if (!path.contains("/progression")) return
        val id = bookIdOf(path, body)
        if (id.isEmpty()) return
        val chapter = Regex("\"position\"\\s*:\\s*([0-9]+)").find(body)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
        val progress = Regex("\"progression\"\\s*:\\s*([0-9.]+)").find(body)?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: 0.0
        scope.launch { LocalStore.saveProgress(id, chapter, progress) }
    }

    private fun bookIdOf(path: String, body: String): String {
        val marker = "/books/"
        val at = path.indexOf(marker)
        if (at >= 0) {
            val rest = path.substring(at + marker.length)
            val slash = rest.indexOf('/')
            val id = if (slash > 0) rest.substring(0, slash) else rest
            if (id.startsWith("local:")) {
                return try {
                    URLDecoder.decode(id, "UTF-8")
                } catch (e: Throwable) {
                    id
                }
            }
        }
        return Regex("\"bookId\"\\s*:\\s*\"(local:[^\"]+)\"").find(body)?.groupValues?.getOrNull(1) ?: ""
    }
}
