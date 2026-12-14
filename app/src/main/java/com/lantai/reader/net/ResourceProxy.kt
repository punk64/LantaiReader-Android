package com.lantai.reader.net

import android.webkit.WebResourceResponse
import com.lantai.reader.local.LocalBookSource
import com.lantai.reader.local.LocalStore
import com.lantai.reader.model.Store
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private const val LOCAL_READ = "/api/lantai/v1/read/"

class ResourceProxy(
    private val session: LtSession,
    private val onProgress: ((String) -> Unit)? = null
) {
    fun handle(path: String, method: String, headers: Map<String, String>): WebResourceResponse? {
        if (!path.startsWith("/api/")) return null
        val verb = method.uppercase()
        if (verb != "GET" && verb != "HEAD") return null
        val local = deliverLocal(path)
        if (local != null) return local
        if (path.substringBefore('?') == "/api/lantai/v1/read-progress") {
            return saveProgress(path)
        }
        if (path.substringBefore('?').startsWith("/api/lantai/v1/annotations") && path.contains("local:")) {
            return response(200, "application/json", "[]".toByteArray())
        }
        if (path.contains("/progression")) {
            onProgress?.invoke(path)
        }
        try {
            if (offlineCache.has(path)) {
                val mime = offlineCache.mimeOf(path).ifEmpty { guessMime(path) }
                val bytes = offlineCache.read(path)
                if (bytes != null) return response(200, mime, bytes)
            }
        } catch (e: Throwable) {
        }
        if (!session.ready()) {
            return response(401, "application/json", "{\"message\":\"offline\"}".toByteArray())
        }
        val accept = headers.entries.firstOrNull { it.key.equals("Accept", true) }?.value ?: "*/*"
        val isImage = accept.contains("image/")
        val payload: SessionResponse = try {
            runBlocking { session.fetch(path, if (isImage) accept else "*/*", if (isImage) 20000 else 8000) }
        } catch (e: Throwable) {
            return response(504, "application/json", "{\"message\":\"network\"}".toByteArray())
        }
        val bookId = bookIdOfPath(path)
        if (payload.status == 200 && bookId.isNotEmpty() && payload.bytes.isNotEmpty()) {
            val mime = payload.contentType.ifEmpty { guessMime(path) }
            val cacheable = isImage || path.contains("/bootstrap") || path.contains("/chapter") ||
                path.contains("/outline") || path.contains("/chapters")
            if (cacheable) {
                try {
                    offlineCache.put(bookId, path, mime, payload.bytes)
                } catch (e: Throwable) {
                }
            }
        }
        return response(payload.status, payload.contentType.ifEmpty { guessMime(path) }, payload.bytes)
    }

    private fun deliverLocal(path: String): WebResourceResponse? {
        val clean = path.substringBefore('?')
        if (!clean.startsWith(LOCAL_READ)) return null
        val rest = clean.substring(LOCAL_READ.length)
        val slash = rest.indexOf('/')
        if (slash <= 0) return null
        val rawId = rest.substring(0, slash)
        val id = try {
            URLDecoder.decode(rawId, "UTF-8")
        } catch (e: Throwable) {
            rawId
        }
        if (!id.startsWith("local:")) return null
        val tail = rest.substring(slash + 1)
        return try {
            when {
                tail == "bootstrap" -> json(
                    LocalBookSource.bootstrap(id, query(path, "chapter").toIntOrNull() ?: 0)
                )
                tail == "chapters" || tail == "outline" -> json(LocalBookSource.outline(id))
                tail.startsWith("chapter/") -> json(
                    LocalBookSource.chapter(id, tail.substring(8).substringBefore('?').toIntOrNull() ?: 1)
                )
                tail == "asset" -> {
                    val asset = LocalBookSource.asset(id, query(path, "p"))
                    if (asset.bytes.isEmpty()) response(404, asset.mime, ByteArray(0))
                    else response(200, asset.mime, asset.bytes)
                }
                else -> null
            }
        } catch (e: Throwable) {
            response(404, "text/plain", ByteArray(0))
        }
    }

    private fun json(text: String): WebResourceResponse =
        response(200, "application/json", text.toByteArray(Charsets.UTF_8))

    private fun saveProgress(path: String): WebResourceResponse {
        val book = query(path, "book")
        val chapter = query(path, "ch").toIntOrNull() ?: 0
        if (book.isEmpty() || chapter <= 0) return response(400, "text/plain", ByteArray(0))
        val progression = query(path, "p").toDoubleOrNull() ?: 0.0
        val total = query(path, "tp").toDoubleOrNull() ?: 0.0
        if (book.startsWith("local:")) {
            runBlocking { LocalStore.saveProgress(book, chapter, progression) }
            onProgress?.invoke(path)
            return response(200, "application/json", "{}".toByteArray())
        }
        val href = query(path, "href").ifEmpty { "#page=$chapter" }
        val locations = JSONObject()
            .put("position", chapter)
            .put("progression", progression)
            .put("totalProgression", total)
        val locator = JSONObject()
            .put("href", href)
            .put("type", "application/xhtml+xml")
            .put("locations", locations)
        val device = JSONObject().put("id", "lantai-reader").put("name", "LantaiReader")
        val body = JSONObject()
            .put("modified", nowIso())
            .put("device", device)
            .put("locator", locator)
            .toString()
        val target = "/api/v1/books/$book/progression"
        val incognito = Store.readerIncognito
        if (!session.ready()) {
            try {
                runBlocking { ProgressOutbox.enqueue("PUT", target, body, incognito) }
            } catch (e: Throwable) {
            }
            onProgress?.invoke(path)
            return response(200, "application/json", "{}".toByteArray())
        }
        val result = try {
            runBlocking { session.verbs("PUT", target, body, incognito) }
        } catch (e: Throwable) {
            onProgress?.invoke(path)
            return response(502, "text/plain", ByteArray(0))
        }
        onProgress?.invoke(path)
        return response(result.status, "application/json", result.bytes)
    }

    private fun query(path: String, key: String): String {
        val mark = path.indexOf('?')
        if (mark < 0) return ""
        for (part in path.substring(mark + 1).split('&')) {
            val eq = part.indexOf('=')
            if (eq <= 0) continue
            if (part.substring(0, eq) != key) continue
            val raw = part.substring(eq + 1)
            return try {
                URLDecoder.decode(raw, "UTF-8")
            } catch (e: Throwable) {
                raw
            }
        }
        return ""
    }

    private fun nowIso(): String {
        val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        format.timeZone = TimeZone.getTimeZone("UTC")
        return format.format(Date())
    }

    private fun response(status: Int, mime: String, bytes: ByteArray): WebResourceResponse {
        val safeMime = if (mime.isEmpty()) "application/octet-stream" else mime.substringBefore(';')
        val headers = HashMap<String, String>()
        headers["Access-Control-Allow-Origin"] = "*"
        headers["Cache-Control"] = "no-store"
        return WebResourceResponse(
            safeMime,
            "utf-8",
            status,
            if (status in 200..299) "OK" else "",
            headers,
            ByteArrayInputStream(bytes)
        )
    }

    private fun guessMime(path: String): String = when {
        path.contains("/cover/") || path.contains("/thumbnail") || path.contains("/pages/") -> "image/jpeg"
        path.contains(".js") -> "text/javascript"
        path.contains(".css") -> "text/css"
        path.contains(".html") -> "text/html"
        else -> "application/json"
    }
}
