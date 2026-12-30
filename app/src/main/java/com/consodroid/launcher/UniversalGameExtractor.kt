package com.consodroid.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile
import android.graphics.Color

data class UniversalGameMeta(
    val title: String?,
    val titleId: String?,
    val icon: Bitmap?,
    val liveAreaBg: Bitmap? = null,
    val hasValidLicense: Boolean = true,
    val statusNote: String = ""
)

object UniversalGameExtractor {

        fun isValidVitaArchive(file: File): Boolean {
            if (!file.isFile) return false
            val ext = file.extension.lowercase()
            if (ext !in listOf("vpk", "zip")) return false
            return try {
                java.util.zip.ZipFile(file).use { zip ->
                    zip.getEntry("sce_sys/param.sfo") != null || zip.getEntry("eboot.bin") != null
                }
            } catch (_: Exception) {
                false
            }
        }

    fun extractForPlatform(
        target: File,
        platformId: String,
        cacheDir: File
    ): UniversalGameMeta? {
        return when (platformId) {
            "psvita" -> extractPsVita(target, cacheDir)
            "ps3", "psp" -> extractSonySfoAndIcon(target, cacheDir)
            "3ds" -> extract3dsSmdh(target, cacheDir)
            "wiiu" -> extractWiiU(target, cacheDir)
            else -> null
        }
    }

    // 1. PS VITA: поддержка .vpk / .zip И папок NoNpDRM (с проверкой sce_sys/package/work.bin)
    private fun extractPsVita(target: File, cacheDir: File): UniversalGameMeta? {
        val cacheKey = "vita_${target.name}_${target.length()}"
        val cachedIcon = File(cacheDir, "${cacheKey}_icon.png")
        val cachedBg = File(cacheDir, "${cacheKey}_bg.png")
        val cachedTxt = File(cacheDir, "${cacheKey}.meta")

        if (cachedTxt.exists()) {
            val parts = cachedTxt.readText().split("|")
            if (parts.size >= 4) {
                val tid = parts[0].ifEmpty { null }
                val title = parts[1].ifEmpty { null }
                val okLic = parts[2] == "1"
                val note = parts[3]
                val ico = if (cachedIcon.exists()) BitmapFactory.decodeFile(cachedIcon.absolutePath) else null
                val bg = if (cachedBg.exists()) BitmapFactory.decodeFile(cachedBg.absolutePath) else null
                return UniversalGameMeta(title, tid, ico, bg, okLic, note)
            }
        }

        // Вариант А: Папка NoNpDRM (внутри лежит sce_sys/param.sfo и sce_sys/package/work.bin)
        if (target.isDirectory) {
            val sfoFile = File(target, "sce_sys/param.sfo")
            if (!sfoFile.exists()) return null

            val sfoMap = parseParamSfo(sfoFile.readBytes())
            val tid = sfoMap["TITLE_ID"] ?: target.name.uppercase()
            val title = sfoMap["TITLE"] ?: sfoMap["STITLE"]

            // Проверка ключа лицензии NoNpDRM (work.bin или rif)
            val workBin = File(target, "sce_sys/package/work.bin")
            val hasWorkBin = workBin.exists() && workBin.length() >= 16L
            val note = if (hasWorkBin) "NoNpDRM • work.bin ✓" else "NoNpDRM • Нет work.bin!"

            val iconFile = File(target, "sce_sys/icon0.png")
            val bgFile = File(target, "sce_sys/livearea/contents/bg.png")
            val ico = if (iconFile.exists()) BitmapFactory.decodeFile(iconFile.absolutePath) else null
            val bg = if (bgFile.exists()) BitmapFactory.decodeFile(bgFile.absolutePath) else null

            saveMetaCache(cachedTxt, cachedIcon, cachedBg, tid, title, hasWorkBin, note, ico, bg)
            return UniversalGameMeta(title, tid, ico, bg, hasWorkBin, note)
        }

        // Вариант Б: Архив .vpk или .zip
        if (target.isFile && target.extension.lowercase() in listOf("vpk", "zip")) {
            try {
                ZipFile(target).use { zip ->
                    val sfoEntry = zip.getEntry("sce_sys/param.sfo")
                    val sfoMap = if (sfoEntry != null) {
                        zip.getInputStream(sfoEntry).use { parseParamSfo(it.readBytes()) }
                    } else emptyMap()

                    val tid = sfoMap["TITLE_ID"]
                    val title = sfoMap["TITLE"] ?: sfoMap["STITLE"]

                    val iconEntry = zip.getEntry("sce_sys/icon0.png")
                    val ico = if (iconEntry != null) {
                        zip.getInputStream(iconEntry).use { BitmapFactory.decodeStream(it) }
                    } else null

                    val bgEntry = zip.getEntry("sce_sys/livearea/contents/bg.png")
                    val bg = if (bgEntry != null) {
                        zip.getInputStream(bgEntry).use { BitmapFactory.decodeStream(it) }
                    } else null

                    val workEntry = zip.getEntry("sce_sys/package/work.bin")
                    val isNoNpDrmZip = workEntry != null || zip.getEntry("sce_sys/package/head.bin") != null
                    val note = if (isNoNpDrmZip) {
                        if (workEntry != null) "NoNpDRM ZIP • work.bin ✓" else "NoNpDRM ZIP • Нет work.bin!"
                    } else {
                        "VPK Package ✓"
                    }
                    val validLic = !isNoNpDrmZip || workEntry != null

                    saveMetaCache(cachedTxt, cachedIcon, cachedBg, tid, title, validLic, note, ico, bg)
                    return UniversalGameMeta(title, tid, ico, bg, validLic, note)
                }
            } catch (_: Exception) {}
        }
        return null
    }
    // 2. PS3 и PSP: разбор PARAM.SFO и ICON0.PNG из папок игр или заголовка ISO9660
    private fun extractSonySfoAndIcon(target: File, cacheDir: File): UniversalGameMeta? {
        if (target.isDirectory) {
            val sfo = listOf(File(target, "PS3_GAME/PARAM.SFO"), File(target, "PSP_GAME/PARAM.SFO"), File(target, "PARAM.SFO"))
                .firstOrNull { it.exists() } ?: return null
            val icoFile = listOf(File(target, "PS3_GAME/ICON0.PNG"), File(target, "PSP_GAME/ICON0.PNG"), File(target, "ICON0.PNG"))
                .firstOrNull { it.exists() }
            val bgFile = listOf(File(target, "PS3_GAME/PIC1.PNG"), File(target, "PSP_GAME/PIC1.PNG"), File(target, "PIC1.PNG"))
                .firstOrNull { it.exists() }

            val map = parseParamSfo(sfo.readBytes())
            val ico = icoFile?.let { BitmapFactory.decodeFile(it.absolutePath) }
            val bg = bgFile?.let { BitmapFactory.decodeFile(it.absolutePath) }
            return UniversalGameMeta(map["TITLE"], map["TITLE_ID"] ?: map["DISC_ID"], ico, bg, true, "Folder Game ✓")
        }

        // Поиск встроенного PNG (ICON0) и SFO в первых 4 МБ ISO-образа
        if (target.isFile && target.extension.lowercase() == "iso") {
            try {
                RandomAccessFile(target, "r").use { raf ->
                    val probeLen = minOf(raf.length(), 4L * 1024 * 1024).toInt()
                    val buf = ByteArray(probeLen)
                    raf.readFully(buf)

                    var foundTitle: String? = null
                    var foundTid: String? = null
                    // Поиск сигнатуры PSF (0x00 'P' 'S' 'F')
                    for (i in 0 until probeLen - 32 step 4) {
                        if (buf[i] == 0.toByte() && buf[i + 1] == 0x50.toByte() && buf[i + 2] == 0x53.toByte() && buf[i + 3] == 0x46.toByte()) {
                            val slice = buf.copyOfRange(i, minOf(probeLen, i + 8192))
                            val sfo = parseParamSfo(slice)
                            if (sfo["TITLE"] != null) {
                                foundTitle = sfo["TITLE"]
                                foundTid = sfo["TITLE_ID"] ?: sfo["DISC_ID"]
                                break
                            }
                        }
                    }

                    // Поиск встроенного PNG (89 50 4E 47 ... 49 45 4E 44 AE 42 60 82)
                    var ico: Bitmap? = null
                    for (i in 0 until probeLen - 16) {
                        if ((buf[i].toInt() and 0xFF) == 0x89 && buf[i + 1] == 0x50.toByte() &&
                            buf[i + 2] == 0x4E.toByte() && buf[i + 3] == 0x47.toByte()) {
                            for (j in (i + 512) until minOf(probeLen - 8, i + 512_000)) {
                                if (buf[j] == 0x49.toByte() && buf[j + 1] == 0x45.toByte() &&
                                    buf[j + 2] == 0x4E.toByte() && buf[j + 3] == 0x44.toByte()) {
                                    ico = BitmapFactory.decodeByteArray(buf, i, (j + 8) - i)
                                    break
                                }
                            }
                            if (ico != null) break
                        }
                    }

                    if (foundTitle != null || ico != null) {
                        return UniversalGameMeta(foundTitle, foundTid, ico, null, true, "ISO Image ✓")
                    }
                }
            } catch (_: Exception) {}
        }
        return null
    }

    // 3. Nintendo 3DS (.3ds / .cci): извлечение 48x48 RGB565 иконки из SMDH
    private fun extract3dsSmdh(target: File, cacheDir: File): UniversalGameMeta? {
        if (!target.isFile || target.extension.lowercase() !in listOf("3ds", "cci")) return null
        try {
            RandomAccessFile(target, "r").use { raf ->
                val probeLen = minOf(raf.length(), 6L * 1024 * 1024).toInt()
                val buf = ByteArray(probeLen)
                raf.readFully(buf)

                for (i in 0 until probeLen - 0x36C0 step 0x10) {
                    if (buf[i] == 0x53.toByte() && buf[i + 1] == 0x4D.toByte() &&
                        buf[i + 2] == 0x44.toByte() && buf[i + 3] == 0x48.toByte()) { // "SMDH"
                        // Английский заголовок в SMDH начинается со смещения +0x88 (UTF-16LE, 128 байт)
                        val titleBytes = buf.copyOfRange(i + 0x88, i + 0x108)
                        val title = String(titleBytes, Charsets.UTF_16LE).substringBefore('\u0000').trim()
                        // Большая иконка 48x48 RGB565 лежит по смещению +0x24C0 (размер 4608 байт)
                        val bmp = decodeSmdhIcon48(buf, i + 0x24C0)
                        return UniversalGameMeta(title.ifEmpty { null }, null, bmp, null, true, "3DS SMDH ✓")
                    }
                }
            }
        } catch (_: Exception) {}
        return null
    }

    private fun decodeSmdhIcon48(buf: ByteArray, offset: Int): Bitmap {
        val bmp = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
        val tileOrder = intArrayOf(
            0, 1, 8, 9, 2, 3, 10, 11, 16, 17, 24, 25, 18, 19, 26, 27,
            4, 5, 12, 13, 6, 7, 14, 15, 20, 21, 28, 29, 22, 23, 30, 31,
            32, 33, 40, 41, 34, 35, 42, 43, 48, 49, 56, 57, 50, 51, 58, 59,
            36, 37, 44, 45, 38, 39, 46, 47, 52, 53, 60, 61, 54, 55, 62, 63
        )
        var pos = offset
        for (ty in 0 until 6) {
            for (tx in 0 until 6) {
                for (p in 0 until 64) {
                    val lo = buf[pos].toInt() and 0xFF
                    val hi = buf[pos + 1].toInt() and 0xFF
                    pos += 2
                    val rgb565 = (hi shl 8) or lo
                    val r = ((rgb565 shr 11) and 0x1F) * 255 / 31
                    val g = ((rgb565 shr 5) and 0x3F) * 255 / 63
                    val b = (rgb565 and 0x1F) * 255 / 31
                    val idx = tileOrder[p]
                    val px = tx * 8 + (idx % 8)
                    val py = ty * 8 + (idx / 8)
                    bmp.setPixel(px, py, Color.rgb(r, g, b))
                }
            }
        }
        return bmp
    }

    // 4. Nintendo Wii U (.wua / папки с meta/meta.xml)
    private fun extractWiiU(target: File, cacheDir: File): UniversalGameMeta? {
        if (target.isFile && target.extension.equals("wua", ignoreCase = true)) {
            try {
                ZipFile(target).use { zip ->
                    val entries = zip.entries()
                    while (entries.hasMoreElements()) {
                        val e = entries.nextElement()
                        if (e.name.endsWith("meta/meta.xml")) {
                            val xml = zip.getInputStream(e).bufferedReader().readText()
                            val title = Regex("<longname_en[^>]*>([^<]+)</longname_en>").find(xml)?.groupValues?.get(1)?.trim()
                            val tid = Regex("<title_id[^>]*>([0-9A-Fa-f]{16})</title_id>").find(xml)?.groupValues?.get(1)?.uppercase()
                            return UniversalGameMeta(title, tid, null, null, true, "Wii U WUA ✓")
                        }
                    }
                }
            } catch (_: Exception) {}
        }
        return null
    }

    // Парсер бинарного формата Sony PARAM.SFO (общий для PS Vita, PS3 и PSP)
    private fun parseParamSfo(data: ByteArray): Map<String, String> {
        val map = mutableMapOf<String, String>()
        if (data.size < 20) return map
        if (data[0] != 0.toByte() || data[1] != 0x50.toByte() || data[2] != 0x53.toByte() || data[3] != 0x46.toByte()) return map

        val bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val keyTableStart = bb.getInt(8)
        val dataTableStart = bb.getInt(12)
        val entryCount = bb.getInt(16)
        if (entryCount <= 0 || entryCount > 256) return map

        for (i in 0 until entryCount) {
            val base = 20 + i * 16
            if (base + 16 > data.size) break
            val keyOff = bb.getShort(base).toInt() and 0xFFFF
            val fmt = bb.getShort(base + 2).toInt() and 0xFFFF
            val len = bb.getInt(base + 4)
            val dataOff = bb.getInt(base + 12)

            val kPos = keyTableStart + keyOff
            val dPos = dataTableStart + dataOff
            if (kPos >= data.size || dPos + len > data.size) continue

            var kEnd = kPos
            while (kEnd < data.size && data[kEnd] != 0.toByte()) kEnd++
            val keyName = String(data, kPos, kEnd - kPos, Charsets.UTF_8)

            if (fmt == 0x0204 && len > 0) { // UTF-8 String
                val strVal = String(data, dPos, len, Charsets.UTF_8).substringBefore('\u0000').trim()
                map[keyName] = strVal
            }
        }
        return map
    }

    private fun saveMetaCache(
        txt: File, icoFile: File, bgFile: File,
        tid: String?, title: String?, okLic: Boolean, note: String,
        ico: Bitmap?, bg: Bitmap?
    ) {
        try {
            txt.writeText("${tid ?: ""}|${title ?: ""}|${if (okLic) "1" else "0"}|$note")
            ico?.let { FileOutputStream(icoFile).use { out -> it.compress(Bitmap.CompressFormat.PNG, 95, out) } }
            bg?.let { FileOutputStream(bgFile).use { out -> it.compress(Bitmap.CompressFormat.JPEG, 85, out) } }
        } catch (_: Exception) {}
    }
}
