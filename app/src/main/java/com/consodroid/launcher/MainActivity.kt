package com.consodroid.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.hardware.input.InputManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

data class ConsolePlatform(
    val id: String,
    val title: String,
    val accentHex: String,
    val extensions: List<String>,
    val emulatorKeywords: List<String>,
    val needsKeysForCover: Boolean = false
)

data class ScannedGame(
    val cleanTitle: String,
    val file: File,
    val titleId: String,
    val targetPackage: String,
    val accentHex: String,
    val embeddedIcon: Bitmap? = null,
    val addonSummary: String = "",
    val liveAreaBg: Bitmap? = null,
    val hasValidLicense: Boolean = true
)

class MainActivity : Activity(), InputManager.InputDeviceListener {

    private lateinit var xmbBackground: XmbWaveView
    private lateinit var layoutConsolesHome: LinearLayout
    private lateinit var layoutConsoleLibrary: LinearLayout
    private lateinit var layoutSettings: LinearLayout
    private lateinit var gridConsoleCards: GridLayout
    private lateinit var gridGamesList: GridLayout
    private lateinit var containerPerConsoleSettings: LinearLayout
    private lateinit var tvScanSummary: TextView
    private lateinit var tvSelectedConsoleName: TextView
    private lateinit var tvLibraryStatus: TextView
    private lateinit var tvGamepadBadge: TextView
    private lateinit var btnToggleLanguage: Button
    private lateinit var btnToggleCrashGuard: Button
    private lateinit var btnCycleXmbTheme: Button

    private lateinit var inputManager: InputManager
    private var isRussian = false
    private var isCrashGuardEnabled = true
    private var themeIndex = 0
    private var connectedGamepadName: String? = null
    private var connectedGamepadId: Int = -1
    private var pendingDriverConsoleId: String? = null

    private val xmbThemes = listOf(
        Triple("Неоново-красная (Crimson)", "#E60012", Pair("#0A0507", "#1C080E")),
        Triple("PlayStation XMB (Midnight Blue)", "#2563EB", Pair("#050811", "#0C1833")),
        Triple("Изумрудная (Emerald Matrix)", "#10B981", Pair("#040D0A", "#09241B")),
        Triple("Фиолетовый неон (Cyber Violet)", "#A855F7", Pair("#0A0510", "#1D0C2E"))
    )

    private val platforms = listOf(
        ConsolePlatform("switch", "Nintendo Switch", "#E60012", listOf("nsp", "xci", "nsz"),
            listOf("eden", "sudachi", "citron", "yuzu", "ryujinx", "uzuy", "strato", "skyline"), needsKeysForCover = true),
        ConsolePlatform("ps3", "PlayStation 3", "#3B82F6", listOf("iso", "pkg", "bin"),
            listOf("armsx3", "rpcs3", "aps3e")),
        ConsolePlatform("wiiu", "Nintendo Wii U", "#009AC7", listOf("wua", "wux", "wud", "rpx"),
            listOf("cemu")),
        ConsolePlatform("wii", "Nintendo Wii", "#38BDF8", listOf("rvz", "wbfs", "iso", "gcz"),
            listOf("dolphin")),
        ConsolePlatform("3ds", "Nintendo 3DS", "#D946EF", listOf("3ds", "cci", "cia"),
            listOf("azahar", "lime3ds", "citra", "mandarine")),
        ConsolePlatform("psvita", "PlayStation Vita", "#2563EB", listOf("vpk", "zip"),
            listOf("vita3k")),
        ConsolePlatform("psp", "PlayStation Portable", "#60A5FA", listOf("iso", "cso", "chd"),
            listOf("ppsspp")),
        ConsolePlatform("xbox360", "Xbox 360", "#22C55E", listOf("iso", "xex"),
            listOf("xenia"))
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        xmbBackground = findViewById(R.id.xmbBackground)
        layoutConsolesHome = findViewById(R.id.layoutConsolesHome)
        layoutConsoleLibrary = findViewById(R.id.layoutConsoleLibrary)
        layoutSettings = findViewById(R.id.layoutSettings)
        gridConsoleCards = findViewById(R.id.gridConsoleCards)
        gridGamesList = findViewById(R.id.gridGamesList)
        containerPerConsoleSettings = findViewById(R.id.containerPerConsoleSettings)
        tvScanSummary = findViewById(R.id.tvScanSummary)
        tvSelectedConsoleName = findViewById(R.id.tvSelectedConsoleName)
        tvLibraryStatus = findViewById(R.id.tvLibraryStatus)
        tvGamepadBadge = findViewById(R.id.tvGamepadBadge)
        btnToggleLanguage = findViewById(R.id.btnToggleLanguage)
        btnToggleCrashGuard = findViewById(R.id.btnToggleCrashGuard)
        btnCycleXmbTheme = findViewById(R.id.btnCycleXmbTheme)

        val prefs = getSharedPreferences("consodroid_prefs", Context.MODE_PRIVATE)
        isRussian = prefs.getBoolean("is_russian", Locale.getDefault().language == "ru")
        themeIndex = prefs.getInt("xmb_theme_idx", 0)
        applyXmbTheme()

        inputManager = getSystemService(Context.INPUT_SERVICE) as InputManager
        inputManager.registerInputDeviceListener(this, null)

        setupAdaptiveGridColumns()
        applyLanguage()

        findViewById<Button>(R.id.btnSettings).setOnClickListener {
            layoutConsolesHome.visibility = View.GONE
            layoutConsoleLibrary.visibility = View.GONE
            layoutSettings.visibility = View.VISIBLE
            buildPerConsoleSettingsList()
        }
        findViewById<Button>(R.id.btnCloseSettings).setOnClickListener {
            layoutSettings.visibility = View.GONE
            layoutConsolesHome.visibility = View.VISIBLE
        }
        findViewById<Button>(R.id.btnBackToConsoles).setOnClickListener {
            layoutConsoleLibrary.visibility = View.GONE
            layoutConsolesHome.visibility = View.VISIBLE
            applyXmbTheme()
        }
        btnCycleXmbTheme.setOnClickListener {
            themeIndex = (themeIndex + 1) % xmbThemes.size
            prefs.edit().putInt("xmb_theme_idx", themeIndex).apply()
            applyXmbTheme()
        }
        findViewById<Button>(R.id.btnImportXmbFile).setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
            }
            startActivityForResult(intent, 2005)
        }
        btnToggleLanguage.setOnClickListener {
            isRussian = !isRussian
            prefs.edit().putBoolean("is_russian", isRussian).apply()
            applyLanguage(); buildPerConsoleSettingsList()
        }
        btnToggleCrashGuard.setOnClickListener {
            isCrashGuardEnabled = !isCrashGuardEnabled
            updateCrashGuardButtonText()
        }
        findViewById<Button>(R.id.btnGrantOverlay).setOnClickListener {
            if (!Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                Toast.makeText(this, if (isRussian) "Активно ✓" else "Active ✓", Toast.LENGTH_SHORT).show()
            }
        }
        findViewById<Button>(R.id.btnGrantFullStorage).setOnClickListener { requestAllFilesAccess() }

        ensureStoragePermission()
        handleIncomingGuardIntent(intent)
    }
    private fun findInstalledEmulatorsForPlatform(keywords: List<String>): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        val apps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getInstalledApplications(0)
        }
        for (app in apps) {
            if (app.packageName == packageName) continue
            val pkgLower = app.packageName.lowercase()
            val label = packageManager.getApplicationLabel(app).toString()
            val labelLower = label.lowercase()
            if (keywords.any { kw -> pkgLower.contains(kw) || labelLower.contains(kw) }) {
                result.add(Pair(label, app.packageName))
            }
        }
        return result
    }

    private fun applyXmbTheme() {
        val (name, accent, bgPair) = xmbThemes[themeIndex]
        xmbBackground.setThemePalette(accent, bgPair.first, bgPair.second)
        btnCycleXmbTheme.text = if (isRussian) "Тема XMB: $name" else "XMB Theme: $name"
    }

    private fun buildPerConsoleSettingsList() {
        containerPerConsoleSettings.removeAllViews()
        val prefs = getSharedPreferences("consodroid_prefs", Context.MODE_PRIVATE)

        for (platform in platforms) {
            val installed = findInstalledEmulatorsForPlatform(platform.emulatorKeywords)
            if (installed.isEmpty()) continue

            val activePkg = prefs.getString("emu_pkg_${platform.id}", installed.first().second) ?: installed.first().second
            val activeEmuName = installed.firstOrNull { it.second == activePkg }?.first ?: installed.first().first
            val hasCustomDriver = prefs.getString("gpu_driver_${platform.id}", null) != null

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                isFocusable = true; isClickable = true; setPadding(28, 22, 28, 22)
                background = buildSelectableCardBackground(platform.accentHex)
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(0, 0, 0, 14)
                }
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this).apply { text = platform.title; setTextColor(Color.WHITE); textSize = 16f; setTypeface(null, Typeface.BOLD) })
            val driverTxt = if (hasCustomDriver) "GPU: Custom Turnip ✓" else "GPU: Default"
            col.addView(TextView(this).apply {
                text = "Эмулятор: $activeEmuName  •  $driverTxt"
                setTextColor(Color.parseColor(platform.accentHex)); textSize = 12f; setPadding(0, 4, 0, 0)
            })
            val arrow = TextView(this).apply { text = "⚙ ➔"; setTextColor(Color.WHITE); textSize = 16f }
            card.addView(col); card.addView(arrow)
            card.setOnClickListener { showSingleConsoleSettingsDialog(platform, installed) }
            containerPerConsoleSettings.addView(card)
        }
    }

    private fun showSingleConsoleSettingsDialog(platform: ConsolePlatform, installed: List<Pair<String, String>>) {
        val prefs = getSharedPreferences("consodroid_prefs", Context.MODE_PRIVATE)
        val options = arrayOf(
            if (isRussian) "Выбрать основной эмулятор (${installed.joinToString("/") { it.first }})" else "Select Primary Emulator",
            if (isRussian) "Импортировать GPU драйвер (.zip) для ${platform.title}" else "Import GPU Driver (.zip) for ${platform.title}",
            if (isRussian) "Сбросить GPU драйвер на системный" else "Reset GPU Driver to Default"
        )
        AlertDialog.Builder(this).setTitle(platform.title).setItems(options) { _, which ->
            when (which) {
                0 -> {
                    val names = installed.map { it.first }.toTypedArray()
                    AlertDialog.Builder(this).setTitle(platform.title).setItems(names) { _, idx ->
                        prefs.edit().putString("emu_pkg_${platform.id}", installed[idx].second).apply()
                        buildPerConsoleSettingsList()
                    }.show()
                }
                1 -> {
                    pendingDriverConsoleId = platform.id
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE); type = "application/zip"
                    }, 2001)
                }
                2 -> {
                    prefs.edit().remove("gpu_driver_${platform.id}").apply()
                    buildPerConsoleSettingsList()
                }
            }
        }.show()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) handleIncomingGuardIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        stopService(Intent(this, CrashGuardService::class.java).apply { action = CrashGuardService.ACTION_STOP_GUARD })
        detectConnectedGamepads()
        scanInstalledConsoles()
    }

    override fun onDestroy() {
        inputManager.unregisterInputDeviceListener(this)
        super.onDestroy()
    }

    private fun setupAdaptiveGridColumns() {
        val isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val wDp = resources.configuration.screenWidthDp
        val cols = when { wDp >= 900 -> 3; isLandscape || wDp >= 600 -> 2; else -> 1 }
        gridConsoleCards.columnCount = cols
        gridGamesList.columnCount = cols
    }

    private fun detectConnectedGamepads() {
        var foundName: String? = null
        var foundId = -1
        for (id in inputManager.inputDeviceIds) {
            val dev = inputManager.getInputDevice(id) ?: continue
            if ((dev.sources and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (dev.sources and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) {
                foundName = dev.name; foundId = dev.id; break
            }
        }
        connectedGamepadName = foundName; connectedGamepadId = foundId
        tvGamepadBadge.text = foundName?.let { "🎮 $it" } ?: if (isRussian) "🎮 Нет геймпада" else "🎮 No Gamepad"
        tvGamepadBadge.setTextColor(if (foundName != null) Color.parseColor("#4ADE80") else Color.parseColor("#94A3B8"))
    }

    override fun onInputDeviceAdded(deviceId: Int) = detectConnectedGamepads()
    override fun onInputDeviceRemoved(deviceId: Int) = detectConnectedGamepads()
    override fun onInputDeviceChanged(deviceId: Int) = detectConnectedGamepads()

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BUTTON_B || keyCode == KeyEvent.KEYCODE_BACK) {
            if (layoutSettings.visibility == View.VISIBLE) {
                layoutSettings.visibility = View.GONE; layoutConsolesHome.visibility = View.VISIBLE; return true
            }
            if (layoutConsoleLibrary.visibility == View.VISIBLE) {
                layoutConsoleLibrary.visibility = View.GONE; layoutConsolesHome.visibility = View.VISIBLE; applyXmbTheme(); return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun handleIncomingGuardIntent(intent: Intent) {
        if (!intent.getBooleanExtra("PRE_CRASH_ALERT", false)) return
        intent.removeExtra("PRE_CRASH_ALERT")
        val availMb = intent.getLongExtra("ALERT_AVAIL_MB", 0L)
        val tempC = intent.getFloatExtra("ALERT_TEMP_C", 0f)
        val targetPkg = intent.getStringExtra("ALERT_TARGET_PKG") ?: ""

        AlertDialog.Builder(this)
            .setTitle(if (isRussian) "У вас критическая нагрузка (RAM: ${availMb} МБ | ${tempC}°C)!" else "Critical Load (RAM: ${availMb} MB | ${tempC}°C)!")
            .setMessage(if (isRussian) "Мы остановили эмуляцию до критического вылета, вы можете вернуться в эмулятор, снять игру с паузы, сохраниться и выйти!" else "We paused emulation before a crash. Return to the emulator, unpause, save, and exit!")
            .setCancelable(false)
            .setPositiveButton(if (isRussian) "Вернуться в эмулятор (сохраниться)" else "Return to Emulator (Save)") { _, _ ->
                packageManager.getLaunchIntentForPackage(targetPkg)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                }?.let { startActivity(it) }
            }
            .setNegativeButton(if (isRussian) "Остаться в ConsoDroid" else "Stay in ConsoDroid", null)
            .show()
    }

    private fun ensureStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            AlertDialog.Builder(this)
                .setTitle(if (isRussian) "Полное сканирование памяти" else "Full Storage Scan")
                .setMessage(if (isRussian) "Разрешите доступ ко всем файлам для автопоиска игр и обложек." else "Allow access to all files to find games and covers.")
                .setPositiveButton(if (isRussian) "Разрешить" else "Allow") { _, _ -> requestAllFilesAccess() }
                .setNegativeButton(if (isRussian) "Позже" else "Later", null)
                .show()
        }
    }

    private fun requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        }
    }
    private fun buildSelectableCardBackground(accentHex: String): StateListDrawable {
        val focused = GradientDrawable().apply { setColor(Color.parseColor("#CC1D2436")); cornerRadius = 26f; setStroke(4, Color.parseColor(accentHex)) }
        val normal = GradientDrawable().apply { setColor(Color.parseColor("#99121622")); cornerRadius = 26f; setStroke(2, Color.parseColor("#33FFFFFF")) }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(android.R.attr.state_pressed), focused)
            addState(intArrayOf(), normal)
        }
    }

    private fun scanInstalledConsoles() {
        gridConsoleCards.removeAllViews()
        var count = 0
        val prefs = getSharedPreferences("consodroid_prefs", Context.MODE_PRIVATE)
        for (platform in platforms) {
            val found = findInstalledEmulatorsForPlatform(platform.emulatorKeywords)
            if (found.isNotEmpty()) {
                count++
                val preferredPkg = prefs.getString("emu_pkg_${platform.id}", found.first().second) ?: found.first().second
                addConsoleCard(platform, found, preferredPkg)
            }
        }
        tvScanSummary.text = if (count > 0) {
            if (isRussian) "Обнаружено консолей: $count" else "Detected consoles: $count"
        } else {
            if (isRussian) "Эмуляторы не найдены. Установите ARMSX3, Eden, Cemu, Dolphin, Vita3K или PPSSPP." else "No emulators found."
        }
    }

    private fun addConsoleCard(platform: ConsolePlatform, installedEmus: List<Pair<String, String>>, preferredPkg: String) {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            isFocusable = true; isClickable = true; setPadding(32, 28, 32, 28)
            background = buildSelectableCardBackground(platform.accentHex)
            layoutParams = GridLayout.LayoutParams().apply {
                width = 0; height = GridLayout.LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f); setMargins(10, 10, 10, 14)
            }
        }
        val bar = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(10, 72).apply { marginEnd = 22 }
            background = GradientDrawable().apply { setColor(Color.parseColor(platform.accentHex)); cornerRadius = 8f }
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
        col.addView(TextView(this).apply { text = platform.title; setTextColor(Color.WHITE); textSize = 18f; setTypeface(null, Typeface.BOLD) })
        col.addView(TextView(this).apply { text = installedEmus.joinToString(" • ") { it.first }; setTextColor(Color.parseColor(platform.accentHex)); textSize = 13f; setPadding(0, 6, 0, 0) })
        val arrow = TextView(this).apply { text = "➔"; setTextColor(Color.WHITE); textSize = 22f; setPadding(18, 0, 0, 0) }
        card.addView(bar); card.addView(col); card.addView(arrow)
        card.setOnClickListener { openConsoleLibrary(platform, preferredPkg) }
        gridConsoleCards.addView(card)
    }

    private fun openConsoleLibrary(platform: ConsolePlatform, primaryPackage: String) {
        layoutConsolesHome.visibility = View.GONE; layoutConsoleLibrary.visibility = View.VISIBLE
        tvSelectedConsoleName.text = platform.title; gridGamesList.removeAllViews()
        xmbBackground.setThemePalette(platform.accentHex, "#07090F", "#121829")
        tvLibraryStatus.text = if (isRussian) "Сканирование и расшифровка метаданных..." else "Scanning & decrypting metadata..."

        thread {
            val foundGames = mutableListOf<ScannedGame>()
            var foundKeys: File? = null
            scanDir(Environment.getExternalStorageDirectory(), platform, primaryPackage, foundGames) { foundKeys = it }
            // Прямая проверка установленных игр внутри папки Vita3K (ux0/app/<TITLE_ID>)
            if (platform.id == "psvita") {
                val root = Environment.getExternalStorageDirectory()
                val vitaAppDirs = listOf(
                    File(root, "Android/data/$primaryPackage/files/vita/ux0/app"),
                    File(root, "Android/data/org.vita3k.emulator/files/vita/ux0/app"),
                    File(root, "vita/ux0/app")
                )
                for (appDir in vitaAppDirs) {
                    if (appDir.exists() && appDir.isDirectory) {
                        appDir.listFiles()?.forEach { gameDir ->
                            if (gameDir.isDirectory && File(gameDir, "sce_sys/param.sfo").exists()) {
                                if (foundGames.none { it.titleId.equals(gameDir.name, ignoreCase = true) }) {
                                    foundGames.add(
                                        ScannedGame(
                                            cleanTitle = gameDir.name,
                                            file = gameDir,
                                            titleId = gameDir.name.uppercase(),
                                            targetPackage = primaryPackage,
                                            accentHex = platform.accentHex
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (platform.id == "switch" && foundKeys != null) {
                val coverCache = File(cacheDir, "nsp_meta").apply { mkdirs() }
                val rawList = foundGames.toList()
                foundGames.clear()

                data class GroupEntry(val game: ScannedGame, val meta: ExtractedNspMeta)
                val grouped = mutableMapOf<String, MutableList<GroupEntry>>()
                val nonNspGames = mutableListOf<ScannedGame>()

                for (g in rawList) {
                    if (g.file.extension.equals("nsp", ignoreCase = true)) {
                        val meta = NspMetadataExtractor.inspectAndExtract(g.file, foundKeys, coverCache)
                        if (meta != null) grouped.getOrPut(meta.baseGroupPrefix) { mutableListOf() }.add(GroupEntry(g, meta))
                        else nonNspGames.add(g)
                    } else nonNspGames.add(g)
                }

                for ((_, items) in grouped) {
                    val baseEntry = items.firstOrNull { it.meta.kind == NspPackageKind.BASE } ?: items.first()
                    val updateEntry = items.firstOrNull { it.meta.kind == NspPackageKind.UPDATE }
                    val dlcCount = items.count { it.meta.kind == NspPackageKind.DLC }

                    val freshestIcon = updateEntry?.meta?.icon ?: baseEntry.meta.icon
                    val freshestTitle = updateEntry?.meta?.title ?: baseEntry.meta.title ?: baseEntry.game.cleanTitle

                    val statusParts = mutableListOf<String>()
                    if (updateEntry != null) statusParts.add(if (isRussian) "Патч ✓" else "Update ✓")
                    if (dlcCount > 0) statusParts.add("DLC: $dlcCount")

                    foundGames.add(
                        baseEntry.game.copy(
                            cleanTitle = freshestTitle,
                            titleId = baseEntry.meta.titleId,
                            embeddedIcon = freshestIcon,
                            addonSummary = statusParts.joinToString(" • ")
                        )
                    )
                }
                foundGames.addAll(nonNspGames)
            } else {
                val uniCache = File(cacheDir, "uni_meta").apply { mkdirs() }
                for (i in foundGames.indices) {
                    val g = foundGames[i]
                    val meta = UniversalGameExtractor.extractForPlatform(g.file, platform.id, uniCache)
                    if (meta != null) {
                        foundGames[i] = g.copy(
                            cleanTitle = meta.title ?: g.cleanTitle,
                            titleId = meta.titleId ?: g.titleId,
                            embeddedIcon = meta.icon,
                            liveAreaBg = meta.liveAreaBg,
                            hasValidLicense = meta.hasValidLicense,
                            addonSummary = meta.statusNote
                        )
                    }
                }
            }

            runOnUiThread {
                tvLibraryStatus.text = (if (isRussian) "Найдено игр: " else "Games found: ") + foundGames.size +
                        if (platform.needsKeysForCover) (if (foundKeys != null) " • prod.keys ✓" else " • prod.keys ✗") else ""
                if (foundGames.isEmpty()) {
                    showMissingPrompt(platform, primaryPackage)
                } else if (platform.id == "psvita") {
                    renderVitaSplitLiveArea(foundGames, platform.id, foundKeys != null)
                } else {
                    foundGames.forEach { addGameItemCard(it, platform.id, foundKeys != null || !platform.needsKeysForCover) }
                }
            }
        }
    }

        private fun scanDir(dir: File, platform: ConsolePlatform, pkg: String, out: MutableList<ScannedGame>, onKey: (File) -> Unit) {
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                if (platform.id == "psvita" && File(child, "sce_sys/param.sfo").exists()) {
                    out.add(ScannedGame(child.name, child, child.name.uppercase(), pkg, platform.accentHex))
                    return@forEach
                }
                if (platform.id == "ps3" && File(child, "PS3_GAME/PARAM.SFO").exists()) {
                    out.add(ScannedGame(child.name, child, child.name.uppercase(), pkg, platform.accentHex))
                    return@forEach
                }
                if (child.name == "Android") {
                    File(child, "media").takeIf { it.exists() }?.let { scanDir(it, platform, pkg, out, onKey) }
                } else scanDir(child, platform, pkg, out, onKey)
            } else if (child.isFile) {
                if (platform.needsKeysForCover && child.name.equals("prod.keys", true)) onKey(child)
                if (child.extension.lowercase() in platform.extensions && child.length() > 524288L) {
                    if (platform.id == "psvita" && !UniversalGameExtractor.isValidVitaArchive(child)) {
                        return@forEach
                    }
                    val tid = extractTitleId(child)
                    val clean = extractCleanGameTitle(child, platform.id)
                    out.add(ScannedGame(clean, child, tid, pkg, platform.accentHex))
                }
            }
        }
    }
    private fun extractCleanGameTitle(file: File, platformId: String): String {
        try {
            if (platformId in listOf("wii", "psp") && file.extension.lowercase() in listOf("iso", "wbfs")) {
                RandomAccessFile(file, "r").use { raf ->
                    val buf = ByteArray(64)
                    val offset = if (file.extension.lowercase() == "wbfs") 0x220L else 0x20L
                    if (raf.length() > offset + 64) {
                        raf.seek(offset); raf.readFully(buf)
                        val internal = String(buf, Charsets.US_ASCII).replace(Regex("[^\\x20-\\x7E]"), "").trim()
                        if (internal.length >= 4) return internal
                    }
                }
            }
        } catch (_: Exception) {}

        return file.nameWithoutExtension
            .replace(Regex("\\[.*?\\]"), "")
            .replace(Regex("\\(.*?\\)"), "")
            .replace("_", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifEmpty { file.nameWithoutExtension }
    }

    private fun extractTitleId(file: File): String {
        Regex("\\[([0-9A-Fa-f]{16})\\]").find(file.name)?.groupValues?.get(1)?.let { return it.uppercase() }
        Regex("(BLES|BLUS|BCES|BCUS|NPUB|NPEB|PCSB|PCSE|PCSA|ULUS|ULES)[0-9]{5}", RegexOption.IGNORE_CASE)
            .find(file.name)?.value?.let { return it.uppercase() }
        return "LOCAL_${file.length() / (1024 * 1024)}MB"
    }

    private fun showMissingPrompt(platform: ConsolePlatform, pkg: String) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 24) }
        box.addView(TextView(this).apply {
            text = if (isRussian) "Игры не найдены. Проверьте папку Android/data/$pkg." else "No games found. Check Android/data/$pkg."
            setTextColor(Color.parseColor("#CBD5E1")); textSize = 14f
        })
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            box.addView(Button(this).apply {
                text = if (isRussian) "Открыть Android/data/$pkg" else "Open Android/data/$pkg"
                setBackgroundColor(Color.parseColor("#DC2626")); setTextColor(Color.WHITE)
                setOnClickListener {
                    try {
                        val uri = DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents", "primary:Android/data/$pkg")
                        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply { putExtra(DocumentsContract.EXTRA_INITIAL_URI, uri) }, 2002)
                    } catch (_: Exception) { Toast.makeText(this@MainActivity, "Android/data restricted", Toast.LENGTH_SHORT).show() }
                }
            })
        }
        gridGamesList.addView(box)
    }

    private fun addGameItemCard(game: ScannedGame, platformId: String, hasKeys: Boolean) {
        // 1. Стиль PS VITA: круглые глянцевые пузыри (Bubbles)
        if (platformId == "psvita") {
            val bubbleBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                isFocusable = true
                isClickable = true
                setPadding(16, 18, 16, 18)
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    height = GridLayout.LayoutParams.WRAP_CONTENT
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(8, 8, 8, 12)
                }
            }

            val ivBubble = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(156, 156)
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#1D4ED8"))
                    setStroke(4, Color.parseColor("#60A5FA"))
                }
            }
            loadBestCover(game, ivBubble, hasKeys)

            val tvBubbleTitle = TextView(this).apply {
                text = game.cleanTitle
                setTextColor(Color.WHITE)
                textSize = 13f
                maxLines = 2
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 10, 0, 0)
            }

            bubbleBox.addView(ivBubble)
            bubbleBox.addView(tvBubbleTitle)
            bubbleBox.setOnClickListener { showLiveAreaOrWiiChannel(game, platformId, isWii = false) }
            bubbleBox.setOnLongClickListener { launchGameWithHypnosis(game, platformId, true); true }
            gridGamesList.addView(bubbleBox)
            return
        }

        // 2. Стиль NINTENDO WII: широкие плитки каналов (Wii Channels)
        if (platformId == "wii") {
            val channelCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isFocusable = true
                isClickable = true
                setPadding(20, 24, 20, 20)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#E2E8F0"))
                    cornerRadius = 32f
                    setStroke(5, Color.parseColor("#38BDF8"))
                }
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    height = GridLayout.LayoutParams.WRAP_CONTENT
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(10, 10, 10, 14)
                }
            }

            val ivBanner = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(120, 120)
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#CBD5E1"))
                    cornerRadius = 20f
                }
            }
            loadBestCover(game, ivBanner, hasKeys)

            val tvChannelName = TextView(this).apply {
                text = game.cleanTitle
                setTextColor(Color.parseColor("#0F172A"))
                textSize = 15f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setPadding(0, 12, 0, 0)
            }

            channelCard.addView(ivBanner)
            channelCard.addView(tvChannelName)
            channelCard.setOnClickListener { showLiveAreaOrWiiChannel(game, platformId, isWii = true) }
            channelCard.setOnLongClickListener { launchGameWithHypnosis(game, platformId, true); true }
            gridGamesList.addView(channelCard)
            return
        }

        // 3. Стандартная карточка для Switch, PS3, Wii U, 3DS, PSP, Xbox 360
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            isFocusable = true; isClickable = true; setPadding(24, 22, 24, 22)
            background = buildSelectableCardBackground(game.accentHex)
            layoutParams = GridLayout.LayoutParams().apply {
                width = 0; height = GridLayout.LayoutParams.WRAP_CONTENT
                columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f); setMargins(10, 10, 10, 14)
            }
        }
        val iv = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(116, 116).apply { marginEnd = 22 }
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E293B")); cornerRadius = 18f; setStroke(2, Color.parseColor(game.accentHex))
            }
        }
        loadBestCover(game, iv, hasKeys)

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
        col.addView(TextView(this).apply { text = game.cleanTitle; setTextColor(Color.WHITE); textSize = 17f; setTypeface(null, Typeface.BOLD) })
        val addonPart = if (game.addonSummary.isNotEmpty()) " • ${game.addonSummary}" else ""
        col.addView(TextView(this).apply {
            text = if (isRussian) "ID: ${game.titleId}$addonPart • Тап: Играть" else "ID: ${game.titleId}$addonPart • Tap: Play"
            setTextColor(Color.parseColor("#CBD5E1")); textSize = 12f; setPadding(0, 6, 0, 0)
        })
        card.addView(iv); card.addView(col)
        card.setOnClickListener { launchGameWithHypnosis(game, platformId, false) }
        card.setOnLongClickListener { launchGameWithHypnosis(game, platformId, true); true }
        gridGamesList.addView(card)
    }

    private fun renderVitaSplitLiveArea(games: List<ScannedGame>, platformId: String, hasKeys: Boolean) {
        gridGamesList.removeAllViews()
        gridGamesList.columnCount = 1

        val splitRoot = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = GridLayout.LayoutParams().apply {
                width = GridLayout.LayoutParams.MATCH_PARENT
                height = 1100
            }
        }

        val leftScroll = android.widget.ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.35f)
        }
        val bubblesColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(8, 12, 8, 24)
        }
        leftScroll.addView(bubblesColumn)

        val rightLiveArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(28, 28, 28, 28)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.65f).apply {
                marginStart = 14
            }
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#B30B1736"))
                cornerRadius = 32f
                setStroke(3, Color.parseColor("#3B82F6"))
            }
        }

        fun updateRightPanel(selected: ScannedGame) {
            rightLiveArea.removeAllViews()

            if (selected.liveAreaBg != null) {
                val ivBg = ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 260).apply {
                        bottomMargin = 18
                    }
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageBitmap(selected.liveAreaBg)
                }
                rightLiveArea.addView(ivBg)
            }

            val ivMainIcon = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(160, 160).apply { bottomMargin = 16 }
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#1D4ED8"))
                    setStroke(4, Color.parseColor("#93C5FD"))
                }
                loadBestCover(selected, this, hasKeys)
            }
            rightLiveArea.addView(ivMainIcon)

            rightLiveArea.addView(TextView(this).apply {
                text = selected.cleanTitle
                setTextColor(Color.WHITE)
                textSize = 20f
                gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
            })

            val info = buildString {
                append("ID: ${selected.titleId}")
                if (selected.addonSummary.isNotEmpty()) append("\n${selected.addonSummary}")
                if (!selected.hasValidLicense) append(if (isRussian) "\n⚠ Нет лицензии work.bin!" else "\n⚠ Missing work.bin!")
            }
            rightLiveArea.addView(TextView(this).apply {
                text = info
                setTextColor(if (selected.hasValidLicense) Color.parseColor("#93C5FD") else Color.parseColor("#F87171"))
                textSize = 13f
                gravity = Gravity.CENTER
                setPadding(0, 10, 0, 28)
            })

            val btnStart = Button(this).apply {
                text = if (isRussian) "▶ Запуск" else "▶ Start"
                setTextColor(Color.WHITE)
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#2563EB"))
                    cornerRadius = 50f
                }
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 115)
                setOnClickListener { launchGameWithHypnosis(selected, platformId, false) }
            }
            rightLiveArea.addView(btnStart)
        }

        for (game in games) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                isFocusable = true
                isClickable = true
                setPadding(6, 12, 6, 16)
            }
            val ivCircle = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(132, 132)
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.parseColor("#1E3A8A"))
                    setStroke(4, Color.parseColor("#60A5FA"))
                }
                loadBestCover(game, this, hasKeys)
            }
            val tvLabel = TextView(this).apply {
                text = game.cleanTitle
                setTextColor(Color.WHITE)
                textSize = 11f
                maxLines = 2
                gravity = Gravity.CENTER
                setPadding(0, 6, 0, 0)
            }
            item.addView(ivCircle)
            item.addView(tvLabel)
            item.setOnClickListener { updateRightPanel(game) }
            item.setOnLongClickListener { launchGameWithHypnosis(game, platformId, true); true }
            bubblesColumn.addView(item)
        }

        if (games.isNotEmpty()) updateRightPanel(games.first())

        splitRoot.addView(leftScroll)
        splitRoot.addView(rightLiveArea)
        gridGamesList.addView(splitRoot)
    }

    private fun showLiveAreaOrWiiChannel(game: ScannedGame, platformId: String, isWii: Boolean) {
        val dialogView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(36, 40, 36, 36)
            background = GradientDrawable().apply {
                if (isWii) {
                    setColor(Color.parseColor("#F1F5F9"))
                    cornerRadius = 36f
                    setStroke(6, Color.parseColor("#38BDF8"))
                } else {
                    setColor(Color.parseColor("#0C1938"))
                    cornerRadius = 36f
                    setStroke(4, Color.parseColor("#3B82F6"))
                }
            }
        }

        // Если для PS Vita извлечён фоновый арт LiveArea (bg.png) — ставим его шапкой карточки
        if (!isWii && game.liveAreaBg != null) {
            val ivBg = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 240).apply {
                    bottomMargin = 20
                }
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(game.liveAreaBg)
            }
            dialogView.addView(ivBg)
        }

        val ivIcon = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(150, 150).apply { bottomMargin = 16 }
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            background = GradientDrawable().apply {
                shape = if (isWii) GradientDrawable.RECTANGLE else GradientDrawable.OVAL
                if (isWii) cornerRadius = 24f
                setColor(Color.parseColor("#1E3A8A"))
                setStroke(4, Color.parseColor(if (isWii) "#38BDF8" else "#93C5FD"))
            }
            if (game.embeddedIcon != null) setImageBitmap(game.embeddedIcon)
        }
        dialogView.addView(ivIcon)

        val tvTitle = TextView(this).apply {
            text = game.cleanTitle
            setTextColor(if (isWii) Color.parseColor("#0F172A") else Color.WHITE)
            textSize = 21f
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
        }
        dialogView.addView(tvTitle)

        val statusLine = buildString {
            append("ID: ${game.titleId}")
            if (game.addonSummary.isNotEmpty()) append(" • ${game.addonSummary}")
            if (!game.hasValidLicense) append(if (isRussian) "\n⚠ Внимание: отсутствует лицензия work.bin!" else "\n⚠ Missing work.bin license!")
        }
        val tvSub = TextView(this).apply {
            text = statusLine
            setTextColor(
                if (!game.hasValidLicense) Color.parseColor("#EF4444")
                else if (isWii) Color.parseColor("#475569") else Color.parseColor("#93C5FD")
            )
            textSize = 13f
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 28)
        }
        dialogView.addView(tvSub)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val dialog = AlertDialog.Builder(this).setView(dialogView).create()
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)

        val btnCancel = Button(this).apply {
            text = if (isWii) (if (isRussian) "Меню Wii" else "Wii Menu") else (if (isRussian) "Закрыть" else "Close")
            setTextColor(if (isWii) Color.parseColor("#0F172A") else Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(if (isWii) "#CBD5E1" else "#1E293B"))
                cornerRadius = 50f
            }
            layoutParams = LinearLayout.LayoutParams(0, 110, 1f).apply { marginEnd = 14 }
            setOnClickListener { dialog.dismiss() }
        }

        val btnStart = Button(this).apply {
            text = if (isWii) (if (isRussian) "Начать" else "Start") else (if (isRussian) "Запуск" else "Start")
            setTextColor(Color.WHITE)
            setTypeface(null, Typeface.BOLD)
            background = GradientDrawable().apply {
                setColor(Color.parseColor(if (isWii) "#0284C7" else "#2563EB"))
                cornerRadius = 50f
            }
            layoutParams = LinearLayout.LayoutParams(0, 110, 1f).apply { marginStart = 14 }
            setOnClickListener {
                dialog.dismiss()
                launchGameWithHypnosis(game, platformId, false)
            }
        }

        btnRow.addView(btnCancel)
        btnRow.addView(btnStart)
        dialogView.addView(btnRow)
        dialog.show()
    }
    
    private fun loadBestCover(game: ScannedGame, target: ImageView, hasKeys: Boolean) {
        if (game.embeddedIcon != null) { target.setImageBitmap(game.embeddedIcon); return }
        val parent = game.file.parentFile
        val localFile = listOf(File(parent, "${game.file.nameWithoutExtension}.png"), File(parent, "${game.file.nameWithoutExtension}.jpg")).firstOrNull { it.exists() }
        if (localFile != null) {
            BitmapFactory.decodeFile(localFile.absolutePath)?.let { target.setImageBitmap(it); return }
        }
        if (!hasKeys || game.titleId.length != 16) return
        val cached = File(File(cacheDir, "covers").apply { mkdirs() }, "${game.titleId}.jpg")
        if (cached.exists()) { BitmapFactory.decodeFile(cached.absolutePath)?.let { target.setImageBitmap(it) }; return }

        thread {
            try {
                val iconUrl = "https://raw.githubusercontent.com/blawar/titledb/master/icons/${game.titleId}.jpg"
                val bmp = BitmapFactory.decodeStream(URL(iconUrl).openStream())
                if (bmp != null) {
                    FileOutputStream(cached).use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                    runOnUiThread { target.setImageBitmap(bmp) }
                }
            } catch (_: Exception) {}
        }
    }

    private fun launchGameWithHypnosis(game: ScannedGame, platformId: String, holdAction: Boolean) {
        val idDir = File(game.file.parentFile, game.titleId)
        if ((!game.file.exists() || game.file.length() == 0L) && !idDir.exists()) {
            AlertDialog.Builder(this)
                .setTitle(if (isRussian) "Игра не найдена" else "Game Not Found")
                .setMessage(if (isRussian) "Файл или папка ID ${game.titleId} отсутствует." else "File or folder ID ${game.titleId} missing.")
                .setPositiveButton("OK", null).show()
            return
        }
        if (isCrashGuardEnabled) {
            val gi = Intent(this, CrashGuardService::class.java).apply {
                action = CrashGuardService.ACTION_START_GUARD
                putExtra(CrashGuardService.EXTRA_TARGET_PACKAGE, game.targetPackage)
                putExtra(CrashGuardService.EXTRA_GAME_TITLE, game.cleanTitle)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(gi) else startService(gi)
        }
        val prefs = getSharedPreferences("consodroid_prefs", Context.MODE_PRIVATE)
        val consoleDriver = prefs.getString("gpu_driver_$platformId", null)

        try {
            if (!holdAction) {
                val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", game.file)
                startActivity(Intent(Intent.ACTION_VIEW).apply {
                    setPackage(game.targetPackage); setDataAndType(uri, "application/octet-stream")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                    putExtra("title_id", game.titleId); putExtra("rom_path", game.file.absolutePath)
                    if (connectedGamepadName != null) {
                        putExtra("gamepad_connected", true); putExtra("controller_name", connectedGamepadName); putExtra("input_device_id", connectedGamepadId)
                    }
                    consoleDriver?.let { putExtra("custom_gpu_driver_path", it) }
                })
            } else {
                packageManager.getLaunchIntentForPackage(game.targetPackage)?.apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    putExtra("selected_title_id", game.titleId); putExtra("selected_game_path", game.file.absolutePath); putExtra("open_game_context_menu", true)
                    if (connectedGamepadName != null) { putExtra("gamepad_connected", true); putExtra("controller_name", connectedGamepadName) }
                }?.let { startActivity(it) }
            }
        } catch (_: Exception) {
            packageManager.getLaunchIntentForPackage(game.targetPackage)?.let { startActivity(it) }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) return

        if (requestCode == 2001 && pendingDriverConsoleId != null) {
            val cid = pendingDriverConsoleId!!
            val dst = File(File(filesDir, "gpu_drivers").apply { mkdirs() }, "driver_$cid.zip")
            contentResolver.openInputStream(data.data!!)?.use { inp -> FileOutputStream(dst).use { inp.copyTo(it) } }
            getSharedPreferences("consodroid_prefs", Context.MODE_PRIVATE).edit().putString("gpu_driver_$cid", dst.absolutePath).apply()
            buildPerConsoleSettingsList()
            Toast.makeText(this, if (isRussian) "GPU драйвер привязан ✓" else "GPU Driver Linked ✓", Toast.LENGTH_SHORT).show()
        } else if (requestCode == 2002) {
            try {
                contentResolver.takePersistableUriPermission(
                    data.data!!,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {}
            Toast.makeText(this, if (isRussian) "Доступ к папке эмулятора сохранён ✓" else "Emulator folder access saved ✓", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateCrashGuardButtonText() {
        btnToggleCrashGuard.text = if (isRussian) {
            if (isCrashGuardEnabled) "Anti-Crash Guard: ВКЛ" else "Anti-Crash Guard: ВЫКЛ"
        } else {
            if (isCrashGuardEnabled) "Anti-Crash Guard: ON" else "Anti-Crash Guard: OFF"
        }
        btnToggleCrashGuard.setTextColor(if (isCrashGuardEnabled) 0xFF4ADE80.toInt() else 0xFFF87171.toInt())
    }

    private fun applyLanguage() {
        btnToggleLanguage.text = if (isRussian) "Язык: Русский" else "Language: English"
        findViewById<Button>(R.id.btnSettings).text = if (isRussian) "⚙ Настройки" else "⚙ Settings"
        findViewById<TextView>(R.id.tvSettingsHeader).text = if (isRussian) "Настройки ConsoDroid" else "ConsoDroid Settings"
        findViewById<Button>(R.id.btnCloseSettings).text = if (isRussian) "← Готово" else "← Done"
        findViewById<Button>(R.id.btnBackToConsoles).text = if (isRussian) "← Консоли" else "← Consoles"
        findViewById<Button>(R.id.btnImportXmbFile).text = if (isRussian) "Импорт темы / шейдера фона (.xmb)" else "Import Background Theme (.xmb)"
        findViewById<Button>(R.id.btnGrantOverlay).text = if (isRussian) "Поверх других окон (Anti-Crash)" else "Overlay Permission (Anti-Crash)"
        findViewById<Button>(R.id.btnGrantFullStorage).text = if (isRussian) "Доступ ко всем файлам" else "All Files Access"
        findViewById<TextView>(R.id.tvPerConsoleHeader).text = if (isRussian) "Выберите консоль для настройки (эмулятор, GPU драйвер):" else "Select a console to configure (emulator, GPU driver):"
        applyXmbTheme(); updateCrashGuardButtonText(); detectConnectedGamepads(); scanInstalledConsoles()
    }
}
