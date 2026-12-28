package app.mohur

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** Round, a little see-through, like the buttons at the top of the iPhone app. */
@Composable fun RoundButton(@DrawableRes icon: Int, says: String, on: Boolean = true, gold: Boolean = false, action: () -> Unit) =
    Box(
        Modifier.size(44.dp).press(on, round = true, action = action).background(if (gold && on) Tone.gold else Color(0xD9222225)).border(1.dp, Color.White.copy(alpha = if (gold && on) 0f else 0.1f), CircleShape), Alignment.Center,
    ) { Glyph(icon, 24.dp, if (gold && on) Color.Black else if (on) Color.White else night.faint, says) }

/** Buttons that float over whatever scrolls below them. */
@Composable fun TopBar(left: @Composable RowScope.() -> Unit, right: @Composable RowScope.() -> Unit, title: String? = null) =
    Box(Modifier.fillMaxWidth().background(Brush.verticalGradient(0f to Color.Black, 0.6f to Color.Black.copy(alpha = 0.9f), 1f to Color.Transparent)).statusBarsPadding().padding(horizontal = 14.dp).padding(top = 6.dp, bottom = 14.dp).heightIn(min = 44.dp), Alignment.Center) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { left(); Spacer(Modifier.weight(1f)); Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = right) }
        if (title != null) T(title, round(17), Modifier.padding(horizontal = 104.dp).semantics { heading() }, lines = 1, shrink = true)
    }

/** One scrolling screen, with room for the tab bar. */
@Composable fun Page(left: @Composable RowScope.() -> Unit, right: @Composable RowScope.() -> Unit, gap: Int, title: String? = null, content: @Composable ColumnScope.() -> Unit) = Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().padding(horizontal = 14.dp).padding(top = 66.dp), Arrangement.spacedBy(gap.dp)) {
        content(); Spacer(Modifier.navigationBarsPadding().size(if (isShort()) 24.dp else 104.dp))
    }
    TopBar(left, right, title)
}

@Composable fun RowButton(@DrawableRes icon: Int, color: Color, title: String, detail: String, action: () -> Unit) =
    Row(Modifier.fillMaxWidth().press(radius = 28, action = action).background(Tone.panel).padding(16.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Dot(icon, color, 44.dp)
        Column(Modifier.weight(1f)) { T(title, round(17), lines = 2); Soft(detail, plain(15)) }
        Glyph(R.drawable.ic_chevron_right, 20.dp, night.faint)
    }

@Composable fun Note(text: String, action: String, onTap: () -> Unit) =
    Row(Modifier.fillMaxWidth().panel(24).padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Soft(text, plain(15, 500), Modifier.weight(1f).padding(vertical = 12.dp)); T(action, round(15), Modifier.press(round = true, action = onTap).padding(horizontal = 12.dp, vertical = 15.dp), Tone.gold)
    }

/** Keeps what is left of an upward flick at the end of a page. The sheet would take it for a push and slide shut. */
private val stopsAtEnd = object : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = if (available.y < 0) available else Offset.Zero
    override suspend fun onPostFling(consumed: Velocity, available: Velocity) = if (available.y < 0) available else Velocity.Zero
}

/** A sheet from below, black like the rest. [content] gets a way to slide it shut. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable fun SheetFrame(onGone: () -> Unit, half: Boolean = false, content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = !half); val scope = rememberCoroutineScope()
    val close: () -> Unit = { scope.launch { state.hide() }.invokeOnCompletion { onGone() } }
    ModalBottomSheet(
        onGone, Modifier.statusBarsPadding(), state, shape = RoundedCornerShape(topStart = 34.dp, topEnd = 34.dp), containerColor = Color.Black, contentColor = Color.White, scrimColor = Color.Black.copy(alpha = 0.6f),
        dragHandle = { Box(Modifier.padding(top = 9.dp, bottom = 5.dp).size(38.dp, 5.dp).background(Color(0xFF5A5A5F), CircleShape)) }, contentWindowInsets = { WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal) },
    ) { Column((if (half) Modifier else Modifier.fillMaxHeight(0.97f)).fillMaxWidth().nestedScroll(stopsAtEnd)) { content(close) } }
}

@Composable fun Group(title: String? = null, foot: String? = null, rows: @Composable ColumnScope.() -> Unit) = Column {
    if (title != null) Soft(title, round(15), Modifier.padding(start = 16.dp, bottom = 8.dp).semantics { heading() })
    Column(Modifier.fillMaxWidth().panel(26), content = rows)
    if (foot != null) Soft(foot, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp))
}

@Composable fun Line() = HorizontalDivider(Modifier.padding(start = 16.dp), color = Color.White.copy(alpha = 0.1f))

/** One row of a list: words on the left, whatever [end] is on the right. */
@Composable fun Entry(title: String, detail: String? = null, icon: Int? = null, color: Color = Color.White, on: Boolean = true, action: (() -> Unit)? = null, modifier: Modifier = Modifier, end: @Composable RowScope.() -> Unit = {}) =
    Row(
        modifier.fillMaxWidth().then(if (action != null) Modifier.press(on, action = action) else Modifier).heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 11.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
    ) {
        if (icon != null) Glyph(icon, 24.dp, if (on) color else night.faint)
        Column(Modifier.weight(1f)) { T(title, plain(17), color = if (on) color else night.faint); if (detail != null) Soft(detail) }
        end()
    }

@Composable fun Arrow() = Glyph(R.drawable.ic_chevron_right, 20.dp, night.faint)

/** The whole row is the switch, so it is easy to hit and a screen reader says what it is for. */
@Composable fun Flip(title: String, detail: String? = null, icon: Int? = null, on: Boolean, change: (Boolean) -> Unit) =
    Entry(title, detail, icon, modifier = Modifier.toggleable(on, role = Role.Switch, onValueChange = change)) {
        Switch(on, null, colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Color(0xFF30D158), checkedBorderColor = Color.Transparent, uncheckedThumbColor = Color.White, uncheckedTrackColor = Tone.raised, uncheckedBorderColor = Color.Transparent))
    }

class Choice(val title: String, val icon: Int? = null, val color: Color = Color.White, val chosen: Boolean = false, val pick: () -> Unit)

/** A row whose value opens a list to pick from. */
@Composable fun Choose(title: String, value: String, choices: List<Choice>) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().press { open = true }.heightIn(min = 54.dp).padding(horizontal = 16.dp, vertical = 11.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        T(title, plain(17), Modifier.weight(1f))
        Box {
            Row(Modifier.widthIn(max = 180.dp), verticalAlignment = Alignment.CenterVertically) { T(value, plain(17), Modifier.weight(1f, false), Tone.gold, 1, TextAlign.End); Glyph(R.drawable.ic_expand_more, 20.dp, Tone.gold) }
            Choices(open, choices) { open = false }
        }
    }
}

@Composable fun Choices(open: Boolean, choices: List<Choice>, close: () -> Unit) =
    DropdownMenu(open, close, Modifier.heightIn(max = 460.dp), shape = RoundedCornerShape(22.dp), containerColor = Tone.raised) {
        for (c in choices) DropdownMenuItem(
            { T(c.title, plain(16, if (c.chosen) 600 else 400), lines = 2) }, { close(); c.pick() },
            leadingIcon = c.icon?.let { { Glyph(it, 22.dp, c.color) } }, trailingIcon = if (c.chosen) ({ Glyph(R.drawable.ic_check, 20.dp, Tone.gold) }) else null,
        )
    }

@Composable fun Ask(title: String, text: String?, yes: String, red: Boolean = false, cancel: String? = "Cancel", onNo: () -> Unit, body: (@Composable () -> Unit)? = null, onYes: () -> Unit) =
    AlertDialog(
        onNo, { TextButton(onYes) { T(yes, round(16), color = if (red) Tone.alarm else Tone.gold) } }, dismissButton = cancel?.let { { TextButton(onNo) { T(it, round(16)) } } },
        title = { T(title, round(20)) }, text = body ?: text?.let { { Soft(it, plain(15)) } }, containerColor = Tone.raised, shape = RoundedCornerShape(30.dp),
    )

@Composable fun Empty(@DrawableRes icon: Int, title: String, text: String, modifier: Modifier = Modifier) = Column(modifier.fillMaxWidth().padding(horizontal = 40.dp, vertical = 60.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
    Glyph(icon, 48.dp, night.faint); T(title, round(20), align = TextAlign.Center); Soft(text, plain(15), align = TextAlign.Center)
}

/** Back closes what is open before it leaves the app. */
@Composable fun Back(on: Boolean = true, action: () -> Unit) = BackHandler(on, action)
