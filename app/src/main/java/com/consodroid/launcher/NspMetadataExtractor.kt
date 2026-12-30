package com.consodroid.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

enum class NspPackageKind { BASE, UPDATE, DLC, UNKNOWN }

data class ExtractedNspMeta(
    val title: String?,
    val titleId: String,
    val baseGroupPrefix: String,
    val kind: NspPackageKind,
    val icon: Bitmap?
)

object NspMetadataExtractor {

    fun inspectAndExtract(nspFile: File, prodKeysFile: File?, cacheDir: File): ExtractedNspMeta? {
        if (prodKeysFile == null || !prodKeysFile.exists()) return null

        val keys = parseKeys(prodKeysFile)
        val headerKey = keys["header_key"] ?: return null
        if (headerKey.size != 32) return null

        val cacheKey = "${nspFile.name}_${nspFile.length()}"
        val cachedIconFile = File(cacheDir, "$cacheKey.jpg")
        val cachedInfoFile = File(cacheDir, "$cacheKey.meta")

        if (cachedInfoFile.exists()) {
            val parts = cachedInfoFile.readText().split("|")
            if (parts.size >= 3) {
                val tid = parts[0]
                val kind = NspPackageKind.valueOf(parts[1])
                val title = parts[2].ifEmpty { null }
                val icon = if (cachedIconFile.exists()) BitmapFactory.decodeFile(cachedIconFile.absolutePath) else null
                return ExtractedNspMeta(title, tid, tid.take(13), kind, icon)
            }
        }

        try {
            RandomAccessFile(nspFile, "r").use { raf ->
                val pfsHdr = ByteArray(16)
                raf.readFully(pfsHdr)
                if (String(pfsHdr, 0, 4, Charsets.US_ASCII) != "PFS0") return null

                val bb = ByteBuffer.wrap(pfsHdr).order(ByteOrder.LITTLE_ENDIAN)
                val fileCount = bb.getInt(4)
                val strTableSize = bb.getInt(8)
                if (fileCount <= 0 || fileCount > 512) return null

                val entriesBytes = ByteArray(fileCount * 24)
                raf.readFully(entriesBytes)
                val strTable = ByteArray(strTableSize)
                raf.readFully(strTable)
                val dataStart = 16L + entriesBytes.size + strTableSize

                val eb = ByteBuffer.wrap(entriesBytes).order(ByteOrder.LITTLE_ENDIAN)

                var detectedTid: String? = null
                var detectedKind = NspPackageKind.UNKNOWN
                var extractedTitle: String? = null
                var extractedIcon: Bitmap? = null

                for (i in 0 until fileCount) {
                    val base = i * 24
                    val relOffset = eb.getLong(base)
                    val size = eb.getLong(base + 8)
                    val strOff = eb.getInt(base + 16)
                    val name = readCString(strTable, strOff)

                    if (!name.endsWith(".nca", ignoreCase = true) || size < 0xC00) continue

                    val absOffset = dataStart + relOffset
                    val hdrEnc = ByteArray(0xC00)
                    raf.seek(absOffset)
                    raf.readFully(hdrEnc)

                    val hdr = decryptNcaXts(headerKey, hdrEnc)
                    val magic = String(hdr, 0x200, 4, Charsets.US_ASCII)
                    if (magic != "NCA3" && magic != "NCA2") continue

                    val contentType = hdr[0x205].toInt() and 0xFF
                    val tidVal = ByteBuffer.wrap(hdr, 0x210, 8).order(ByteOrder.LITTLE_ENDIAN).long
                    val tidHex = String.format("%016X", tidVal)

                    if (detectedTid == null) {
                        detectedTid = tidHex
                        detectedKind = classifyTitleId(tidHex, contentType)
                    }

                    if (contentType == 2 && size <= 15_000_000L) {
                        val keyGenOld = hdr[0x206].toInt() and 0xFF
                        val keyAreaIdx = hdr[0x207].toInt() and 0xFF
                        val keyGenNew = hdr[0x220].toInt() and 0xFF
                        val keyGen = maxOf(keyGenOld, keyGenNew)
                        val rev = if (keyGen > 0) keyGen - 1 else 0

                        val typeName = when (keyAreaIdx) {
                            0 -> "application"; 1 -> "ocean"; else -> "system"
                        }
                        val kakName = String.format("key_area_key_%s_%02x", typeName, rev)
                        val kak = keys[kakName] ?: continue

                        val encKeyArea = hdr.copyOfRange(0x320, 0x330)
                        val sectionKey = aesEcbDecrypt(kak, encKeyArea)

                        val secStartBlocks = ByteBuffer.wrap(hdr, 0x240, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                        val secEndBlocks = ByteBuffer.wrap(hdr, 0x244, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                        val secOffset = secStartBlocks * 0x200L
                        val secSize = (secEndBlocks - secStartBlocks) * 0x200L
                        if (secSize <= 0 || secSize > 12_000_000L) continue

                        val encType = hdr[0x404].toInt() and 0xFF
                        val ctrLow = ByteBuffer.wrap(hdr, 0x540, 8).order(ByteOrder.LITTLE_ENDIAN).long

                        val romfsData = ByteArray(secSize.toInt())
                        raf.seek(absOffset + secOffset)
                        raf.readFully(romfsData)

                        if (encType == 3) {
                            val iv = ByteArray(16)
                            for (b in 0 until 8) iv[7 - b] = ((ctrLow ushr (b * 8)) and 0xFFL).toByte()
                            decryptNcaCtr(sectionKey, iv, romfsData, secOffset)
                        }

                        val pair = parseControlRomFs(romfsData)
                        if (pair.first != null) extractedTitle = pair.first
                        if (pair.second != null) extractedIcon = pair.second
                    }
                }

                if (detectedTid != null) {
                    cachedInfoFile.writeText("$detectedTid|${detectedKind.name}|${extractedTitle ?: ""}")
                    extractedIcon?.let { bmp ->
                        FileOutputStream(cachedIconFile).use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 90, out) }
                    }
                    return ExtractedNspMeta(extractedTitle, detectedTid, detectedTid.take(13), detectedKind, extractedIcon)
                }
            }
        } catch (_: Exception) {}
        return null
    }
    private fun classifyTitleId(tidHex: String, contentType: Int): NspPackageKind {
        if (contentType == 4) return NspPackageKind.DLC
        if (tidHex.endsWith("000")) return NspPackageKind.BASE
        if (tidHex.endsWith("800")) return NspPackageKind.UPDATE
        return NspPackageKind.DLC
    }

    private fun parseControlRomFs(romfs: ByteArray): Pair<String?, Bitmap?> {
        var gameTitle: String? = null
        var iconBmp: Bitmap? = null

        val langPriority = listOf(14, 0, 1)
        for (offset in 0..(romfs.size - 0x4000) step 0x10) {
            val verByte = romfs[offset + 0x3060].toInt() and 0xFF
            if (verByte in 0x30..0x39) {
                for (lang in langPriority) {
                    val titleOff = offset + lang * 0x300
                    val candidate = readCString(romfs, titleOff, 0x200).trim()
                    if (candidate.length >= 2 && candidate.none { it.code < 0x20 }) {
                        gameTitle = candidate
                        break
                    }
                }
                if (gameTitle != null) break
            }
        }

        var jpegStart = -1
        for (i in 0 until romfs.size - 3) {
            if ((romfs[i].toInt() and 0xFF) == 0xFF &&
                (romfs[i + 1].toInt() and 0xFF) == 0xD8 &&
                (romfs[i + 2].toInt() and 0xFF) == 0xFF) {
                jpegStart = i; break
            }
        }

        if (jpegStart >= 0) {
            var jpegEnd = -1
            for (j in (jpegStart + 1024) until romfs.size - 1) {
                if ((romfs[j].toInt() and 0xFF) == 0xFF && (romfs[j + 1].toInt() and 0xFF) == 0xD9) {
                    jpegEnd = j + 2; break
                }
            }
            if (jpegEnd > jpegStart) {
                iconBmp = BitmapFactory.decodeByteArray(romfs, jpegStart, jpegEnd - jpegStart)
            }
        }
        return Pair(gameTitle, iconBmp)
    }

    private fun parseKeys(file: File): Map<String, ByteArray> {
        val map = mutableMapOf<String, ByteArray>()
        file.forEachLine { raw ->
            val line = raw.substringBefore('#').trim()
            val eq = line.indexOf('=')
            if (eq > 0) {
                val k = line.substring(0, eq).trim().lowercase()
                val v = line.substring(eq + 1).trim()
                if (v.length == 32 || v.length == 64) map[k] = hexToBytes(v)
            }
        }
        return map
    }

    private fun hexToBytes(hex: String): ByteArray {
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) out[i] = hex.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        return out
    }

    private fun readCString(buf: ByteArray, offset: Int, maxLen: Int = 256): String {
        if (offset < 0 || offset >= buf.size) return ""
        var end = offset
        val limit = minOf(buf.size, offset + maxLen)
        while (end < limit && buf[end] != 0.toByte()) end++
        return String(buf, offset, end - offset, Charsets.UTF_8)
    }

    private fun aesEcbDecrypt(key: ByteArray, data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/ECB/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"))
        return cipher.doFinal(data)
    }

    private fun decryptNcaXts(headerKey: ByteArray, enc: ByteArray): ByteArray {
        val dataCipher = Cipher.getInstance("AES/ECB/NoPadding").apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(headerKey.copyOfRange(0, 16), "AES"))
        }
        val tweakCipher = Cipher.getInstance("AES/ECB/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(headerKey.copyOfRange(16, 32), "AES"))
        }

        val out = ByteArray(enc.size)
        val sectorSize = 0x200
        val sectors = enc.size / sectorSize

        for (s in 0 until sectors) {
            val tweakIn = ByteArray(16)
            for (i in 0 until 8) tweakIn[15 - i] = ((s.toLong() ushr (i * 8)) and 0xFFL).toByte()
            val tweak = tweakCipher.doFinal(tweakIn)

            for (b in 0 until sectorSize step 16) {
                val off = s * sectorSize + b
                val tmp = ByteArray(16)
                for (i in 0 until 16) tmp[i] = (enc[off + i].toInt() xor tweak[i].toInt()).toByte()
                val dec = dataCipher.doFinal(tmp)
                for (i in 0 until 16) out[off + i] = (dec[i].toInt() xor tweak[i].toInt()).toByte()

                var carry = 0
                for (i in 0 until 16) {
                    val nextCarry = (tweak[i].toInt() ushr 7) and 1
                    tweak[i] = (((tweak[i].toInt() and 0xFF) shl 1) or carry).toByte()
                    carry = nextCarry
                }
                if (carry != 0) tweak[0] = (tweak[0].toInt() xor 0x87).toByte()
            }
        }
        return out
    }

    private fun decryptNcaCtr(key: ByteArray, iv: ByteArray, data: ByteArray, fileOffset: Long) {
        val cipher = Cipher.getInstance("AES/ECB/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"))
        }
        val blockIndex = fileOffset / 16L
        var byteInBlock = (fileOffset % 16L).toInt()
        val ctr = iv.copyOf()

        var low = 0L
        for (i in 0 until 8) low = (low shl 8) or (ctr[8 + i].toLong() and 0xFFL)
        low += blockIndex
        for (i in 0 until 8) ctr[15 - i] = ((low ushr (i * 8)) and 0xFFL).toByte()

        var processed = 0
        while (processed < data.size) {
            val ks = cipher.doFinal(ctr)
            var i = byteInBlock
            while (i < 16 && processed < data.size) {
                data[processed] = (data[processed].toInt() xor ks[i].toInt()).toByte()
                i++; processed++
            }
            byteInBlock = 0
            for (k in 15 downTo 0) {
                val v = (ctr[k].toInt() and 0xFF) + 1
                ctr[k] = v.toByte()
                if ((v and 0xFF) != 0) break
            }
        }
    }
}
