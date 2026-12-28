package app.mohur

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.mohur.core.Budget
import app.mohur.core.Category
import app.mohur.core.Direction
import app.mohur.core.Kind
import app.mohur.core.Money
import app.mohur.core.Txn
import app.mohur.core.localDate
import app.mohur.core.localTime
import app.mohur.core.startMillis
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.delay

@Composable private fun ColumnScope.Scroll(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.weight(1f, false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 6.dp).imePadding().navigationBarsPadding().padding(bottom = 24.dp), Arrangement.spacedBy(20.dp), content = content)

// One payment

@Composable fun PaymentSheet(book: Book, id: String, gone: () -> Unit) = SheetFrame(gone, half = true) { close ->
    val t = book.ledger.txn(id)
    if (t == null) { LaunchedEffect(Unit) { close() }; return@SheetFrame }
    var note by rememberSaveable { mutableStateOf(t.note) }; val latest by rememberUpdatedState(note); var deleting by remember { mutableStateOf(false) }
    fun save() { val n = latest; if (Store.book.value.ledger.txn(id)?.note.let { it != null && it != n }) Store.edit { it.setNote(n, id) } }
    DisposableEffect(Unit) { onDispose { save() } }

    SheetBar(null, {}) { RoundButton(R.drawable.ic_check, "Done", gold = true, action = close) }
    Scroll {
        val card by animateColorAsState(when (t.kind) { Kind.Spending, Kind.Refund -> t.category.color; Kind.Income -> Tone.under; else -> Tone.plain }, label = "card")
        Column(Modifier.clip(RoundedCornerShape(30.dp)).background(card).fillMaxWidth().padding(20.dp), Arrangement.spacedBy(20.dp)) {
            OnCard {
                Row(verticalAlignment = Alignment.CenterVertically) { TxnIcon(t, 48.dp); Soft(t.date.say("dMMMMyjmm"), round(15), Modifier.weight(1f).padding(start = 12.dp), align = TextAlign.End) }
                Column { T(t.merchant, round(20), lines = 2); Amount(t.amount, 48, t.currency) }
            }
        }
        val foot = listOfNotNull(
            "A new category applies to every payment to ${t.merchant}.".takeIf { t.kind == Kind.Spending && t.merchantKey.isNotEmpty() },
            "Mohur took this for a friend's share. If it wasn't, choose Nothing, and it stops guessing for ${t.merchant}.".takeIf { t.matched },
        ).joinToString(" ").ifEmpty { null }
        Group(foot = foot) {
            if (t.kind == Kind.Spending) { Choose("Category", t.category.title, Category.entries.map { c -> Choice(c.title, c.icon, c.color, c == t.category) { Store.edit { it.setCategory(c, id) } } }); Line() }
            Choose("Counts as", t.kind.title, Kind.entries.map { k -> Choice(k.title, k.icon, chosen = k == t.kind) { Store.edit { it.setKind(k, id) } } }); Line()
            if (t.direction == Direction.Credit && t.isRupees && (t.kind == Kind.Income || t.kind == Kind.Refund)) { ShareChoice(book, t); Line() }
            if (book.accounts.isNotEmpty() && t.sources.isNotEmpty()) { Choose("Account", book.ledger.account(t.accountId)?.title ?: "Not known", book.accounts.map { a -> Choice(a.title, chosen = a.id == t.accountId) { Store.edit { it.setAccount(a.id, id) } } }); Line() }
            Field(note, { note = it }, "Add a note", ::save)
        }
        book.ledger.txn(t.linkedId)?.let { Group(if (t.kind == Kind.Refund) "Money back for" else "Other side of this transfer") { TxnRow(it, book.ledger.account(it.accountId), true, Modifier.padding(16.dp, 11.dp)) } }
        val back = if (t.refunded > 0) book.ledger.txns.filter { it.linkedId == t.id && it.kind == Kind.Refund } else emptyList()
        if (back.isNotEmpty()) Group("Money back") {
            for (b in back) { TxnRow(b, book.ledger.account(b.accountId), true, Modifier.padding(16.dp, 11.dp)); Line() }
            Entry("Your part") { T(Money.text(t.spent), round(17)) }
        }
        if (t.sources.isNotEmpty()) Group(if (t.sources.size > 1) "Reported ${t.sources.size} times, counted once" else "Where this came from") {
            t.sources.forEachIndexed { i, s ->
                if (i > 0) Line()
                Column(Modifier.padding(16.dp, 12.dp), Arrangement.spacedBy(6.dp)) { Soft(listOfNotNull(s.channel.title, s.sender).joinToString(" from "), plain(13, 500)); SelectionContainer { T(s.text, plain(13)) } }
            }
            t.reference?.let { Line(); Row(Modifier.padding(16.dp, 12.dp)) { Soft("Reference", modifier = Modifier.weight(1f)); SelectionContainer { T(it, plain(13)) } } }
        }
        Group { Entry("Delete this payment", color = Tone.alarm, action = { deleting = true }) }
    }
    if (deleting) AskDelete({ deleting = false }) { deleting = false; close(); Store.edit { it.delete(id) } }
}

/** Whether money received was someone's share, and of what. */
@Composable private fun ShareChoice(book: Book, t: Txn) {
    val options = remember(book, t.id) { book.ledger.payments(t.id).take(20).let { o -> val mine = book.ledger.txn(t.linkedId); if (mine != null && o.none { it.id == mine.id }) listOf(mine) + o else o } }
    fun name(o: Txn) = "${o.merchant}, ${Money.text(o.amount)}, ${o.date.say("dMMM")}"
    val value = if (t.kind == Kind.Income) "Nothing" else book.ledger.txn(t.linkedId)?.let(::name) ?: "Several, or not listed"
    Choose("Their share of", value, listOf(
        Choice("Nothing", chosen = t.kind == Kind.Income) { Store.edit { it.setKind(Kind.Income, t.id) } }, Choice("Several, or not listed", chosen = t.kind == Kind.Refund && t.linkedId == null) { Store.edit { it.payBack(t.id, null) } },
    ) + options.map { o -> Choice(name(o), chosen = t.linkedId == o.id) { Store.edit { it.payBack(t.id, o.id) } } })
}

@Composable private fun Field(value: String, change: (String) -> Unit, hint: String, done: () -> Unit = {}) {
    val focus = LocalFocusManager.current
    BasicTextField(
        value, change, Modifier.fillMaxWidth().padding(16.dp), textStyle = plain(17).copy(color = Color.White), cursorBrush = SolidColor(Tone.gold), singleLine = true,
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { done(); focus.clearFocus() }), decorationBox = { f -> if (value.isEmpty()) Soft(hint, plain(17)); f() },
    )
}

/** The big ₹ number that is typed rather than read. */
@Composable private fun BigAmount(value: TextFieldValue, change: (TextFieldValue) -> Unit, tall: Int, whole: Boolean, focus: FocusRequester, says: String) {
    // On its side, the keyboard leaves room for one smaller line.
    val size = if (isShort()) 40 else tall
    Row(Modifier.fillMaxWidth().clickable(remember { MutableInteractionSource() }, null) { focus.requestFocus() }, Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
        Soft("₹", figure((size / 2).sp, 600), Modifier.alignByBaseline())
        BasicTextField(
            value, change, Modifier.alignByBaseline().width(IntrinsicSize.Min).widthIn(min = with(LocalDensity.current) { (size * 0.7f).sp.toDp() }).focusRequester(focus).semantics { contentDescription = says }, textStyle = figure(size.sp).copy(color = Color.White), singleLine = true, cursorBrush = SolidColor(Tone.gold),
            keyboardOptions = KeyboardOptions(keyboardType = if (whole) KeyboardType.Number else KeyboardType.Decimal, imeAction = ImeAction.Done), decorationBox = { f -> Box { if (value.text.isEmpty()) T("0", figure(size.sp), color = night.faint); f() } },
        )
    }
}

// Adding one by hand

@OptIn(ExperimentalMaterial3Api::class)
@Composable fun AddSheet(gone: () -> Unit) = SheetFrame(gone) { close ->
    var typed by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }; var name by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf(Category.Food) }; var at by rememberSaveable { mutableStateOf(System.currentTimeMillis()) }
    var asksDay by remember { mutableStateOf(false) }; var asksTime by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }; val paise = Money.paise(typed.text) ?: 0
    LaunchedEffect(Unit) { delay(250); focus.requestFocus() }

    SheetBar("Cash or anything else", { RoundButton(R.drawable.ic_close, "Cancel", action = close) }) {
        RoundButton(R.drawable.ic_check, "Save", paise > 0, true) { val (n, c, d) = Triple(name, category, at); Store.add { it.add(paise, n, c, d) }; close() }
    }
    Scroll {
        BigAmount(typed, { typed = it }, 76, false, focus, "Amount in rupees")
        CategoryPicker(category) { category = it }
        Group {
            Field(name, { name = it }, "What was it?"); Line()
            Entry("When") {
                T(at.say("dMMMy"), plain(17), Modifier.press(radius = 12) { asksDay = true }.background(Tone.raised).padding(12.dp, 7.dp), Tone.gold)
                T(at.say("jmm"), plain(17), Modifier.press(radius = 12) { asksTime = true }.background(Tone.raised).padding(12.dp, 7.dp), Tone.gold)
            }
        }
    }
    // Nothing can have been paid in the future.
    fun move(day: LocalDate, hour: Int, minute: Int) { at = minOf(day.atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), System.currentTimeMillis()) }
    if (asksDay) {
        val state = rememberDatePickerState(at.localDate().startMillis(ZoneOffset.UTC), selectableDates = object : SelectableDates { override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis <= LocalDate.now().startMillis(ZoneOffset.UTC) })
        DatePickerDialog({ asksDay = false }, { TextButton({ asksDay = false; state.selectedDateMillis?.let { val was = at.localTime(); move(it.localDate(ZoneOffset.UTC), was.hour, was.minute) } }) { T("Done", round(16), color = Tone.gold) } }) { DatePicker(state) }
    }
    if (asksTime) {
        val was = at.localTime(); val state = rememberTimePickerState(was.hour, was.minute)
        Ask("When was it?", null, "Done", onNo = { asksTime = false }, body = { TimePicker(state) }) { asksTime = false; move(was.toLocalDate(), state.hour, state.minute) }
    }
}

/** Category tiles shared by Add and Review. The chosen one fills with its colour. */
@Composable fun CategoryPicker(chosen: Category?, pick: (Category) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val touch = LocalHapticFeedback.current
    for (line in Category.entries.chunked(4)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (c in line) {
            val on = chosen == c; val back by animateColorAsState(if (on) c.color else Tone.raised, label = "tile"); val scale by animateFloatAsState(if (on) 1.15f else 1f, sprung(), label = "icon")
            Column(
                Modifier.weight(1f).semantics(mergeDescendants = true) { selected = on }.press(radius = 22) { touch.performHapticFeedback(HapticFeedbackType.SegmentTick); pick(c) }.background(back).heightIn(min = 70.dp).padding(vertical = 10.dp, horizontal = 4.dp),
                Arrangement.spacedBy(5.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
            ) {
                Glyph(c.icon, 24.dp, if (on) Color.Black else c.color, modifier = Modifier.graphicsLayer { scaleX = scale; scaleY = scale })
                T(c.title, round(12), color = if (on) Color.Black else Color.White, lines = 1, shrink = true)
            }
        }
        repeat(4 - line.size) { Box(Modifier.weight(1f)) }
    }
}

// The monthly limit

/** Starts from what everyday spending usually comes to. */
@Composable fun LimitSheet(book: Book, gone: () -> Unit) = SheetFrame(gone) { close ->
    val saved = book.ledger.budget; val now = remember { System.currentTimeMillis() }
    // To the nearest hundred rupees, which is easier to remember.
    fun near(paise: Long) = maxOf(1, (paise + 5_000) / 10_000) * 100
    // "15000" becomes "15,000" while typing.
    fun shown(rupees: Long?) = (rupees?.let { Money.split(it * 100).first } ?: "").let { TextFieldValue(it, TextRange(it.length)) }
    var big by rememberSaveable { mutableStateOf(if (saved != null) saved.big ?: 0 else 200_000) }
    var account by rememberSaveable { mutableStateOf(saved?.account?.takeIf { book.ledger.account(it) != null }) }
    val usual = remember(book, big, account) { book.ledger.usualMonth(Budget(0, big.takeIf { it > 0 }, account), now) }
    var typed by remember { mutableStateOf(shown(saved?.let { it.limit / 100 } ?: usual?.let(::near))) }
    var suggested by remember { mutableStateOf(usual) }
    val rupees = typed.text.filter { it in '0'..'9' }.toLongOrNull() ?: 0; val budget = Budget(rupees * 100, big.takeIf { it > 0 }, account)
    // A suggestion nobody has changed yet follows the choices below it.
    LaunchedEffect(usual) { val was = suggested; if (saved == null && was != null && usual != null && rupees == near(was)) typed = shown(near(usual)); suggested = usual }
    val focus = remember { FocusRequester() }; LaunchedEffect(Unit) { if (typed.text.isEmpty()) { delay(250); focus.requestFocus() } }
    val preview = remember(book, budget) { if (rupees > 0) book.ledger.copy().also { it.budget = budget }.daily(now).allowance(now.localDate()) else null }

    SheetBar("Monthly limit", { RoundButton(R.drawable.ic_close, "Cancel", action = close) }) { RoundButton(R.drawable.ic_check, "Save", rupees > 0, true) { Store.edit { it.budget = budget }; close() } }
    Scroll {
        BigAmount(typed, { new -> typed = shown(new.text.filter { it in '0'..'9' }.take(8).toLongOrNull()) }, 70, true, focus, "Monthly limit in rupees")
        if (preview != null) Box(Modifier.fillMaxWidth(), Alignment.Center) { Verdict(if (preview.monthLeft < 0) "Already ${Money.rounded(-preview.monthLeft)} over this" else "${Money.rounded(preview.share)} a day for the rest of the month", preview.monthLeft < 0) }
        Group(foot = "Rent and other big payments would use up every day after them, so they don't count towards the limit. When friends pay you back, only your own part counts.") {
            if (book.accounts.size > 1) { Choose("Count payments from", book.ledger.account(account)?.title ?: "All accounts", listOf(Choice("All accounts", chosen = account == null) { account = null }) + book.accounts.map { a -> Choice(a.title, chosen = account == a.id) { account = a.id } }); Line() }
            if (usual != null) { Entry("You usually spend", action = { typed = shown(near(usual)) }) { T("${Money.rounded(usual)} a month", plain(17, 600), color = Tone.gold) }; Line() }
            Choose("Leave out payments of", if (big > 0) "${Money.rounded(big)} or more" else "Nothing, count all", listOf(100_000L, 200_000, 500_000, 1_000_000).map { b -> Choice("${Money.rounded(b)} or more", chosen = big == b) { big = b } } + Choice("Nothing, count all", chosen = big == 0L) { big = 0 })
        }
        if (saved != null) Group { Entry("Remove the limit", color = Tone.alarm, action = { Store.edit { it.budget = null }; close() }) }
    }
}
