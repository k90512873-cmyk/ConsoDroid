package com.consodroid.launcher

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.graphics.Bitmap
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
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread

data class EmulatorInfo(val displayName: String, val packageNames: List<String>)
data class ConsolePlatform(
    val id: String, val title: String, val accentHex: String,
    val extensions: List<String>, val emulators: List<EmulatorInfo>,
    val needsKeysForCover: Boolean = false
)
data class ScannedGame(
    val title: String, val file: File, val titleId: String,
    val targetPackage: String, val accentHex: String
)

class MainActivity : Activity(), InputManager.InputDeviceListener {

    private lateinit var layoutConsolesHome: LinearLayout
    private lateinit var layoutConsoleLibrary: LinearLayout
    private lateinit var layoutSettings: LinearLayout
    private lateinit var gridConsoleCards: GridLayout
    private lateinit var gridGamesList: GridLayout
    private lateinit var tvScanSummary: TextView
    private lateinit var tvSelectedConsoleName: TextView
    private lateinit var tvLibraryStatus: TextView
    private lateinit var tvGpuDriverStatus: TextView
    private lateinit var tvGamepadBadge: TextView
    private lateinit var btnToggleLanguage: Button
    private lateinit var btnToggleCrashGuard: Button

    private lateinit var inputManager: InputManager
    private var isRussian = false
    private var isCrashGuardEnabled = true
    private var connectedGamepadName: String? = null
    private var connectedGamepadId: Int = -1
    private var activeGpuDriverPath: String? = null

    private val platforms = listOf(
        ConsolePlatform("switch", "Nintendo Switch", "#E60012", listOf("nsp", "xci", "nsz"), listOf(
            EmulatorInfo("Eden", listOf("dev.eden.eden_emulator", "org.eden.eden_emu")),
            EmulatorInfo("Sudachi", listOf("org.sudachi.sudachi_emu")),
            EmulatorInfo("Citron", listOf("org.citron.citron_emu")),
            EmulatorInfo("Yuzu", listOf("org.yuzu.yuzu_emu")),
            EmulatorInfo("Ryujinx", listOf("org.ryujinx.android"))
        ), needsKeysForCover = true),
        ConsolePlatform("wiiu", "Nintendo Wii U", "#009AC7", listOf("wua", "wux", "wud", "rpx"), listOf(
            EmulatorInfo("Cemu", listOf("info.cemu.cemu"))
        )),
        ConsolePlatform("wii", "Nintendo Wii", "#38BDF8", listOf("rvz", "wbfs", "iso", "gcz"), listOf(
            EmulatorInfo("Dolphin", listOf("org.dolphinemu.dolphinemu"))
        )),
        ConsolePlatform("3ds", "Nintendo 3DS", "#D946EF", listOf("3ds", "cci", "cia"), listOf(
            EmulatorInfo("Azahar", listOf("org.azahar_emu.azahar")),
            EmulatorInfo("Lime3DS", listOf("io.github.lime3ds.android")),
            EmulatorInfo("Citra", listOf("org.citra.citra_emu"))
        )),
        ConsolePlatform("ps3", "PlayStation 3", "#3B82F6", listOf("iso", "pkg", "bin"), listOf(
            EmulatorInfo("RPCS3", listOf("net.rpcs3.rpcs3")),
            EmulatorInfo("aPS3e", listOf("aenu.aps3e"))
        )),
        ConsolePlatform("psvita", "PlayStation Vita", "#2563EB", listOf("vpk", "zip"), listOf(
            EmulatorInfo("Vita3K", listOf("org.vita3k.emulator"))
        )),
        ConsolePlatform("psp", "PlayStation Portable", "#60A5FA", listOf("iso", "cso", "chd"), listOf(
            EmulatorInfo("PPSSPP", listOf("org.ppsspp.ppsspp", "org.ppsspp.ppssppgold"))
        )),
        ConsolePlatform("xbox360", "Xbox 360", "#22C55E", listOf("iso", "xex"), listOf(
            EmulatorInfo("Xenia", listOf("jp.xenia.emulator"))
        ))
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        layoutConsolesHome = findViewById(R.id.layoutConsolesHome)
        layoutConsoleLibrary = findViewById(R.id.layoutConsoleLibrary)
        layoutSettings = findViewById(R.id.layoutSettings)
        gridConsoleCards = findViewById(R.id.gridConsoleCards)
        gridGamesList = findViewById(R.id.gridGamesList)
        tvScanSummary = findViewById(R.id.tvScanSummary)
        tvSelectedConsoleName = findViewById(R.id.tvSelectedConsoleName)
        tvLibraryStatus = findViewById(R.id.tvLibraryStatus)
        tvGpuDriverStatus = findViewById(R.id.tvGpuDriverStatus)
        tvGamepadBadge = findViewById(R.id.tvGamepadBadge)
        btnToggleLanguage = findViewById(R.id.btnToggleLanguage)
        btnToggleCrashGuard = findViewById(R.id.btnToggleCrashGuard)

        val prefs = getSharedPreferences("consodroid_prefs", Context.MODE_PRIVATE)
        isRussian = prefs.getBoolean("is_russian", Locale.getDefault().language == "ru")

        inputManager = getSystemService(Context.INPUT_SERVICE) as InputManager
        inputManager.registerInputDeviceListener(this, null)

        setupAdaptiveGridColumns()
        applyLanguage()

        findViewById<Button>(R.id.btnSettings).setOnClickListener {
            layoutConsolesHome.visibility = View.GONE
            layoutConsoleLibrary.visibility = View.GONE
            layoutSettings.visibility = View.VISIBLE
        }
        findViewById<Button>(R.id.btnCloseSettings).setOnClickListener {
            layoutSettings.visibility = View.GONE
            layoutConsolesHome.visibility = View.VISIBLE
        }
        findViewById<Button>(R.id.btnBackToConsoles).setOnClickListener {
            layoutConsoleLibrary.visibility = View.GONE
            layoutConsolesHome.visibility = View.VISIBLE
        }
        btnToggleLanguage.setOnClickListener {
            isRussian = !isRussian
            prefs.edit().putBoolean("is_russian", isRussian).apply()
            applyLanguage()
        }
        btnToggleCrashGuard.setOnClickListener {
            isCrashGuardEnabled = !isCrashGuardEnabled
            updateCrashGuardButtonText()
        }
        findViewById<Button>(R.id.btnImportGpuDriver).setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/zip"
            }
            startActivityForResult(intent, 2001)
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
        tvGamepadBadge.setTextColor(if (foundName != null) Color.parseColor("#4ADE80") else Color.parseColor("#64748B"))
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
                layoutConsoleLibrary.visibility = View.GONE; layoutConsolesHome.visibility = View.VISIBLE; return true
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
        val focused = GradientDrawable().apply { setColor(Color.parseColor("#1D2638")); cornerRadius = 26f; setStroke(4, Color.parseColor(accentHex)) }
        val normal = GradientDrawable().apply { setColor(Color.parseColor("#141923")); cornerRadius = 26f; setStroke(2, Color.parseColor("#232C3D")) }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), focused)
            addState(intArrayOf(android.R.attr.state_pressed), focused)
            addState(intArrayOf(), normal)
        }
    }

    private fun scanInstalledConsoles() {
        gridConsoleCards.removeAllViews()
        var count = 0
        for (platform in platforms) {
            val found = platform.emulators.mapNotNull { emu ->
                emu.packageNames.firstOrNull { isPackageInstalled(it) }?.let { Pair(emu.displayName, it) }
            }
            if (found.isNotEmpty()) { count++; addConsoleCard(platform, found) }
        }
        tvScanSummary.text = if (count > 0) {
            if (isRussian) "Обнаружено консолей: $count" else "Detected consoles: $count"
        } else {
            if (isRussian) "Эмуляторы не найдены. Установите Eden, Cemu, Dolphin, RPCS3, Vita3K или PPSSPP." else "No emulators found."
        }
    }

    private fun addConsoleCard(platform: ConsolePlatform, installedEmus: List<Pair<String, String>>) {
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
        val arrow = TextView(this).apply { text = "➔"; setTextColor(Color.parseColor("#E2E8F0")); textSize = 22f; setPadding(18, 0, 0, 0) }
        card.addView(bar); card.addView(col); card.addView(arrow)
        card.setOnClickListener { openConsoleLibrary(platform, installedEmus.first().second) }
        gridConsoleCards.addView(card)
    }

    private fun openConsoleLibrary(platform: ConsolePlatform, primaryPackage: String) {
        layoutConsolesHome.visibility = View.GONE; layoutConsoleLibrary.visibility = View.VISIBLE
        tvSelectedConsoleName.text = platform.title; gridGamesList.removeAllViews()
        tvLibraryStatus.text = if (isRussian) "Сканирование памяти..." else "Scanning storage..."

        thread {
            val foundGames = mutableListOf<ScannedGame>()
            var foundKeys: File? = null
            scanDir(Environment.getExternalStorageDirectory(), platform, primaryPackage, foundGames) { foundKeys = it }

            runOnUiThread {
                tvLibraryStatus.text = (if (isRussian) "Найдено игр: " else "Games found: ") + foundGames.size +
                        if (platform.needsKeysForCover) (if (foundKeys != null) " • prod.keys ✓" else " • prod.keys ✗") else ""
                if (foundGames.isEmpty()) showMissingPrompt(platform, primaryPackage)
                else foundGames.forEach { addGameItemCard(it, foundKeys != null || !platform.needsKeysForCover) }
            }
        }
    }

    private fun scanDir(dir: File, platform: ConsolePlatform, pkg: String, out: MutableList<ScannedGame>, onKey: (File) -> Unit) {
        dir.listFiles()?.forEach { child ->
            if (child.isDirectory) {
                if (child.name == "Android") {
                    File(child, "media").takeIf { it.exists() }?.let { scanDir(it, platform, pkg, out, onKey) }
                } else scanDir(child, platform, pkg, out, onKey)
            } else if (child.isFile) {
                if (platform.needsKeysForCover && child.name.equals("prod.keys", true)) onKey(child)
                if (child.extension.lowercase() in platform.extensions && child.length() > 524288L) {
                    out.add(ScannedGame(child.nameWithoutExtension, child, extractTitleId(child), pkg, platform.accentHex))
                }
            }
        }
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
            setTextColor(Color.parseColor("#94A3B8")); textSize = 14f
        })
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            box.addView(Button(this).apply {
                text = if (isRussian) "Открыть Android/data/$pkg" else "Open Android/data/$pkg"
                setBackgroundColor(Color.parseColor("#2563EB")); setTextColor(Color.WHITE)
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

    private fun addGameItemCard(game: ScannedGame, hasKeys: Boolean) {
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
            layoutParams = LinearLayout.LayoutParams(110, 110).apply { marginEnd = 22 }
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = GradientDrawable().apply { setColor(Color.parseColor("#1E293B")); cornerRadius = 16f }
        }
        if (hasKeys && game.titleId.length == 16) loadCover(game.titleId, iv)

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f) }
        col.addView(TextView(this).apply { text = game.title; setTextColor(Color.WHITE); textSize = 16f; setTypeface(null, Typeface.BOLD) })
        col.addView(TextView(this).apply {
            text = if (isRussian) "ID: ${game.titleId} • Тап: Играть | Удержание: Меню" else "ID: ${game.titleId} • Tap: Play | Hold: Properties"
            setTextColor(Color.parseColor("#94A3B8")); textSize = 12f; setPadding(0, 6, 0, 0)
        })
        card.addView(iv); card.addView(col)
        card.setOnClickListener { launchGameWithHypnosis(game, false) }
        card.setOnLongClickListener { launchGameWithHypnosis(game, true); true }
        gridGamesList.addView(card)
    }

    private fun loadCover(titleId: String, target: ImageView) {
        val cached = File(File(cacheDir, "covers").apply { mkdirs() }, "$titleId.jpg")
        if (cached.exists()) { BitmapFactory.decodeFile(cached.absolutePath)?.let { target.setImageBitmap(it) }; return }
        thread {
            try {
                val bmp = BitmapFactory.decodeStream(URL("https://githubusercontent.com").openStream())
                if (bmp != null) {
                    FileOutputStream(cached).use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                    runOnUiThread { target.setImageBitmap(bmp) }
                }
            } catch (_: Exception) {}
        }
    }

    private fun launchGameWithHypnosis(game: ScannedGame, holdAction: Boolean) {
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
                putExtra(CrashGuardService.EXTRA_GAME_TITLE, game.title)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(gi) else startService(gi)
        }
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
                    activeGpuDriverPath?.let { putExtra("custom_gpu_driver_path", it) }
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
        if (requestCode == 2001 && resultCode == RESULT_OK && data?.data != null) {
            val dst = File(File(filesDir, "gpu_drivers").apply { mkdirs() }, "custom_gpu_driver.zip")
            contentResolver.openInputStream(data.data!!)?.use { inp -> FileOutputStream(dst).use { inp.copyTo(it) } }
            activeGpuDriverPath = dst.absolutePath
            tvGpuDriverStatus.text = if (isRussian) "Драйвер: Импортирован (${dst.name})" else "Driver: Imported (${dst.name})"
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
        findViewById<Button>(R.id.btnImportGpuDriver).text = if (isRussian) "Импорт GPU драйвера (.zip)" else "Import GPU Driver (.zip)"
        findViewById<Button>(R.id.btnGrantOverlay).text = if (isRussian) "Поверх других окон (Anti-Crash)" else "Overlay Permission (Anti-Crash)"
        findViewById<Button>(R.id.btnGrantFullStorage).text = if (isRussian) "Доступ ко всем файлам" else "All Files Access"
        updateCrashGuardButtonText(); detectConnectedGamepads(); scanInstalledConsoles()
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
