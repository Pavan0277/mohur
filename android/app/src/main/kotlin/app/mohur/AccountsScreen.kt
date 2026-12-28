package app.mohur

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.mohur.core.Account
import app.mohur.core.Money
import java.time.YearMonth
import kotlin.math.abs
import kotlinx.coroutines.delay

/** Every account and wallet as one stack of cards. */
@Composable fun AccountsScreen(book: Book, open: (String) -> Unit) {
    var card by rememberSaveable { mutableStateOf<String?>(null) }
    var inside by rememberSaveable { mutableStateOf<String?>(null) }
    Back(inside != null) { inside = null }
    AnimatedContent(inside, transitionSpec = {
        val way = if (targetState != null) 1 else -1
        (slideInHorizontally(sprung(0.4, 0.0)) { way * it / 4 } + fadeIn()) togetherWith (slideOutHorizontally(sprung(0.4, 0.0)) { -way * it / 6 } + fadeOut())
    }, label = "account") { id ->
        if (id != null) AccountPage(book, id, { inside = null }, open)
        else Page({}, {}, 18, "Accounts") {
            if (book.accounts.isEmpty()) Empty(R.drawable.ic_credit_card, "No accounts yet", "Each bank, card and wallet gets its own card here once a text from it is read.")
            else {
                CardStack(book.accounts, { it.id }, { book.color(it.id) }, book.ledger.account(card)?.id ?: book.accounts[0].id, { card = it }, { a ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        T(a.name, round(20, 800), Modifier.weight(1f), lines = 1); T(Money.rounded(book.spentThisMonth(a.id)), round(20, 800), Modifier.padding(start = 10.dp), lines = 1)
                    }
                }) { a ->
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        AccountFacts(book, a)
                        T("See payments", round(17), Modifier.fillMaxWidth().press(round = true) { inside = a.id }.background(Color.Black).padding(vertical = 14.dp), Color.White, 1, TextAlign.Center)
                    }
                }
                Soft("Amounts are what you spent this month. Balances are the last ones your bank mentioned.", modifier = Modifier.padding(horizontal = 20.dp), align = TextAlign.Center)
            }
        }
    }
}

/** What a card says once it is open. */
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun AccountFacts(book: Book, a: Account) = Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp)) {
    book.ledger.balance(a.id)?.let { (paise, at) -> Column { Amount(paise, 40); Soft("Balance on ${at.say("dMMMM")}", plain(15, 500)) } }
    val top = remember(book, a.id) {
        book.txns(YearMonth.now()).filter { it.accountId == a.id && it.spent > 0 }.groupBy { it.category }.mapValues { (_, t) -> t.sumOf { it.spent } }.entries.sortedByDescending { it.value }.take(2).map { "${it.key.title} ${Money.rounded(it.value)}" }
    }
    val chips = a.hints.filter { it.isNumber }.map { "${if (it.isCard) "Card" else "Account"} ${it.tail.takeLast(4)}" } + (if (a.isCreditCard) listOf("Credit card") else emptyList()) + top
    if (chips.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        for (c in chips) T(c, round(13), Modifier.background(Color.White.copy(alpha = 0.45f), CircleShape).padding(horizontal = 12.dp, vertical = 7.dp), lines = 1)
    }
}

@Composable private fun AccountPage(book: Book, id: String, back: () -> Unit, open: (String) -> Unit) {
    val a = book.ledger.account(id)
    if (a == null) { LaunchedEffect(Unit) { back() }; return }
    val rows = remember(book, id) { book.days.flatMap { it.txns }.filter { it.accountId == id } }
    val gaps = remember(book, id) { book.ledger.gaps(id).takeLast(5).reversed() }
    val others = book.ledger.accounts.filter { it.id != id }
    var menu by remember { mutableStateOf(false) }; var joining by remember { mutableStateOf(false) }; var renaming by remember { mutableStateOf(false) }; var into by remember { mutableStateOf<Account?>(null) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding()) {
            item { Column(Modifier.clip(RoundedCornerShape(30.dp)).background(book.color(id)).fillMaxWidth().padding(20.dp), Arrangement.spacedBy(14.dp)) { OnCard { T(a.name, round(22, 800)); AccountFacts(book, a) } } }
            if (gaps.isNotEmpty()) item {
                Box(Modifier.padding(top = 22.dp)) {
                    Group("Missing messages", "Your bank's balance moved by these amounts, but there is no text for them. It may have been deleted or never sent.") {
                        gaps.forEachIndexed { i, g ->
                            if (i > 0) Line()
                            Entry(if (g.amount < 0) "Went out unseen" else "Came in unseen", "${g.from.say("dMMM")} to ${g.to.say("dMMM")}") { Soft(Money.text(abs(g.amount)), plain(17)) }
                        }
                    }
                }
            }
            item { Soft("Payments", round(15), Modifier.padding(start = 16.dp, top = 22.dp, bottom = 8.dp)) }
            payments(rows, book, names = false, showsDate = true, open = open)
            item { Box(Modifier.height(1.dp)) }
        }
        TopBar({ RoundButton(R.drawable.ic_chevron_left, "Back", action = back) }, {
            Box {
                RoundButton(R.drawable.ic_more_horiz, "Account options") { menu = true }
                Choices(menu, listOf(Choice("Rename", R.drawable.ic_edit) { renaming = true }) + if (others.isEmpty()) emptyList() else listOf(Choice("Same as another account", R.drawable.ic_call_merge) { joining = true })) { menu = false }
                Choices(joining, others.map { o -> Choice(o.title) { into = o } }) { joining = false }
            }
        }, a.name)
    }
    if (renaming) {
        var name by remember { mutableStateOf(TextFieldValue(a.name, TextRange(a.name.length))) }
        val focus = remember { FocusRequester() }; LaunchedEffect(Unit) { delay(150); focus.requestFocus() }
        Ask("Rename account", null, "Save", onNo = { renaming = false }, body = {
            BasicTextField(name, { name = it }, Modifier.fillMaxWidth().focusRequester(focus).background(Color.Black, RoundedCornerShape(16.dp)).padding(16.dp), textStyle = plain(17).copy(color = Color.White), singleLine = true, cursorBrush = SolidColor(Tone.gold))
        }) { renaming = false; val n = name.text.trim(); if (n.isNotEmpty()) Store.edit { it.rename(id, n) } }
    }
    into?.let { o ->
        Ask("Join with ${o.title}?", "Use this for a debit card and the account behind it. This can't be undone.", "Join accounts", onNo = { into = null }) { into = null; back(); Store.edit { it.mergeAccount(id, o.id) } }
    }
}
