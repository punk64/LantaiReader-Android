package com.lantai.reader.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lantai.reader.common.Dp2
import com.lantai.reader.common.F
import com.lantai.reader.common.Tm
import com.lantai.reader.common.t
import com.lantai.reader.model.BookStat
import com.lantai.reader.model.DayStat
import com.lantai.reader.model.PrefKeys
import com.lantai.reader.model.Prefs
import com.lantai.reader.model.ReadingStats
import com.lantai.reader.model.Store
import com.lantai.reader.net.orphanSweep
import com.lantai.reader.net.ProgressOutbox
import com.lantai.reader.net.readingTracker
import com.lantai.reader.ui.comp.ActionBtn
import com.lantai.reader.ui.comp.EmptyView
import com.lantai.reader.ui.comp.ErrorView
import com.lantai.reader.ui.comp.GroupHead
import com.lantai.reader.ui.comp.LoadingView
import com.lantai.reader.ui.comp.NoteCard
import com.lantai.reader.ui.comp.Pill
import com.lantai.reader.ui.comp.ProgressBar
import com.lantai.reader.ui.comp.ScreenHead
import com.lantai.reader.ui.comp.ToggleRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private data class Metric(val value: String, val unit: String, val label: String)

private data class BarItem(
    val date: String,
    val label: String,
    val ratio: Float,
    val readRatio: Float,
    val listenRatio: Float,
    val today: Boolean
)

private data class HourItem(
    val hour: Int,
    val ratio: Float,
    val readRatio: Float,
    val listenRatio: Float,
    val durationMs: Long,
    val readMs: Long,
    val listenMs: Long,
    val days: Int,
    val avgMs: Long
)

private data class WeekItem(val label: String, val ratio: Float, val durationMs: Long)

private data class RankRow(
    val bookId: String,
    val title: String,
    val meta: String,
    val percent: Int
)

private data class RankGroup(val key: String, val title: String, val rows: List<RankRow>)

private val WEEK_LABEL = listOf("日", "一", "二", "三", "四", "五", "六")

private val GRAINS = listOf("week", "month", "year", "custom")

private fun grainLabelOf(g: String): String = when (g) {
    "week" -> t("周")
    "month" -> t("月")
    "year" -> t("年")
    else -> t("自定义")
}

private fun emptyMetrics(): List<Metric> = listOf(
    Metric("—", "", t("区间时长")),
    Metric("—", "", t("读书时长")),
    Metric("—", "", t("听书时长")),
    Metric("—", "", t("今日")),
    Metric("—", "", t("日均")),
    Metric("—", "", t("翻页数")),
    Metric("—", "", t("读过的书")),
    Metric("—", "", t("连续天数"))
)

@Composable
private fun MetricRow(items: List<Metric>) {
    val C = Tm.pal
    Row(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        items.forEachIndexed { index, item ->
            if (index > 0) {
                Box(Modifier.width(1.dp).height(34.dp).background(C.line))
            }
            Column(
                Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(item.value, fontSize = 19.sp, color = C.acc2)
                    if (item.unit.isNotEmpty()) {
                        Text(item.unit, fontSize = 10.sp, color = C.acc2, modifier = Modifier.padding(start = 2.dp))
                    }
                }
                Text(item.label, fontSize = 10.sp, color = C.tx4)
            }
        }
    }
}

@Composable
private fun MetricsCard(metrics: List<Metric>) {
    val C = Tm.pal
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Dp2.rM.dp))
            .background(C.bg1)
            .border(1.dp, C.line, RoundedCornerShape(Dp2.rM.dp))
    ) {
        MetricRow(metrics.take(4))
        Box(Modifier.fillMaxWidth().height(1.dp).background(C.line))
        MetricRow(metrics.drop(4))
    }
}

@Composable
private fun BarsCard(bars: List<BarItem>, peakText: String) {
    val C = Tm.pal
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Dp2.rM.dp))
            .background(C.bg1)
            .border(1.dp, C.line, RoundedCornerShape(Dp2.rM.dp))
            .padding(start = 14.dp, end = 14.dp, top = 16.dp, bottom = 12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            bars.forEach { item ->
                Column(
                    Modifier.weight(1f).height(106.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Spacer(Modifier.weight(1f))
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .height(max(4f, item.ratio * 84f).dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(C.bg4),
                        verticalArrangement = Arrangement.Bottom
                    ) {
                        if (item.listenRatio > 0f) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(max(1f, item.listenRatio * 84f).dp)
                                    .background(C.info)
                            )
                        }
                        if (item.readRatio > 0f) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(max(1f, item.readRatio * 84f).dp)
                                    .background(C.acc)
                            )
                        }
                    }
                    Text(
                        item.label,
                        fontSize = 9.sp,
                        color = if (item.today) C.acc2 else C.tx4,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
            }
        }
        Text(
            peakText,
            fontSize = 9.5f.sp,
            color = C.tx4,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
        )
    }
}

private fun hourRange(hour: Int): String {
    val next = (hour + 1) % 24
    val hh = if (hour < 10) "0$hour" else "$hour"
    val nn = if (next < 10) "0$next" else "$next"
    return "$hh:00–$nn:00"
}

@Composable
private fun HoursCard(
    hours: List<HourItem>,
    weekItems: List<WeekItem>,
    selectedHour: Int,
    onPick: (Int) -> Unit
) {
    val C = Tm.pal
    val peakHour = hours.maxByOrNull { it.durationMs }?.hour ?: -1
    val clicked = hours.firstOrNull { it.hour == selectedHour }
    val hasData = clicked != null && clicked.durationMs > 0
    val title = if (hasData && selectedHour == peakHour) "${t("峰值")} ${hourRange(selectedHour)}" else "${t("时段")} ${hourRange(selectedHour)}"
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Dp2.rM.dp))
            .background(C.bg1)
            .border(1.dp, C.line, RoundedCornerShape(Dp2.rM.dp))
            .padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 10.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            hours.forEach { item ->
                Column(
                    Modifier.weight(1f).height(60.dp).clickable { onPick(item.hour) },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Spacer(Modifier.weight(1f))
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .height(max(2f, item.ratio * 56f).dp)
                            .clip(RoundedCornerShape(1.dp))
                            .background(C.bg4),
                        verticalArrangement = Arrangement.Bottom
                    ) {
                        if (item.listenRatio > 0f) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(max(1f, item.listenRatio * 56f).dp)
                                    .background(C.info)
                            )
                        }
                        if (item.readRatio > 0f) {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(max(1f, item.readRatio * 56f).dp)
                                    .background(C.acc)
                            )
                        }
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            listOf("0", "6", "12", "18", "23").forEachIndexed { index, label ->
                if (index > 0) Spacer(Modifier.weight(1f))
                Text(label, fontSize = 9.sp, color = C.tx4)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            val parts = listOf(t("凌晨") + " 00–06", t("上午") + " 06–12", t("下午") + " 12–18", t("晚间") + " 18–24")
            parts.forEach { label ->
                Text(label, fontSize = 9.sp, color = C.tx4, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            }
        }
        Box(Modifier.fillMaxWidth().padding(top = 8.dp).height(1.dp).background(C.line))
        Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text(title, fontSize = 11.sp, color = C.tx)
            if (hasData && clicked != null) {
                Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("${t("累计")} ${F.shortDuration(clicked.durationMs)}", fontSize = 10.sp, color = C.tx3)
                    Text("${t("日均")} ${F.shortDuration(clicked.avgMs)}", fontSize = 10.sp, color = C.tx3)
                    Text("${t("天数")} ${clicked.days} ${t("天")}", fontSize = 10.sp, color = C.tx3)
                }
                if (clicked.listenMs > 0L) {
                    Text(
                        "${t("读书")} ${F.shortDuration(clicked.readMs)} · ${t("听书")} ${F.shortDuration(clicked.listenMs)}",
                        fontSize = 10.sp,
                        color = C.tx3,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            } else {
                Text(t("无"), fontSize = 10.sp, color = C.tx4, modifier = Modifier.padding(top = 4.dp))
            }
        }
        Text(t("按星期"), fontSize = 10.sp, color = C.tx3, modifier = Modifier.padding(top = 12.dp))
        Column(Modifier.fillMaxWidth().padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            weekItems.forEach { item ->
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(item.label, fontSize = 9.5f.sp, color = C.tx3, modifier = Modifier.width(28.dp))
                    Box(Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp)).background(C.bg4)) {
                        Box(Modifier.fillMaxWidth(item.ratio).height(4.dp).clip(RoundedCornerShape(2.dp)).background(C.acc))
                    }
                    Text(
                        F.shortDuration(item.durationMs),
                        fontSize = 9.5f.sp,
                        color = C.tx4,
                        textAlign = TextAlign.End,
                        modifier = Modifier.width(48.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun RangeBar(
    grain: String,
    rangeLabel: String,
    onPickGrain: (String) -> Unit,
    onShift: (Int) -> Unit
) {
    val C = Tm.pal
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GRAINS.forEach { item ->
                val active = grain == item
                Text(
                    grainLabelOf(item),
                    fontSize = 11.sp,
                    color = if (active) C.acc2 else C.tx3,
                    modifier = Modifier
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (active) C.bg3 else C.bg)
                        .border(1.dp, if (active) C.acc else C.line, RoundedCornerShape(9.dp))
                        .clickable { onPickGrain(item) }
                        .padding(horizontal = 12.dp, vertical = 5.dp)
                )
            }
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (grain != "custom") {
                Box(
                    Modifier
                        .width(32.dp)
                        .height(28.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onShift(-1) },
                    contentAlignment = Alignment.Center
                ) {
                    Text("‹", fontSize = 18.sp, color = C.tx2, textAlign = TextAlign.Center)
                }
            }
            Text(
                rangeLabel,
                fontSize = 12.sp,
                color = C.tx,
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.weight(1f)
            )
            if (grain != "custom") {
                Box(
                    Modifier
                        .width(32.dp)
                        .height(28.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onShift(1) },
                    contentAlignment = Alignment.Center
                ) {
                    Text("›", fontSize = 18.sp, color = C.tx2, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun RankCard(rank: List<RankRow>, onOpen: (RankRow) -> Unit) {
    val C = Tm.pal
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Dp2.rM.dp))
            .background(C.bg1)
            .border(1.dp, C.line, RoundedCornerShape(Dp2.rM.dp))
            .padding(horizontal = 13.dp)
    ) {
        rank.forEachIndexed { index, item ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onOpen(item) }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(11.dp)
            ) {
                Text("${index + 1}", fontSize = 11.sp, color = C.acc2, modifier = Modifier.width(14.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        if (item.title.isNotEmpty()) item.title else t("读取中…"),
                        fontSize = 12.5f.sp,
                        color = if (item.title.isNotEmpty()) C.tx else C.tx4,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        item.meta,
                        fontSize = 10.sp,
                        color = C.tx4,
                        maxLines = 1,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Box(
                    Modifier
                        .width(58.dp)
                        .height(3.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(C.bg4)
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth(item.percent / 100f)
                            .height(3.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(C.acc)
                    )
                }
            }
        }
    }
}

@Composable
private fun SyncIconBox(glyph: String) {
    val C = Tm.pal
    Box(
        Modifier
            .size(30.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(C.bg3),
        contentAlignment = Alignment.Center
    ) {
        Text(glyph, fontSize = 10.5f.sp, color = C.tx2, textAlign = TextAlign.Center)
    }
}

@Composable
fun StatsScreen() {
    val C = Tm.pal
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    var incognito by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf("") }
    var metrics by remember { mutableStateOf(emptyMetrics()) }
    var rangeText by remember { mutableStateOf("") }
    var bars by remember { mutableStateOf<List<BarItem>>(emptyList()) }
    var peakText by remember { mutableStateOf("") }
    var rankGroups by remember { mutableStateOf<List<RankGroup>>(emptyList()) }
    var sessions by remember { mutableStateOf(0) }
    var progress by remember { mutableStateOf(0) }
    var lastSyncAt by remember { mutableStateOf(0L) }
    var syncPhase by remember { mutableStateOf("idle") }
    var syncDone by remember { mutableStateOf(0) }
    var syncTotal by remember { mutableStateOf(0) }
    var syncSent by remember { mutableStateOf(0) }
    var syncDropped by remember { mutableStateOf(0) }
    var syncFailed by remember { mutableStateOf(0) }
    var syncRemain by remember { mutableStateOf(0) }
    var sweepNote by remember { mutableStateOf("") }
    var grain by remember { mutableStateOf("month") }
    var fromDate by remember { mutableStateOf("") }
    var toDate by remember { mutableStateOf("") }
    var recent by remember { mutableStateOf(true) }
    var hours by remember { mutableStateOf<List<HourItem>>(emptyList()) }
    var weekItems by remember { mutableStateOf<List<WeekItem>>(emptyList()) }
    var selectedHour by remember { mutableStateOf(-1) }
    val context = LocalContext.current

    fun dateText(cal: Calendar): String {
        val month = cal.get(Calendar.MONTH) + 1
        val day = cal.get(Calendar.DAY_OF_MONTH)
        return "${cal.get(Calendar.YEAR)}-${if (month < 10) "0$month" else "$month"}-${if (day < 10) "0$day" else "$day"}"
    }

    fun todayText(): String = dateText(Calendar.getInstance())

    fun daysAgoText(days: Int): String {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_MONTH, -days)
        return dateText(cal)
    }

    fun parseDate(text: String): Calendar {
        val cal = Calendar.getInstance()
        val parts = text.split("-")
        if (parts.size != 3) return cal
        val year = parts[0].toIntOrNull() ?: return cal
        val month = parts[1].toIntOrNull() ?: return cal
        val day = parts[2].toIntOrNull() ?: return cal
        cal.set(year, month - 1, day)
        return cal
    }

    fun rangeLabel(): String {
        if (recent) {
            if (grain == "week") return t("最近 7 天")
            if (grain == "month") return t("最近 30 天")
            if (grain == "year") return t("最近 365 天")
        }
        return "$fromDate ~ $toDate"
    }

    fun pickDate(current: String, onPick: (String) -> Unit) {
        val cal = if (current.length == 10) parseDate(current) else Calendar.getInstance()
        val dialog = android.app.DatePickerDialog(
            context,
            { _, year, month, day ->
                val picked = Calendar.getInstance()
                picked.set(year, month, day)
                onPick(dateText(picked))
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        )
        dialog.show()
    }

    fun weekOf(date: String): String {
        val parts = date.split("-")
        if (parts.size != 3) return ""
        val year = parts[0].toIntOrNull() ?: return ""
        val month = parts[1].toIntOrNull() ?: return ""
        val day = parts[2].toIntOrNull() ?: return ""
        val cal = Calendar.getInstance()
        cal.set(year, month - 1, day)
        return t(WEEK_LABEL[cal.get(Calendar.DAY_OF_WEEK) - 1])
    }

    fun thousands(value: Int): String {
        val text = "$value"
        val sb = StringBuilder()
        for (index in text.indices) {
            val rest = text.length - index
            sb.append(text[index])
            if (rest > 1 && rest % 3 == 1) sb.append(',')
        }
        return sb.toString()
    }

    fun durationValue(ms: Long): String {
        val hours = floor(ms / 3600000.0).toInt()
        return if (hours > 0) "$hours" else "${floor(ms / 60000.0).toInt()}"
    }

    fun durationUnit(ms: Long): String {
        val hours = floor(ms / 3600000.0).toInt()
        val minutes = (floor(ms / 60000.0).toInt()) % 60
        return if (hours > 0) "h ${minutes}m" else "m"
    }

    fun spanDays(from: String, to: String): Int {
        val start = parseDate(from.take(10))
        val end = parseDate(to.take(10))
        val days = Math.round((end.timeInMillis - start.timeInMillis) / 86400000.0).toInt() + 1
        return if (days > 0) days else 1
    }

    fun fillDays(raw: List<DayStat>, from: String, to: String): List<DayStat> {
        val fromKey = if (from.length >= 10) from.take(10) else ""
        val toKey = if (to.length >= 10) to.take(10) else ""
        if (fromKey.isEmpty() || toKey.isEmpty() || fromKey > toKey) return raw
        val map = HashMap<String, DayStat>()
        for (day in raw) map[day.date.take(10)] = day
        val out = ArrayList<DayStat>()
        val cursor = parseDate(fromKey)
        while (true) {
            val key = dateText(cursor)
            val hit = map[key]
            if (hit != null) {
                out.add(hit)
            } else {
                out.add(DayStat(date = key))
            }
            if (key >= toKey) break
            cursor.add(Calendar.DAY_OF_MONTH, 1)
        }
        return out
    }

    fun todayMs(days: List<DayStat>): Long {
        val key = todayText()
        var total = 0L
        for (day in days) {
            if (day.date.take(10) == key) total += day.durationMs
        }
        return total
    }

    fun streakDays(days: List<DayStat>): Int {
        val keys = HashSet<String>()
        for (day in days) if (day.durationMs > 0L || day.pagesRead > 0) keys.add(day.date.take(10))
        var count = 0
        val now = Calendar.getInstance()
        for (offset in 0 until 400) {
            val cal = Calendar.getInstance()
            cal.set(now.get(Calendar.YEAR), now.get(Calendar.MONTH), now.get(Calendar.DAY_OF_MONTH) - offset)
            if (keys.contains(dateText(cal))) count += 1 else if (offset > 0) break
        }
        return count
    }

    fun weekItemsOf(days: List<DayStat>): List<WeekItem> {
        val sums = LongArray(7)
        for (day in days) {
            val cal = parseDate(day.date.take(10))
            sums[cal.get(Calendar.DAY_OF_WEEK) - 1] += day.durationMs
        }
        val peak = sums.maxOrNull() ?: 0L
        val labels = listOf(t("周日"), t("周一"), t("周二"), t("周三"), t("周四"), t("周五"), t("周六"))
        return labels.mapIndexed { index, label ->
            WeekItem(label = label, durationMs = sums[index], ratio = if (peak > 0L) sums[index].toFloat() / peak else 0f)
        }
    }

    fun applyStats(stats: ReadingStats) {
        val days = fillDays(stats.days, stats.from, stats.to)
        val total = stats.totalDurationMs
        val today = todayMs(days)
        val average = total / spanDays(stats.from, stats.to)
        metrics = listOf(
            Metric(durationValue(total), durationUnit(total), t("区间时长")),
            Metric(durationValue(stats.totalReadDurationMs), durationUnit(stats.totalReadDurationMs), t("读书时长")),
            Metric(durationValue(stats.totalListenDurationMs), durationUnit(stats.totalListenDurationMs), t("听书时长")),
            Metric(durationValue(today), durationUnit(today), t("今日")),
            Metric(durationValue(average), durationUnit(average), t("日均")),
            Metric(thousands(stats.totalPagesRead), "", t("翻页数")),
            Metric("${stats.bookCount}", "", t("读过的书")),
            Metric("${streakDays(days)}", t("天"), t("连续天数"))
        )
        rangeText = if (stats.from.isNotEmpty() && stats.to.isNotEmpty()) {
            t("${stats.sessionCount} 次会话 · ${stats.from.take(10)} ~ ${stats.to.take(10)}")
        } else {
            t("${stats.sessionCount} 次会话")
        }
        var peak = 0L
        var sum = 0L
        for (day in days) {
            peak = max(peak, day.durationMs)
            sum += day.durationMs
        }
        val items = ArrayList<BarItem>()
        val todayKey = todayText()
        for (day in days) {
            val date = day.date.take(10)
            items.add(
                BarItem(
                    date = date,
                    label = weekOf(date),
                    ratio = if (peak > 0) (day.durationMs.toFloat() / peak) else 0f,
                    readRatio = if (peak > 0) (day.readDurationMs.toFloat() / peak) else 0f,
                    listenRatio = if (peak > 0) (day.listenDurationMs.toFloat() / peak) else 0f,
                    today = date == todayKey
                )
            )
        }
        bars = items
        peakText = if (days.isNotEmpty()) {
            t("最高 ${Math.round(peak / 60000.0)} 分钟 · 日均 ${Math.round(sum.toDouble() / days.size / 60000.0)} 分钟")
        } else {
            t("该区间没有阅读记录")
        }
        var hourPeak = 0L
        for (hour in stats.hours) {
            hourPeak = max(hourPeak, hour.durationMs)
        }
        val hourItems = ArrayList<HourItem>()
        for (hour in stats.hours) {
            hourItems.add(
                HourItem(
                    hour = hour.hour,
                    ratio = if (hourPeak > 0) (hour.durationMs.toFloat() / hourPeak) else 0f,
                    readRatio = if (hourPeak > 0) (hour.readDurationMs.toFloat() / hourPeak) else 0f,
                    listenRatio = if (hourPeak > 0) (hour.listenDurationMs.toFloat() / hourPeak) else 0f,
                    durationMs = hour.durationMs,
                    readMs = hour.readDurationMs,
                    listenMs = hour.listenDurationMs,
                    days = hour.days,
                    avgMs = hour.avgDurationMs
                )
            )
        }
        hours = hourItems
        val topHour = hourItems.maxByOrNull { it.durationMs }
        selectedHour = if (topHour != null && topHour.durationMs > 0L) topHour.hour else (hourItems.firstOrNull()?.hour ?: -1)
        weekItems = weekItemsOf(days)
    }

    fun rankRows(
        list: List<BookStat>,
        valueOf: (BookStat) -> Long,
        metaOf: (BookStat) -> String
    ): List<RankRow> {
        val head = list.take(10)
        val peak = if (head.isNotEmpty()) valueOf(head[0]) else 0L
        return head.map { stat ->
            RankRow(
                bookId = stat.bookId,
                title = stat.bookName,
                meta = metaOf(stat),
                percent = if (peak > 0) (valueOf(stat).toFloat() / peak * 100).roundToInt() else 0
            )
        }
    }

    fun loadRank(stats: ReadingStats) {
        val readList = stats.books.filter { it.readDurationMs > 0L }.sortedByDescending { it.readDurationMs }
        val listenList = stats.books.filter { it.listenDurationMs > 0L }.sortedByDescending { it.listenDurationMs }
        val totalList = stats.books.sortedByDescending { it.durationMs }
        rankGroups = listOf(
            RankGroup(
                key = "read",
                title = t("读书排行"),
                rows = rankRows(readList, { it.readDurationMs }) { stat ->
                    "${t("读书")} ${F.shortDuration(stat.readDurationMs)} · ${t("${stat.readPagesRead} 页")}"
                }
            ),
            RankGroup(
                key = "listen",
                title = t("听书排行"),
                rows = rankRows(listenList, { it.listenDurationMs }) { stat ->
                    "${t("听书")} ${F.shortDuration(stat.listenDurationMs)}"
                }
            ),
            RankGroup(
                key = "total",
                title = t("汇总排行"),
                rows = rankRows(totalList, { it.durationMs }) { stat ->
                    "${t("读书")} ${F.shortDuration(stat.readDurationMs)} · ${t("听书")} ${F.shortDuration(stat.listenDurationMs)} · ${t("${stat.pagesRead} 页")}"
                }
            )
        )
    }

    suspend fun refreshCounts() {
        sessions = readingTracker.pendingCount()
        progress = ProgressOutbox.count()
    }

    suspend fun reload() {
        loading = true
        error = ""
        try {
            val stats = Store.api.readingStats(fromDate, toDate)
            applyStats(stats)
            refreshCounts()
            loading = false
            loadRank(stats)
        } catch (e: Throwable) {
            error = e.message ?: ""
            metrics = emptyMetrics()
            bars = emptyList()
            hours = emptyList()
            rankGroups = emptyList()
            loading = false
        }
    }

    suspend fun loadRange() {
        reload()
    }

    fun pickCustom() {
        pickDate(fromDate) { start ->
            pickDate(toDate) { end ->
                grain = "custom"
                recent = false
                fromDate = if (start <= end) start else end
                toDate = if (start <= end) end else start
                scope.launch { loadRange() }
            }
        }
    }

    fun pickGrain(g: String) {
        if (g == "custom") {
            pickCustom()
            return
        }
        grain = g
        recent = true
        val span = if (g == "week") 6 else if (g == "month") 29 else 364
        toDate = todayText()
        fromDate = daysAgoText(span)
        scope.launch { loadRange() }
    }

    fun shiftPeriod(dir: Int) {
        if (grain == "custom") return
        val anchor = parseDate(toDate)
        val from = Calendar.getInstance()
        val to = Calendar.getInstance()
        from.timeInMillis = anchor.timeInMillis
        to.timeInMillis = anchor.timeInMillis
        if (grain == "week") {
            val offset = (anchor.get(Calendar.DAY_OF_WEEK) + 5) % 7
            from.add(Calendar.DAY_OF_MONTH, -offset + dir * 7)
            to.timeInMillis = from.timeInMillis
            to.add(Calendar.DAY_OF_MONTH, 6)
        } else if (grain == "month") {
            from.set(Calendar.DAY_OF_MONTH, 1)
            from.add(Calendar.MONTH, dir)
            to.timeInMillis = from.timeInMillis
            to.add(Calendar.MONTH, 1)
            to.add(Calendar.DAY_OF_MONTH, -1)
        } else {
            from.set(Calendar.DAY_OF_MONTH, 1)
            from.set(Calendar.MONTH, Calendar.JANUARY)
            from.add(Calendar.YEAR, dir)
            to.timeInMillis = from.timeInMillis
            to.set(Calendar.MONTH, Calendar.DECEMBER)
            to.set(Calendar.DAY_OF_MONTH, 31)
        }
        recent = false
        fromDate = dateText(from)
        toDate = dateText(to)
        scope.launch { loadRange() }
    }

    suspend fun refreshStats() {
        try {
            val stats = Store.api.readingStats(fromDate, toDate)
            applyStats(stats)
            loadRank(stats)
        } catch (e: Throwable) {
        }
    }

    fun busy(): Boolean = syncPhase == "detect" || syncPhase == "upload"

    fun syncLabel(): String = when (syncPhase) {
        "detect" -> t("检测中…")
        "upload" -> t("上报中…")
        "done" -> t("已同步")
        "fail" -> t("重试同步")
        else -> t("立即同步")
    }

    fun syncPercent(): Int {
        if (syncPhase == "done") return 100
        if (syncTotal <= 0) return if (syncPhase == "upload") 40 else 0
        return min(100, (syncDone.toFloat() / syncTotal * 100).roundToInt())
    }

    fun syncText(): String {
        if (syncPhase == "detect") return t("核对书架中已移除的书籍…")
        if (syncPhase == "upload") {
            return if (syncTotal > 0) t("上报 $syncDone / $syncTotal 条") else t("正在上报…")
        }
        if (syncPhase == "done") {
            var text = t("成功 $syncSent 条")
            if (syncDropped > 0) text += t(" · 丢弃 $syncDropped 条")
            return text
        }
        if (syncPhase == "fail") return t("未完成 · 仍积压 $syncRemain 条")
        return ""
    }

    fun lastSyncText(): String {
        if (lastSyncAt <= 0) return t("尚未同步")
        val iso = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(java.util.Date(lastSyncAt))
        return "${t("上次同步")} · ${F.ago(iso)}"
    }

    suspend fun syncNow() {
        if (busy()) return
        refreshCounts()
        syncTotal = sessions + progress
        syncDone = 0
        syncSent = 0
        syncDropped = 0
        syncFailed = 0
        syncRemain = syncTotal
        sweepNote = ""
        val session = Store.session
        if (!session.ready()) {
            syncPhase = "fail"
            return
        }
        syncPhase = "detect"
        val sweep = orphanSweep.run(session, Store.api)
        if (sweep.failed) {
            sweepNote = t("失效检测未完成，本轮只上报未失效的数据")
        } else if (sweep.books > 0) {
            sweepNote = t("${sweep.books} 本书已从兰台移除：丢弃会话 ${sweep.sessions} 条、进度 ${sweep.progress} 条、离线副本 ${sweep.offline} 本待清理")
            syncDropped += sweep.sessions + sweep.progress
        }
        refreshCounts()
        syncTotal = sessions + progress
        syncPhase = "upload"
        val sessionReport = readingTracker.flush(session) { done, _ -> syncDone = done }
        syncSent += sessionReport.sent
        syncDropped += sessionReport.dropped
        syncFailed += sessionReport.failed
        val base = sessionReport.sent + sessionReport.dropped
        val progressReport = ProgressOutbox.flush(session) { done, _ -> syncDone = base + done }
        syncSent += progressReport.sent
        syncDropped += progressReport.dropped
        syncFailed += progressReport.failed
        refreshCounts()
        syncRemain = sessions + progress
        syncDone = syncSent + syncDropped
        if (syncRemain > 0) {
            syncPhase = "fail"
            return
        }
        syncPhase = "done"
        lastSyncAt = System.currentTimeMillis()
        Prefs.write(PrefKeys.syncAt, "$lastSyncAt")
        refreshStats()
        delay(4000)
        if (syncPhase == "done") syncPhase = "idle"
    }

    suspend fun detectNow() {
        if (busy()) return
        syncPhase = "detect"
        syncSent = 0
        syncDropped = 0
        syncDone = 0
        syncTotal = 0
        sweepNote = ""
        val sweep = orphanSweep.run(Store.session, Store.api)
        refreshCounts()
        syncRemain = sessions + progress
        if (sweep.failed) {
            syncPhase = "fail"
            sweepNote = t("检测失败，请检查网络后重试")
            return
        }
        if (sweep.books > 0) {
            syncDropped = sweep.sessions + sweep.progress
            sweepNote = t("${sweep.books} 本书已从兰台移除：丢弃会话 ${sweep.sessions} 条、进度 ${sweep.progress} 条、离线副本 ${sweep.offline} 本待清理")
        } else {
            sweepNote = t("没有发现失效书籍")
        }
        syncPhase = "done"
        refreshStats()
        delay(4000)
        if (syncPhase == "done") syncPhase = "idle"
    }

    fun openBook(row: RankRow) {
        scope.launch {
            try {
                Store.selected = Store.api.book(row.bookId)
                Nav.push("book")
            } catch (e: Throwable) {
            }
        }
    }

    LaunchedEffect(Unit) {
        val stamp = Prefs.read(PrefKeys.syncAt)
        lastSyncAt = stamp.toLongOrNull() ?: 0L
        toDate = todayText()
        fromDate = daysAgoText(29)
        scope.launch { reload() }
    }

    Column(Modifier.fillMaxSize().background(C.bg)) {
        Column(Modifier.fillMaxWidth().statusBarsPadding()) {
            ScreenHead(
                title = t("阅读统计"),
                sub = t("客户端如实上报 · 读书/听书分开统计")
            )
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(horizontal = Dp2.page.dp)
                .padding(bottom = 100.dp)
        ) {
            when {
                loading -> Box(Modifier.fillMaxWidth().height(300.dp), contentAlignment = Alignment.Center) {
                    LoadingView(t("汇总阅读统计"))
                }

                error.isNotEmpty() -> Box(Modifier.fillMaxWidth().height(300.dp), contentAlignment = Alignment.Center) {
                    ErrorView(message = error, onRetry = { scope.launch { reload() } })
                }

                else -> {
                    RangeBar(
                        grain = grain,
                        rangeLabel = rangeLabel(),
                        onPickGrain = { pickGrain(it) },
                        onShift = { shiftPeriod(it) }
                    )
                    Text(
                        rangeText,
                        fontSize = 10.sp,
                        color = C.tx4,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                    Box(Modifier.padding(top = 12.dp)) { MetricsCard(metrics) }
                    GroupHead(title = t("每日时长"), meta = t("分钟"))
                    if (bars.isNotEmpty()) {
                        BarsCard(bars, peakText)
                    } else {
                        Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
                            EmptyView(
                                title = t("该区间没有阅读记录"),
                                hint = t("读几页书，这里会出现每日时长"),
                                glyph = "clock"
                            )
                        }
                    }
                    GroupHead(title = t("时段偏好"), meta = t("按会话开始时刻"))
                    if (hours.isNotEmpty()) {
                        HoursCard(hours, weekItems, selectedHour) { selectedHour = it }
                    } else {
                        Box(Modifier.fillMaxWidth().height(140.dp), contentAlignment = Alignment.Center) {
                            EmptyView(
                                title = t("暂无时段数据"),
                                hint = t("读几页书，这里会出现时段分布"),
                                glyph = "clock"
                            )
                        }
                    }
                    rankGroups.forEach { group ->
                        GroupHead(title = group.title, meta = "")
                        if (group.rows.isNotEmpty()) {
                            RankCard(group.rows) { openBook(it) }
                        } else {
                            Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                                EmptyView(
                                    title = t("近 30 天没有相关记录"),
                                    hint = t("翻页与时长都记在服务端"),
                                    glyph = "book"
                                )
                            }
                        }
                    }
                    GroupHead(title = t("同步与离线"))

                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Dp2.rM.dp))
                            .background(C.bg1)
                            .border(1.dp, C.line, RoundedCornerShape(Dp2.rM.dp))
                            .padding(horizontal = 13.dp)
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(11.dp)
                        ) {
                            SyncIconBox(t("会"))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(t("离线会话待补报"), fontSize = 12.5f.sp, color = C.tx, modifier = Modifier.fillMaxWidth())
                                Text(
                                    if (sessions > 0) t("$sessions 条 · 联网后自动上报") else t("无积压"),
                                    fontSize = 10.sp,
                                    color = C.tx4,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Pill(if (sessions > 0) t("待同步") else t("已同步"), if (sessions > 0) "warn" else "done")
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(11.dp)
                        ) {
                            SyncIconBox(t("进"))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(t("进度补报"), fontSize = 12.5f.sp, color = C.tx, modifier = Modifier.fillMaxWidth())
                                Text(
                                    if (progress > 0) t("$progress 条 · 断网时暂存本机") else t("无积压"),
                                    fontSize = 10.sp,
                                    color = C.tx4,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Pill(if (progress > 0) t("待同步") else t("已同步"), if (progress > 0) "warn" else "done")
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(11.dp)
                        ) {
                            SyncIconBox(t("幂"))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(t("幂等去重"), fontSize = 12.5f.sp, color = C.tx, modifier = Modifier.fillMaxWidth())
                                Text(
                                    t("同一会话重发不会重复计时"),
                                    fontSize = 10.sp,
                                    color = C.tx4,
                                    maxLines = 1,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            Pill(t("已启用"), "done")
                        }
                        Text(
                            lastSyncText(),
                            fontSize = 9.5f.sp,
                            color = C.tx4,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 9.dp)
                        )
                        ToggleRow(
                            glyph = "eyeOff",
                            title = t("隐身阅读"),
                            sub = t("该时段不写进度、不计时长"),
                            isOn = incognito,
                            onSwitch = { incognito = it }
                        )
                    }

                    Row(
                        Modifier.fillMaxWidth().padding(top = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(Modifier.weight(1f)) {
                            ActionBtn(label = syncLabel(), glyph = "sync", onTap = { scope.launch { syncNow() } })
                        }
                        Box(Modifier.weight(1f)) {
                            ActionBtn(label = t("检测失效"), glyph = "search", onTap = { scope.launch { detectNow() } })
                        }
                    }

                    if (syncPhase != "idle") {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp)
                                .clip(RoundedCornerShape(Dp2.rM.dp))
                                .background(C.bg1)
                                .border(1.dp, if (syncPhase == "fail") C.bad else C.line, RoundedCornerShape(Dp2.rM.dp))
                                .padding(horizontal = 13.dp, vertical = 11.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    syncLabel(),
                                    fontSize = 10.5f.sp,
                                    color = when (syncPhase) {
                                        "fail" -> C.bad
                                        "done" -> C.ok
                                        else -> C.acc2
                                    },
                                    modifier = Modifier.weight(1f)
                                )
                                if (syncPhase == "upload") {
                                    Text("${syncPercent()}%", fontSize = 10.sp, color = C.acc2)
                                }
                            }
                            if (syncPhase == "upload" || syncPhase == "done") {
                                ProgressBar(percent = syncPercent())
                            }
                            Text(
                                syncText(),
                                fontSize = 10.sp,
                                color = C.tx3,
                                maxLines = 2,
                                modifier = Modifier.fillMaxWidth()
                            )
                            if (syncPhase == "fail") {
                                Text(
                                    t("检查网络或登录状态后重试"),
                                    fontSize = 9.5f.sp,
                                    color = C.bad,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            if (sweepNote.isNotEmpty()) {
                                Text(
                                    sweepNote,
                                    fontSize = 9.5f.sp,
                                    color = C.tx4,
                                    maxLines = 3,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }

                    Box(Modifier.padding(top = 12.dp)) {
                        NoteCard(
                            t("统计只认服务端 reading/stats 的聚合结果，读书与听书分开统计；区间可选周/月/年与自定义，进入页面、切换区间或同步完成后刷新。读书时长含前台浏览文字与图片，听书时长为 TTS 朗读发声时长；时段偏好按会话开始时刻统计，隐身阅读不计入全局统计。离线产生的会话先落本机队列，联网后按幂等键补报，不会重复计时。同步前会先核对书籍是否仍在兰台，已移除书籍的会话、进度与离线副本直接丢弃。")
                        )
                    }
                    Spacer(Modifier.height(28.dp))
                }
            }
        }
    }
}
