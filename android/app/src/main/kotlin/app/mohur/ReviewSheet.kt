package app.mohur

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mohur.core.Kind
import app.mohur.core.Ledger
import app.mohur.core.Money
import app.mohur.core.Review
import app.mohur.core.Txn

/** Questions as a deck of cards: answer the top one and it is thrown away. */
@Composable fun ReviewSheet(book: Book, gone: () -> Unit) = SheetFrame(gone) { close ->
    val skipped = remember { mutableStateListOf<String>() }
    val queue = book.questions.filter { it.id !in skipped }
    val q = queue.firstOrNull(); val touch = LocalHapticFeedback.current
    // The card just answered, on its way out.
    var thrown by remember { mutableStateOf<Question?>(null) }
    fun done(change: (Ledger) -> Unit) { thrown = q; touch.performHapticFeedback(HapticFeedbackType.Confirm); Store.edit(change) }

    SheetBar(if (queue.isEmpty()) null else "${queue.size} left", { RoundButton(R.drawable.ic_close, "Close", action = close) }) {
        if (q != null) T("Skip", round(17), Modifier.press(round = true) { thrown = q; skipped += q.id }.background(Tone.raised).padding(horizontal = 18.dp, vertical = 11.dp))
    }
    if (q == null) {
        if (skipped.isEmpty()) Empty(R.drawable.ic_check_circle, "All sorted", "New payees will show up here.") else Empty(R.drawable.ic_check_circle, "That's the rest", "Skipped ones will be here next time.")
        return@SheetFrame
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 38.dp).navigationBarsPadding().imePadding().padding(bottom = 20.dp), Arrangement.spacedBy(20.dp)) {
        Box {
            queue.drop(1).take(2).withIndex().reversed().forEach { (i, next) ->
                Box(Modifier.matchParentSize().graphicsLayer { val s = 0.93f - i * 0.07f; scaleX = s; scaleY = s; transformOrigin = TransformOrigin(0.5f, 0f); translationY = -(i + 1) * 15.dp.toPx(); alpha = 0.75f - i * 0.3f }.background(book.color(next.txn.accountId), RoundedCornerShape(34.dp)))
            }
            key(q.id) {
                val up = remember { Animatable(0f) }; LaunchedEffect(Unit) { up.animateTo(1f, sprung(0.55, 0.26)) }
                Box(Modifier.graphicsLayer { val s = 0.93f + 0.07f * up.value; scaleX = s; scaleY = s; transformOrigin = TransformOrigin(0.5f, 0f); translationY = -15.dp.toPx() * (1 - up.value) }) { QuestionCard(book, q) }
            }
            thrown?.takeIf { it.id != q.id }?.let { t ->
                key(t.id) {
                    val away = remember { Animatable(0f) }; LaunchedEffect(Unit) { away.animateTo(1f, tween(330)); if (thrown === t) thrown = null }
                    Box(Modifier.matchParentSize().graphicsLayer { translationX = -560.dp.toPx() * away.value; translationY = 40.dp.toPx() * away.value; rotationZ = -16 * away.value }) { QuestionCard(book, t) }
                }
            }
        }
        AnimatedContent(q, transitionSpec = { fadeIn(tween(200, 90)) togetherWith fadeOut(tween(90)) }, contentKey = { it.id }, label = "answers") { Answers(book, it, ::done) }
    }
}

@Composable fun SheetBar(title: String?, left: @Composable () -> Unit, right: @Composable () -> Unit) = Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), Alignment.Center) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { left(); Box(Modifier.weight(1f)); right() }
    if (title != null) T(title, round(17), Modifier.padding(horizontal = 64.dp), lines = 1, shrink = true)
}

@Composable private fun QuestionCard(book: Book, q: Question) = Column(Modifier.clip(RoundedCornerShape(34.dp)).background(book.color(q.txn.accountId)).fillMaxWidth().padding(24.dp), Arrangement.spacedBy(12.dp)) {
    OnCard {
        Soft(prompt(q.kind), round(17))
        T(q.txn.merchant, figure(32.sp, 800), lines = 2)
        Amount(q.total, 40, q.txn.currency)
        Soft(if (q.count > 1) "${q.count} payments, latest ${q.txn.date.say("dMMMM")}" else q.txn.date.say("dMMMMyjmm"), plain(15))
        q.habit?.let { Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) { Glyph(R.drawable.ic_schedule, 20.dp); T(it.line, plain(15, 600)) } }
        q.txn.sources.firstOrNull()?.let { HorizontalDivider(color = Color.Black.copy(alpha = 0.15f)); Soft(it.text, lines = if (q.habit == null && q.kind != Review.Payback) 6 else 2) }
    }
}

private fun prompt(kind: Review) = when (kind) {
    Review.Category -> "What is this for?"
    Review.PossibleDuplicate -> "Paid twice, or told twice?"
    Review.PossibleTransfer -> "Did you move this between your own accounts?"
    Review.Account -> "Which account was this?"
    Review.Currency -> "What did your bank charge in rupees?"
    Review.Payback -> "Was this their share of something?"
}

@Composable private fun Answers(book: Book, q: Question, done: ((Ledger) -> Unit) -> Unit) {
    val id = q.id
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp), Alignment.CenterHorizontally) {
        when (q.kind) {
            Review.Category -> {
                CategoryPicker(null) { c -> done { it.setCategory(c, id) } }
                More("It wasn't spending", listOf(Choice("Moved between my accounts", Kind.Transfer.icon) { done { it.setKind(Kind.Transfer, id) } }, Choice("Invested", Kind.Investment.icon) { done { it.setKind(Kind.Investment, id) } }))
            }
            Review.Payback -> Shares(book, q.txn, done)
            Review.PossibleDuplicate -> { MainButton("I paid twice") { done { it.confirm(id) } }; QuietButton("Count it once") { done { it.delete(id) } } }
            Review.PossibleTransfer -> { MainButton("Yes, my own transfer") { done { it.confirm(id) } }; QuietButton("No, separate payments") { done { it.rejectTransfer(id) } } }
            Review.Account -> {
                for (a in book.accounts) QuietButton(a.title) { done { it.setAccount(a.id, id) } }
                T("I don't know", plain(15, 500), Modifier.press { done { it.confirm(id) } }.padding(12.dp))
            }
            Review.Currency -> {
                var typed by remember { mutableStateOf("") }; val paise = Money.paise(typed) ?: 0
                Row(Modifier.fillMaxWidth().background(Tone.raised, CircleShape).padding(horizontal = 20.dp, vertical = 15.dp), Arrangement.spacedBy(8.dp)) {
                    Soft("₹", plain(20, 500))
                    BasicTextField(typed, { typed = it }, Modifier.weight(1f), textStyle = plain(20, 500).copy(color = Color.White), singleLine = true, cursorBrush = SolidColor(Tone.gold), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        decorationBox = { f -> if (typed.isEmpty()) Soft("Amount from your statement", plain(20)); f() })
                }
                MainButton("Save", on = paise > 0) { done { it.setRupees(paise, id) } }
            }
        }
    }
}

/** The payments it could be a share of, likeliest first. */
@Composable private fun Shares(book: Book, c: Txn, done: ((Ledger) -> Unit) -> Unit) {
    val options = remember(book, c.id) { book.ledger.payments(c.id) }
    for (t in options.take(3)) Row(Modifier.fillMaxWidth().press(radius = 24) { done { it.payBack(c.id, t.id) } }.background(Tone.panel).padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        TxnIcon(t)
        Column(Modifier.weight(1f)) { T(t.merchant, round(17), lines = 1); Soft("${t.date.say("dMMM")}, your part ${Money.text(t.spent - c.amount)}") }
        T(Money.text(t.amount), round(17))
    }
    QuietButton("No, just money in") { done { it.setKind(Kind.Income, c.id) } }
    More("It was for something else", options.drop(3).take(15).map { t -> Choice("${t.merchant}, ${Money.text(t.amount)}, ${t.date.say("dMMM")}") { done { it.payBack(c.id, t.id) } } } + Choice("Several payments, or not listed", Kind.Refund.icon) { done { it.payBack(c.id, null) } })
}

@Composable private fun More(title: String, choices: List<Choice>) {
    var open by remember { mutableStateOf(false) }
    Box { T(title, plain(15, 500), Modifier.press { open = true }.padding(12.dp)); Choices(open, choices) { open = false } }
}
