package dev.layali.tv.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import java.util.function.Consumer
import java.util.function.Function
import java.util.function.IntConsumer
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.layali.tv.R
import dev.layali.tv.SettingsActivity
import dev.layali.tv.design.DesignTokens

/**
 * Settings page in Compose (v1.108 proof page of the gradual rebuild).
 * Same cells, same order, same actions as the classic page: the cell
 * list and every click come from SettingsActivity, so the two pages
 * cannot drift. Identity comes only from DesignTokens (the single
 * in-app design system). Rollback: the "composeui" setting cell.
 */
private val Almarai = FontFamily(
    Font(R.font.almarai_regular, FontWeight.Normal),
    Font(R.font.almarai_bold, FontWeight.Bold)
)

private fun textStyle(size: Int, color: Int, bold: Boolean = false, align: TextAlign? = null): TextStyle =
    TextStyle.Default.copy(
        fontFamily = Almarai,
        fontSize = size.sp,
        color = Color(color),
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
        textAlign = align ?: TextAlign.Unspecified
    )

@Composable
fun SettingsComposeScreen(
    cells: List<SettingsActivity.Cell>,
    isTv: Boolean,
    title: String,
    countText: String,
    backLabel: String,
    initialFocus: Int,
    valueText: (SettingsActivity.Cell) -> String,
    onCell: (SettingsActivity.Cell) -> Unit,
    onFocusIndex: (Int) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    onBack: () -> Unit
) {
    var focused by remember { mutableIntStateOf(initialFocus) }
    // Focus indicator lives only while a Compose node really holds
    // focus: when the remote leaves to the top bar the gold marker
    // must go out instead of pointing at a cell nobody is on
    // (focus audit 2026-12-24).
    var containerFocused by remember { mutableStateOf(false) }
    val focusRequesters = remember(cells.size) { List(cells.size + 1) { FocusRequester() } }
    LaunchedEffect(Unit) {
        val idx = initialFocus.coerceIn(0, cells.size)
        runCatching { focusRequesters[idx].requestFocus() }
    }
    Column(
        Modifier
            .fillMaxSize()
            .onFocusChanged {
                containerFocused = it.hasFocus
                onFocusChange(it.hasFocus)
            }
            .background(Color(DesignTokens.BG))
            .padding(
                horizontal = if (isTv) 40.dp else 18.dp,
                vertical = 16.dp
            )
    ) {
        BasicText(
            title,
            style = textStyle(if (isTv) 24 else 22, DesignTokens.GOLD, bold = true, align = if (isTv) TextAlign.Center else TextAlign.Start),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))
        BasicText(
            countText,
            style = textStyle(12, DesignTokens.MUTED, align = TextAlign.Center),
            modifier = Modifier.fillMaxWidth()
        )
        if (isTv) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(top = 10.dp)
            ) {
                itemsIndexed(cells) { idx, cell ->
                    TvCell(
                        cell = cell,
                        valueText = valueText,
                        isFocused = containerFocused && focused == idx,
                        focusRequester = focusRequesters[idx],
                        onFocused = { focused = idx; onFocusIndex(idx) },
                        onClick = { onCell(cell) }
                    )
                }
            }
            val detailCell = cells.getOrNull(focused)
            BasicText(
                if (detailCell == null) "" else
                    stringResource(detailCell.name) + " — " +
                        stringResource(detailCell.desc) + " · " + valueText(detailCell),
                style = textStyle(13, DesignTokens.MUTED, align = TextAlign.Center),
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        } else {
            LazyColumn(Modifier.weight(1f)) {
                var lastGroup = -1
                cells.forEachIndexed { idx, cell ->
                    if (cell.group != lastGroup) {
                        lastGroup = cell.group
                        item(key = "group-$idx") {
                            BasicText(
                                stringResource(cell.group),
                                style = textStyle(17, DesignTokens.GOLD, bold = true),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = if (idx == 0) 12.dp else 20.dp)
                            )
                        }
                    }
                    item(key = "cell-$idx") {
                        PhoneRow(
                            cell = cell,
                            valueText = valueText,
                            isFocused = containerFocused && focused == idx,
                            focusRequester = focusRequesters[idx],
                            onFocused = { focused = idx; onFocusIndex(idx) },
                            onClick = { onCell(cell) }
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        BackPill(
            label = backLabel,
            isFocused = containerFocused && focused == cells.size,
            focusRequester = focusRequesters[cells.size],
            onFocused = { focused = cells.size; onFocusIndex(cells.size) },
            onClick = onBack
        )
    }
}

@Composable
private fun TvCell(
    cell: SettingsActivity.Cell,
    valueText: (SettingsActivity.Cell) -> String,
    isFocused: Boolean,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit
) {
    val name = stringResource(cell.name)
    // v1.115: value lives in the cell. The old global refresh counter
    // recomposed every visible cell (and re-read every value) on each
    // tap; now only the tapped cell updates, immediately.
    var value by remember(cell.key, cell.name) { mutableStateOf(valueText(cell)) }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .padding(8.dp)
            .focusRequester(focusRequester)
            .onFocusChanged { if (it.isFocused) onFocused() }
            .focusable()
            .clickable { onClick(); value = valueText(cell) }
            .semantics { contentDescription = "$name: $value" }
            .padding(8.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(54.dp)
                .border(
                    width = 2.dp,
                    color = if (isFocused) Color(DesignTokens.GOLD) else Color.Transparent,
                    shape = CircleShape
                )
        ) {
            Image(
                painter = painterResource(cell.icon),
                contentDescription = null,
                colorFilter = ColorFilter.tint(
                    Color(if (isFocused) DesignTokens.GOLD else cell.color)
                ),
                modifier = Modifier.size(38.dp)
            )
        }
        BasicText(
            name,
            style = textStyle(15, if (isFocused) DesignTokens.GOLD else DesignTokens.TEXT, isFocused, align = TextAlign.Center),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
        )
        BasicText(
            value,
            style = textStyle(13, if (isFocused) DesignTokens.GOLD else DesignTokens.MUTED, bold = true, align = TextAlign.Center),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth()
        )
        BasicText(
            stringResource(cell.group) + (cell.tag?.let { " · $it" } ?: ""),
            style = textStyle(10, DesignTokens.MUTED, align = TextAlign.Center),
            maxLines = 1,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun PhoneRow(
    cell: SettingsActivity.Cell,
    valueText: (SettingsActivity.Cell) -> String,
    isFocused: Boolean,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit
) {
    val name = stringResource(cell.name)
    var value by remember(cell.key, cell.name) { mutableStateOf(valueText(cell)) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .focusRequester(focusRequester)
            .onFocusChanged { if (it.isFocused) onFocused() }
            .focusable()
            .clickable { onClick(); value = valueText(cell) }
            .semantics { contentDescription = "$name: $value" }
            .padding(horizontal = 4.dp, vertical = 10.dp)
    ) {
        Image(
            painter = painterResource(cell.icon),
            contentDescription = null,
            colorFilter = ColorFilter.tint(
                Color(if (isFocused) DesignTokens.GOLD else cell.color)
            ),
            modifier = Modifier.size(24.dp)
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            BasicText(
                name,
                style = textStyle(15, if (isFocused) DesignTokens.GOLD else DesignTokens.TEXT, bold = true)
            )
            BasicText(stringResource(cell.desc), style = textStyle(13, DesignTokens.MUTED))
        }
        Spacer(Modifier.width(12.dp))
        BasicText(value, style = textStyle(13, DesignTokens.GOLD, bold = true))
    }
}

@Composable
private fun BackPill(
    label: String,
    isFocused: Boolean,
    focusRequester: FocusRequester,
    onFocused: () -> Unit,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Color(DesignTokens.SURFACE),
                RoundedCornerShape(DesignTokens.RADIUS_PILL.dp)
            )
            .focusRequester(focusRequester)
            .onFocusChanged { if (it.isFocused) onFocused() }
            .focusable()
            .clickable { onClick() }
            .semantics { contentDescription = label }
            .padding(vertical = 12.dp)
    ) {
        BasicText(
            label,
            style = textStyle(
                16,
                if (isFocused) DesignTokens.GOLD else DesignTokens.TEXT,
                bold = true
            )
        )
    }
}

/** Java-friendly entry: SettingsActivity (plain Activity) hosts the
 *  Compose page and supplies the lifecycle owners ComposeView needs. */
fun createSettingsComposeView(
    context: Context,
    lifecycleOwner: LifecycleOwner,
    savedStateOwner: SavedStateRegistryOwner,
    viewModelStoreOwner: ViewModelStoreOwner,
    cells: List<SettingsActivity.Cell>,
    isTv: Boolean,
    title: String,
    countText: String,
    backLabel: String,
    initialFocus: Int,
    valueText: Function<SettingsActivity.Cell, String>,
    onCell: Consumer<SettingsActivity.Cell>,
    onFocusIndex: IntConsumer,
    onFocusChange: Consumer<Boolean>,
    onBack: Runnable
): ComposeView {
    val view = ComposeView(context)
    view.setViewTreeLifecycleOwner(lifecycleOwner)
    view.setViewTreeSavedStateRegistryOwner(savedStateOwner)
    view.setViewTreeViewModelStoreOwner(viewModelStoreOwner)
    view.setViewCompositionStrategy(
        ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed
    )
    view.setContent {
        SettingsComposeScreen(
            cells = cells,
            isTv = isTv,
            title = title,
            countText = countText,
            backLabel = backLabel,
            initialFocus = initialFocus,
            valueText = { valueText.apply(it) },
            onCell = { onCell.accept(it) },
            onFocusIndex = { onFocusIndex.accept(it) },
            onFocusChange = { onFocusChange.accept(it) },
            onBack = { onBack.run() }
        )
    }
    return view
}
