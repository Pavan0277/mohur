package app.mohur

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDate

enum class Screen(val title: String, val icon: Int) {
    Home("Home", R.drawable.ic_home), Spending("Spending", R.drawable.ic_bar_chart), Payments("Payments", R.drawable.ic_format_list_bulleted), Accounts("Accounts", R.drawable.ic_credit_card)
}

/** What can slide up over the screens. */
enum class Sheet { Add, Permission, Settings, Review, Limit }

class MainActivity : ComponentActivity() {
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        Lock.attach(this)
        val ask = if (BuildConfig.DEBUG && saved == null) intent.getStringExtra("show") else null
        setContent {
            MaterialTheme(darkColorScheme(primary = Tone.gold, onPrimary = Color.Black, primaryContainer = Tone.gold, onPrimaryContainer = Color.Black, surface = Tone.panel, surfaceContainer = Tone.raised, surfaceContainerHigh = Tone.panel, surfaceContainerHighest = Tone.raised, onSurface = Color.White, background = Color.Black, secondaryContainer = Tone.raised, tertiaryContainer = Tone.raised, error = Tone.alarm)) {
                // Clear of a camera at the side, and no wider than reads well on a tablet or an open foldable.
                Box(Modifier.fillMaxSize().background(Color.Black).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)), Alignment.TopCenter) {
                    Box(Modifier.widthIn(max = 600.dp).fillMaxSize()) { Root(ask) }
                }
            }
        }
    }
}

@Composable private fun BoxScope.Root(ask: String?) {
    val book by Store.book.collectAsStateWithLifecycle()
    val problem by Store.problem.collectAsStateWithLifecycle()
    // Debug builds can be told to open a screen, so each one can be looked at.
    var screen by rememberSaveable { mutableStateOf(Screen.entries.firstOrNull { it.name == ask } ?: Screen.Home) }
    var sheet by rememberSaveable { mutableStateOf(Sheet.entries.firstOrNull { it.name == ask }) }
    var payment by rememberSaveable { mutableStateOf<String?>(null) }
    var today by rememberSaveable { mutableStateOf(LocalDate.now()) }

    // Coming back to Mohur is the moment to look for anything missed. Left open overnight, "today" moves on by itself.
    LifecycleResumeEffect(Unit) { today = LocalDate.now(); Store.scan(); onPauseOrDispose {} }

    if (book.ready) {
        if (book.isEmpty && !Store.reads) Welcome { sheet = if (it) Sheet.Permission else null }
        else {
            val kept = rememberSaveableStateHolder(); val short = isShort()
            AnimatedContent(screen, if (short) Modifier.padding(end = 70.dp) else Modifier, transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(110)) }, label = "screen") { s ->
                kept.SaveableStateProvider(s.name) {
                    when (s) {
                        Screen.Home -> HomeScreen(book, today, { screen = it }, { sheet = it }, { payment = it })
                        Screen.Spending -> SpendingScreen(book, { sheet = it }, { payment = it })
                        Screen.Payments -> PaymentsScreen(book, today, { sheet = it }, { payment = it })
                        Screen.Accounts -> AccountsScreen(book) { payment = it }
                    }
                }
            }
            if (short) Box(Modifier.align(Alignment.CenterEnd)) { TabRail(screen) { screen = it } } else Box(Modifier.align(Alignment.BottomCenter)) { TabPill(screen) { screen = it } }
        }
    }

    // Never over a book that is still loading: the limit would show as empty.
    if (book.ready) when (sheet) {
        Sheet.Add -> AddSheet { sheet = null }
        Sheet.Permission -> PermissionSheet { sheet = null }
        Sheet.Settings -> SettingsSheet(book) { sheet = null }
        Sheet.Review -> ReviewSheet(book) { sheet = null }
        Sheet.Limit -> LimitSheet(book) { sheet = null }
        null -> {}
    }
    if (book.ready) payment?.let { PaymentSheet(book, it) { payment = null } }
    problem?.let { Ask("Something went wrong", it, "OK", onYes = { Store.problem.value = null }, onNo = { Store.problem.value = null }, cancel = null) }
    LockCover()
}

@Composable private fun Welcome(onRead: (Boolean) -> Unit) {
    val drawn = drawnIn(Unit, 1100, 150); val erased = remember { Store.erasedAt() != null }
    val words: @Composable (Modifier, Int, Int) -> Unit = { place, big, gap ->
        Column(place) {
            T("See where your\nmoney goes", figure(big.sp, 800), Modifier.deal(1).fit())
            Soft("Mohur reads the texts your bank already sends you. Nothing leaves this phone.", plain(17), Modifier.padding(top = 10.dp).deal(2))
            MainButton("Bring in my texts", Modifier.padding(top = gap.dp).deal(3)) { onRead(true) }
            if (erased) QuietButton("Bring back erased payments", Modifier.padding(top = 10.dp).deal(4)) { Store.undoErase() }
            else QuietButton("Try it with made-up payments", Modifier.padding(top = 10.dp).deal(4)) { Store.showSample() }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
        val tall = maxHeight; val page = Modifier.verticalScroll(rememberScrollState()).heightIn(min = tall).padding(horizontal = 24.dp).padding(bottom = 12.dp)
        // A phone on its side has room next to the logo, not under it.
        if (tall < 440.dp && maxWidth > 480.dp) Row(page, Arrangement.spacedBy(36.dp), Alignment.CenterVertically) { Mark(130.dp, Modifier, drawn.value); words(Modifier.weight(1f), 32, 16) }
        else Column(page, Arrangement.SpaceBetween) {
            Spacer(Modifier.height(12.dp)); Mark(minOf(190.dp, tall * 0.24f), Modifier.align(Alignment.CenterHorizontally), drawn.value); words(Modifier.padding(top = 20.dp), 40, 24)
        }
    }
}
