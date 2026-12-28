package app.mohur

import android.Manifest.permission.READ_SMS
import android.Manifest.permission.RECEIVE_SMS
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.mohur.core.LogEntry
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Part(val title: String) { Main("Settings"), Privacy("What Mohur can see"), Senders("Bank missing?"), Log("What arrived") }

@Composable fun SettingsSheet(book: Book, gone: () -> Unit) {
    var asking by rememberSaveable { mutableStateOf(false) }
    if (asking) PermissionSheet { asking = false; if (Store.reads) gone() } else SheetFrame(gone) { close ->
        var part by rememberSaveable { mutableStateOf(Part.Main) }
        Back(part != Part.Main) { part = Part.Main }
        SheetBar(part.title, { if (part != Part.Main) RoundButton(R.drawable.ic_chevron_left, "Back") { part = Part.Main } }) { RoundButton(R.drawable.ic_check, "Done", gold = true, action = close) }
        AnimatedContent(part, transitionSpec = {
            val way = if (targetState != Part.Main) 1 else -1
            (slideInHorizontally(sprung(0.4, 0.0)) { way * it / 4 } + fadeIn()) togetherWith (slideOutHorizontally(sprung(0.4, 0.0)) { -way * it / 6 } + fadeOut())
        }, label = "settings") {
            when (it) {
                Part.Main -> Main(book, { p -> part = p }, { asking = true }, close)
                Part.Privacy -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) { WhatMohurSees(8) }
                Part.Senders -> Strangers(book)
                Part.Log -> Arrivals(book.ledger.log)
            }
        }
    }
}

@Composable private fun Main(book: Book, go: (Part) -> Unit, ask: () -> Unit, close: () -> Unit) {
    val context = LocalContext.current; val scope = rememberCoroutineScope()
    var reads by remember { mutableStateOf(Store.reads) }; var may by remember { mutableStateOf(Store.mayRead) }; var locks by remember { mutableStateOf(Lock.on) }
    var erasing by remember { mutableStateOf(false) }; val erasedAt = remember { Store.erasedAt() }
    LifecycleResumeEffect(Unit) { may = Store.mayRead; onPauseOrDispose {} }
    val save = rememberLauncherForActivityResult(CreateDocument("text/csv")) { uri ->
        if (uri != null) scope.launch(Dispatchers.IO) {
            try { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(book.csv().encodeToByteArray()) } } catch (e: IOException) { Store.problem.value = "The file was not saved: ${e.localizedMessage}" }
        }
    }
    val sample = book.ledger.isSample
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 10.dp).navigationBarsPadding().padding(bottom = 24.dp), Arrangement.spacedBy(24.dp)) {
        if (!reads) Group("Bank texts") { Entry("Bring in my texts", "See what Mohur reads, then decide", R.drawable.ic_chat, action = ask) { Arrow() } }
        else Group("Bank texts", "Only texts from banks, cards and wallets are opened. Offers, scams and one-time codes in them are left out.") {
            Flip("Read bank texts", if (may) "New payments arrive by themselves" else "Android has switched this off", R.drawable.ic_chat, true) { Store.reads = false; reads = false }
            if (!may) { Line(); Entry("Allow it again", "Permissions, then SMS", R.drawable.ic_settings, action = { context.startActivity(appInfo(context.packageName)) }) { Arrow() } }
            Line(); Entry("Bank missing?", "Pick its sender from your texts", R.drawable.ic_account_balance, on = may, action = { go(Part.Senders) }) { Arrow() }
            Line(); Entry("What arrived", book.ledger.log.firstOrNull()?.let { "Last one ${ago(it.date)}" } ?: "Nothing yet", R.drawable.ic_schedule, action = { go(Part.Log) }) { Arrow() }
        }
        Group("Privacy") {
            Entry("What Mohur can see", icon = R.drawable.ic_front_hand, action = { go(Part.Privacy) }) { Arrow() }; Line()
            Flip("Lock Mohur", "With your fingerprint, face or PIN", R.drawable.ic_lock, locks) { on -> Lock.set(on) { locks = Lock.on } }; Line()
            Entry("Save as a spreadsheet", "A file with every payment", R.drawable.ic_download, on = !book.isEmpty, action = { save.launch("Mohur.csv") }); Line()
            Entry(if (sample) "Clear the sample" else "Erase everything", icon = R.drawable.ic_delete, color = Tone.alarm, on = !book.isEmpty, action = { erasing = true })
            erasedAt?.let { Line(); Entry("Bring back erased payments", "Erased ${ago(it)}, kept for 7 days", R.drawable.ic_undo, action = { Store.undoErase(); close() }) }
        }
    }
    if (erasing) Ask(
        if (sample) "Clear the sample?" else "Erase every payment, account and rule?",
        if (sample) null else "You can bring them back for 7 days. After that they are gone. Mohur stops reading your texts, and the texts themselves stay on your phone.", if (sample) "Clear" else "Erase", true, onNo = { erasing = false },
    ) { erasing = false; Store.erase(); close() }
}

private fun ago(at: Long) = if (System.currentTimeMillis() - at < 60_000) "just now" else DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString().replaceFirstChar { it.lowercase() }
private fun appInfo(name: String) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$name"))

/** Sender names only. What those texts say stays closed until one is picked. */
@Composable private fun Strangers(book: Book) {
    val context = LocalContext.current; var all by remember { mutableStateOf<List<Pair<String, Int>>?>(null) }
    LaunchedEffect(Unit) { all = withContext(Dispatchers.Default) { Inbox.strangers(context) } }
    val picked = book.ledger.picked
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 10.dp, 16.dp, 60.dp)) {
        item { Soft("These senders are new to Mohur. Switch on your bank, and Mohur reads its payment texts too. Leave shops, couriers and everyone else off.", plain(15), Modifier.padding(horizontal = 8.dp).padding(bottom = 16.dp)) }
        val list = all.orEmpty() + picked.filter { p -> all.orEmpty().none { it.first == p } }.map { it to 0 }
        item { Group { list.forEachIndexed { i, (code, n) -> if (i > 0) Line(); Flip(code, if (n > 0) count(n, "text") else null, on = code in picked) { Store.pick(code, it) } } } }
        if (all?.isEmpty() == true && picked.isEmpty()) item { Empty(R.drawable.ic_check_circle, "No unknown senders", "Mohur already knows every company that texts you.") }
    }
}

@Composable private fun Arrivals(log: List<LogEntry>) = LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 10.dp, 16.dp, 60.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    items(log) { e ->
        Column(Modifier.panel(22).padding(16.dp, 13.dp), Arrangement.spacedBy(3.dp)) {
            Row { T(e.outcome, plain(17, 500), Modifier.weight(1f)); Soft(e.date.say("dMMMjmm")) }
            e.sender?.let { Soft(it) }
            e.text?.let { SelectionContainer { T(it, plain(13)) } }
        }
    }
    if (log.isEmpty()) item { Empty(R.drawable.ic_inbox, "Nothing yet", "Each new text from a bank is listed here, with what Mohur did.") }
}

// Permission

/** Asked once before the first text is read, and always there in Settings. */
@Composable fun PermissionSheet(gone: () -> Unit) = SheetFrame(gone) { close ->
    val context = LocalContext.current; var refused by rememberSaveable { mutableStateOf(false) }
    fun begin() { Store.reads = true; close() }
    val ask = rememberLauncherForActivityResult(RequestMultiplePermissions()) { if (Store.mayRead) begin() else refused = true }
    // Coming back from Android's settings with the switch on is a yes.
    LifecycleResumeEffect(refused) { if (refused && Store.mayRead) begin(); onPauseOrDispose {} }
    val buttons: @Composable () -> Unit = { Column(Modifier.background(Color.Black).padding(horizontal = 24.dp).padding(top = 14.dp).navigationBarsPadding().padding(bottom = 10.dp), Arrangement.spacedBy(10.dp)) {
        if (refused) MainButton("Open Mohur's settings") { context.startActivity(appInfo(context.packageName)) } else MainButton("Allow and continue") { if (Store.mayRead) begin() else ask.launch(arrayOf(READ_SMS, RECEIVE_SMS)) }
        QuietButton("Not now", action = close)
    } }
    // With little height the buttons come after the text, so it can be read before anyone says yes.
    val short = isShort()
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { if (refused) Refused() else WhatMohurSees(20); if (short) buttons() }
    if (!short) buttons()
}

@Composable private fun Refused() = Column(Modifier.padding(horizontal = 24.dp).padding(top = 20.dp, bottom = 24.dp), Arrangement.spacedBy(16.dp)) {
    Glyph(R.drawable.ic_chat, 56.dp, Tone.gold)
    T("Android said no to reading texts", figure(34.sp, 800), Modifier.semantics { heading() })
    Soft("Open Mohur's settings, tap Permissions, then SMS, and choose Allow.", plain(17))
    Soft("If SMS is greyed out, tap the three dots at the top of that page first and choose “Allow restricted settings”. Android hides it for apps that don't come from the Play Store.", plain(17))
}

// Every line here has to stay true. Check them when the app starts to do something new.
@Composable private fun WhatMohurSees(top: Int) = Column(Modifier.padding(horizontal = 24.dp).padding(top = top.dp, bottom = 24.dp)) {
    val points = listOf(
        Triple(R.drawable.ic_chat to Tone.cards[1], "Opens bank texts only", "Android's permission covers every text. Mohur looks at who sent it first, and opens only those from banks, cards and wallets. Offers and one-time codes are never saved. Android's question also mentions sending; Mohur can't send texts."),
        Triple(R.drawable.ic_lock to Tone.gold, "Saves them on this phone", "Payments and their bank texts are stored in the app, with no account or server. They are left out of Google's cloud backup."),
        Triple(R.drawable.ic_wifi_off to Tone.cards[2], "Sends nothing", "Mohur has no permission to use the internet, so Android itself keeps it offline: no ads, no tracking."),
        Triple(R.drawable.ic_front_hand to Tone.cards[3], "Stops when you say so", "Switch reading off or erase everything in Settings, any time."),
    )
    Box(Modifier.deal(0)) { Glyph(R.drawable.ic_phonelink_lock, 60.dp, Tone.gold) }
    T("Your messages stay on this phone", figure(34.sp, 800), Modifier.padding(top = 16.dp).semantics { heading() }.deal(1))
    Column(Modifier.padding(top = 26.dp), Arrangement.spacedBy(22.dp)) {
        points.forEachIndexed { i, (look, title, detail) ->
            Row(Modifier.semantics(mergeDescendants = true) {}.deal(i + 2), Arrangement.spacedBy(14.dp)) { Dot(look.first, look.second); Column(verticalArrangement = Arrangement.spacedBy(3.dp)) { T(title, round(17)); Soft(detail, plain(15)) } }
        }
    }
}
