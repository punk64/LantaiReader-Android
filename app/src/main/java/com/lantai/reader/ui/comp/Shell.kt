package com.lantai.reader.ui.comp

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Image
import androidx.compose.material3.Switch
import androidx.compose.foundation.Image
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.tween
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lantai.reader.R
import com.lantai.reader.common.Dp2
import com.lantai.reader.common.Glyph
import com.lantai.reader.common.Tm
import com.lantai.reader.common.t
import androidx.compose.animation.core.EaseOut
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.round

val Disp = FontFamily.Serif
val Mono = FontFamily.Monospace

fun isGlyphIcon(glyph: String): Boolean = glyph.isNotEmpty() && glyph[0].code < 128

data class TabItem(val label: String, val icon: String)

fun tabs(): List<TabItem> = listOf(
    TabItem(t("首页"), "home"),
    TabItem(t("书库"), "library"),
    TabItem(t("统计"), "chart"),
    TabItem(t("我的"), "user")
)

@Composable
fun ScreenHead(
    title: String = "",
    sub: String = "",
    back: String = "",
    action: String = "",
    actionIcon: String = "",
    actionOn: Boolean = false,
    actionIcon2: String = "",
    actionOn2: Boolean = false,
    actionIcon3: String = "",
    actionOn3: Boolean = false,
    brand: Boolean = false,
    titleSize: Float = 18f,
    onBack: () -> Unit = {},
    onAction: () -> Unit = {},
    onAction2: () -> Unit = {},
    onAction3: () -> Unit = {}
) {
    val C = Tm.pal
    Column(
        Modifier
            .fillMaxWidth()
            .background(C.glass)
            .drawBehind {
                val h = 1.dp.toPx()
                drawRect(C.line, topLeft = Offset(0f, size.height - h), size = androidx.compose.ui.geometry.Size(size.width, h))
            }
            .padding(start = Dp2.page.dp, end = Dp2.page.dp, top = 12.dp, bottom = 11.dp)
    ) {
        if (back.isNotEmpty()) {
            Row(
                Modifier
                    .height(26.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onBack() }
                    .padding(start = 4.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Glyph("back", 16.dp, C.tx2)
                Text(back, fontSize = 12.5.sp, color = C.tx2)
            }
            Spacer(Modifier.height(4.dp))
        }

        Row(
            Modifier.fillMaxWidth().heightIn(min = 33.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (brand) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    Image(
                        painter = painterResource(R.drawable.logo_lantai),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(31.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .border(1.dp, C.accLine, RoundedCornerShape(9.dp))
                    )
                    Column {
                        Text(
                            t("兰台阅读"),
                            fontSize = 17.sp,
                            fontFamily = Disp,
                            letterSpacing = 3.sp,
                            color = C.acc2
                        )
                        Text(
                            "LANTAI READER",
                            fontSize = 8.sp,
                            fontFamily = Mono,
                            letterSpacing = 2.sp,
                            color = C.tx4,
                            modifier = Modifier.padding(top = 1.dp)
                        )
                    }
                }
            } else {
                Text(
                    title,
                    fontSize = titleSize.sp,
                    fontFamily = Disp,
                    letterSpacing = 1.sp,
                    color = C.tx,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(Modifier.weight(1f))

            if (actionIcon3.isNotEmpty()) {
                HeadBtn(actionIcon3, actionOn3, onAction3)
            }
            if (actionIcon2.isNotEmpty()) {
                HeadBtn(actionIcon2, actionOn2, onAction2)
            }
            if (actionIcon.isNotEmpty()) {
                HeadBtn(actionIcon, actionOn, onAction, bordered = true)
            }
            if (action.isNotEmpty()) {
                Text(
                    action,
                    fontSize = 11.5.sp,
                    color = C.acc,
                    modifier = Modifier
                        .clip(RoundedCornerShape(Dp2.rS.dp))
                        .background(C.accBg)
                        .clickable { onAction() }
                        .padding(horizontal = 11.dp, vertical = 6.dp)
                )
            }
        }

        if (brand && title.isNotEmpty()) {
            Text(
                title,
                fontSize = 21.sp,
                fontFamily = Disp,
                letterSpacing = 1.2.sp,
                fontWeight = FontWeight.Medium,
                color = C.tx,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            )
        }

        if (sub.isNotEmpty()) {
            Text(
                sub,
                fontSize = 11.5.sp,
                color = C.tx3,
                modifier = Modifier.fillMaxWidth().padding(top = 3.dp)
            )
        }
    }
}

@Composable
private fun HeadBtn(icon: String, on: Boolean, tap: () -> Unit, bordered: Boolean = false) {
    val C = Tm.pal
    Box(
        Modifier
            .size(33.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (on) C.accBg else Color.Transparent)
            .then(if (bordered) Modifier.border(1.dp, if (on) C.accLine else Color.Transparent, RoundedCornerShape(10.dp)) else Modifier)
            .clickable { tap() },
        contentAlignment = Alignment.Center
    ) {
        Glyph(icon, 17.dp, if (on) C.acc2 else C.tx2)
    }
}

private const val NAV_PADDING = 6f
private const val NAV_HEIGHT = 64f
private const val NAV_RADIUS = 30f
private const val NAV_GLOW_SIZE = 148f
private const val NAV_GLOW_RADIUS = 74f
private const val NAV_DRAG_THRESHOLD = 4f
private const val NAV_SETTLE_STIFFNESS = 0.2f
private const val NAV_SETTLE_DAMPING = 0.68f
private const val NAV_SETTLE_FRAME = 16L
private const val NAV_FLING_THRESHOLD = 14f
private const val NAV_FLING_BIAS = 0.4f
private const val NAV_FLING_QUIET = 120L
private const val NAV_ELASTIC_STRETCH = 0.06f
private const val NAV_ELASTIC_SQUASH = 0.04f
private const val NAV_GLOW_STRETCH = 0.4f

private class NavGesture {
    var dragging = false
    var startX = 0f
    var startY = 0f
    var lastX = 0f
    var velocity = 0f
    var lastMoveAt = 0L
    var settleJob: Job? = null
    var settleToken = 0
    var pendingTarget = 0
}

@Composable
fun BottomTabs(current: Int, onPick: (Int) -> Unit) {
    val C = Tm.pal
    val density = LocalDensity.current
    val items = tabs()
    val scope = rememberCoroutineScope()
    val currentRef = rememberUpdatedState(current)
    val pickRef = rememberUpdatedState(onPick)
    val gesture = remember { NavGesture() }
    var barWidth by remember { mutableFloatStateOf(0f) }
    var dragIndex by remember { mutableIntStateOf(-1) }
    var dragPos by remember { mutableFloatStateOf(-1f) }
    var glowX by remember { mutableFloatStateOf(0f) }
    var glowY by remember { mutableFloatStateOf(0f) }
    var glowOn by remember { mutableStateOf(false) }
    var elastic by remember { mutableFloatStateOf(0f) }
    val glowOpacity by animateFloatAsState(
        targetValue = if (glowOn) 1f else 0f,
        animationSpec = tween(durationMillis = if (glowOn) 120 else 200, easing = EaseOut),
        label = "navGlow"
    )
    val padPx = with(density) { NAV_PADDING.dp.toPx() }
    val heightPx = with(density) { NAV_HEIGHT.dp.toPx() }
    val glowRadiusPx = with(density) { NAV_GLOW_RADIUS.dp.toPx() }
    val dragPx = with(density) { NAV_DRAG_THRESHOLD.dp.toPx() }
    val flingPx = with(density) { NAV_FLING_THRESHOLD.dp.toPx() }
    val active = if (dragIndex >= 0) dragIndex else currentRef.value.coerceAtLeast(0)
    val shadowAlpha = if (Tm.mode == "light") 0x26 / 255f else 0x99 / 255f
    val glowAlphas = if (Tm.mode == "light") floatArrayOf(133f / 255f, 85f / 255f, 34f / 255f, 0f)
    else floatArrayOf(138f / 255f, 92f / 255f, 38f / 255f, 0f)
    val glowBrush = Brush.radialGradient(
        0f to C.acc.copy(alpha = glowAlphas[0]),
        0.3f to C.acc.copy(alpha = glowAlphas[1]),
        0.62f to C.acc.copy(alpha = glowAlphas[2]),
        1f to C.acc.copy(alpha = glowAlphas[3]),
        center = Offset(glowRadiusPx, glowRadiusPx),
        radius = glowRadiusPx
    )

    fun tabWidth(): Float {
        val count = items.size
        val inner = barWidth - padPx * 2f
        return if (inner > 0f && count > 0) inner / count else 0f
    }

    fun contentWidth(): Float = tabWidth() * items.size

    fun tabCenterX(index: Int): Float {
        val width = tabWidth()
        return if (width <= 0f) 0f else width * (index + 0.5f)
    }

    fun clampX(value: Float): Float {
        val wide = contentWidth()
        return if (wide <= 0f) 0f else value.coerceIn(0f, wide)
    }

    fun clampY(value: Float): Float = value.coerceIn(0f, heightPx)

    fun restY(): Float = heightPx / 2f

    fun hitIndex(x: Float): Int {
        val width = tabWidth()
        val count = items.size
        if (width <= 0f || count <= 0) return 0
        return floor(x / width).toInt().coerceIn(0, count - 1)
    }

    fun clampPosition(value: Float): Float {
        val count = items.size
        return value.coerceIn(0f, if (count > 0) (count - 1).toFloat() else 0f)
    }

    fun positionAt(x: Float): Float {
        val width = tabWidth()
        if (width <= 0f) return 0f
        return clampPosition(clampX(x) / width - 0.5f)
    }

    fun applyElastic(position: Float) {
        elastic = minOf(1f, abs(position - round(position)) * 2f)
    }

    fun writeDrag(value: Float) {
        dragPos = value
        val rounded = round(value).toInt()
        if (dragIndex != rounded) dragIndex = rounded
        applyElastic(value)
    }

    fun stopSettle() {
        gesture.settleJob?.cancel()
        gesture.settleJob = null
        gesture.settleToken++
    }

    fun finishTouch() {
        gesture.dragging = false
        glowOn = false
        dragPos = -1f
        dragIndex = -1
        elastic = 0f
    }

    fun settleTo(target: Int) {
        stopSettle()
        val token = gesture.settleToken
        val goalX = tabCenterX(target)
        var position = if (dragPos < 0f) target.toFloat() else dragPos
        var speed = 0f
        gesture.pendingTarget = target
        gesture.settleJob = scope.launch {
            while (true) {
                if (token != gesture.settleToken) return@launch
                val gap = target - position
                speed = speed * NAV_SETTLE_DAMPING + gap * NAV_SETTLE_STIFFNESS
                position += speed
                if (abs(target - position) < 0.004f && abs(speed) < 0.004f) {
                    gesture.settleJob = null
                    gesture.settleToken++
                    writeDrag(target.toFloat())
                    glowX = goalX
                    glowY = restY()
                    val pick = gesture.pendingTarget
                    pickRef.value.invoke(pick)
                    finishTouch()
                    return@launch
                }
                writeDrag(clampPosition(position))
                glowX += (goalX - glowX) * 0.3f
                glowY += (restY() - glowY) * 0.3f
                delay(NAV_SETTLE_FRAME)
            }
        }
    }

    fun beginTouch(x: Float, y: Float) {
        stopSettle()
        gesture.dragging = false
        dragPos = -1f
        dragIndex = -1
        gesture.startX = x
        gesture.startY = y
        gesture.lastX = x
        gesture.velocity = 0f
        gesture.lastMoveAt = System.currentTimeMillis()
        glowX = clampX(x)
        glowY = clampY(y)
        glowOn = true
    }

    fun moveTouch(x: Float, y: Float) {
        val width = tabWidth()
        if (width <= 0f) return
        val step = x - gesture.lastX
        gesture.lastX = x
        gesture.lastMoveAt = System.currentTimeMillis()
        gesture.velocity = gesture.velocity * 0.6f + step * 0.4f
        glowX = clampX(x)
        glowY = clampY(y)
        if (!gesture.dragging) {
            if (abs(x - gesture.startX) < dragPx) return
            gesture.dragging = true
            writeDrag(positionAt(x))
            return
        }
        writeDrag(positionAt(x))
    }

    fun endTouch(x: Float, y: Float) {
        if (items.isEmpty()) {
            finishTouch()
            return
        }
        if (!gesture.dragging) {
            if (abs(y - gesture.startY) >= dragPx) {
                settleTo(clampPosition(currentRef.value.toFloat()).toInt())
                return
            }
            settleTo(hitIndex(x))
            return
        }
        val cur = positionAt(x)
        val quiet = System.currentTimeMillis() - gesture.lastMoveAt > NAV_FLING_QUIET
        val fling = if (!quiet && abs(gesture.velocity) >= flingPx) {
            if (gesture.velocity > 0) NAV_FLING_BIAS else -NAV_FLING_BIAS
        } else 0f
        settleTo(clampPosition(round(cur + fling)).toInt())
    }

    fun cancelTouch() {
        stopSettle()
        finishTouch()
    }

    Box(
        Modifier
            .fillMaxWidth()
            .height(NAV_HEIGHT.dp)
            .graphicsLayer {
                scaleX = 1f + NAV_ELASTIC_STRETCH * elastic
                scaleY = 1f - NAV_ELASTIC_SQUASH * elastic
            }
            .shadow(
                elevation = 24.dp,
                shape = RoundedCornerShape(NAV_RADIUS.dp),
                ambientColor = C.shadow.copy(alpha = shadowAlpha),
                spotColor = C.shadow.copy(alpha = shadowAlpha)
            )
            .clip(RoundedCornerShape(NAV_RADIUS.dp))
            .background(C.navGlass)
            .border(1.dp, C.navEdge, RoundedCornerShape(NAV_RADIUS.dp))
            .onSizeChanged {
                val width = it.width.toFloat()
                if (width <= 0f || width == barWidth) return@onSizeChanged
                barWidth = width
                if (dragPos < 0f) {
                    glowX = tabCenterX(active)
                    glowY = restY()
                }
            }
            .pointerInput(density, items.size) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    beginTouch(down.position.x - padPx, down.position.y)
                    var finished = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id }
                            if (change == null) {
                                cancelTouch()
                                finished = true
                                break
                            }
                            if (change.changedToUpIgnoreConsumed()) {
                                endTouch(change.position.x - padPx, change.position.y)
                                change.consume()
                                finished = true
                                break
                            }
                            if (change.positionChanged()) {
                                moveTouch(change.position.x - padPx, change.position.y)
                            }
                        }
                    } finally {
                        if (!finished) cancelTouch()
                    }
                }
            }
    ) {
        if (barWidth > 0f) {
            Box(
                Modifier
                    .requiredSize(NAV_GLOW_SIZE.dp)
                    .graphicsLayer {
                        translationX = glowX - glowRadiusPx
                        translationY = glowY - glowRadiusPx
                        alpha = glowOpacity
                        scaleX = 1f + elastic * NAV_GLOW_STRETCH
                        scaleY = 1f - elastic * NAV_GLOW_STRETCH * 0.5f
                    }
                    .background(glowBrush, CircleShape)
            )
        }
        Row(
            Modifier.fillMaxSize().padding(horizontal = NAV_PADDING.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEachIndexed { index, item ->
                val on = index == active
                Column(
                    Modifier.weight(1f).height(60.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)
                ) {
                    Box(
                        Modifier
                            .width(18.dp)
                            .height(2.dp)
                            .clip(RoundedCornerShape(1.dp))
                            .background(if (on) C.acc2 else Color.Transparent)
                    )
                    Glyph(item.icon, 21.dp, if (on) C.acc2 else C.tx)
                    Text(
                        item.label,
                        fontSize = 10.sp,
                        letterSpacing = 0.5.sp,
                        color = if (on) C.acc2 else C.tx,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
fun NavRow(
    glyph: String = "",
    title: String,
    sub: String = "",
    right: String = "",
    danger: Boolean = false,
    onTap: () -> Unit = {}
) {
    val C = Tm.pal
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onTap() }
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        if (glyph.isNotEmpty()) {
            Box(
                Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(C.bg3),
                contentAlignment = Alignment.Center
            ) {
                if (isGlyphIcon(glyph)) {
                    Glyph(glyph, 15.dp, if (danger) C.bad else C.tx2)
                } else {
                    Text(glyph, fontSize = 10.5.sp, color = if (danger) C.bad else C.tx2)
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                title,
                fontSize = 12.5.sp,
                color = if (danger) C.bad else C.tx,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth()
            )
            if (sub.isNotEmpty()) {
                Text(
                    sub,
                    fontSize = 10.sp,
                    color = C.tx4,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        if (right.isNotEmpty()) {
            Text(right, fontSize = 10.sp, color = C.tx4)
        }
        Text("›", fontSize = 14.sp, color = C.tx4)
    }
}

@Composable
fun ToggleRow(
    glyph: String = "",
    title: String,
    sub: String = "",
    isOn: Boolean,
    onSwitch: (Boolean) -> Unit
) {
    val C = Tm.pal
    Row(
        Modifier.fillMaxWidth().padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        if (glyph.isNotEmpty()) {
            Box(
                Modifier
                    .size(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(C.bg3),
                contentAlignment = Alignment.Center
            ) {
                if (isGlyphIcon(glyph)) {
                    Glyph(glyph, 15.dp, C.tx2)
                } else {
                    Text(glyph, fontSize = 10.5.sp, color = C.tx2)
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 12.5.sp, color = C.tx, modifier = Modifier.fillMaxWidth())
            if (sub.isNotEmpty()) {
                Text(sub, fontSize = 10.sp, color = C.tx4, maxLines = 2, modifier = Modifier.fillMaxWidth())
            }
        }
        Switch(
            checked = isOn,
            onCheckedChange = onSwitch,
            colors = SwitchDefaults.colors(
                checkedThumbColor = C.bg,
                checkedTrackColor = C.acc,
                checkedBorderColor = C.acc,
                uncheckedThumbColor = C.tx3,
                uncheckedTrackColor = C.bg3,
                uncheckedBorderColor = C.line2
            ),
            modifier = Modifier.width(38.dp).height(22.dp)
        )
    }
}

@Composable
fun Pill(label: String, tone: String = "mute") {
    val C = Tm.pal
    val tint = when (tone) {
        "done" -> C.ok
        "acc" -> C.acc2
        "warn" -> C.warn
        "bad" -> C.bad
        "info" -> C.info
        else -> C.tx3
    }
    Text(
        label,
        fontSize = 8.5.sp,
        color = tint,
        modifier = Modifier
            .border(1.dp, tint, RoundedCornerShape(3.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp)
    )
}

@Composable
fun SegBar(options: List<String>, current: Int, onPick: (Int) -> Unit) {
    val C = Tm.pal
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(C.bg2)
            .border(1.dp, C.line, RoundedCornerShape(9.dp))
            .padding(3.dp)
    ) {
        options.forEachIndexed { index, label ->
            val on = index == current
            Box(
                Modifier
                    .weight(1f)
                    .height(27.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (on) C.accBg else Color.Transparent)
                    .clickable { onPick(index) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label,
                    fontSize = 11.sp,
                    color = if (on) C.acc2 else C.tx3,
                    textAlign = TextAlign.Center,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun ActionBtn(
    label: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    danger: Boolean = false,
    glyph: String = "",
    enabled: Boolean = true,
    onTap: () -> Unit
) {
    val C = Tm.pal
    val fg = when {
        !enabled -> C.tx4
        primary -> C.onAcc
        danger -> C.bad
        else -> C.tx2
    }
    Row(
        modifier
            .height(36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (primary) (if (enabled) C.acc else C.bg3) else C.bg2)
            .border(
                1.dp,
                when {
                    primary -> if (enabled) C.acc else C.line
                    danger -> C.bad
                    else -> C.line2
                },
                RoundedCornerShape(10.dp)
            )
            .clickable(enabled = enabled) { onTap() }
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (glyph.isNotEmpty()) {
            if (isGlyphIcon(glyph)) {
                Glyph(glyph, 14.dp, fg)
                Spacer(Modifier.width(5.dp))
            } else {
                Text(glyph, fontSize = 10.5.sp, color = fg)
                Spacer(Modifier.width(5.dp))
            }
        }
        Text(label, fontSize = 12.sp, color = fg, maxLines = 1)
    }
}

@Composable
fun CardBox(
    padH: Float = 13f,
    padV: Float = 2f,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val C = Tm.pal
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Dp2.rM.dp))
            .background(C.bg1)
            .border(1.dp, C.line, RoundedCornerShape(Dp2.rM.dp))
            .padding(horizontal = padH.dp, vertical = padV.dp)
    ) {
        content()
    }
}

@Composable
fun GroupHead(title: String, meta: String = "", action: String = "", onAction: () -> Unit = {}) {
    val C = Tm.pal
    Row(
        Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            fontSize = 14.5.sp,
            color = C.tx,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.8.sp
        )
        if (meta.isNotEmpty()) {
            Text(meta, fontSize = 9.5.sp, color = C.tx4, modifier = Modifier.padding(start = 7.dp))
        }
        Spacer(Modifier.weight(1f))
        if (action.isNotEmpty()) {
            Text(
                "$action ›",
                fontSize = 10.5.sp,
                color = C.tx3,
                modifier = Modifier.clickable { onAction() }
            )
        }
    }
}

@Composable
fun NoteCard(text: String) {
    val C = Tm.pal
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Dp2.rM.dp))
            .background(C.bg1)
            .border(1.dp, C.line, RoundedCornerShape(Dp2.rM.dp))
            .padding(11.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            Modifier
                .size(15.dp)
                .clip(CircleShape)
                .border(1.dp, C.line2, CircleShape)
                .padding(top = 1.dp),
            contentAlignment = Alignment.Center
        ) {
            Text("i", fontSize = 9.sp, color = C.tx4, textAlign = TextAlign.Center)
        }
        Text(
            text,
            fontSize = 10.sp,
            color = C.tx4,
            lineHeight = 17.sp,
            modifier = Modifier.weight(1f)
        )
    }
}
