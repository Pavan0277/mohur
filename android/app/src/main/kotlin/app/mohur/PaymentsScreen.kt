package app.mohur

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.mohur.core.Kind
import app.mohur.core.Money
import java.time.LocalDate
import kotlinx.coroutines.launch

@Composable fun PaymentsScreen(book: Book, today: LocalDate, sheet: (Sheet) -> Unit, open: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var kind by rememberSaveable { mutableStateOf<Kind?>(null) }
    var account by rememberSaveable { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<String?>(null) }
    val days = remember(book, query, kind, account) { find(book, query, kind, account) }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = listPadding()) {
            item(key = "search") { Search(query) { query = it } }
            item(key = "kinds") {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 14.dp, bottom = 4.dp), Arrangement.spacedBy(8.dp)) {
                    Chip("All", kind == null) { kind = null }
                    for (k in Kind.entries) Chip(if (k == Kind.Transfer) "Moved" else k.title, kind == k) { kind = k }
                }
            }
            for (d in days) {
                item(key = d.id.toString()) {
                    Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 8.dp)) {
                        Soft(title(d.id, today), round(15), Modifier.weight(1f)); if (d.spent != 0L) Soft(Money.text(d.spent), round(15))
                    }
                }
                payments(d.txns, book, wrap = { t, row -> Swipe({ deleting = t.id }, row) }, open = open)
            }
            if (days.isEmpty()) item { if (book.isEmpty) Empty(R.drawable.ic_format_list_bulleted, "No payments yet", "They show here as soon as a bank text is read.") else Empty(R.drawable.ic_search, "Nothing here", "Try another word, or clear the filter.") }
        }
        TopBar({}, {
            Box {
                RoundButton(R.drawable.ic_credit_card, "Choose an account", gold = account != null) { picking = true }
                Choices(picking, listOf(Choice("All accounts", chosen = account == null) { account = null }) + book.accounts.map { a -> Choice(a.title, chosen = account == a.id) { account = a.id } }) { picking = false }
            }
            RoundButton(R.drawable.ic_add, "Add a payment") { sheet(Sheet.Add) }
        }, "Payments")
    }
    deleting?.let { id -> AskDelete({ deleting = null }) { deleting = null; Store.edit { it.delete(id) } } }
}

@Composable fun AskDelete(no: () -> Unit, yes: () -> Unit) = Ask("Delete this payment?", "It stays deleted, even when Mohur reads your texts again.", "Delete", true, onNo = no, onYes = yes)

@Composable private fun Search(query: String, change: (String) -> Unit) {
    val focus = LocalFocusManager.current
    Row(Modifier.fillMaxWidth().background(Tone.panel, CircleShape).padding(start = 16.dp, end = 6.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
        Glyph(R.drawable.ic_search, 22.dp, night.soft)
        BasicTextField(
            query, change, Modifier.weight(1f).padding(vertical = 13.dp), textStyle = plain(17).copy(color = Color.White), singleLine = true, cursorBrush = SolidColor(Tone.gold),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
            decorationBox = { field -> if (query.isEmpty()) Soft("Payee, amount, note", plain(17)); field() },
        )
        if (query.isNotEmpty()) Box(Modifier.press(round = true) { change(""); focus.clearFocus() }.padding(10.dp)) { Glyph(R.drawable.ic_close, 20.dp, night.soft, "Clear") }
    }
}

@Composable private fun Chip(title: String, on: Boolean, pick: () -> Unit) {
    val back by animateColorAsState(if (on) Tone.gold else Tone.raised, label = "chip")
    T(title, round(15), Modifier.semantics { selected = on }.press(round = true, action = pick).background(back).padding(horizontal = 16.dp, vertical = 10.dp), if (on) Color.Black else Color.White, 1)
}

/** Swiping left only asks. Nothing goes without a yes. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun Swipe(ask: () -> Unit, row: @Composable () -> Unit) {
    val state = rememberSwipeToDismissBoxState(); val scope = rememberCoroutineScope()
    SwipeToDismissBox(state, {
        Box(Modifier.fillMaxSize().background(Tone.alarm).padding(end = 22.dp), Alignment.CenterEnd) { Glyph(R.drawable.ic_delete, 24.dp, Color.Black) }
    }, enableDismissFromStartToEnd = false, onDismiss = { if (it == SwipeToDismissBoxValue.EndToStart) ask(); scope.launch { state.reset() } }) { Box(Modifier.background(Tone.panel)) { row() } }
}

private fun find(book: Book, query: String, kind: Kind?, account: String?): List<DayGroup> {
    val q = query.trim().lowercase()
    if (q.isEmpty() && kind == null && account == null) return book.days
    val digits = q.replace(",", "").replace("₹", "")
    return book.days.mapNotNull { d ->
        d.txns.filter { t ->
            (kind == null || t.kind == kind) && (account == null || t.accountId == account) &&
                (q.isEmpty() || q in t.merchant.lowercase() || q in t.note.lowercase() || q in t.category.title.lowercase() || digits.toLongOrNull() != null && "${t.amount / 100}".startsWith(digits) || t.reference?.lowercase() == q)
        }.ifEmpty { null }?.let { DayGroup(d.id, it) }
    }
}

private fun title(d: LocalDate, today: LocalDate) = when (d) { today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> d.say(if (d.year == today.year) "EEEEdMMMM" else "dMMMMy") }
