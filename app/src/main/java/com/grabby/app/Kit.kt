@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package com.grabby.app

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

object Ink {
    val black = Color.Black; val white = Color.White
    val panel = Color(0xFF0E0E0E); val raised = Color(0xFF181818); val line = Color(0xFF2A2A2A)
    val dim = Color(0xFF9A9A9A); val faint = Color(0xFF6E6E6E)
}

private fun face(res: Int, w: Int, style: FontStyle = FontStyle.Normal) = Font(res, FontWeight(w), style, variationSettings = FontVariation.Settings(FontVariation.weight(w)))
private val serif = FontFamily(face(R.font.playfair, 500), face(R.font.playfair_italic, 400, FontStyle.Italic))
private val sans = FontFamily(face(R.font.geist, 400), face(R.font.geist, 500), face(R.font.geist, 600))

object Type {
    val hero = TextStyle(fontFamily = serif, fontWeight = FontWeight.Medium, fontSize = 54.sp, lineHeight = 58.sp, letterSpacing = (-1).sp)
    val heroItalic = hero.copy(fontStyle = FontStyle.Italic, fontWeight = FontWeight.Normal)
    val title = hero.copy(fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-.4).sp)
    val lead = TextStyle(fontFamily = sans, fontWeight = FontWeight.Medium, fontSize = 17.sp, lineHeight = 23.sp)
    val body = TextStyle(fontFamily = sans, fontWeight = FontWeight.Normal, fontSize = 15.sp, lineHeight = 21.sp)
    val strong = body.copy(fontWeight = FontWeight.Medium)
    val small = TextStyle(fontFamily = sans, fontWeight = FontWeight.Normal, fontSize = 13.sp, lineHeight = 18.sp, fontFeatureSettings = "tnum")
    val button = TextStyle(fontFamily = sans, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 20.sp)
}

@Composable
fun T(text: String, style: TextStyle = Type.body, modifier: Modifier = Modifier, color: Color = Ink.white, lines: Int = Int.MAX_VALUE) =
    BasicText(text, modifier, style, maxLines = lines, overflow = TextOverflow.Ellipsis, color = ColorProducer { color })

val Ease = CubicBezierEasing(.2f, .8f, .2f, 1f)

/** Press feedback for everything tappable: a slight, springy dip. */
fun Modifier.tap(label: String? = null, enabled: Boolean = true, onLong: (() -> Unit)? = null, onTap: () -> Unit) = composed {
    val touch = remember { MutableInteractionSource() }; val down by touch.collectIsPressedAsState()
    val s = animateFloatAsState(if (down) .965f else 1f, spring(dampingRatio = .6f, stiffness = 900f), label = "tap"); val haptic = LocalHapticFeedback.current
    graphicsLayer { scaleX = s.value; scaleY = s.value; alpha = 1f - (1f - s.value) * 6 }
        .combinedClickable(touch, null, enabled, label, Role.Button, onLongClick = onLong?.let { { haptic.performHapticFeedback(HapticFeedbackType.LongPress); it() } }, onClick = onTap)
}

/** A solid block with visible sides that sinks into the page when pressed. */
@Composable
fun BlockButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onTap: () -> Unit) {
    val touch = remember { MutableInteractionSource() }; val down by touch.collectIsPressedAsState(); val haptic = LocalHapticFeedback.current
    val press = animateFloatAsState(if (down && enabled) 1f else 0f, spring(dampingRatio = .7f, stiffness = 1400f), label = "press")
    val face by animateColorAsState(if (enabled) Ink.white else Color(0xFF3A3A3A), tween(180), label = "face")
    val depth = 5.dp
    Box(modifier.fillMaxWidth().height(58.dp + depth)
        .combinedClickable(touch, null, enabled, null, Role.Button) { haptic.performHapticFeedback(HapticFeedbackType.ContextClick); onTap() }
        .drawBehind {
            val d = depth.toPx(); val o = d * press.value; val w = size.width - d; val h = size.height - d
            drawPath(Path().apply { moveTo(w + o, o); lineTo(w + d, d); lineTo(w + d, h + d); lineTo(w + o, h + o); close() }, Color(0xFF8C8C8C).copy(alpha = if (enabled) 1f else .25f))
            drawPath(Path().apply { moveTo(o, h + o); lineTo(w + o, h + o); lineTo(w + d, h + d); lineTo(d, h + d); close() }, Color(0xFF5C5C5C).copy(alpha = if (enabled) 1f else .25f))
            drawRect(face, Offset(o, o), Size(w, h))
        }) {
        T(text, Type.button, Modifier.align(Alignment.Center).graphicsLayer { val d = depth.toPx(); translationX = d * (press.value - .5f); translationY = d * (press.value - .5f) }, if (enabled) Ink.black else Color(0xFF9A9A9A), 1)
    }
}

@Composable
fun LineButton(text: String, modifier: Modifier = Modifier, onTap: () -> Unit) =
    Box(modifier.tap(onTap = onTap).border(1.dp, Ink.line).padding(horizontal = 16.dp).height(44.dp), Alignment.Center) { T(text, Type.strong, lines = 1) }

@Composable
fun Choice(options: List<Pair<String, String>>, picked: String, modifier: Modifier = Modifier, onPick: (String) -> Unit) =
    Row(modifier.fillMaxWidth().border(1.dp, Ink.line).padding(3.dp)) {
        for ((key, label) in options) {
            val on = key == picked
            val bg by animateColorAsState(if (on) Ink.white else Color.Transparent, tween(160), label = "bg"); val fg by animateColorAsState(if (on) Ink.black else Ink.dim, tween(160), label = "fg")
            Box(Modifier.weight(1f).semantics { selected = on }.tap { onPick(key) }.background(bg).height(40.dp), Alignment.Center) { T(label, Type.strong, color = fg, lines = 1) }
        }
    }

@Composable
fun Switch(on: Boolean) {
    val x = animateFloatAsState(if (on) 1f else 0f, spring(dampingRatio = .75f, stiffness = 700f), label = "switch")
    Canvas(Modifier.size(46.dp, 26.dp)) {
        val p = 3.dp.toPx(); val k = size.height - p * 2
        drawRect(androidx.compose.ui.graphics.lerp(Color(0xFF2A2A2A), Color.White, x.value))
        drawRect(androidx.compose.ui.graphics.lerp(Color(0xFF8A8A8A), Color.Black, x.value), Offset(p + (size.width - k - p * 2) * x.value, p), Size(k, k))
    }
}

object Icons {
    const val settings = "M4 7h9M17 7h3M4 17h3M11 17h9M15 4.5v5M9 14.5v5"
    const val close = "M6 6l12 12M18 6L6 18"
    const val pause = "M9 6v12M15 6v12"
    const val retry = "M19 12a7 7 0 1 1-2.2-5.1M19 4v4h-4"
    const val down = "M12 4v11M7 10.5l5 5 5-5M5 20h14"
    const val back = "M15 5l-7 7 7 7"
    const val share = "M12 15V4M8 7.5L12 3.5l4 4M6 11.5v8h12v-8"
    const val check = "M5 12.5l4.5 4.5L19 7.5"
    const val go = "M9 5l7 7-7 7"
    const val play = "M8 5.5v13l11-6.5z"
    const val lock = "M6 11h12v9H6zM8.5 11V8a3.5 3.5 0 0 1 7 0v3"
}

@Composable
fun Icon(path: String, modifier: Modifier = Modifier, size: Dp = 22.dp, color: Color = Ink.white) {
    val p = remember(path) { PathParser().parsePathString(path).toPath() }
    Canvas(modifier.size(size)) { val k = this.size.width / 24f; scale(k, k, Offset.Zero) { drawPath(p, color, style = Stroke(1.6f, cap = StrokeCap.Square, join = StrokeJoin.Miter)) } }
}

@Composable
fun IconButton(path: String, label: String, modifier: Modifier = Modifier, color: Color = Ink.white, onTap: () -> Unit) =
    Box(modifier.size(48.dp).semantics { contentDescription = label; role = Role.Button }.tap(onTap = onTap), Alignment.Center) { Icon(path, color = color) }

/** A quiet sweep of light for things still loading. Drawn, never laid out again. */
@Composable
fun Modifier.shimmer(): Modifier {
    val x = rememberInfiniteTransition(label = "shimmer").animateFloat(-1f, 2f, infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart), label = "x")
    return drawBehind { drawRect(Ink.raised); val w = size.width; drawRect(Brush.linearGradient(listOf(Color.Transparent, Color(0xFF303030), Color.Transparent), Offset(w * x.value, 0f), Offset(w * (x.value + .6f), size.height))) }
}

/** Bottom sheet. Follows the finger and the system back gesture. */
@Composable
fun BoxScope.Sheet(open: Boolean, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    var here by remember { mutableStateOf(false) }; var height by remember { mutableFloatStateOf(0f) }
    val y = remember { Animatable(1f) }; val scope = rememberCoroutineScope()
    LaunchedEffect(open) { if (open) { here = true; y.animateTo(0f, tween(380, easing = Ease)) } else if (here) { y.animateTo(1f, tween(220, easing = CubicBezierEasing(.4f, 0f, 1f, 1f))); here = false } }
    if (!here) return
    PredictiveBackHandler(open) { events ->
        try { events.collect { y.snapTo(it.progress * .15f) }; onClose() } catch (e: CancellationException) { scope.launch { y.animateTo(0f) }; throw e }
    }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - y.value.coerceIn(0f, 1f) }.background(Color(0xCC000000)).pointerInput(Unit) { detectTapGestures { onClose() } })
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { height = it.height.toFloat() }.graphicsLayer { translationY = if (height == 0f) 4000f else y.value * height }
        .background(Ink.panel).drawBehind { drawRect(Ink.white, size = Size(size.width, 1.dp.toPx())) }
        .pointerInput(Unit) { detectTapGestures { } }
        .draggable(rememberDraggableState { d -> scope.launch { y.snapTo((y.value + d / height.coerceAtLeast(1f)).coerceAtLeast(0f)) } }, Orientation.Vertical, onDragStopped = { v -> if (y.value > .3f || v > 1800) onClose() else y.animateTo(0f, spring(stiffness = 500f)) })
        .navigationBarsPadding().padding(top = 24.dp, bottom = 16.dp), Arrangement.Top, content = content)
}
