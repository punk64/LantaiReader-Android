package com.lantai.reader.net

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.lantai.reader.LtApp
import com.lantai.reader.common.J
import com.lantai.reader.common.t
import com.lantai.reader.model.PrefKeys
import com.lantai.reader.model.Prefs
import com.lantai.reader.model.Store
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

object TtsService {
    private class Mod(val speed: Float, val pitch: Float, val volume: Float, val gap: Int)

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private var tts: TextToSpeech? = null
    private var creating = false
    private var engineNames: List<String?> = emptyList()
    private var engineIndex = 0
    private var ready = false
    private var items: List<String> = emptyList()
    private var mods: List<Mod> = emptyList()
    private var idx = 0
    private var total = 0
    private var cum: LongArray = LongArray(0)
    private var totalMsValue: Long = 0L
    private var speed = 1.0f
    private var gap = 200
    private var running = false
    private var paused = false
    private var tone = 0
    private var toneLoaded = false
    private var toneList: List<Pair<Voice, Boolean>> = emptyList()
    private var stopping = false
    private var voiceAt = 0L
    private var pendingStart: String? = null
    private val pendingReady = ArrayList<(Boolean) -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    private var advanceTask: Runnable? = null
    private var title = ""
    private var sub = ""
    private var focusReq: AudioFocusRequest? = null
    private var ducked = false
    private var focusLossPaused = false

    var notify: ((String) -> Unit)? = null
    var onBar: ((Int, Int, Boolean, Boolean) -> Unit)? = null

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                if (running && !paused) {
                    settleVoice()
                    paused = true
                    focusLossPaused = true
                    cancelAdvance()
                    tts?.stop()
                    publish()
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (focusLossPaused && running && paused) {
                    focusLossPaused = false
                    ducked = false
                    paused = false
                    speakAt(idx)
                    publish()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                ducked = true
            }
        }
    }

    private fun publish() {
        onBar?.invoke(if (idx < 0) 0 else idx, items.size, running && !paused, items.isNotEmpty())
        TtsForegroundService.refresh(LtApp.instance, title, sub, idx, total, running && !paused)
    }

    private fun settleVoice() {
        if (voiceAt > 0L) {
            val spent = System.currentTimeMillis() - voiceAt
            voiceAt = 0L
            if (spent > 0L) readingTracker.listenAccrue(spent)
        }
    }

    fun position(): Int = idx

    fun count(): Int = items.size

    fun playing(): Boolean = running && !paused

    private fun clamp(v: Float, lo: Float, hi: Float): Float = v.coerceIn(lo, hi)

    private fun requestFocus(ctx: Context) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (focusReq == null) {
                focusReq = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setOnAudioFocusChangeListener(focusListener)
                    .build()
            }
            focusReq?.let { am.requestAudioFocus(it) }
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        }
    }

    private fun abandonFocus(ctx: Context) {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusReq?.let { am.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(focusListener)
        }
        ducked = false
        focusLossPaused = false
    }

    private fun cancelAdvance() {
        advanceTask?.let { main.removeCallbacks(it) }
        advanceTask = null
    }

    private fun ensure(ctx: Context = LtApp.instance, onReady: ((Boolean) -> Unit)? = null) {
        if (onReady != null) pendingReady.add(onReady)
        if (tts != null) {
            if (ready) {
                val list = ArrayList(pendingReady)
                pendingReady.clear()
                list.forEach { it(true) }
            }
            return
        }
        if (creating) return
        creating = true
        val names = ArrayList<String?>()
        names.add(null)
        try {
            val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
            for (ri in ctx.packageManager.queryIntentServices(intent, 0)) {
                val pkg = ri.serviceInfo?.packageName
                if (!pkg.isNullOrEmpty() && !names.contains(pkg)) names.add(pkg)
            }
        } catch (e: Throwable) {
        }
        engineNames = names
        engineIndex = 0
        openEngine(ctx)
    }

    private fun openEngine(ctx: Context) {
        if (engineIndex >= engineNames.size) {
            creating = false
            ready = false
            pendingStart = null
            val list = ArrayList(pendingReady)
            pendingReady.clear()
            list.forEach { it(false) }
            push(JSONObject().put("type", "err").put("msg", t("引擎创建失败")).toString())
            return
        }
        val name = engineNames[engineIndex]
        engineIndex += 1
        val box = arrayOfNulls<TextToSpeech>(1)
        val listener = TextToSpeech.OnInitListener { status ->
            val eng = box[0]
            if (status == TextToSpeech.SUCCESS && eng != null) {
                creating = false
                ready = true
                tts = eng
                eng.language = Locale.CHINA
                eng.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        if (utteranceId == "lt-once") return
                        if (!stopping && running && !paused) voiceAt = System.currentTimeMillis()
                    }

                    override fun onDone(utteranceId: String?) {
                        if (utteranceId != "lt-once") settleVoice()
                        if (stopping || !running || paused) return
                        advance()
                    }

                    @Deprecated("deprecated in API 21")
                    override fun onError(utteranceId: String?) {
                        fail()
                    }

                    override fun onError(utteranceId: String?, errorCode: Int) {
                        fail()
                    }
                })
                refreshTones()
                restoreTone()
                val list = ArrayList(pendingReady)
                pendingReady.clear()
                list.forEach { it(true) }
                pendingStart?.let { start(it, ctx) }
                pendingStart = null
            } else {
                if (eng != null) {
                    try {
                        eng.shutdown()
                    } catch (e: Throwable) {
                    }
                }
                openEngine(ctx)
            }
        }
        try {
            val eng = if (name == null) TextToSpeech(ctx, listener) else TextToSpeech(ctx, listener, name)
            box[0] = eng
        } catch (e: Throwable) {
            openEngine(ctx)
        }
    }

    private fun parseMods(raw: JSONArray, count: Int): List<Mod> {
        val out = ArrayList<Mod>(count)
        for (i in 0 until count) {
            val o = raw.optJSONObject(i)
            out.add(
                if (o == null) {
                    Mod(speed, 1.0f, 1.0f, gap)
                } else {
                    Mod(
                        clamp(J.dbl(o, "speed").toFloat().let { if (it <= 0f) speed else it }, 0.5f, 2f),
                        clamp(J.dbl(o, "pitch").toFloat().let { if (it <= 0f) 1.0f else it }, 0.5f, 2f),
                        clamp(J.dbl(o, "volume").toFloat(), 0f, 2f),
                        J.dbl(o, "gap").toInt().coerceIn(0, 1200)
                    )
                }
            )
        }
        return out
    }

    private fun modAt(i: Int): Mod = mods.getOrNull(i) ?: Mod(speed, 1.0f, 1.0f, gap)

    private fun estMs(i: Int): Long {
        val m = modAt(i)
        val rate = if (m.speed > 0f) m.speed else 1f
        return Math.round(items[i].length * 220.0 / rate) + m.gap.toLong()
    }

    private fun buildCum() {
        cum = LongArray(items.size)
        var acc = 0L
        for (i in items.indices) {
            cum[i] = acc
            acc += estMs(i)
        }
        totalMsValue = acc
    }

    fun positionMs(): Long = if (idx in cum.indices) cum[idx] else 0L

    fun totalMs(): Long = totalMsValue

    fun seekMs(ms: Long) {
        if (items.isEmpty() || ms <= 0) return
        var target = 0
        for (i in 1 until cum.size) {
            if (cum[i] <= ms) target = i else break
        }
        seek(target)
    }

    fun start(json: String, ctx: Context = LtApp.instance) {
        val body = J.parse(json)
        val arr = J.arr(body, "items")
        val list = ArrayList<String>(arr.length())
        for (i in 0 until arr.length()) {
            val v = arr.opt(i)
            if (v is String && v.isNotEmpty()) list.add(v)
        }
        if (list.isEmpty()) {
            push(JSONObject().put("type", "err").put("msg", t("没有可朗读的文字")).toString())
            return
        }
        if (!ready) {
            pendingStart = json
            ensure(ctx)
            return
        }
        val bodySpeed = J.dbl(body, "speed").toFloat().let { if (it <= 0f) 1.0f else clamp(it, 0.5f, 2f) }
        val bodyGap = J.dbl(body, "gap").toInt().coerceIn(0, 1200)
        val bodyMods = parseMods(J.arr(body, "mods"), list.size)
        val retune = J.bool(body, "retune")
        if (retune && running && items.size == list.size) {
            speed = bodySpeed
            gap = bodyGap
            items = list
            mods = bodyMods
            buildCum()
            if (!paused) speakAt(idx)
            return
        }
        cancelAdvance()
        val rawTitle = J.str(body, "title")
        val rawSub = J.str(body, "sub")
        if (rawTitle.isNotEmpty()) title = rawTitle
        if (rawSub.isNotEmpty()) sub = rawSub
        items = list
        mods = bodyMods
        total = list.size
        speed = bodySpeed
        gap = bodyGap
        buildCum()
        idx = J.num(body, "from").coerceIn(0, total - 1)
        paused = false
        running = true
        stopping = false
        voiceAt = 0L
        scope.launch { readingTracker.listenStart(Store.readerBookId, Store.readerIncognito) }
        requestFocus(ctx)
        speakAt(idx)
    }

    private fun speakAt(i: Int) {
        val engine = tts ?: return
        if (!ready) {
            push(JSONObject().put("type", "err").put("msg", t("引擎创建失败")).toString())
            return
        }
        if (i < 0 || i >= items.size) {
            finish()
            return
        }
        cancelAdvance()
        idx = i
        applyTone(engine)
        val mod = modAt(i)
        engine.setSpeechRate(mod.speed)
        engine.setPitch(mod.pitch)
        val params = android.os.Bundle()
        params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, if (ducked) 0.25f else mod.volume)
        val spoke = engine.speak(items[i], TextToSpeech.QUEUE_FLUSH, params, "lt-$i")
        if (spoke == TextToSpeech.ERROR) {
            fail()
            return
        }
        TtsForegroundService.start(LtApp.instance, title, sub)
        push(JSONObject().put("type", "start").put("idx", i).put("total", total).toString())
        publish()
    }

    private fun advance() {
        val next = idx + 1
        if (next >= items.size) {
            finish()
            return
        }
        val task = Runnable {
            advanceTask = null
            if (stopping || !running || paused) return@Runnable
            speakAt(next)
        }
        advanceTask = task
        main.postDelayed(task, modAt(idx).gap.toLong())
    }

    private fun finish() {
        settleVoice()
        running = false
        scope.launch { readingTracker.listenStop() }
        abandonFocus(LtApp.instance)
        TtsForegroundService.stop(LtApp.instance)
        push(JSONObject().put("type", "end").put("idx", items.size - 1).toString())
        publish()
    }

    private fun fail() {
        if (stopping) return
        settleVoice()
        cancelAdvance()
        running = false
        scope.launch { readingTracker.listenStop() }
        abandonFocus(LtApp.instance)
        TtsForegroundService.stop(LtApp.instance)
        push(JSONObject().put("type", "err").put("msg", t("播报失败")).toString())
        publish()
    }

    private fun restoreTone() {
        if (toneLoaded) return
        toneLoaded = true
        val raw = Prefs.read(PrefKeys.ttsTone)
        if (raw.isEmpty()) return
        val at = toneList.indexOfFirst { it.first.name == raw }
        if (at >= 0) tone = at
    }

    private fun refreshTones() {
        val engine = tts ?: return
        val list = ArrayList<Pair<Voice, Boolean>>()
        try {
            val voices = engine.voices ?: emptySet()
            for (v in voices) {
                if (v.locale.language != "zh") continue
                val notInstalled = v.features?.contains("notInstalled") == true
                list.add(v to !notInstalled)
            }
        } catch (e: Throwable) {
        }
        list.sortBy { !it.second }
        toneList = list
        if (tone >= toneList.size) tone = 0
    }

    private fun applyTone(engine: TextToSpeech) {
        val entry = toneList.getOrNull(tone) ?: return
        if (!entry.second) return
        try {
            engine.voice = entry.first
        } catch (e: Throwable) {
        }
    }

    fun pause() {
        if (!running || paused) return
        settleVoice()
        cancelAdvance()
        paused = true
        tts?.stop()
        push(JSONObject().put("type", "pause").put("idx", idx).toString())
        publish()
    }

    fun resume() {
        if (!running || !paused) return
        paused = false
        speakAt(idx)
    }

    fun toggle() {
        if (running && !paused) pause() else resume()
    }

    fun next() {
        seek(idx + 1)
    }

    fun prev() {
        seek(idx - 1)
    }

    fun seek(i: Int) {
        if (items.isEmpty()) return
        settleVoice()
        cancelAdvance()
        stopping = true
        try {
            tts?.stop()
        } catch (e: Throwable) {
        }
        stopping = false
        running = true
        paused = false
        speakAt(i.coerceIn(0, items.size - 1))
    }

    fun stop() {
        settleVoice()
        scope.launch { readingTracker.listenStop() }
        stopping = true
        running = false
        paused = false
        cancelAdvance()
        abandonFocus(LtApp.instance)
        items = emptyList()
        mods = emptyList()
        cum = LongArray(0)
        totalMsValue = 0L
        idx = 0
        TtsForegroundService.stop(LtApp.instance)
        try {
            tts?.stop()
        } catch (e: Throwable) {
        }
        stopping = false
        push(JSONObject().put("type", "stop").toString())
        publish()
    }

    fun once(text: String, params: String = "", ctx: Context = LtApp.instance) {
        if (text.isEmpty()) return
        if (!ready) {
            ensure(ctx) { ok -> if (ok) once(text, params, ctx) }
            return
        }
        val engine = tts ?: return
        applyTone(engine)
        var r = speed
        var p = 1.0f
        var v = 1.0f
        try {
            val o = J.parse(params)
            val rs = J.dbl(o, "speed").toFloat()
            if (rs > 0f) r = clamp(rs, 0.5f, 2f)
            val rp = J.dbl(o, "pitch").toFloat()
            if (rp > 0f) p = clamp(rp, 0.5f, 2f)
            val rv = J.dbl(o, "volume").toFloat()
            if (rv >= 0f) v = clamp(rv, 0f, 2f)
        } catch (e: Throwable) {
        }
        engine.setSpeechRate(r)
        engine.setPitch(p)
        val params = android.os.Bundle()
        params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, v)
        if (engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, "lt-once") == TextToSpeech.ERROR) {
            push(JSONObject().put("type", "err").put("msg", t("播报失败")).toString())
        }
    }

    fun voicesJson(): String {
        val arr = JSONArray()
        for ((voice, ok) in toneList) {
            arr.put(
                JSONObject()
                    .put("name", voice.name)
                    .put("tone", voice.name)
                    .put("lang", voice.locale.toLanguageTag())
                    .put("ready", ok)
            )
        }
        return arr.toString()
    }

    fun toneNow(): String = toneList.getOrNull(tone)?.first?.name ?: ""

    fun setTone(n: Int) {
        if (toneList.isEmpty()) return
        tone = n.coerceIn(0, toneList.size - 1)
        val name = toneList[tone].first.name
        Prefs.write(PrefKeys.ttsTone, name)
        applyTone(tts ?: return)
        push(JSONObject().put("type", "tone").put("tone", toneNow()).toString())
    }

    fun reloadVoices() {
        ensure()
        refreshTones()
    }

    fun loadVoices() {
        ensure()
        refreshTones()
        push(JSONObject().put("type", "voices").put("list", JSONArray(voicesJson())).toString())
    }

    private fun push(json: String) {
        notify?.invoke(json)
    }
}
