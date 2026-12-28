package app.mohur

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import app.mohur.core.Category
import app.mohur.core.Kind
import app.mohur.core.Money
import app.mohur.core.Txn
import java.time.YearMonth
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** One month: how fast it went, and what on. A tile grows into the payments behind it. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable fun SpendingScreen(book: Book, sheet: (Sheet) -> Unit, open: (String) -> Unit) {
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var inside by rememberSaveable { mutableStateOf<Category?>(null) }
    val m = book.month(chosen?.let(YearMonth::parse))
    if (m == null) { Page({}, {}, 0, "Spending") { Empty(R.drawable.ic_bar_chart, "Nothing to add up yet", "Your spending shows here once the first payment comes in.") }; return }
    Back(inside != null) { inside = null }
    SharedTransitionLayout {
        AnimatedContent(inside, transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) }, label = "category") { c ->
            // The coloured card is the same one in both places.
            @Composable fun Modifier.same(of: Category) = sharedBounds(rememberSharedContentState(of), this@AnimatedContent, boundsTransform = { _, _ -> sprung(0.5, 0.18) }, clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(30.dp)))
            if (c == null) Month(book, m, { chosen = it.toString() }, sheet, { Modifier.same(it) }) { inside = it }
            else CategoryPage(book, c, m.id, Modifier.same(c), { inside = null }, open)
        }
    }
}

@Composable private fun Month(book: Book, m: MonthStats, show: (YearMonth) -> Unit, sheet: (Sheet) -> Unit, same: @Composable (Category) -> Modifier, open: (Category) -> Unit) {
    var scrub by remember(m.id) { mutableStateOf<Int?>(null) }
    var picking by remember { mutableStateOf(false) }
    val place = book.months.indexOf(m)
    fun can(by: Int) = place + by in book.months.indices
    Page({
        Row(Modifier.press(round = true, says = "Choose a month") { picking = true }.padding(horizontal = 6.dp, vertical = 10.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            T(m.id.say("MMMMy"), round(17), lines = 1); Glyph(R.drawable.ic_expand_more, 20.dp, night.soft)
            Choices(picking, book.months.map { Choice(it.id.say("MMMMy"), chosen = it === m) { show(it.id) } }) { picking = false }
        }
    }, {
        // Months are newest first, so going back is up the list.
        RoundButton(R.drawable.ic_chevron_left, "Month before", can(1)) { show(book.months[place + 1].id) }
        RoundButton(R.drawable.ic_chevron_right, "Month after", can(-1)) { show(book.months[place - 1].id) }
    }, 24) {
        val day = scrub?.coerceIn(1, m.running.size); val (text, over) = compare(book, m, day)
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
            Soft(day?.let { "By ${m.id.atDay(it).say("dMMMM")}" } ?: "Spent this month", round(20, 600), lines = 1)
            Rolling(day?.let { m.running[it - 1] } ?: m.spent)
            Verdict(text, over)
        }
        key(m.id) {
            Chart(m, book.before(m)?.running.orEmpty(), day, text) { scrub = it }
            Tiles(book, m, sheet, same, open)
        }
        Row(Modifier.fillMaxWidth().panel().padding(20.dp), Arrangement.spacedBy(8.dp)) {
            for ((title, value) in listOf("Money in" to m.income, "Moved" to m.moved, "Invested" to m.invested))
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) { Soft(title, plain(13, 500)); T(Money.rounded(value), round(16), lines = 1, shrink = true) }
        }
    }
}

/** Compares like with like: the same day of last month, not its full total. */
private fun compare(book: Book, m: MonthStats, day: Int?): Pair<String, Boolean?> {
    val p = book.before(m)?.takeIf { it.running.isNotEmpty() } ?: return "Your first month in Mohur" to null
    val n = day ?: m.running.size; val diff = m.running[n - 1] - p.running[minOf(n, p.running.size) - 1]; val name = p.id.say("LLLL")
    if (abs(diff) < 100) return "Level with $name" to false
    return "${Money.rounded(abs(diff))} ${if (diff > 0) "over" else "under"} $name so far" to (diff > 0)
}

@Composable private fun Chart(m: MonthStats, last: List<Long>, day: Int?, says: String, scrub: (Int?) -> Unit) {
    val drawn = drawnIn(m.id); val touch = LocalHapticFeedback.current; val measure = rememberTextMeasurer(); val label = round(12, 600)
    var held by remember { mutableStateOf<Int?>(null) }
    fun at(x: Float, width: Int) { val d = (1 + x / width * 30).roundToInt().coerceIn(1, m.running.size); if (d != held) { held = d; touch.performHapticFeedback(HapticFeedbackType.SegmentTick); scrub(d) } }
    fun let() { held = null; scrub(null) }
    Canvas(
        Modifier.fillMaxWidth().height(180.dp).padding(horizontal = 6.dp).semantics { contentDescription = "Running total for the month. $says" }
            .pointerInput(m) { detectHorizontalDragGestures({ at(it.x, size.width) }, { let() }, { let() }) { c, _ -> c.consume(); at(c.position.x, size.width) } }
            .pointerInput(m) { detectDragGesturesAfterLongPress({ at(it.x, size.width) }, { let() }, { let() }) { c, _ -> c.consume(); at(c.position.x, size.width) } },
    ) {
        val foot = size.height - 24.dp.toPx(); val head = 14.dp.toPx(); val top = max(max(m.running.maxOrNull() ?: 0, last.maxOrNull() ?: 0), 1).toFloat()
        fun x(d: Int) = (d - 1) / 30f * size.width
        fun y(v: Long) = foot - (foot - head) * max(v, 0) / top
        fun line(v: List<Long>) = Path().apply { v.forEachIndexed { i, s -> if (i == 0) moveTo(x(1), y(s)) else lineTo(x(i + 1), y(s)) } }
        // The line draws itself from the 1st.
        clipRect(left = -20.dp.toPx(), top = -20.dp.toPx(), right = (size.width + 40.dp.toPx()) * drawn.value - 20.dp.toPx(), bottom = foot + 4.dp.toPx()) {
            if (last.isNotEmpty()) drawPath(line(last), Color.White.copy(alpha = 0.28f), style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 6.dp.toPx()))))
            if (m.running.isNotEmpty()) {
                val now = line(m.running)
                drawPath(Path().apply { addPath(now); lineTo(x(m.running.size), foot); lineTo(x(1), foot); close() }, Brush.verticalGradient(listOf(Tone.gold.copy(alpha = 0.3f), Tone.gold.copy(alpha = 0f)), head, foot))
                drawPath(now, Tone.gilt, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                val mark = day ?: m.running.size; val spot = Offset(x(mark), y(m.running[mark - 1]))
                drawCircle(Tone.gold.copy(alpha = 0.4f), 13.5.dp.toPx(), spot); drawCircle(Color.White, 7.5.dp.toPx(), spot)
            }
        }
        for (d in listOf(1, 8, 15, 22, 29)) { val t = measure.measure("$d", label); drawText(t, night.soft, Offset((x(d) - t.size.width / 2).coerceIn(0f, size.width - t.size.width), size.height - t.size.height)) }
    }
}

@Composable private fun Tiles(book: Book, m: MonthStats, sheet: (Sheet) -> Unit, same: @Composable (Category) -> Modifier, open: (Category) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    val all = max(m.categories.sumOf { it.second }, 1)
    T("Where it went", round(22, 800), Modifier.padding(horizontal = 6.dp).padding(bottom = 4.dp))
    m.categories.firstOrNull()?.let { Tile(it, all, true, Modifier.deal(0), same(it.first)) { open(it.first) } }
    m.categories.drop(1).chunked(2).forEachIndexed { r, pair ->
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            pair.forEachIndexed { i, c -> Tile(c, all, false, Modifier.weight(1f).deal(r * 2 + i + 1), same(c.first)) { open(c.first) } }
            if (pair.size == 1) Box(Modifier.weight(1f))
        }
    }
    if (m.categories.isEmpty()) Soft("Nothing spent this month", plain(17), Modifier.padding(horizontal = 6.dp))
    if (book.questions.isNotEmpty() && m.categories.any { it.first == Category.Other }) QuietButton("Sort payees to shrink Other", Modifier.padding(top = 4.dp)) { sheet(Sheet.Review) }
}

@Composable private fun Tile(c: Pair<Category, Long>, all: Long, wide: Boolean, place: Modifier, same: Modifier, open: () -> Unit) {
    val share = (c.second * 100.0 / all).roundToInt()
    Box(place) {
        Column(same.press(radius = 30, action = open).background(c.first.color).fillMaxWidth().padding(18.dp), Arrangement.spacedBy(if (wide) 26.dp else 20.dp)) {
            OnCard {
                Row(verticalAlignment = Alignment.CenterVertically) { Dot(c.first.icon, Color.Black); Box(Modifier.weight(1f)); T(if (share < 1) "Under 1%" else "$share%", round(15), color = day.soft) }
                Column { T(c.first.title, round(17)); T(Money.rounded(c.second), round(if (wide) 34 else 22, 800), lines = 1) }
            }
        }
    }
}

@Composable private fun CategoryPage(book: Book, c: Category, month: YearMonth, card: Modifier, back: () -> Unit, open: (String) -> Unit) = Box(Modifier.fillMaxSize().background(Color.Black)) {
    val rows = remember(book, c, month) { book.txns(month).filter { it.category == c && (it.kind == Kind.Spending || it.kind == Kind.Refund) } }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding()) {
        item {
            Column(card.clip(RoundedCornerShape(30.dp)).background(c.color).fillMaxWidth().padding(20.dp)) {
                OnCard { T(month.say("LLLL"), round(17), color = day.soft); Amount(rows.sumOf { it.spent }, 46) }
            }
        }
        item { Box(Modifier.height(18.dp)) }
        payments(rows, book, showsDate = true, open = open)
    }
    TopBar({ RoundButton(R.drawable.ic_chevron_left, "Back", action = back) }, {}, c.title)
}

/** Room for the buttons at the top and the tab bar at the bottom. */
@Composable fun listPadding() = PaddingValues(14.dp, WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 66.dp, 14.dp, WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + if (isShort()) 24.dp else 104.dp)

/** Payments as one rounded panel, made of rows that only exist while they are on screen. */
fun androidx.compose.foundation.lazy.LazyListScope.payments(rows: List<Txn>, book: Book, names: Boolean = true, showsDate: Boolean = false, wrap: @Composable (Txn, @Composable () -> Unit) -> Unit = { _, row -> row() }, open: (String) -> Unit) =
    itemsIndexed(rows, { _, t -> t.id }) { i, t ->
        val top = if (i == 0) 26.dp else 0.dp; val foot = if (i == rows.lastIndex) 26.dp else 0.dp
        Column(Modifier.clip(RoundedCornerShape(top, top, foot, foot)).background(Tone.panel)) {
            if (i > 0) Line()
            wrap(t) { TxnRow(t, if (names) book.ledger.account(t.accountId) else null, showsDate, Modifier.press { open(t.id) }.padding(horizontal = 16.dp, vertical = 11.dp)) }
        }
    }
