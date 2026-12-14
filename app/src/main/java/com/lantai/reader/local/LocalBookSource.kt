package com.lantai.reader.local

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.lantai.reader.LtApp
import com.lantai.reader.common.t
import com.lantai.reader.model.LocalMeta
import com.lantai.reader.model.Store
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder

const val LOCAL_ORIGIN = "https://appassets.androidplatform.net"

private const val LOCAL_CACHE_LIMIT = 3
private const val LOCAL_PAGE_WIDTH = 1400
private const val LOCAL_TEXT_CHUNK = 8000
private const val LOCAL_TEXT_LIMIT = 20000
private const val LOCAL_PREAMBLE_MERGE = 300

data class LocalAsset(val bytes: ByteArray, val mime: String)

private class LocalChapter(val n: Int, val title: String, val href: String, val chars: Int)

private class OpenedLocal {
    var id: String = ""
    var kind: String = ""
    var profile: String = "EPUB"
    var title: String = ""
    var author: String = ""
    var series: String = ""
    var path: String = ""
    val chapters = ArrayList<LocalChapter>()
    val texts = ArrayList<String>()
    var zip: ZipBook? = null
    var pdf: PdfRenderer? = null
    var pfd: ParcelFileDescriptor? = null
}

private fun extensionOf(name: String): String {
    val dot = name.lastIndexOf('.')
    return if (dot > 0) name.substring(dot + 1).lowercase() else ""
}

private fun hashOf(text: String): String {
    var hash = 5381
    for (ch in text) hash = ((hash shl 5) + hash + ch.code) and 0x7fffffff
    return hash.toString(36)
}

private fun cleanPath(path: String): String {
    val out = ArrayList<String>()
    for (part in path.split("/")) {
        if (part.isEmpty() || part == ".") continue
        if (part == "..") {
            if (out.isNotEmpty()) out.removeAt(out.size - 1)
            continue
        }
        out.add(part)
    }
    return out.joinToString("/")
}

private fun decodeHref(href: String): String {
    return try {
        URLDecoder.decode(href.replace("+", "%2B"), "UTF-8")
    } catch (e: Throwable) {
        href
    }
}

private fun normalizePath(baseDir: String, href: String): String {
    val raw = decodeHref(href.substringBefore('#'))
    if (raw.isEmpty()) return ""
    if (Regex("^[a-zA-Z]+:").containsMatchIn(raw)) return ""
    val joined = if (raw.startsWith("/")) raw.substring(1)
    else if (baseDir.isNotEmpty()) "$baseDir/$raw" else raw
    return cleanPath(joined)
}

private fun dirOf(path: String): String {
    val slash = path.lastIndexOf('/')
    return if (slash > 0) path.substring(0, slash) else ""
}

private fun attrOf(tag: String, name: String): String {
    val match = Regex("\\b$name\\s*=\\s*\"([^\"]*)\"", RegexOption.IGNORE_CASE).find(tag)
    if (match != null) return match.groupValues[1]
    val alt = Regex("\\b$name\\s*=\\s*'([^']*)'", RegexOption.IGNORE_CASE).find(tag)
    return alt?.groupValues?.getOrNull(1) ?: ""
}

private fun setAttr(tag: String, name: String, value: String): String {
    val pattern = Regex("(\\b$name\\s*=\\s*)([\"'])[^\"']*\\2", RegexOption.IGNORE_CASE)
    if (pattern.containsMatchIn(tag)) return pattern.replace(tag, "$1\"$value\"")
    return tag
}

private fun dropAttr(tag: String, name: String): String =
    Regex("\\s+$name\\s*=\\s*(\"[^\"]*\"|'[^']*')", RegexOption.IGNORE_CASE).replace(tag, "")

private fun decodeEntities(text: String): String = text
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&quot;", "\"")
    .replace("&#39;", "'")
    .replace("&amp;", "&")

private fun stripTags(text: String): String =
    decodeEntities(text.replace(Regex("<[^>]*>"), "")).replace(Regex("\\s+"), " ").trim()

private fun escapeHtml(text: String): String =
    text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

private fun plainLength(html: String): Int =
    html.replace(Regex("<[^>]*>"), "").replace("&nbsp;", " ").replace(Regex("\\s+"), "").length

private fun mimeOf(path: String): String {
    val clean = path.substringBefore('?').lowercase()
    return when {
        clean.endsWith(".html") || clean.endsWith(".htm") || clean.endsWith(".xhtml") || clean.endsWith(".xht") -> "text/html"
        clean.endsWith(".css") -> "text/css"
        clean.endsWith(".js") -> "application/javascript"
        clean.endsWith(".png") -> "image/png"
        clean.endsWith(".gif") -> "image/gif"
        clean.endsWith(".svg") -> "image/svg+xml"
        clean.endsWith(".webp") -> "image/webp"
        clean.endsWith(".bmp") -> "image/bmp"
        clean.endsWith(".avif") -> "image/avif"
        clean.endsWith(".woff2") -> "font/woff2"
        clean.endsWith(".woff") -> "font/woff"
        clean.endsWith(".ttf") -> "font/ttf"
        clean.endsWith(".otf") -> "font/otf"
        clean.endsWith(".mp3") -> "audio/mpeg"
        clean.endsWith(".mp4") -> "video/mp4"
        else -> "image/jpeg"
    }
}

private fun mapTags(html: String, name: String, fn: (String) -> String): String {
    val pattern = Regex("<$name\\b[^>]*>", RegexOption.IGNORE_CASE)
    val out = StringBuilder()
    var last = 0
    for (match in pattern.findAll(html)) {
        out.append(html, last, match.range.first)
        out.append(fn(match.value))
        last = match.range.last + 1
    }
    out.append(html.substring(last))
    return out.toString()
}

object LocalBookSource {
    private val metas = HashMap<String, LocalMeta>()
    private val opened = LinkedHashMap<String, OpenedLocal>()
    private val pdfLock = Any()

    fun setMetas(list: List<LocalMeta>) {
        val alive = HashSet<String>()
        for (meta in list) {
            alive.add(meta.id)
            metas[meta.id] = meta
        }
        val stale = metas.keys.filter { !alive.contains(it) }
        for (id in stale) forget(id)
    }

    fun metaOf(id: String): LocalMeta? = metas[id] ?: Store.localMetas.firstOrNull { it.id == id }

    fun preflight(id: String): String {
        val meta = metaOf(id) ?: return t("这本书还没有完成解析")
        if (opened.containsKey(id)) return ""
        if (meta.kind == "comic") {
            val path = LocalLibrary.toPath(meta.uri)
            return if (LocalFiles.exists(path)) "" else t("原文件已无法访问，请重新导入")
        }
        if (LocalMetas.ensureStaged(meta.uri, meta.name)) return ""
        return t("原文件已无法访问，请重新导入")
    }

    fun forget(id: String) {
        metas.remove(id)
        opened.remove(id)?.let { release(it) }
    }

    fun dropPages(id: String) {
        opened.remove(id)?.let { release(it) }
        LocalFiles.removeTree("${cacheBase()}/${hashOf(id)}")
    }

    fun releaseAll() {
        opened.values.forEach { release(it) }
        opened.clear()
    }

    fun bootstrap(id: String, chapter: Int): String {
        val book = ensure(id)
        val meta = metaOf(id)
        val total = book.chapters.size
        var start = if (chapter > 0) chapter else 1
        if (start > total) start = total
        if (start < 1) start = 1
        val first = chapterJson(book, start)
        val list = JSONArray()
        for (index in 0 until minOf(total, 8)) {
            val item = book.chapters[index]
            list.put(
                JSONObject()
                    .put("n", item.n)
                    .put("title", item.title)
                    .put("chars", item.chars)
                    .put("href", item.href)
            )
        }
        val progressChapter = if (meta != null && meta.chapter > 0) meta.chapter else 1
        return JSONObject()
            .put("total", total)
            .put(
                "book", JSONObject()
                    .put("id", id)
                    .put("title", book.title)
                    .put("profile", book.profile)
                    .put("seriesTitle", book.series)
                    .put("authors", book.author)
            )
            .put("chapters", list)
            .put("first", first)
            .put(
                "progress", JSONObject()
                    .put("chapter", progressChapter)
                    .put("progression", meta?.progress ?: 0.0)
            )
            .toString()
    }

    fun chapter(id: String, n: Int): String {
        val book = ensure(id)
        return chapterJson(book, n).toString()
    }

    fun outline(id: String): String {
        val book = ensure(id)
        val items = JSONArray()
        for (item in book.chapters) {
            items.put(
                JSONObject()
                    .put("n", item.n)
                    .put("title", item.title)
                    .put("depth", 0)
                    .put("chars", item.chars)
            )
        }
        return JSONObject().put("entries", items).put("outline", items).toString()
    }

    fun asset(id: String, path: String): LocalAsset {
        val book = ensure(id)
        if (path.startsWith("page:")) {
            val page = path.substring(5).toIntOrNull() ?: 1
            return LocalAsset(pdfPage(book, page), "image/jpeg")
        }
        val zip = book.zip ?: return LocalAsset(ByteArray(0), "text/plain")
        val clean = cleanPath(decodeHref(path))
        val mime = mimeOf(clean)
        return try {
            val bytes = zip.read(clean)
            if (mime == "text/css") {
                val css = rewriteCss(id, String(bytes, Charsets.UTF_8), dirOf(clean))
                LocalAsset(css.toByteArray(Charsets.UTF_8), mime)
            } else {
                LocalAsset(bytes, mime)
            }
        } catch (e: Throwable) {
            LocalAsset(ByteArray(0), mime)
        }
    }

    private fun cacheBase(): String = "${LtApp.instance.cacheDir.absolutePath}/pdf-page"

    private fun ensure(id: String): OpenedLocal {
        opened[id]?.let { return it }
        val meta = metaOf(id) ?: throw IllegalStateException(t("本地书不存在"))
        val book = OpenedLocal()
        book.id = id
        book.kind = if (meta.kind.isNotEmpty()) meta.kind else localKindOf(meta.name)
        book.profile = if (meta.profile.isNotEmpty()) meta.profile else "EPUB"
        book.title = if (meta.title.isNotEmpty()) meta.title else meta.name
        book.author = meta.author
        book.series = meta.series
        book.path = LocalMetas.stagedPath(meta.uri, meta.name)
        if (!LocalFiles.exists(book.path)) {
            if (!LocalMetas.ensureStaged(meta.uri, meta.name)) {
                throw IllegalStateException(t("原文件已无法访问，请重新导入"))
            }
        }
        when (book.kind) {
            "epub" -> indexEpub(book)
            "txt" -> indexText(book)
            "pdf" -> indexPdf(book)
            else -> throw IllegalStateException(t("该格式不支持统一阅读"))
        }
        if (book.chapters.isEmpty()) throw IllegalStateException(t("没有可显示的内容"))
        remember(id, book)
        return book
    }

    private fun remember(id: String, book: OpenedLocal) {
        opened.remove(id)?.let { release(it) }
        opened[id] = book
        while (opened.size > LOCAL_CACHE_LIMIT) {
            val oldest = opened.keys.firstOrNull() ?: break
            if (oldest == id) break
            opened.remove(oldest)?.let { release(it) }
        }
    }

    private fun release(book: OpenedLocal) {
        try {
            book.pdf?.close()
        } catch (e: Throwable) {
        }
        book.pdf = null
        try {
            book.pfd?.close()
        } catch (e: Throwable) {
        }
        book.pfd = null
        try {
            book.zip?.close()
        } catch (e: Throwable) {
        }
        book.zip = null
        book.texts.clear()
    }

    private fun indexEpub(book: OpenedLocal) {
        val zip = ZipBook.open(book.path)
        book.zip = zip
        val container = zip.text("META-INF/container.xml")
        val rootTag = Regex("<rootfile\\b[^>]*>", RegexOption.IGNORE_CASE).find(container)
        val opfRel = if (rootTag != null) attrOf(rootTag.value, "full-path") else ""
        if (opfRel.isEmpty()) throw IllegalStateException(t("EPUB 缺少 OPF"))
        val opfPath = cleanPath(decodeHref(opfRel))
        val opfDir = dirOf(opfPath)
        val opf = zip.text(opfPath)
        val manifest = HashMap<String, String>()
        val types = HashMap<String, String>()
        val navIds = ArrayList<String>()
        for (item in Regex("<item\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(opf)) {
            val tag = item.value
            val id = attrOf(tag, "id")
            val href = attrOf(tag, "href")
            if (id.isEmpty() || href.isEmpty()) continue
            manifest[id] = normalizePath(opfDir, href)
            val type = attrOf(tag, "media-type")
            types[id] = type
            if (attrOf(tag, "properties").contains("nav") || type == "application/x-dtbncx+xml") {
                navIds.add(id)
            }
        }
        val order = ArrayList<String>()
        for (ref in Regex("<itemref\\b[^>]*>", RegexOption.IGNORE_CASE).findAll(opf)) {
            val idref = attrOf(ref.value, "idref")
            if (idref.isNotEmpty()) order.add(idref)
        }
        val titles = epubTitles(zip, navIds, manifest, types)
        for (idref in order) {
            val href = manifest[idref]
            if (href.isNullOrEmpty()) continue
            val type = types[idref] ?: ""
            if (type.isNotEmpty() && !type.contains("html")) continue
            val n = book.chapters.size + 1
            val title = titles[href]
            book.chapters.add(
                LocalChapter(
                    n,
                    if (!title.isNullOrEmpty()) title else t("第 $n 节"),
                    href,
                    0
                )
            )
        }
    }

    private fun epubTitles(
        book: ZipBook,
        navIds: List<String>,
        manifest: Map<String, String>,
        types: Map<String, String>
    ): Map<String, String> {
        val titles = HashMap<String, String>()
        for (navId in navIds) {
            val href = manifest[navId]
            if (href.isNullOrEmpty()) continue
            val source = try {
                book.text(href)
            } catch (e: Throwable) {
                continue
            }
            val base = dirOf(href)
            if ((types[navId] ?: "").contains("ncx")) {
                val pointPattern = Regex(
                    "<navPoint\\b[\\s\\S]*?<text[^>]*>([\\s\\S]*?)</text>[\\s\\S]*?<content\\b[^>]*>",
                    RegexOption.IGNORE_CASE
                )
                for (point in pointPattern.findAll(source)) {
                    val title = stripTags(point.groupValues[1])
                    val target = normalizePath(base, attrOf(point.value, "src"))
                    if (title.isNotEmpty() && target.isNotEmpty() && !titles.containsKey(target)) {
                        titles[target] = title
                    }
                }
                continue
            }
            for (link in Regex("<a\\b[^>]*href\\s*=\\s*\"([^\"]*)\"[^>]*>([\\s\\S]*?)</a>", RegexOption.IGNORE_CASE).findAll(source)) {
                val title = stripTags(link.groupValues[2])
                val target = normalizePath(base, link.groupValues[1])
                if (title.isNotEmpty() && target.isNotEmpty() && !titles.containsKey(target)) {
                    titles[target] = title
                }
            }
        }
        if (titles.isNotEmpty()) return titles
        for (navId in navIds) {
            val href = manifest[navId] ?: continue
            val source = try {
                book.text(href)
            } catch (e: Throwable) {
                continue
            }
            val base = dirOf(href)
            for (link in Regex("<a\\b[^>]*href\\s*=\\s*\"([^\"]*)\"[^>]*>([\\s\\S]*?)</a>", RegexOption.IGNORE_CASE).findAll(source)) {
                val title = stripTags(link.groupValues[2])
                val target = normalizePath(base, link.groupValues[1])
                if (title.isNotEmpty() && target.isNotEmpty() && !titles.containsKey(target)) {
                    titles[target] = title
                }
            }
        }
        return titles
    }

    private fun indexText(book: OpenedLocal) {
        val raw = try {
            File(book.path).readText()
        } catch (e: Throwable) {
            throw IllegalStateException(t("文本读取失败"))
        }
        val text = raw.replace("\r\n", "\n").replace("\r", "\n")
        val lines = text.split("\n")
        val heads = ArrayList<Int>()
        for (index in lines.indices) {
            if (isHeading(lines[index])) heads.add(index)
        }
        if (heads.size >= 2) {
            var cursor = 0
            for (index in heads.indices) {
                val start = heads[index]
                val end = if (index + 1 < heads.size) heads[index + 1] else lines.size
                val lead = if (start > cursor) lines.subList(cursor, start) else emptyList()
                if (lead.isNotEmpty() && index == 0 && plainLength(lead.joinToString("")) <= LOCAL_PREAMBLE_MERGE) {
                    pushText(book, lead + lines.subList(start, end), lines[start].trim())
                } else {
                    if (lead.isNotEmpty()) pushText(book, lead, "")
                    pushText(book, lines.subList(start, end), lines[start].trim())
                }
                cursor = end
            }
            if (cursor < lines.size) pushText(book, lines.subList(cursor, lines.size), "")
        }
        if (book.chapters.isEmpty()) {
            var cursor = 0
            while (cursor < text.length) {
                var end = minOf(text.length, cursor + LOCAL_TEXT_CHUNK)
                if (end < text.length) {
                    val next = text.indexOf('\n', end)
                    if (next > 0 && next - end < 2000) end = next + 1
                }
                pushText(book, text.substring(cursor, end).split("\n"), "")
                cursor = end
            }
        }
        if (book.chapters.isEmpty()) pushText(book, listOf(""), "")
    }

    private fun isHeading(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.isEmpty() || trimmed.length > 40) return false
        return Regex("^第[0-9零一二三四五六七八九十百千两]{1,12}[章节回卷篇集部]").containsMatchIn(trimmed)
    }

    private fun pushText(book: OpenedLocal, lines: List<String>, title: String) {
        val body = StringBuilder()
        for (line in lines) {
            if (line.trim().isEmpty()) continue
            body.append("<p>").append(escapeHtml(line)).append("</p>")
            if (body.length > LOCAL_TEXT_LIMIT) break
        }
        val html = body.toString()
        if (html.isEmpty() && title.isEmpty()) return
        val n = book.chapters.size + 1
        val label = if (title.isNotEmpty()) escapeHtml(title) else t("第 $n 节")
        book.texts.add("<div class=\"txt-body\">$html</div>")
        book.chapters.add(LocalChapter(n, if (title.isNotEmpty()) title else label, "txt:$n", plainLength(html)))
    }

    private fun indexPdf(book: OpenedLocal) {
        val pfd = ParcelFileDescriptor.open(File(book.path), ParcelFileDescriptor.MODE_READ_ONLY)
        val renderer = try {
            PdfRenderer(pfd)
        } catch (e: Throwable) {
            try {
                pfd.close()
            } catch (ignored: Throwable) {
            }
            throw IllegalStateException(t("PDF 解析失败"))
        }
        book.pfd = pfd
        book.pdf = renderer
        val total = renderer.pageCount
        for (index in 0 until total) {
            val n = index + 1
            book.chapters.add(LocalChapter(n, t("第 $n 页"), "page:$n", 0))
        }
    }

    private fun chapterJson(book: OpenedLocal, n: Int): JSONObject {
        val target = book.chapters.firstOrNull { it.n == n }
            ?: throw IllegalStateException(t("章节不存在"))
        val html = htmlOf(book, target)
        return JSONObject()
            .put("chapter", target.n)
            .put("title", target.title)
            .put("chars", if (target.chars > 0) target.chars else plainLength(html))
            .put("href", target.href)
            .put("html", html)
    }

    private fun htmlOf(book: OpenedLocal, chapter: LocalChapter): String = when (book.kind) {
        "epub" -> epubHtml(book, chapter)
        "txt" -> book.texts.getOrNull(chapter.n - 1) ?: t("<p>（本章为空）</p>")
        else -> "<div class=\"pdf-page\"><img src=\"${assetUrl(book.id, "page:${chapter.n}")}\" alt=\"\" /></div>"
    }

    private fun epubHtml(book: OpenedLocal, chapter: LocalChapter): String {
        val zip = book.zip ?: throw IllegalStateException(t("EPUB 未打开"))
        val source = try {
            zip.text(chapter.href)
        } catch (e: Throwable) {
            return t("<p>（本章读取失败）</p>")
        }
        val match = Regex("<body\\b[^>]*>([\\s\\S]*)</body>", RegexOption.IGNORE_CASE).find(source)
        val body = match?.groupValues?.getOrNull(1) ?: source
        return rewriteEpub(book, body, dirOf(chapter.href))
    }

    private fun spineIndex(book: OpenedLocal): Map<String, Int> {
        val index = HashMap<String, Int>()
        for (chapter in book.chapters) index[chapter.href] = chapter.n
        return index
    }

    private fun rewriteEpub(book: OpenedLocal, html: String, base: String): String {
        val spine = spineIndex(book)
        var out = mapTags(html, "link") { tag ->
            val href = attrOf(tag, "href")
            if (href.isEmpty()) tag
            else {
                val path = normalizePath(base, href)
                if (path.isEmpty()) tag else setAttr(tag, "href", assetUrl(book.id, path))
            }
        }
        out = mapTags(out, "a") { tag ->
            val href = attrOf(tag, "href")
            if (href.isEmpty()) tag
            else {
                val path = normalizePath(base, href)
                val target = spine[path]
                if (target == null) tag
                else setAttr(dropAttr(tag, "href"), "data-ch", "$target")
            }
        }
        for (name in listOf("img", "image", "source", "video", "audio", "script", "iframe")) {
            out = rewriteSources(book, out, base, name)
        }
        out = rewriteUrls(out, base, book.id)
        return out
    }

    private fun rewriteSources(book: OpenedLocal, html: String, base: String, name: String): String =
        mapTags(html, name) { tag ->
            var next = tag
            for (attr in listOf("src", "xlink:href", "poster", "data-src")) {
                val value = attrOf(next, attr)
                if (value.isEmpty()) continue
                val path = normalizePath(base, value)
                if (path.isNotEmpty()) next = setAttr(next, attr, assetUrl(book.id, path))
            }
            next
        }

    private fun rewriteUrls(text: String, base: String, id: String): String {
        val pattern = Regex("url\\(\\s*(['\"]?)([^'\")]+)\\1\\s*\\)", RegexOption.IGNORE_CASE)
        val out = StringBuilder()
        var last = 0
        for (match in pattern.findAll(text)) {
            val raw = match.groupValues[2]
            out.append(text, last, match.range.first)
            if (raw.startsWith("data:") || raw.startsWith("http:") || raw.startsWith("https:") ||
                raw.startsWith("//") || raw.startsWith("#")
            ) {
                out.append(match.value)
            } else {
                val path = normalizePath(base, raw)
                out.append(if (path.isEmpty()) match.value else "url(\"${assetUrl(id, path)}\")")
            }
            last = match.range.last + 1
        }
        out.append(text.substring(last))
        return out.toString()
    }

    private fun rewriteCss(id: String, css: String, base: String): String {
        val imports = Regex("@import\\s+(['\"])([^'\"]+)\\1", RegexOption.IGNORE_CASE)
            .replace(css, "@import url($1$2$1)")
        return rewriteUrls(imports, base, id)
    }

    private fun assetUrl(id: String, path: String): String {
        val encoded = try {
            URLEncoder.encode(path, "UTF-8").replace("+", "%20")
        } catch (e: Throwable) {
            path
        }
        return "$LOCAL_ORIGIN/api/lantai/v1/read/$id/asset?p=$encoded"
    }

    private fun pdfPage(book: OpenedLocal, page: Int): ByteArray {
        val dir = "${cacheBase()}/${hashOf(book.id)}"
        val target = File(dir, "$page.jpg")
        if (target.exists() && target.length() > 0) return target.readBytes()
        synchronized(pdfLock) {
            if (target.exists() && target.length() > 0) return target.readBytes()
            val renderer = book.pdf ?: throw IllegalStateException(t("PDF 未打开"))
            if (page < 1 || page > renderer.pageCount) throw IllegalStateException(t("页码超出范围"))
            val pdfPage = renderer.openPage(page - 1)
            try {
                val ratio = LOCAL_PAGE_WIDTH.toFloat() / maxOf(1, pdfPage.width)
                val width = if (ratio < 1f) (pdfPage.width * ratio).toInt().coerceAtLeast(1) else pdfPage.width
                val height = if (ratio < 1f) (pdfPage.height * ratio).toInt().coerceAtLeast(1) else pdfPage.height
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                bitmap.eraseColor(android.graphics.Color.WHITE)
                pdfPage.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                LocalFiles.ensureDir(dir)
                target.outputStream().use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out)
                }
                bitmap.recycle()
            } finally {
                pdfPage.close()
            }
            return target.readBytes()
        }
    }
}
