package com.example.gbaemu

import android.content.Intent
import android.content.pm.ActivityInfo
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import gba.Gba
import gba.SaveType
import java.io.File
import kotlin.concurrent.thread

class MainActivity : ComponentActivity() {
    private val gba = Gba()
    private var savFile: File? = null
    private val prefs by lazy { getSharedPreferences("gbaemu", MODE_PRIVATE) }

    /** true while a game is running: landscape, fullscreen, controls overlaid on the sides */
    private var playing by mutableStateOf(false)
    private var currentRom by mutableStateOf<RomEntry?>(null)
    private var folderUri by mutableStateOf<Uri?>(null)
    private var games by mutableStateOf<List<RomEntry>>(emptyList())
    private var scanning by mutableStateOf(false)
    private var loading by mutableStateOf(false)
    private var haptics by mutableStateOf(true)
    private var playStartMs = 0L

    private val keyMap = mapOf(
        KeyEvent.KEYCODE_BUTTON_A to Key.A, KeyEvent.KEYCODE_BUTTON_B to Key.B,
        KeyEvent.KEYCODE_BUTTON_SELECT to Key.SELECT, KeyEvent.KEYCODE_BUTTON_START to Key.START,
        KeyEvent.KEYCODE_DPAD_RIGHT to Key.RIGHT, KeyEvent.KEYCODE_DPAD_LEFT to Key.LEFT,
        KeyEvent.KEYCODE_DPAD_UP to Key.UP, KeyEvent.KEYCODE_DPAD_DOWN to Key.DOWN,
        KeyEvent.KEYCODE_BUTTON_R1 to Key.R, KeyEvent.KEYCODE_BUTTON_L1 to Key.L,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= 28) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        haptics = prefs.getBoolean("haptics", true)
        prefs.getString("folder", null)?.let { s ->
            val u = Uri.parse(s)
            if (contentResolver.persistedUriPermissions.any { it.uri == u && it.isReadPermission }) {
                folderUri = u
            } else {
                prefs.edit().remove("folder").apply()
            }
        }
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) { EmulatorScreen() }
        }
    }

    override fun onResume() {
        super.onResume()
        if (playing) playStartMs = SystemClock.elapsedRealtime()
        scanFolder() // auto-scan whenever the app is opened / returned to
    }

    override fun onPause() {
        super.onPause()
        if (playing) commitPlayTime()
        saveSram()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        keyMap[keyCode]?.let { gba.setKey(it, true); return true }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        keyMap[keyCode]?.let { gba.setKey(it, false); return true }
        return super.onKeyUp(keyCode, event)
    }

    // ------------------------------------------------------------------ playtime

    private fun commitPlayTime() {
        val rom = currentRom ?: return
        if (playStartMs == 0L) return
        val k = rom.key
        val total = prefs.getLong("pt_$k", 0L) + (SystemClock.elapsedRealtime() - playStartMs)
        prefs.edit().putLong("pt_$k", total).putLong("lp_$k", System.currentTimeMillis()).apply()
        playStartMs = 0L
    }

    // ------------------------------------------------------------------ actions

    private fun setPlayMode(p: Boolean) {
        if (p) playStartMs = SystemClock.elapsedRealtime() else commitPlayTime()
        playing = p
        requestedOrientation = if (p) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (p) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun setFolder(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            Toast.makeText(this, "Couldn't keep access to that folder", Toast.LENGTH_LONG).show()
            return
        }
        prefs.edit().putString("folder", uri.toString()).apply()
        folderUri = uri
        games = emptyList()
        scanFolder()
    }

    private fun scanFolder() {
        val tree = folderUri ?: return
        if (scanning) return
        scanning = true
        thread(name = "rom-scan") {
            val found = RomScanner.scan(applicationContext, tree)
            runOnUiThread { games = found; scanning = false }
        }
    }

    private fun entryFromUri(uri: Uri): RomEntry {
        var name = "ROM"
        var size = 0L
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getString(0)?.let { name = it.substringBeforeLast('.') }
                    size = c.getLong(1)
                }
            }
        } catch (e: Exception) { /* keep defaults */ }
        return RomEntry(name, uri, size)
    }

    private fun loadRom(rom: RomEntry) {
        if (loading) return
        if (rom.uri == currentRom?.uri) { setPlayMode(true); return } // already loaded: just resume it
        loading = true
        thread(name = "rom-load") {
            try {
                val bytes = contentResolver.openInputStream(rom.uri)!!.use { it.readBytes() }
                runOnUiThread {
                    saveSram()
                    gba.loadRom(bytes)
                    currentRom = rom
                    savFile = File(filesDir, "rom_${rom.key}.sav")
                    savFile?.takeIf { it.exists() }?.let { gba.bus.cart.loadSave(it.readBytes()) }
                    loading = false
                    setPlayMode(true)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    loading = false
                    Toast.makeText(this, "Failed to load ROM: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun saveSram() {
        if (gba.romLoaded && gba.bus.cart.saveType == SaveType.SRAM) savFile?.writeBytes(gba.bus.cart.sram)
    }

    // ------------------------------------------------------------------ UI

    @Composable
    private fun EmulatorScreen() {
        val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            uri?.let { setFolder(it) }
        }
        val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { loadRom(entryFromUri(it)) }
        }
        BackHandler(enabled = playing) { setPlayMode(false) }

        if (playing) {
            LandscapeGame()
        } else {
            LibraryScreen(
                games = games,
                folderLabel = folderUri?.let {
                    DocumentsContract.getTreeDocumentId(it).substringAfter(':').ifEmpty { "Internal storage" }
                },
                scanning = scanning,
                loading = loading,
                current = currentRom,
                haptics = haptics,
                playtimeOf = { prefs.getLong("pt_${it.key}", 0L) },
                lastPlayedOf = { prefs.getLong("lp_${it.key}", 0L) },
                hasSave = { File(filesDir, "rom_${it.key}.sav").exists() },
                onOpenRom = { loadRom(it) },
                onResume = { setPlayMode(true) },
                onQuickBoot = { gba.reset(); setPlayMode(true) }, // restart the loaded game from power-on (SRAM is kept)
                onPickFolder = { pickFolder.launch(null) },
                onPickFile = { pickFile.launch(arrayOf("*/*")) },
                onRescan = { scanFolder() },
                onHaptics = {
                    haptics = it
                    prefs.edit().putBoolean("haptics", it).apply()
                },
            )
        }
    }

    /** Game fills the height, centred; translucent multi-touch pads overlay the left and right edges. */
    @Composable
    private fun LandscapeGame() {
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
            val side = (maxWidth - maxHeight * 1.5f) / 2
            val k = (side.value / 150f).coerceIn(0.7f, 1.2f)

            AndroidView(
                factory = { ctx -> EmulatorSurface(ctx, gba) },
                modifier = Modifier.align(Alignment.Center).fillMaxHeight().aspectRatio(240f / 160f),
            )
            Column(
                Modifier.align(Alignment.CenterStart).fillMaxHeight().padding(start = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PillPad("L", Key.L, gba, haptics, 88.dp * k, 34.dp * k)
                DPadPad(gba, haptics, Modifier.size(128.dp * k))
                PillPad("SELECT", Key.SELECT, gba, haptics, 76.dp * k, 30.dp * k)
            }
            Column(
                Modifier.align(Alignment.CenterEnd).fillMaxHeight().padding(end = 12.dp, top = 8.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PillPad("R", Key.R, gba, haptics, 88.dp * k, 34.dp * k)
                ABPad(gba, haptics, Modifier.size(150.dp * k, 110.dp * k))
                PillPad("START", Key.START, gba, haptics, 76.dp * k, 30.dp * k)
            }
        }
    }
}
