package app.mohur

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.mohur.core.Allowance
import app.mohur.core.Category
import app.mohur.core.DailySpend
import app.mohur.core.Kind
import app.mohur.core.Money
import app.mohur.core.Review
import app.mohur.core.Txn
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** One day at a time: the number, the week it sits in, and a bright card for each account that paid. */
@Composable fun HomeScreen(book: Book, today: LocalDate, go: (Screen) -> Unit, sheet: (Sheet) -> Unit, open: (String) -> Unit) {
    var day by rememberSaveable(today) { mutableStateOf(today) }
    val older by Store.older.collectAsStateWithLifecycle()
    // Only today has something left; other days show what was spent.
    val allowance = if (day == today) book.spend.allowance(today) else null
    // The account the limit is for, when it isn't for all of them.
    val limited = book.ledger.budget?.account?.let { book.ledger.account(it)?.name }

    Page({
        Mark(32.dp, Modifier.padding(start = 6.dp).clearAndSetSemantics { contentDescription = "Mohur" })
    }, {
        RoundButton(R.drawable.ic_settings, "Settings") { sheet(Sheet.Settings) }
        RoundButton(R.drawable.ic_add, "Add a payment") { sheet(Sheet.Add) }
    }, 26) {
        if (book.ledger.isSample) Note("Sample payments", "Use my texts") { sheet(if (Store.reads) Sheet.Settings else Sheet.Permission) }
        Headline(book, day, today, allowance, limited) { day = today }
        Weeks(book, day, today) { day = it }
        key(day) { DayCards(book, day, today, older > 0, { go(Screen.Payments) }, { sheet(Sheet.Settings) }, open) }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Reading(older)
            PaybackRow(book) { sheet(Sheet.Review) }
            LimitRow(book, today, limited) { sheet(Sheet.Limit) }
            book.months.firstOrNull()?.let { MonthRow(it) { go(Screen.Spending) } }
            val asked = book.questions.count { it.kind != Review.Payback }
            if (asked > 0) RowButton(R.drawable.ic_auto_awesome, Tone.gold, "Answer ${count(asked, "question")}", "One answer can sort many payments") { sheet(Sheet.Review) }
        }
    }
}

// The day

@Composable private fun Headline(book: Book, day: LocalDate, today: LocalDate, a: Allowance?, limited: String?, back: () -> Unit) {
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
        val title = when {
            a != null -> (if (a.left < 0) "Over" else "Left") + " for ${limited?.plus(" ") ?: ""}today"
            day == today -> "Spent today"
            day == today.minusDays(1) -> "Yesterday"
            else -> day.say(if (day.isThisYear()) "EEEEdMMMM" else "dMMMMy")
        }
        AnimatedContent(title, transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(120)) }, label = "title") { Soft(it, round(20, 600), lines = 1) }
        Rolling(a?.let { abs(it.left) } ?: book.daily[day] ?: 0, if ((a?.left ?: 0) < 0) Tone.over else Color.White)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            verdict(book, day, a).let { (text, over) -> Verdict(text, over) }
            AnimatedVisibility(day != today, enter = scaleIn(sprung(), 0.6f) + fadeIn(), exit = scaleOut(targetScale = 0.6f) + fadeOut()) {
                T("Today", round(15), Modifier.press(round = true, action = back).background(Color.White).padding(horizontal = 14.dp, vertical = 8.dp), Color.Black)
            }
        }
    }
}

/** Against the middle day of the four weeks before, so one rent payment doesn't move it. */
private fun verdict(book: Book, day: LocalDate, a: Allowance?): Pair<String, Boolean?> {
    if (a != null) return when {
        a.spent < 0 -> "${Money.rounded(-a.spent)} more came back than you spent" to false
        a.share == 0L -> "This month's limit is used up" to true
        else -> "${Money.rounded(a.spent)} spent of ${Money.rounded(a.share)}" to (a.left < 0)
    }
    val spent = (1L..28L).mapNotNull { book.daily[day.minusDays(it)] }.filter { it > 0 }.sorted()
    if (spent.isEmpty()) return "No earlier days to compare" to null
    val off = (book.daily[day] ?: 0) - spent[spent.size / 2]
    if (abs(off) < 100) return "Same as your usual" to false
    return "${Money.rounded(abs(off))} ${if (off > 0) "over" else "under"} your usual" to (off > 0)
}

@Composable private fun Weeks(book: Book, day: LocalDate, today: LocalDate, choose: (LocalDate) -> Unit) {
    val first = book.days.lastOrNull()?.id ?: today
    val weeks = max(1, (ChronoUnit.DAYS.between(first, today) / 7 + 1).toInt())
    // Page 0 is the week that ends today and older ones lie to its left, so weeks can be added while older texts are read.
    val pages = rememberPagerState { weeks }
    val touch = LocalHapticFeedback.current; val scope = rememberCoroutineScope()
    val shown by rememberUpdatedState(day); val pick by rememberUpdatedState(choose)
    // Swiping to another week keeps the weekday.
    LaunchedEffect(today) {
        snapshotFlow { pages.settledPage }.drop(1).collect { w ->
            val back = ChronoUnit.DAYS.between(shown, today)
            if (back / 7 != w.toLong()) { touch.performHapticFeedback(HapticFeedbackType.SegmentTick); pick(today.minusDays(w * 7L + back % 7)) }
        }
    }
    LaunchedEffect(day) { val w = (ChronoUnit.DAYS.between(day, today) / 7).toInt(); if (w != pages.currentPage && !pages.isScrollInProgress) scope.launch { pages.animateScrollToPage(w) } }
    // Reaches the edges of the screen, so the glow of the last bar isn't cut off.
    HorizontalPager(pages, Modifier.layout { m, c -> val more = 14.dp.roundToPx(); val p = m.measure(c.copy(minWidth = c.maxWidth + 2 * more, maxWidth = c.maxWidth + 2 * more)); layout(c.maxWidth, p.height) { p.place(-more, 0) } }.height(170.dp), reverseLayout = true, beyondViewportPageCount = 1) { w ->
        WeekBars((6L downTo 0L).map { today.minusDays(w * 7L + it) }, book.daily, day) { if (it != day) { touch.performHapticFeedback(HapticFeedbackType.SegmentTick); choose(it) } }
    }
}

/** Seven bars that spring up. The gold one is the day on show. */
@Composable private fun WeekBars(days: List<LocalDate>, spent: Map<LocalDate, Long>, chosen: LocalDate, choose: (LocalDate) -> Unit) {
    val heights = DailySpend.heights(days.map { spent[it] ?: 0 })
    Row(Modifier.fillMaxSize().padding(horizontal = 20.dp), Arrangement.spacedBy(9.dp)) {
        days.forEachIndexed { i, d ->
            val paise = max(spent[d] ?: 0, 0); val on = d == chosen
            Column(
                Modifier.weight(1f).fillMaxHeight().clickable(remember { MutableInteractionSource() }, null, role = Role.Button) { choose(d) }
                    .clearAndSetSemantics { contentDescription = "${d.say("EEEEdMMMM")}, ${Money.rounded(paise)}"; selected = on },
                Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally,
            ) {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), Alignment.BottomCenter) {
                    val full = if (paise == 0L) 4f else max(8f, maxHeight.value * heights[i].toFloat())
                    val tall = remember { Animatable(4f) }; val lit by animateFloatAsState(if (on) 1f else 0f, sprung(), label = "lit")
                    LaunchedEffect(full) { if (tall.value == 4f) delay(i * 50L); tall.animateTo(full, sprung(0.7, 0.36)) }
                    val shape = RoundedCornerShape(min(15f, full / 2).dp); val glow = lit.coerceIn(0f, 1f)
                    Box(
                        Modifier.graphicsLayer { scaleX = 1 + 0.06f * lit; transformOrigin = TransformOrigin(0.5f, 1f) }.fillMaxWidth().height(max(0f, tall.value).dp)
                            .then(if (glow > 0f) Modifier.dropShadow(shape, Shadow(18.dp, Color(0xFFFFAA28), alpha = 0.5f * glow)) else Modifier)
                            .background(Tone.raised, shape).background(Tone.gilt, shape, glow),
                    )
                }
                T(d.say("EEEEE"), round(15), color = if (on) Color.White else night.soft)
            }
        }
    }
}

// Cards

/** What one account did that day. */
private class Purse(val id: String, val name: String, val color: Color, val txns: List<Txn>) { val spent = txns.sumOf { it.spent } }

@Composable private fun DayCards(book: Book, day: LocalDate, today: LocalDate, reading: Boolean, all: () -> Unit, settings: () -> Unit, open: (String) -> Unit) {
    val purses = remember(book, day) {
        book.days.firstOrNull { it.id == day }?.txns.orEmpty().groupBy { it.accountId }.map { (id, t) -> Purse(id ?: "cash", book.ledger.account(id)?.name ?: "Cash", book.color(id), t) }
            .sortedWith(compareByDescending<Purse> { it.spent }.thenBy { it.name })
    }
    var card by rememberSaveable { mutableStateOf<String?>(null) }
    if (purses.isEmpty()) {
        val none = book.isEmpty && !reading
        Column(
            Modifier.deal(0).fillMaxWidth().drawBehind { drawRoundRect(Tone.raised, cornerRadius = CornerRadius(30.dp.toPx()), style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 7.dp.toPx())))) }
                .then(if (none) Modifier.press(radius = 30, action = settings) else Modifier).padding(vertical = 34.dp, horizontal = 20.dp),
            Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally,
        ) {
            T(if (none) "No bank texts found yet" else if (day == today) "Nothing yet today" else "Nothing that day", round(17), align = TextAlign.Center)
            Soft(if (none) "Your bank's sender may be new to Mohur. Pick it in Settings." else if (day == today) "New payments land here by themselves" else "Tap another bar to see its payments", plain(15), align = TextAlign.Center)
        }
        return
    }
    CardStack(purses, { it.id }, { it.color }, purses.firstOrNull { it.id == card }?.id ?: purses[0].id, { card = it }, { p ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            T(p.name, round(20, 800), Modifier.weight(1f), lines = 1); T(total(p), round(20, 800), Modifier.padding(start = 10.dp), lines = 1)
        }
    }) { p ->
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            for (t in p.txns.take(5)) TxnRow(t, modifier = Modifier.press { open(t.id) })
            if (p.txns.size > 5) T("See all ${p.txns.size}", round(15), Modifier.align(Alignment.CenterHorizontally).press(action = all).padding(horizontal = 16.dp, vertical = 6.dp))
        }
    }
}

private fun total(p: Purse): String {
    if (p.spent != 0L) return Money.rounded(p.spent)
    // Money back for an earlier payment came off that day, not this one.
    val income = p.txns.filter { it.kind == Kind.Income || it.kind == Kind.Refund }.sumOf { it.amount }
    return if (income > 0) "+" + Money.rounded(income) else "Not spent"
}

@Composable private fun MonthRow(m: MonthStats, go: () -> Unit) {
    Row(Modifier.press(radius = 28, says = "Open spending for the month", action = go).background(Tone.panel).padding(20.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Soft(m.id.say("MMMM"), round(15, 600)); T(Money.rounded(m.spent), round(22), lines = 1) }
        Trace(m.running, Modifier.size(104.dp, 38.dp))
        Glyph(R.drawable.ic_chevron_right, 20.dp, night.faint)
    }
}

/** The month's running total as one small line. */
@Composable private fun Trace(values: List<Long>, modifier: Modifier) = Canvas(modifier) {
    val top = max(values.maxOrNull() ?: 0, 1).toFloat(); val step = size.width / max(values.size - 1, 1)
    val p = Path(); values.forEachIndexed { i, v -> val y = size.height * (1 - max(v, 0) / top); if (i == 0) p.moveTo(0f, y) else p.lineTo(i * step, y) }
    drawPath(p, Tone.gilt, style = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

/** Friends paying their share: until it is answered, it counts as money in and the whole bill as yours. */
@Composable private fun PaybackRow(book: Book, ask: () -> Unit) {
    val asked = book.questions.filter { it.kind == Review.Payback }; val q = asked.firstOrNull() ?: return
    if (asked.size == 1) RowButton(R.drawable.ic_group, Category.People.color, "${Money.text(q.total)} from ${q.txn.merchant}", "Was it their share of something?", ask)
    else RowButton(R.drawable.ic_group, Category.People.color, "${asked.size} payments came in", "Were they someone's share?", ask)
}

@Composable private fun LimitRow(book: Book, today: LocalDate, limited: String?, change: () -> Unit) {
    val b = book.ledger.budget; val a = book.spend.allowance(today)
    if (b == null || a == null) { RowButton(R.drawable.ic_speed, Tone.under, "Set a monthly limit", "See what you can still spend today", change); return }
    val over = a.monthLeft < 0; val used by animateFloatAsState((1 - a.monthLeft.toFloat() / max(b.limit, 1)).coerceIn(0f, 1f), sprung(0.8, 0.1), label = "used")
    Column(Modifier.press(radius = 28, says = "Change the monthly limit", action = change).background(Tone.panel).padding(20.dp), Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Soft(if (over) "Over this month's limit" else "Left this month", round(15, 600))
                T(Money.rounded(abs(a.monthLeft)), round(22), color = if (over) Tone.over else Color.White)
            }
            Glyph(R.drawable.ic_chevron_right, 20.dp, night.faint)
        }
        Canvas(Modifier.fillMaxWidth().height(8.dp)) {
            val r = CornerRadius(size.height / 2); drawRoundRect(Tone.raised, cornerRadius = r)
            if (used > 0) { val s = size.copy(width = max(size.height, size.width * used)); if (over) drawRoundRect(Tone.over, size = s, cornerRadius = r) else drawRoundRect(Tone.gilt, size = s, cornerRadius = r) }
        }
        Soft("Limit ${Money.rounded(b.limit)}" + (limited?.let { " on $it" } ?: "") + (b.big?.let { ", leaving out payments of ${Money.rounded(it)} or more" } ?: ""))
    }
}

/** Older texts join by themselves; nothing waits for them. Said only when it takes a moment. */
@Composable private fun Reading(left: Int) {
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(left > 0) { if (left > 0) { delay(800); slow = true } else slow = false }
    AnimatedVisibility(slow) {
        Row(Modifier.fillMaxWidth().background(Tone.panel, RoundedCornerShape(24.dp)).padding(horizontal = 20.dp, vertical = 14.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(Tone.gold, CircleShape))
            Soft("Adding older months" + if (left > 1) ", ${count(left, "text")} to go" else "", plain(15, 500), Modifier.weight(1f))
        }
    }
}
