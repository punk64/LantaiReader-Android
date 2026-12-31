package com.lantai.reader.net

import android.os.Build
import android.os.Handler
import android.os.Looper
import com.lantai.reader.common.J
import com.lantai.reader.data.ReadingRow
import com.lantai.reader.data.offlineDb
import com.lantai.reader.model.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

data class SessionFlushReport(
    val sent: Int = 0,
    val dropped: Int = 0,
    val failed: Int = 0,
    val remaining: Int = 0
)

private data class FlushOutcome(val confirmed: Int = 0, val dropped: Int = 0, val moved: Boolean = false)

private const val KEY_DEVICE = "deviceId"
private const val CLIENT = "lantai-android/0.1.0"
private const val HEARTBEAT_MS = 20000L
private const val FLUSH_BATCH = 100
private const val FLUSH_ROUNDS = 10
private const val SEAL_GAP_MS = 300000L
private const val STALE_MS = 1800000L
private const val MODE_READ = "read"
private const val MODE_LISTEN = "listen"

private fun iso(ms: Long): String {
    val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
    fmt.timeZone = TimeZone.getTimeZone("UTC")
    return fmt.format(Date(ms))
}

private fun missingBook(status: Int): Boolean = status == 404 || status == 410

private class Slot(val mode: String) {
    var clientId: String = ""
    var bookId: String = ""
    var startedAt: String = ""
    var startPage: Int = 0
    var lastPage: Int = 0
    var activeMs: Long = 0L
    var segmentAt: Long = 0L
    var hiddenAt: Long = 0L
    var timer: Runnable? = null
    var online: Boolean = true
    var incognito: Boolean = false
}

class ReadingSession {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val handler = Handler(Looper.getMainLooper())

    private var session: LtSession? = null
    private var deviceId = ""
    private var deviceName = ""
    private var flushing = false
    private var pendingListenMs = 0L
    private val readSlot = Slot(MODE_READ)
    private val listenSlot = Slot(MODE_LISTEN)

    private fun tick(slot: Slot): Runnable = object : Runnable {
        override fun run() {
            beat(slot)
            if (slot.timer != null) handler.postDelayed(this, HEARTBEAT_MS)
        }
    }

    fun attach(session: LtSession) {
        this.session = session
    }

    fun init() {
        var id = Prefs.read(KEY_DEVICE)
        if (id.isEmpty()) {
            id = UUID.randomUUID().toString()
            Prefs.write(KEY_DEVICE, id)
        }
        deviceId = id
        val model = Build.MODEL ?: ""
        deviceName = if (model.isNotEmpty()) model else "Android"
    }

    fun active(): Boolean = readSlot.clientId.isNotEmpty() || listenSlot.clientId.isNotEmpty()

    private fun slotOf(mode: String): Slot = if (mode == MODE_LISTEN) listenSlot else readSlot

    suspend fun start(book: String, page: Int, incognito: Boolean) {
        startMode(readSlot, book, page, incognito)
    }

    suspend fun listenStart(book: String, incognito: Boolean) {
        startMode(listenSlot, book, 0, incognito)
    }

    private suspend fun startMode(slot: Slot, book: String, page: Int, incognito: Boolean) {
        if (book.isEmpty() || deviceId.isEmpty()) return
        stopMode(slot)
        slot.incognito = incognito
        val previous = recover(book, slot.mode)
        val now = System.currentTimeMillis()
        if (previous != null) {
            slot.clientId = previous.clientId
            slot.startedAt = previous.startedAt
            slot.startPage = previous.startPage
            slot.activeMs = previous.durationMs
            slot.lastPage = if (previous.lastPage > page) previous.lastPage else page
            slot.incognito = previous.incognito
        } else {
            slot.clientId = UUID.randomUUID().toString()
            slot.startedAt = iso(now)
            slot.startPage = if (slot.mode == MODE_LISTEN) 0 else page
            slot.lastPage = if (slot.mode == MODE_LISTEN) 0 else page
            slot.activeMs = 0L
        }
        slot.bookId = book
        slot.segmentAt = if (slot.mode == MODE_LISTEN) 0L else now
        slot.hiddenAt = 0L
        slot.online = true
        if (slot.mode == MODE_LISTEN && pendingListenMs > 0L) {
            slot.activeMs += pendingListenMs
            pendingListenMs = 0L
        }
        persist(slot, "open")
        beat(slot)
        armTimer(slot)
    }

    fun track(page: Int) {
        val slot = readSlot
        if (slot.clientId.isEmpty() || page <= 0) return
        if (page <= slot.lastPage) return
        slot.lastPage = page
        scope.launch { persist(slot, "open") }
    }

    fun listenAccrue(deltaMs: Long) {
        if (deltaMs <= 0) return
        val slot = listenSlot
        if (slot.clientId.isEmpty()) {
            pendingListenMs += deltaMs
            return
        }
        slot.activeMs += deltaMs
        slot.segmentAt = 0L
        scope.launch { persist(slot, "open") }
    }

    fun pause() {
        pauseMode(readSlot)
    }

    private fun pauseMode(slot: Slot) {
        if (slot.clientId.isEmpty()) return
        accrue(slot)
        slot.segmentAt = 0L
        disarmTimer(slot)
        slot.hiddenAt = System.currentTimeMillis()
        scope.launch { persist(slot, "open") }
        beat(slot)
    }

    fun resume() {
        resumeMode(readSlot)
    }

    private fun resumeMode(slot: Slot) {
        if (slot.clientId.isEmpty()) {
            slot.hiddenAt = 0L
            return
        }
        val now = System.currentTimeMillis()
        val away = if (slot.hiddenAt > 0) now - slot.hiddenAt else 0L
        if (away > SEAL_GAP_MS) {
            val book = slot.bookId
            val page = slot.lastPage
            slot.hiddenAt = 0L
            scope.launch {
                stopMode(slot)
                startMode(slot, book, page, slot.incognito)
            }
            return
        }
        slot.hiddenAt = 0L
        slot.segmentAt = now
        armTimer(slot)
        beat(slot)
    }

    fun setForeground(value: Boolean) {
        if (value) resumeMode(readSlot) else pauseMode(readSlot)
    }

    suspend fun stop() {
        stopMode(readSlot)
    }

    suspend fun listenStop() {
        stopMode(listenSlot)
    }

    private suspend fun stopMode(slot: Slot) {
        if (slot.clientId.isEmpty()) return
        accrue(slot)
        slot.segmentAt = 0L
        disarmTimer(slot)
        val id = slot.clientId
        val book = slot.bookId
        val current = session
        var settled = false
        if (slot.online && current != null && current.ready()) {
            val beat = heartbeatOf(slot).toString()
            try {
                val beatStatus = current.sendJson("POST", "/api/lantai/v1/reading/heartbeat", beat, slot.incognito)
                if (missingBook(beatStatus)) settled = true
            } catch (e: Throwable) {
            }
            if (!settled) {
                val body = JSONObject().put("bookId", book).put("deviceId", deviceId).put("mode", slot.mode)
                    .put("endedAt", iso(System.currentTimeMillis())).toString()
                try {
                    val status = current.sendJson("POST", "/api/lantai/v1/reading/stop", body, slot.incognito)
                    settled = status in 200..299 || missingBook(status)
                } catch (e: Throwable) {
                    settled = false
                }
            }
        }
        if (settled) {
            try {
                offlineDb.dropReading(id)
            } catch (e: Throwable) {
            }
        } else {
            persist(slot, "pending")
        }
        clearSlot(slot)
        if (current != null && current.ready()) flush(current, null)
    }

    private fun clearSlot(slot: Slot) {
        slot.clientId = ""
        slot.bookId = ""
        slot.startedAt = ""
        slot.startPage = 0
        slot.lastPage = 0
        slot.activeMs = 0L
        slot.segmentAt = 0L
        slot.hiddenAt = 0L
        slot.online = true
    }

    suspend fun pendingCount(): Int = try {
        offlineDb.pendingReadingCount()
    } catch (e: Throwable) {
        0
    }

    suspend fun flush(session: LtSession, onTick: ((Int, Int) -> Unit)?): SessionFlushReport {
        var sent = 0
        var dropped = 0
        var failed = 0
        if (flushing || !session.ready() || deviceId.isEmpty()) {
            return SessionFlushReport(remaining = pendingCount())
        }
        flushing = true
        try {
            sealStale()
            val total = pendingCount()
            var done = 0
            var rounds = 0
            while (rounds < FLUSH_ROUNDS) {
                rounds++
                val rows = offlineDb.pendingReadings(FLUSH_BATCH)
                if (rows.isEmpty()) break
                val outcome = push(session, rows)
                sent += outcome.confirmed
                dropped += outcome.dropped
                done += outcome.confirmed + outcome.dropped
                onTick?.invoke(done, total)
                if (!outcome.moved) {
                    failed += 1
                    break
                }
            }
        } catch (e: Throwable) {
            failed += 1
        } finally {
            flushing = false
        }
        return SessionFlushReport(sent, dropped, failed, pendingCount())
    }

    private suspend fun push(session: LtSession, rows: List<ReadingRow>): FlushOutcome {
        val sessions = org.json.JSONArray()
        for (row in rows) {
            sessions.put(
                JSONObject()
                    .put("clientSessionId", row.clientId)
                    .put("bookId", row.bookId)
                    .put("startedAt", row.startedAt)
                    .put("endedAt", row.endedAt)
                    .put("durationMs", row.durationMs)
                    .put("startPage", row.startPage)
                    .put("lastPage", row.lastPage)
                    .put("pagesRead", row.pagesRead)
                    .put("client", CLIENT)
                    .put("mode", if (row.mode.isEmpty()) MODE_READ else row.mode)
                    .put("incognito", row.incognito)
            )
        }
        val body = JSONObject()
            .put("device", JSONObject().put("id", deviceId).put("name", deviceName))
            .put("sessions", sessions)
            .toString()
        val response = try {
            session.request("POST", "/api/lantai/v1/reading/sync", body)
        } catch (e: Throwable) {
            return FlushOutcome()
        }
        if (response.status < 200 || response.status >= 300) return FlushOutcome()
        val map = try {
            JSONObject(session.decodeText(response.bytes))
        } catch (e: Throwable) {
            return FlushOutcome()
        }
        val confirmed = J.strList(map, "confirmed")
        var count = 0
        for (id in confirmed) {
            try {
                offlineDb.dropReading(id)
                count++
            } catch (e: Throwable) {
            }
        }
        val rejected = J.objList(map, "rejected")
        var dropped = 0
        for (item in rejected) {
            if (reject(J.str(item, "clientSessionId"), J.str(item, "reason"))) dropped++
        }
        return FlushOutcome(count, dropped, true)
    }

    private suspend fun reject(client: String, reason: String): Boolean {
        if (client.isEmpty()) return false
        return try {
            if (reason == "future_timestamp") {
                false
            } else if (reason == "duration_mismatch") {
                val rows = offlineDb.pendingReadings(FLUSH_BATCH)
                val hit = rows.firstOrNull { it.clientId == client }
                if (hit != null && hit.retry < 1) {
                    offlineDb.bumpReading(client)
                    false
                } else {
                    offlineDb.dropReading(client)
                    true
                }
            } else {
                offlineDb.dropReading(client)
                true
            }
        } catch (e: Throwable) {
            false
        }
    }

    private suspend fun sealStale() {
        for (mode in listOf(MODE_READ, MODE_LISTEN)) {
            val slot = slotOf(mode)
            val row = try {
                offlineDb.openReading(mode)
            } catch (e: Throwable) {
                null
            } ?: continue
            if (slot.clientId.isNotEmpty() && row.clientId == slot.clientId) continue
            if (System.currentTimeMillis() - row.at < STALE_MS) continue
            sealRow(row, row.at)
        }
    }

    private suspend fun recover(book: String, mode: String): ReadingRow? {
        val row = try {
            offlineDb.openReading(mode)
        } catch (e: Throwable) {
            null
        } ?: return null
        if (row.bookId == book && row.clientId.isNotEmpty()) return row
        sealRow(row, System.currentTimeMillis())
        return null
    }

    private suspend fun sealRow(row: ReadingRow, endMs: Long) {
        val sealed = row.copy(
            endedAt = iso(endMs),
            pagesRead = if (row.mode == MODE_LISTEN) 0 else (if (row.lastPage > row.startPage) row.lastPage - row.startPage else 0),
            state = "pending",
            at = System.currentTimeMillis()
        )
        try {
            offlineDb.saveReading(sealed)
        } catch (e: Throwable) {
        }
    }

    private fun accrue(slot: Slot) {
        if (slot.segmentAt <= 0) return
        val now = System.currentTimeMillis()
        val delta = now - slot.segmentAt
        if (delta > 0) slot.activeMs += delta
        slot.segmentAt = now
    }

    private suspend fun persist(slot: Slot, state: String) {
        if (slot.clientId.isEmpty()) return
        val listen = slot.mode == MODE_LISTEN
        val pages = if (listen) 0 else (if (slot.lastPage > slot.startPage) slot.lastPage - slot.startPage else 0)
        val row = ReadingRow(
            clientId = slot.clientId,
            bookId = slot.bookId,
            startedAt = slot.startedAt,
            endedAt = if (state == "open") "" else iso(System.currentTimeMillis()),
            durationMs = slot.activeMs,
            startPage = if (listen) 0 else slot.startPage,
            lastPage = if (listen) 0 else slot.lastPage,
            pagesRead = pages,
            mode = slot.mode,
            state = state,
            retry = 0,
            incognito = slot.incognito,
            at = System.currentTimeMillis()
        )
        try {
            offlineDb.saveReading(row)
        } catch (e: Throwable) {
        }
    }

    private fun heartbeatOf(slot: Slot): JSONObject = JSONObject()
        .put("bookId", slot.bookId)
        .put("page", if (slot.mode == MODE_LISTEN) 0 else slot.lastPage)
        .put("deviceId", deviceId)
        .put("deviceName", deviceName)
        .put("client", CLIENT)
        .put("mode", slot.mode)
        .put("elapsedMs", slot.activeMs)
        .put("startedAt", slot.startedAt)

    private fun beat(slot: Slot) {
        if (slot.clientId.isEmpty()) return
        accrue(slot)
        val current = session
        val body = heartbeatOf(slot).toString()
        val id = slot.clientId
        scope.launch {
            persist(slot, "open")
            if (!slot.online || current == null || !current.ready()) {
                slot.online = false
                return@launch
            }
            val status = try {
                current.sendJson("POST", "/api/lantai/v1/reading/heartbeat", body, slot.incognito)
            } catch (e: Throwable) {
                slot.online = false
                return@launch
            }
            if (missingBook(status)) {
                discard(id, slot)
                return@launch
            }
            slot.online = status in 200..299
        }
    }

    private suspend fun discard(id: String, slot: Slot) {
        if (id.isEmpty() || slot.clientId != id) return
        accrue(slot)
        slot.segmentAt = 0L
        disarmTimer(slot)
        clearSlot(slot)
        try {
            offlineDb.dropReading(id)
        } catch (e: Throwable) {
        }
    }

    private fun armTimer(slot: Slot) {
        if (slot.timer != null) return
        val task = tick(slot)
        slot.timer = task
        handler.postDelayed(task, HEARTBEAT_MS)
    }

    private fun disarmTimer(slot: Slot) {
        val task = slot.timer ?: return
        slot.timer = null
        handler.removeCallbacks(task)
    }
}

val readingTracker: ReadingSession = ReadingSession()
