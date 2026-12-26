package app.perigee.ui.kit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.perigee.net.Api
import app.perigee.ui.Lu
import app.perigee.ui.theme.T
import app.perigee.ui.theme.pal

/** Room the bottom bar and the mini player take, so the last row can scroll clear of them. */
val LocalBottomRoom = compositionLocalOf { 0.dp }
/** How wide a page is. Beside the side bar that is less than the screen. */
val LocalPageWidth = compositionLocalOf { 400.dp }
/** Held sideways, or on a tablet: the tabs stand at the side then. */
@Composable
fun sideways(): Boolean = androidx.compose.ui.platform.LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp || minOf(it.screenWidthDp, it.screenHeightDp) >= 600 }
/** Pages stay readable on a tablet: content is centred and no wider than this. */
val WIDE = 720.dp

/** The ground of a page. [tint], a colour taken from a cover, fades out towards the bottom. */
@Composable
fun Backdrop(tint: Color? = null, modifier: Modifier = Modifier) {
    val p = pal
    Canvas(modifier.fillMaxSize()) {
        drawRect(p.middle)
        if (tint != null) drawRect(Brush.verticalGradient(0f to tint, .62f to p.middle, 1f to p.middle))
    }
}

@Composable
fun TopBar(title: String?, onBack: (() -> Unit)? = null, sub: String? = null, close: Boolean = false, solid: Boolean = false, titleContent: (@Composable RowScope.() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}) =
    Column(Modifier.fillMaxWidth().background(if (solid) pal.card else Color.Transparent)) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 60.dp).padding(start = if (onBack != null) 4.dp else 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) { IconBtn(if (close) Lu.X else Lu.ArrowLeft, if (close) "Close" else "Back", onClick = onBack); Spacer(Modifier.width(4.dp)) }
            if (titleContent != null) titleContent() else Column(Modifier.weight(1f)) {
                if (title != null) Text(title, Modifier.semantics { heading() }, style = T.page, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (sub != null) Text(sub, style = T.small, color = pal.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            actions()
        }
    }

/** A page: a top bar that takes the card colour once the content scrolls under it, and a list. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(
    title: String?, onBack: (() -> Unit)? = null, sub: String? = null, state: LazyListState = rememberLazyListState(), close: Boolean = false, tint: Color? = null, pad: Dp = 16.dp, gap: Dp = 0.dp, solidWhenScrolled: Boolean = true,
    onRefresh: (() -> Unit)? = null, refreshing: Boolean = false, titleContent: (@Composable RowScope.() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {}, header: (@Composable () -> Unit)? = null,
    ground: (@Composable () -> Unit)? = null, overlay: @Composable BoxScope.() -> Unit = {}, footer: (@Composable () -> Unit)? = null, content: LazyListScope.() -> Unit,
) {
    val scrolled by remember(state) { derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 12 } }
    Box(Modifier.fillMaxSize()) {
        if (ground != null) ground() else Backdrop(tint)
        Column(Modifier.fillMaxSize().imePadding()) {
            TopBar(title, onBack, sub, close, scrolled && solidWhenScrolled, titleContent, actions)
            OfflineNote()
            header?.let { Box(Modifier.fillMaxWidth(), Alignment.TopCenter) { it() } }
            val list = @Composable {
                LazyColumn(Modifier.fillMaxSize(), state, PaddingValues(start = pad, end = pad, top = 4.dp, bottom = LocalBottomRoom.current + 28.dp), verticalArrangement = Arrangement.spacedBy(gap), horizontalAlignment = Alignment.CenterHorizontally, content = content)
            }
            Box(Modifier.weight(1f)) {
                if (onRefresh == null) list() else {
                    val pull = rememberPullToRefreshState()
                    PullToRefreshBox(refreshing, onRefresh, state = pull, indicator = { PullToRefreshDefaults.Indicator(pull, refreshing, Modifier.align(Alignment.TopCenter), containerColor = pal.card, color = pal.accent) }) { list() }
                }
            }
            footer?.invoke()
        }
        overlay()
    }
}

/** Shown while pages come from the last saved copy. */
@Composable
fun OfflineNote() {
    val offline = Api.offline.nowState()
    if (offline) Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.Center, Alignment.CenterVertically) {
        Ic(Lu.CloudOff, null, pal.text2, 15.dp)
        Text("Offline", Modifier.padding(start = 7.dp), style = T.small, color = pal.text2)
    }
}

@Composable
fun <T> kotlinx.coroutines.flow.StateFlow<T>.nowState(): T {
    val v by androidx.compose.runtime.produceState(value, this) { collect { value = it } }
    return v
}
