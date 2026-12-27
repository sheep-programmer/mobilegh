package com.mobilegh.ui.theme

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import com.mobilegh.i18n.tr
import java.io.File
import java.io.InputStream
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class FontSlot(val fileName: String) { Interface("interface"), Code("code") }

internal class ReaderFont(val typeface: Typeface, val name: String) {
    val family = FontFamily(typeface)
    val style = TextStyle(fontFamily = family, fontSize = 12.5.sp, lineHeight = 19.sp)
}

/** Only files picked by the user are copied. Neither the document URI nor a storage grant is retained. */
internal class ReaderFonts(private val folder: File) {
    private val lock = Mutex()
    var interfaceFont by mutableStateOf<ReaderFont?>(null)
        private set
    var codeFont by mutableStateOf<ReaderFont?>(null)
        private set

    operator fun get(slot: FontSlot) = if (slot == FontSlot.Code) codeFont else interfaceFont

    private fun update(slot: FontSlot, font: ReaderFont?) {
        if (slot == FontSlot.Code) codeFont = font else interfaceFont = font
    }

    private fun load(file: File, slot: FontSlot): Typeface {
        val signature = file.inputStream().use { java.io.DataInputStream(it).readInt() }
        require(signature == 0x00010000 || signature == 0x4F54544F || signature == 0x74727565) {
            tr("无法读取这个字体，请选择 TTF 或 OTF 文件。")
        }
        val face = Typeface.Builder(file).build() ?: error(tr("无法读取这个字体，请选择 TTF 或 OTF 文件。"))
        val paint = Paint().apply { typeface = face; textSize = 64f }
        if (slot == FontSlot.Code) {
            val width = paint.measureText("0")
            require(width > 0 && "iWm. 19{}".all { abs(paint.measureText(it.toString()) - width) < 0.1f }) {
                tr("这款字体的字符宽度不一致，请为代码选择等宽字体。")
            }
        }
        return face
    }

    private fun directory(slot: FontSlot) = File(folder, slot.fileName)

    suspend fun restore() = withContext(Dispatchers.IO) {
        lock.withLock {
            for (slot in FontSlot.entries) {
                val saved = directory(slot).listFiles()?.filter { it.extension == "font" }?.maxByOrNull { it.lastModified() }
                update(slot, saved?.let { runCatching { ReaderFont(load(it, slot), it.nameWithoutExtension) }.getOrNull() })
            }
        }
    }

    suspend fun install(slot: FontSlot, name: String, open: () -> InputStream?) = withContext(Dispatchers.IO) {
        lock.withLock {
            val dir = directory(slot).apply { mkdirs() }
            val temp = File.createTempFile("pick-", ".tmp", dir)
            try {
                val input = open() ?: error(tr("无法读取所选文件"))
                input.use {
                    temp.outputStream().use { dest ->
                        val buffer = ByteArray(32 * 1024)
                        var total = 0
                        while (true) {
                            val count = it.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= 32 * 1024 * 1024) { tr("请选择不超过 32 MB 的字体文件。") }
                            dest.write(buffer, 0, count)
                        }
                    }
                }
                val font = load(temp, slot)
                val label = name.substringBeforeLast('.').filter { it.isLetterOrDigit() || it in " -_." }
                    .take(50).trim(' ','.').ifBlank { "Custom" }
                val target = File(dir, "$label.font")
                check(temp.renameTo(target)) { tr("无法保存字体，请检查可用空间。") }
                dir.listFiles()?.filter { it != target && it.extension == "font" }?.forEach { it.delete() }
                update(slot, ReaderFont(font, label))
            } finally {
                temp.delete()
            }
        }
    }

    suspend fun reset(slot: FontSlot) = withContext(Dispatchers.IO) {
        lock.withLock {
            check(directory(slot).deleteRecursively()) { tr("无法恢复默认字体，请重试。") }
            update(slot, null)
        }
    }
}

internal object AppFonts {
    var current by mutableStateOf<ReaderFonts?>(null)
        private set

    fun init(folder: File) = ReaderFonts(folder).also { current = it }
}
