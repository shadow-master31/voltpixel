package com.example.gbaemu

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

private fun fmtPlay(ms: Long) = if (ms < 60_000) "NEW" else "%02dH %02dM".format(ms / 3_600_000, (ms / 60_000) % 60)
private fun fmtSize(b: Long) = if (b < 1_048_576) "<1MB" else "${(b / 1_048_576.0).roundToInt()}MB"

/** Game library, laid out after the "GBA Pulse" reference: header, quick-launch strip, filter chips, cart grid, dock. */
@Composable
fun LibraryScreen(
    games: List<RomEntry>,
    folderLabel: String?,
    scanning: Boolean,
    loading: Boolean,
    current: RomEntry?,
    haptics: Boolean,
    playtimeOf: (RomEntry) -> Long,
    lastPlayedOf: (RomEntry) -> Long,
    hasSave: (RomEntry) -> Boolean,
    onOpenRom: (RomEntry) -> Unit,
    onResume: () -> Unit,
    onQuickBoot: () -> Unit,
    onPickFolder: () -> Unit,
    onPickFile: () -> Unit,
    onRescan: () -> Unit,
    onHaptics: (Boolean) -> Unit,
) {
    var filter by rememberSaveable { mutableIntStateOf(0) }
    var showSettings by rememberSaveable { mutableStateOf(false) }

    val shown = when (filter) {
        1 -> games.filter { lastPlayedOf(it) > 0L }.sortedByDescending { lastPlayedOf(it) }
        2 -> games.filter { hasSave(it) }
        else -> games
    }
    val subtitle = when {
        scanning -> "SCANNING…"
        folderLabel == null -> "NO FOLDER"
        else -> "${games.size} CARTS READY"
    }

    Box(Modifier.fillMaxSize().background(Pulse.Bg).pixelGrid().safeDrawingPadding()) {
        Column(Modifier.fillMaxSize()) {
            Header(subtitle) { showSettings = true }

            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 20.dp, top = 12.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (current != null) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        QuickLaunch(current, fmtPlay(playtimeOf(current)), onResume, onQuickBoot)
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(end = 4.dp, bottom = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf("ALL (${games.size})", "RECENT", "SAVED").forEachIndexed { i, label ->
                            Chip(label, i == filter) { filter = i }
                        }
                    }
                }
                when {
                    folderLabel == null -> item(span = { GridItemSpan(maxLineSpan) }) {
                        PixelBox(Modifier.fillMaxWidth(), Pulse.Low, Pulse.OutlineVariant, Pulse.Lowest, 4.dp) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                PixelText("Pick the folder that holds your .gba files. It is scanned automatically every time the app opens.",
                                    Pulse.OnSurfaceVariant, 14.sp, FontWeight.Normal, maxLines = 5)
                                PixelButton("CHOOSE GAME FOLDER", null, Pulse.PrimaryContainer, Pulse.Primary,
                                    Pulse.OnPrimaryContainer, Color(0xF200363D), onClick = onPickFolder)
                            }
                        }
                    }
                    shown.isEmpty() -> item(span = { GridItemSpan(maxLineSpan) }) {
                        MonoLabel(
                            when {
                                scanning -> "SCANNING…"
                                filter == 0 -> "NO .GBA FILES FOUND IN THIS FOLDER"
                                else -> "NOTHING HERE YET"
                            },
                            Pulse.OnSurfaceVariant, Modifier.padding(vertical = 24.dp),
                        )
                    }
                    else -> items(shown, key = { it.uri.toString() }) { rom ->
                        val live = rom.uri == current?.uri
                        RomCard(rom, live, hasSave(rom), fmtPlay(playtimeOf(rom)), fmtSize(rom.size)) { onOpenRom(rom) }
                    }
                }
            }

            Dock(emulateEnabled = current != null, onEmulate = onResume)
        }

        if (loading) {
            Box(
                Modifier.fillMaxSize().background(Pulse.Bg.copy(alpha = 0.8f))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
                contentAlignment = Alignment.Center,
            ) { MonoLabel("LOADING…", Pulse.Cyan) }
        }
    }

    if (showSettings) {
        AlertDialog(
            onDismissRequest = { showSettings = false },
            containerColor = Pulse.Container,
            shape = RectangleShape,
            title = { PixelText("SETTINGS", Pulse.OnSurface, 20.sp, FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    MonoLabel("GAME FOLDER", Pulse.Cyan)
                    PixelText(folderLabel ?: "None selected", Pulse.OnSurfaceVariant, 14.sp, FontWeight.Normal, maxLines = 2)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PixelButton("CHANGE", null, Pulse.PrimaryContainer, Pulse.Primary, Pulse.OnPrimaryContainer,
                            Color(0xF200363D), Modifier.weight(1f)) { showSettings = false; onPickFolder() }
                        PixelButton("RESCAN", null, Pulse.SecondaryContainer, Pulse.Violet, Pulse.OnSecondaryContainer,
                            Pulse.Lowest, Modifier.weight(1f)) { showSettings = false; onRescan() }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        PixelText("Haptics", Pulse.OnSurface, 14.sp, FontWeight.Normal)
                        Spacer(Modifier.weight(1f))
                        Switch(
                            checked = haptics, onCheckedChange = onHaptics,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Pulse.OnPrimaryContainer, checkedTrackColor = Pulse.Cyan,
                                uncheckedThumbColor = Pulse.OnSurfaceVariant, uncheckedTrackColor = Pulse.High,
                            ),
                        )
                    }
                    PixelButton("OPEN SINGLE ROM", null, Pulse.High, Pulse.OutlineVariant, Pulse.OnSurface,
                        null, Modifier.fillMaxWidth()) { showSettings = false; onPickFile() }
                }
            },
            confirmButton = { TextButton(onClick = { showSettings = false }) { MonoLabel("DONE", Pulse.Cyan) } },
        )
    }
}

@Composable
private fun Header(subtitle: String, onSettings: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .background(Pulse.Lowest.copy(alpha = 0.95f))
            .edge(Pulse.OutlineVariant, top = false)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PixelBox(Modifier.size(40.dp), Pulse.High, Pulse.Cyan, Pulse.Cyan.copy(alpha = 0.65f), 3.dp,
                contentAlignment = Alignment.Center) { PixelIcon(PixelIconKind.GAMEPAD, Pulse.Cyan, 24.dp) }
            Column {
                PixelText("VOLTPIXEL", Pulse.OnSurface, 20.sp, FontWeight.SemiBold)
                MonoLabel(subtitle, Pulse.Cyan)
            }
        }
        PixelBox(Modifier.size(40.dp), Pulse.High, Pulse.OutlineVariant, Pulse.Lowest.copy(alpha = 0.9f), 3.dp,
            onClick = onSettings, contentAlignment = Alignment.Center) {
            PixelIcon(PixelIconKind.TUNE, Pulse.OnSurface, 20.dp)
        }
    }
}

@Composable
private fun QuickLaunch(rom: RomEntry, playtime: String, onResume: () -> Unit, onQuickBoot: () -> Unit) {
    PixelBox(Modifier.fillMaxWidth(), Pulse.Low, Pulse.Violet, Pulse.Violet.copy(alpha = 0.55f), 4.dp) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    PixelCover(rom.name, Modifier.size(48.dp).border(2.dp, Pulse.Cyan))
                    Column(Modifier.weight(1f)) {
                        MonoLabel("SLOT 01 · LIVE", Pulse.Cyan)
                        PixelText(rom.name, Pulse.OnSurface, 16.sp)
                    }
                }
                Spacer(Modifier.size(8.dp))
                MonoLabel(playtime, Pulse.OnSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PixelButton("RESUME", PixelIconKind.PLAY, Pulse.PrimaryContainer, Pulse.Primary, Pulse.OnPrimaryContainer,
                    Color(0xF200363D), Modifier.weight(1f), onResume)
                PixelButton("QUICK BOOT", PixelIconKind.BOLT, Pulse.SecondaryContainer, Pulse.Violet, Pulse.OnSecondaryContainer,
                    Pulse.Lowest.copy(alpha = 0.95f), Modifier.weight(1f), onQuickBoot)
            }
        }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    PixelBox(
        fill = if (selected) Pulse.PrimaryContainer else Pulse.High,
        border = if (selected) Pulse.Primary else Pulse.OutlineVariant,
        shadow = if (selected) Color(0xE600363D) else null,
        shadowOffset = 2.dp,
        onClick = onClick,
    ) {
        MonoLabel(label, if (selected) Pulse.OnPrimaryContainer else Pulse.OnSurfaceVariant,
            Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
    }
}

@Composable
private fun RomCard(rom: RomEntry, live: Boolean, saved: Boolean, playtime: String, size: String, onClick: () -> Unit) {
    PixelBox(
        Modifier.fillMaxWidth(),
        fill = Pulse.Container,
        border = if (live) Pulse.Cyan else Pulse.OutlineVariant,
        shadow = if (live) Pulse.Cyan.copy(alpha = 0.55f) else Pulse.Lowest.copy(alpha = 0.9f),
        shadowOffset = 4.dp,
        onClick = onClick,
    ) {
        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(1f).background(Pulse.High).border(1.dp, Pulse.OutlineVariant)) {
                PixelCover(rom.name, Modifier.fillMaxSize())
                Row(Modifier.align(Alignment.TopEnd).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (saved) Badge("SAV", Pulse.Violet, Pulse.Secondary)
                    if (live) Badge("LIVE", Pulse.Cyan, Pulse.Cyan)
                }
            }
            Column(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                PixelText(rom.name, Pulse.OnSurface, 16.sp, maxLines = 2, minLines = 2)
                MonoLabel("$playtime · $size", Pulse.OnSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Badge(text: String, border: Color, textColor: Color) {
    Box(Modifier.background(Pulse.Lowest.copy(alpha = 0.95f)).border(1.dp, border).padding(horizontal = 4.dp, vertical = 2.dp)) {
        MonoLabel(text, textColor)
    }
}

@Composable
private fun Dock(emulateEnabled: Boolean, onEmulate: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .background(Pulse.Lowest.copy(alpha = 0.95f))
            .edge(Pulse.OutlineVariant, top = true)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceAround,
    ) {
        DockItem(PixelIconKind.GRID, "LIBRARY", Pulse.Cyan, true) {}
        DockItem(
            PixelIconKind.GAMEPAD, "EMULATE",
            if (emulateEnabled) Pulse.OnSurfaceVariant else Pulse.OnSurfaceVariant.copy(alpha = 0.4f),
            emulateEnabled, onEmulate,
        )
    }
}

@Composable
private fun DockItem(icon: PixelIconKind, label: String, color: Color, enabled: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.clickable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        PixelIcon(icon, color, 22.dp)
        MonoLabel(label, color)
    }
}
