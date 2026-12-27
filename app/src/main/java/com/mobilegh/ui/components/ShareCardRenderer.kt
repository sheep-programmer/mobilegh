package com.mobilegh.ui.components

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.FileProvider
import com.mobilegh.R
import com.mobilegh.ui.theme.langColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.mobilegh.data.Repo
import com.mobilegh.i18n.tr
import java.io.File

/**
 * Renders crisp, shareable PNG cards for code snippets and repository summaries
 * and exports them via FileProvider ACTION_SEND.
 */
object ShareCardRenderer {
    private data class Palette(
        val outerBg: Int,
        val cardBg: Int,
        val headerBg: Int,
        val border: Int,
        val fg: Int,
        val fgMuted: Int,
        val accent: Int,
        val lineNo: Int,
        val badgeBg: Int,
    )

    private fun palette(dark: Boolean) = if (dark) {
        Palette(
            outerBg = 0xFF0B1020.toInt(),
            cardBg = 0xFF111827.toInt(),
            headerBg = 0xFF1F2937.toInt(),
            border = 0xFF374151.toInt(),
            fg = 0xFFF3F4F6.toInt(),
            fgMuted = 0xFF9CA3AF.toInt(),
            accent = 0xFF60A5FA.toInt(),
            lineNo = 0xFF6B7280.toInt(),
            badgeBg = 0xFF1E293B.toInt(),
        )
    } else {
        Palette(
            outerBg = 0xFFEFF4FA.toInt(),
            cardBg = 0xFFFFFFFF.toInt(),
            headerBg = 0xFFF6F8FA.toInt(),
            border = 0xFFD0D7DE.toInt(),
            fg = 0xFF1F2328.toInt(),
            fgMuted = 0xFF656D76.toInt(),
            accent = 0xFF0969DA.toInt(),
            lineNo = 0xFF8C959F.toInt(),
            badgeBg = 0xFFF3F4F6.toInt(),
        )
    }

    fun renderCodeCard(
        owner: String,
        name: String,
        path: String,
        lines: List<String>,
        startLine: Int,
        dark: Boolean,
        codeTypeface: Typeface = Typeface.MONOSPACE,
    ): Bitmap {
        val p = palette(dark)
        val width = 1080
        val outerPad = 48f
        val innerPad = 36f
        val headerH = 92f
        val footerH = 68f
        val lineH = 38f
        val shown = lines.take(28)
        val bodyH = (shown.size.coerceAtLeast(1) * lineH) + innerPad * 2
        val cardW = width - outerPad * 2
        val cardH = headerH + bodyH + footerH
        val height = (cardH + outerPad * 2).toInt().coerceAtLeast(360)

        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(p.outerBg)

        val cardRect = RectF(outerPad, outerPad, width - outerPad, outerPad + cardH)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = p.cardBg }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = p.border
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        canvas.drawRoundRect(cardRect, 24f, 24f, fill)
        canvas.drawRoundRect(cardRect, 24f, 24f, stroke)

        val headerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = p.headerBg }
        canvas.save()
        canvas.clipPath(android.graphics.Path().apply { addRoundRect(cardRect, 24f, 24f, android.graphics.Path.Direction.CW) })
        canvas.drawRect(outerPad, outerPad, width - outerPad, outerPad + headerH, headerPaint)
        canvas.restore()

        val dotY = outerPad + headerH / 2f
        listOf(0xFFFF5F56.toInt(), 0xFFFFBD2E.toInt(), 0xFF27C93F.toInt()).forEachIndexed { idx, c ->
            canvas.drawCircle(outerPad + 36f + idx * 28f, dotY, 9f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c })
        }

        val endLine = startLine + shown.size - 1
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = p.fg
            textSize = 26f
            typeface = Typeface.create(codeTypeface, Typeface.BOLD)
        }
        val titleText = "$owner/$name/$path (L$startLine-$endLine)"
        val maxTitleW = cardW - 160f
        val clippedTitle = android.text.TextUtils.ellipsize(titleText, titlePaint, maxTitleW, android.text.TextUtils.TruncateAt.MIDDLE).toString()
        canvas.drawText(clippedTitle, outerPad + 132f, dotY + 9f, titlePaint)

        val numPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = p.lineNo
            textSize = 24f
            typeface = codeTypeface
            textAlign = Paint.Align.RIGHT
        }
        val codePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = p.fg
            textSize = 24f
            typeface = codeTypeface
        }
        val numColX = outerPad + innerPad + 54f
        val codeX = numColX + 24f
        val maxCodeW = width - outerPad - innerPad - codeX
        var y = outerPad + headerH + innerPad + 24f
        shown.forEachIndexed { idx, raw ->
            canvas.drawText("${startLine + idx}", numColX, y, numPaint)
            val expanded = raw.replace("\t", "    ")
            val lineText = android.text.TextUtils.ellipsize(expanded, codePaint, maxCodeW, android.text.TextUtils.TruncateAt.END).toString()
            canvas.drawText(lineText, codeX, y, codePaint)
            y += lineH
        }

        val dividerPaint = Paint().apply { color = p.border; strokeWidth = 1.5f }
        val footerTop = outerPad + headerH + bodyH
        canvas.drawLine(outerPad, footerTop, width - outerPad, footerTop, dividerPaint)
        val footerPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = p.fgMuted
            textSize = 22f
        }
        canvas.drawText("github.com/$owner/$name  MobileGH", outerPad + innerPad, footerTop + 42f, footerPaint)
        return bmp
    }

    internal fun repoStats(repo: Repo): List<Pair<Int?, String>> {
        val format = java.text.NumberFormat.getIntegerInstance(java.util.Locale.US)
        return buildList {
            add(R.drawable.oc_star to "${format.format(repo.stargazersCount)} Star")
            add(R.drawable.oc_repo_forked to "${format.format(repo.forksCount)} Fork")
            repo.language?.takeIf { it.isNotBlank() }?.let { add(null to it) }
            repo.license?.let { license ->
                val spdx = license.spdxId?.takeUnless { it.isBlank() || it == "NOASSERTION" }
                val label = spdx ?: license.name.takeUnless { it.isBlank() || it == "Other" }
                if (label != null) add(R.drawable.oc_law to label)
            }
        }
    }

    /** 输出完整项目名和链接。长名称换行，统计项按实际文字宽度排版。 */
    fun renderRepoCard(ctx: Context, repo: Repo, dark: Boolean, avatar: Bitmap?): Bitmap {
        val p = palette(dark)
        val width = 1080
        val left = 84f
        val right = width - left
        val textWidth = (right - left).toInt()
        val owner = repo.owner.login.ifBlank { repo.fullName.substringBefore('/') }
        val name = repo.name.ifBlank { repo.fullName.substringAfter('/') }
        val link = "github.com/$owner/$name"
        fun paint(size: Float, ink: Int, bold: Boolean = false) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ink
            textSize = size
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }
        fun layout(value: String, style: TextPaint, maxWidth: Int, lines: Int = Int.MAX_VALUE) =
            StaticLayout.Builder.obtain(value, 0, value.length, style, maxWidth)
                .setIncludePad(false)
                .apply { if (lines < Int.MAX_VALUE) setMaxLines(lines).setEllipsize(android.text.TextUtils.TruncateAt.END) }
                .build()

        // 先在项目名已有的分隔符处换行，不截掉路径的后半段。
        fun identifier(value: String, style: TextPaint, available: Int): StaticLayout {
            val lines = mutableListOf<String>()
            var start = 0
            while (start < value.length) {
                var end = start + 1
                while (end < value.length && style.measureText(value, start, end + 1) <= available) end++
                if (end < value.length) {
                    val split = value.lastIndexOfAny(charArrayOf('-', '_', '.', '/'), end - 1)
                    if (split >= start + (end - start) / 2) end = split + 1
                }
                lines.add(value.substring(start, end))
                start = end
            }
            return layout(lines.joinToString("\n"), style, available)
        }

        val avatarSize = 126f
        val textX = left + avatarSize + 32f
        val flags = listOfNotNull(
            when {
                repo.isPrivate -> tr("私有")
                repo.visibility == "internal" -> tr("内部")
                else -> tr("公开")
            },
            tr("已归档").takeIf { repo.archived },
        ).joinToString(" · ")
        val flagPaint = paint(23f, p.fgMuted, true)
        val flagW = flagPaint.measureText(flags) + 36f
        val ownerLayout = layout("@$owner", paint(31f, p.fgMuted), (right - textX - flagW - 18).toInt())
        val titleStyle = paint(52f, p.fg, true)
        val nameWidth = (right - textX).toInt()
        if (titleStyle.measureText(name) > nameWidth) {
            titleStyle.textSize = (52f * nameWidth / titleStyle.measureText(name)).coerceAtLeast(38f)
        }
        val nameLayout = identifier(name, titleStyle, nameWidth)
        val headerHeight = maxOf(avatarSize, ownerLayout.height + 8f + nameLayout.height)
        val description = repo.description?.trim()?.takeIf(String::isNotEmpty)?.let {
            layout(it, paint(32f, p.fg), textWidth, 5)
        }
        val stats = repoStats(repo)
        val labelPaint = paint(28f, p.fg, true)
        val available = textWidth - stats.size * 44f - (stats.size - 1) * 44f
        val total = stats.sumOf { labelPaint.measureText(it.second).toDouble() }.toFloat()
        if (total > available) labelPaint.textSize = (28f * (available - stats.size) / total).coerceAtLeast(24f)
        val labels = stats.map { (icon, value) ->
            val maxWidth = textWidth - 44
            val w = kotlin.math.ceil(labelPaint.measureText(value)).toInt().coerceIn(1, maxWidth)
            icon to layout(value, labelPaint, w)
        }
        val descriptionY = left + headerHeight + 34f
        val statsY = descriptionY + (description?.let { it.height + 40f } ?: 8f)
        val brand = paint(26f, p.accent, true)
        val brandX = right - brand.measureText("MobileGH")
        val address = identifier(link, paint(25f, p.fgMuted), (brandX - left - 76f).toInt())
        fun placeStats(draw: ((Int?, StaticLayout, Float, Float) -> Unit)?): Float {
            var x = left
            var y = statsY
            var rowHeight = 0f
            for ((icon, text) in labels) {
                val itemWidth = text.width + 44f
                if (x > left && x + itemWidth > right) {
                    y += rowHeight + 20f
                    x = left
                    rowHeight = 0f
                }
                draw?.invoke(icon, text, x, y)
                rowHeight = maxOf(rowHeight, text.height.toFloat(), 32f)
                x += itemWidth + 44f
            }
            return y + rowHeight
        }
        val dividerY = placeStats(null) + 40f
        val footerY = dividerY + 30f
        val height = (footerY + maxOf(32, address.height) + 70f).toInt()
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        fun drawText(text: StaticLayout, x: Float, y: Float) {
            canvas.save()
            canvas.translate(x, y)
            text.draw(canvas)
            canvas.restore()
        }
        fun icon(res: Int, x: Float, y: Float, tint: Int) {
            ctx.getDrawable(res)?.mutate()?.apply {
                setTint(tint)
                setBounds(x.toInt(), y.toInt(), x.toInt() + 32, y.toInt() + 32)
                draw(canvas)
            }
        }
        canvas.drawColor(p.outerBg)
        val card = RectF(32f, 32f, width - 32f, height - 32f)
        val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = p.border; style = Paint.Style.STROKE; strokeWidth = 2f }
        canvas.drawRoundRect(card, 34f, 34f, paint(1f, p.cardBg))
        canvas.drawRoundRect(card, 34f, 34f, edge)
        val face = RectF(left, left, left + avatarSize, left + avatarSize)
        val radius = if (repo.owner.type == "Organization") 26f else avatarSize / 2
        val avatarPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (avatar != null) {
            val scale = avatarSize / minOf(avatar.width, avatar.height)
            val transform = android.graphics.Matrix().apply {
                setScale(scale, scale)
                postTranslate(face.centerX() - avatar.width * scale / 2, face.centerY() - avatar.height * scale / 2)
            }
            avatarPaint.shader = android.graphics.BitmapShader(avatar, android.graphics.Shader.TileMode.CLAMP,
                android.graphics.Shader.TileMode.CLAMP).apply { setLocalMatrix(transform) }
        } else {
            avatarPaint.color = p.badgeBg
        }
        canvas.drawRoundRect(face, radius, radius, avatarPaint)
        if (avatar == null) {
            val initial = paint(58f, p.accent, true).apply { textAlign = Paint.Align.CENTER }
            canvas.drawText(owner.take(1).uppercase(), face.centerX(), face.centerY() - (initial.ascent() + initial.descent()) / 2, initial)
        }
        canvas.drawRoundRect(face, radius, radius, edge)
        val ownerY = left + (headerHeight - ownerLayout.height - nameLayout.height - 8f) / 2
        drawText(ownerLayout, textX, ownerY)
        drawText(nameLayout, textX, ownerY + ownerLayout.height + 8)
        val badge = RectF(right - flagW, ownerY - 3f, right, ownerY + 39f)
        canvas.drawRoundRect(badge, 21f, 21f, paint(1f, p.badgeBg))
        canvas.drawText(flags, badge.left + 18f, badge.centerY() - (flagPaint.ascent() + flagPaint.descent()) / 2, flagPaint)
        description?.let { drawText(it, left, descriptionY) }
        placeStats { res, label, x, y ->
            if (res == null) {
                canvas.drawCircle(x + 16f, y + 16f, 12f, paint(1f, langColor(repo.language).toArgb()))
            } else icon(res, x, y, p.fgMuted)
            drawText(label, x + 44f, y)
        }
        canvas.drawLine(left, dividerY, right, dividerY, edge)
        icon(R.drawable.oc_mark_github, left, footerY, p.fg)
        drawText(address, left + 46f, footerY)
        canvas.drawText("MobileGH", brandX, footerY + address.getLineBaseline(0), brand)
        return bmp
    }

    /** 独立缓存文件，避免同一仓库的下一次分享覆盖已经交给分享面板的卡片。 */
    internal suspend fun prepareRepoShare(ctx: Context, repo: Repo, dark: Boolean, avatar: Bitmap?) =
        withContext(Dispatchers.IO) {
            val dir = File(ctx.cacheDir, "share_cards").apply { mkdirs() }
            val cutoff = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
            dir.listFiles()?.filter { it.name.startsWith("repo-") && it.lastModified() < cutoff }?.forEach { it.delete() }
            val file = File.createTempFile("repo-", ".png", dir)
            try {
                val bitmap = renderRepoCard(ctx, repo, dark, avatar)
                try {
                    file.outputStream().buffered().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                } finally {
                    bitmap.recycle()
                }
                FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
            } catch (e: Exception) {
                file.delete()
                throw e
            }
        }

    fun shareBitmap(ctx: Context, bitmap: Bitmap, fileName: String, chooserTitle: String) {
        val dir = File(ctx.cacheDir, "share_cards").apply { mkdirs() }
        val file = File(dir, "$fileName.png")
        file.outputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        shareUri(ctx, uri, chooserTitle)
    }

    internal fun shareUri(ctx: Context, uri: android.net.Uri, chooserTitle: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        ctx.startActivity(Intent.createChooser(intent, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
