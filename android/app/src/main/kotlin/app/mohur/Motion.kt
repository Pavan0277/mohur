package app.mohur

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.util.lerp
import app.mohur.core.Money
import kotlin.math.PI
import kotlin.math.pow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The same springs the iPhone app uses: how long one swing takes, and how much of it is left over. */
fun <V> sprung(seconds: Double = 0.5, bounce: Double = 0.3, near: V? = null): FiniteAnimationSpec<V> = spring((1 - bounce).toFloat(), (2 * PI / seconds).pow(2).toFloat(), near)

/** Tap target that sinks a little under the finger. Sets the shape too, so backgrounds after it follow. */
@Composable fun Modifier.press(on: Boolean = true, round: Boolean = false, radius: Int = 0, says: String? = null, action: () -> Unit): Modifier {
    val touch = remember { MutableInteractionSource() }
    val down by touch.collectIsPressedAsState()
    val scale by animateFloatAsState(if (down) 0.96f else 1f, sprung(0.3, 0.4), label = "press")
    return graphicsLayer { scaleX = scale; scaleY = scale }.clip(if (round) CircleShape else if (radius > 0) RoundedCornerShape(radius.dp) else RectangleShape)
        .clickable(touch, null, on, says, Role.Button, action)
}

/** Things arrive from below, one after another, like cards being dealt. */
@Composable fun Modifier.deal(place: Int): Modifier {
    val here = remember { Animatable(0f) }; val solid = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        delay(minOf(place, 8) * 60L)
        // Solid almost at once, so overlapping cards never show through each other.
        launch { solid.animateTo(1f, tween(100)) }
        here.animateTo(1f, sprung(0.65, 0.28))
    }
    return graphicsLayer {
        val s = lerp(0.94f, 1f, here.value)
        transformOrigin = TransformOrigin(0.5f, 0f); scaleX = s; scaleY = s; alpha = solid.value
        translationY = (1 - here.value) * (70 + place * 24).dp.toPx()
    }
}

/** Drawn smaller when it would be wider than its place, on a narrow phone or with large text. */
fun Modifier.fit() = layout { m, c ->
    val p = m.measure(c.copy(minWidth = 0, maxWidth = Constraints.Infinity)); val k = if (c.hasBoundedWidth && p.width > c.maxWidth) c.maxWidth.toFloat() / p.width else 1f
    layout((p.width * k).toInt(), (p.height * k).toInt()) { p.placeWithLayer(0, 0) { scaleX = k; scaleY = k; transformOrigin = TransformOrigin(0f, 0f) } }
}

/** Rupees on number wheels, like a counter. Paise would only be noise at this size. */
@Composable fun Rolling(paise: Long, color: Color = Color.White, size: Int = 92) {
    val text = Money.rounded(paise).trimStart('−', '₹')
    val s = size * when { text.length <= 5 -> 1f; text.length == 6 -> 0.86f; text.length <= 8 -> 0.68f; else -> 0.56f }
    val big = with(LocalDensity.current) { figure(s.dp.toSp()).copy(letterSpacing = (-0.045).em) }
    Row(Modifier.fit().height((size * 1.14f).dp).clipToBounds().clearAndSetSemantics { contentDescription = Money.rounded(paise) }) {
        T(if (paise <= -50) "−₹" else "₹", with(LocalDensity.current) { figure((s * 0.42f).dp.toSp(), 600) }, Modifier.padding(top = (s * 0.16f).dp, end = (s * 0.08f).dp), night.soft, 1)
        text.forEachIndexed { i, c ->
            // Counted from the right, so each wheel keeps its place when the number grows.
            key(text.length - i) {
                if (c.isDigit()) Wheel(c.digitToInt(), s * 1.14f, i * 35L, big, color) else T(c.toString(), big, Modifier.height((s * 1.14f).dp), color, 1)
            }
        }
    }
}

private val edges = Brush.verticalGradient(0f to Color.Transparent, 0.12f to Color.Black, 0.88f to Color.Black, 1f to Color.Transparent)

@Composable private fun Wheel(digit: Int, height: Float, wait: Long, style: androidx.compose.ui.text.TextStyle, color: Color) {
    val shown = remember { Animatable(0f) }
    LaunchedEffect(digit) { delay(wait); shown.animateTo(digit.toFloat(), sprung(0.7, 0.18)) }
    Box(Modifier.height(height.dp).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen; clip = true }.drawWithContent { drawContent(); drawRect(edges, blendMode = BlendMode.DstIn) }) {
        Column(Modifier.wrapContentHeight(Alignment.Top, unbounded = true).graphicsLayer { translationY = -shown.value * height.dp.toPx() }) {
            repeat(10) { T("$it", style, Modifier.height(height.dp), color, 1) }
        }
    }
}

/** Over or under, in one glance. [over] is null when there is nothing to judge. */
@Composable fun Verdict(text: String, over: Boolean?) {
    val color = if (over == null) Tone.plain else if (over) Tone.over else Tone.under
    T(text, round(15), Modifier.background(color.copy(alpha = 0.17f), CircleShape).animateContentSize(sprung()).padding(horizontal = 14.dp, vertical = 8.dp), color, align = TextAlign.Center)
}

/** Bright cards that overlap like a wallet. Tap one and it springs open. */
@Composable fun <I> CardStack(items: List<I>, id: (I) -> String, color: (I) -> Color, open: String?, onOpen: (String) -> Unit, head: @Composable (I) -> Unit, inside: @Composable (I) -> Unit) {
    val touch = LocalHapticFeedback.current
    // Two corners deep, so the card behind is still straight where the one in front curves away.
    val lap = 60.dp; val shape = RoundedCornerShape(30.dp)
    Column {
        items.forEachIndexed { i, item ->
            key(id(item)) {
                val last = i == items.lastIndex; val on = id(item) == open
                Column(
                    Modifier.layout { m, c -> val p = m.measure(c); layout(p.width, p.height - if (last) 0 else lap.roundToPx()) { p.place(0, 0) } }
                        .deal(i).then(if (i == 0) Modifier else Modifier.dropShadow(shape, Shadow(10.dp, Color.Black, offset = DpOffset(0.dp, (-3).dp), alpha = 0.22f)))
                        .clip(shape).background(color(item)).fillMaxWidth()
                        .clickable(remember { MutableInteractionSource() }, null, role = Role.Button) { if (!on) { touch.performHapticFeedback(HapticFeedbackType.SegmentTick); onOpen(id(item)) } }
                        .semantics { selected = on }
                        .animateContentSize(sprung()).padding(horizontal = 20.dp).padding(bottom = if (last) 0.dp else lap),
                ) {
                    OnCard {
                        Box(Modifier.padding(vertical = 18.dp)) { head(item) }
                        if (on) {
                            val seen = remember { Animatable(0f) }
                            LaunchedEffect(Unit) { delay(80); seen.animateTo(1f, tween(300)) }
                            Box(Modifier.graphicsLayer { alpha = seen.value }.padding(bottom = 18.dp)) { inside(item) }
                        }
                    }
                }
            }
        }
    }
}

/** Black pill at the bottom. The gold part slides to the open screen and says its name. */
@Composable fun TabPill(screen: Screen, onPick: (Screen) -> Unit) {
    val touch = LocalHapticFeedback.current
    val spots = remember { mutableStateListOf(*Array(Screen.entries.size) { Rect.Zero }) }
    val at by animateFloatAsState(screen.ordinal.toFloat(), sprung(), label = "tab")
    Box(
        Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.92f)))).navigationBarsPadding().padding(top = 34.dp, bottom = 10.dp),
        Alignment.Center,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp).fit().background(Color(0xFF222225), CircleShape).border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape).padding(6.dp).drawBehind {
                val from = spots[at.toInt().coerceIn(0, spots.lastIndex)]; val to = spots[(at.toInt() + 1).coerceIn(0, spots.lastIndex)]
                val part = at - at.toInt(); val left = lerp(from.left, to.left, part); val width = lerp(from.width, to.width, part)
                drawRoundRect(Tone.gold, Offset(left, 0f), Size(width, size.height), CornerRadius(size.height / 2))
            },
            Arrangement.spacedBy(2.dp),
        ) {
            for (s in Screen.entries) {
                val on = s == screen
                Row(
                    Modifier.onPlaced { spots[s.ordinal] = it.boundsInParent() }.semantics(mergeDescendants = true) { selected = on; contentDescription = s.title }
                        .press(round = true) { if (!on) touch.performHapticFeedback(HapticFeedbackType.SegmentTick); onPick(s) }.height(52.dp).padding(horizontal = 17.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val color = if (on) Color.Black else Color.White.copy(alpha = 0.62f)
                    Glyph(s.icon, 24.dp, color)
                    AnimatedVisibility(on, enter = expandHorizontally(sprung()) + fadeIn(tween(220, 60)), exit = shrinkHorizontally(sprung(0.35, 0.0)) + fadeOut(tween(90))) {
                        Row { Spacer(Modifier.width(7.dp)); T(s.title, round(15), color = Color.Black, lines = 1, modifier = Modifier.clearAndSetSemantics {}) }
                    }
                }
            }
        }
    }
}

/** The same tabs down the side, for when there is no height to spare at the bottom. */
@Composable fun TabRail(screen: Screen, onPick: (Screen) -> Unit) {
    val touch = LocalHapticFeedback.current
    val at by animateFloatAsState(screen.ordinal.toFloat(), sprung(), label = "tab")
    Column(
        Modifier.statusBarsPadding().navigationBarsPadding().padding(end = 12.dp).fit().background(Color(0xFF222225), CircleShape).border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape).padding(5.dp)
            .drawBehind { drawCircle(Tone.gold, size.width / 2, Offset(size.width / 2, size.width / 2 + at * (size.height - size.width) / Screen.entries.lastIndex)) },
    ) {
        for (s in Screen.entries) Box(
            Modifier.semantics(mergeDescendants = true) { selected = s == screen; contentDescription = s.title }
                .press(round = true) { if (s != screen) touch.performHapticFeedback(HapticFeedbackType.SegmentTick); onPick(s) }.size(48.dp), Alignment.Center,
        ) { Glyph(s.icon, 24.dp, if (s == screen) Color.Black else Color.White.copy(alpha = 0.62f)) }
    }
}

/** 0 to 1 once, when it first shows. */
@Composable fun drawnIn(key: Any?, millis: Int = 1100, wait: Int = 100): Animatable<Float, *> {
    val a = remember(key) { Animatable(0f) }
    LaunchedEffect(key) { a.animateTo(1f, tween(millis, wait, CubicBezierEasing(0f, 0f, 0.58f, 1f))) }
    return a
}
