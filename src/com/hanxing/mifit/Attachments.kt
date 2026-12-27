package com.hanxing.mifit

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * 聊天附件端侧解析：
 * - 图片：压缩成 JPEG data URL，交给支持视觉的模型；
 * - PDF：用系统 PdfRenderer 把前几页渲染成图片（不依赖第三方库）；
 * - 文本/代码/CSV：直接读文本；
 * - .docx / .xlsx：本质是 zip+XML，端侧抽取文字与表格；
 * - 旧版 .doc/.xls/.ppt 等二进制 Office 格式不支持，明确提示。
 *
 * 所有方法都应在工作线程调用（含 IO 与解码）。
 */
object Attachments {

    const val MAX_DOC_CHARS = 60_000
    private const val MAX_IMAGE_EDGE = 1280
    private const val JPEG_QUALITY = 78
    private const val MAX_PDF_PAGES = 3
    private const val PDF_RENDER_WIDTH = 1100

    data class Parsed(
        val kind: String,            // image / doc / unsupported
        val text: String? = null,
        val imageUrls: List<String> = emptyList(),
        val message: String? = null  // 附加说明（如仅解析前 N 页 / 不支持原因）
    )

    fun displayName(ctx: Context, uri: Uri): String {
        var name: String? = null
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c ->
                    if (c.moveToFirst()) name = c.getString(0)
                }
        } catch (_: Throwable) {
        }
        if (name.isNullOrBlank()) name = uri.lastPathSegment ?: "附件"
        return name!!.substringAfterLast('/')
    }

    fun displaySize(ctx: Context, uri: Uri): Long {
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)
                ?.use { c -> if (c.moveToFirst() && !c.isNull(0)) return c.getLong(0) }
        } catch (_: Throwable) {
        }
        return -1L
    }

    fun isImageName(name: String, mime: String?): Boolean {        val n = name.lowercase()
        return mime?.startsWith("image/") == true ||
            n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") ||
            n.endsWith(".webp") || n.endsWith(".gif") || n.endsWith(".bmp")
    }

    fun parse(ctx: Context, uri: Uri, name: String): Parsed {
        val lower = name.lowercase()
        val mime = try { ctx.contentResolver.getType(uri) } catch (_: Throwable) { null }

        return when {
            lower.endsWith(".docx") -> Parsed("doc", text = clip(extractDocx(ctx, uri)))
            lower.endsWith(".xlsx") -> Parsed("doc", text = clip(extractXlsx(ctx, uri)))
            lower.endsWith(".pdf") -> parsePdf(ctx, uri)
            isImageName(name, mime) -> Parsed("image", imageUrls = listOf(compressImage(ctx, uri)))
            isTextName(lower, mime) -> Parsed("doc", text = clip(readAllText(ctx, uri)))
            lower.endsWith(".doc") || lower.endsWith(".xls") || lower.endsWith(".ppt") ->
                Parsed("unsupported", message = "旧版 Office 二进制格式（.$lower）暂不支持，请另存为 .docx/.xlsx 或导出 PDF 后再发。")
            else -> Parsed(
                "unsupported",
                message = "暂不支持解析「$name」，目前支持图片、PDF、TXT/MD/JSON/CSV/代码、Word(.docx)、Excel(.xlsx)。"
            )
        }
    }

    private fun isTextName(lower: String, mime: String?): Boolean {
        if (mime != null && (mime.startsWith("text/") || mime.contains("json") ||
                mime.contains("xml") || mime.contains("csv"))
        ) return true
        return lower.endsWith(".txt") || lower.endsWith(".md") || lower.endsWith(".json") ||
            lower.endsWith(".csv") || lower.endsWith(".log") || lower.endsWith(".xml") ||
            lower.endsWith(".yaml") || lower.endsWith(".yml") || lower.endsWith(".properties") ||
            lower.endsWith(".ini") || lower.endsWith(".java") || lower.endsWith(".kt") ||
            lower.endsWith(".kts") || lower.endsWith(".py") || lower.endsWith(".js") ||
            lower.endsWith(".ts") || lower.endsWith(".html") || lower.endsWith(".css") ||
            lower.endsWith(".c") || lower.endsWith(".cpp") || lower.endsWith(".h") ||
            lower.endsWith(".go") || lower.endsWith(".rs") || lower.endsWith(".sh") ||
            lower.endsWith(".sql")
    }

    private fun clip(s: String?): String {
        if (s == null) return ""
        val t = s.trim()
        return if (t.length > MAX_DOC_CHARS) {
            t.substring(0, MAX_DOC_CHARS) + "\n……（内容过长，已截断到前 " + MAX_DOC_CHARS + " 字符）"
        } else t
    }

    // ---------------- 图片 ----------------

    private fun compressImage(ctx: Context, uri: Uri): String {
        val cr = ctx.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        val maxEdge = maxOf(bounds.outWidth, bounds.outHeight)
        while (maxEdge / sample > MAX_IMAGE_EDGE * 2) sample *= 2

        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bmp = cr.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: throw IllegalStateException("图片解码失败")

        val w = bmp.width; val h = bmp.height
        val edge = maxOf(w, h)
        if (edge > MAX_IMAGE_EDGE) {
            val scale = MAX_IMAGE_EDGE.toFloat() / edge
            val scaled = Bitmap.createScaledBitmap(
                bmp, (w * scale).toInt().coerceAtLeast(1), (h * scale).toInt().coerceAtLeast(1), true
            )
            if (scaled !== bmp) bmp.recycle()
            bmp = scaled
        }
        val bos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, bos)
        bmp.recycle()
        val b64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)
        return "data:image/jpeg;base64,$b64"
    }

    /** 仅用于气泡/附件条的小缩略图，失败返回 null。 */
    fun thumbnail(ctx: Context, uri: Uri): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
            var sample = 1
            val maxEdge = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            while (maxEdge / sample > 260) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = ctx.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null
            val edge = maxOf(bmp.width, bmp.height)
            if (edge <= 260) return bmp
            val scale = 260f / edge
            val s = Bitmap.createScaledBitmap(
                bmp,
                (bmp.width * scale).toInt().coerceAtLeast(1),
                (bmp.height * scale).toInt().coerceAtLeast(1),
                true
            )
            if (s !== bmp) bmp.recycle()
            s
        } catch (_: Throwable) {
            null
        }
    }

    // ---------------- 文本 ----------------

    private fun readAllText(ctx: Context, uri: Uri): String {
        // 文本类限制读取字节，避免超大文件一次性入内存。
        val maxBytes = (MAX_DOC_CHARS * 3).toLong()
        ctx.contentResolver.openInputStream(uri).use { input ->
            if (input == null) throw IllegalStateException("无法读取文件")
            val bos = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0L
            while (true) {
                val r = input.read(buf)
                if (r <= 0) break
                total += r
                if (total > maxBytes) {
                    bos.write(buf, 0, (r - (total - maxBytes)).toInt().coerceAtLeast(0))
                    break
                }
                bos.write(buf, 0, r)
            }
            return String(bos.toByteArray(), Charsets.UTF_8)
        }
    }

    // ---------------- DOCX ----------------

    private fun extractDocx(ctx: Context, uri: Uri): String {
        val xml = readZipEntry(ctx, uri) { name -> name == "word/document.xml" }
            ?: throw IllegalStateException("不是有效的 .docx（缺少 word/document.xml）")
        var s = xml
        s = s.replace(Regex("</w:p>", RegexOption.IGNORE_CASE), "\n")
        s = s.replace(Regex("<w:tab[^>]*/>", RegexOption.IGNORE_CASE), "\t")
        s = s.replace(Regex("<w:br[^>]*/>", RegexOption.IGNORE_CASE), "\n")
        s = s.replace(Regex("<[^>]+>"), "")
        s = unescapeXml(s)
        return s.replace(Regex("\n{3,}"), "\n\n").trim()
    }

    // ---------------- XLSX ----------------

    private fun extractXlsx(ctx: Context, uri: Uri): String {
        val sharedXml = readZipEntry(ctx, uri) { it == "xl/sharedStrings.xml" }
        val shared = ArrayList<String>()
        if (sharedXml != null) {
            val siRe = Regex("<si[^>]*>(.*?)</si>", RegexOption.DOT_MATCHES_ALL)
            val tRe = Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL)
            for (si in siRe.findAll(sharedXml)) {
                val sb = StringBuilder()
                for (t in tRe.findAll(si.groupValues[1])) sb.append(unescapeXml(t.groupValues[1]))
                shared.add(sb.toString())
            }
        }

        val sheetNames = ArrayList<String>()
        val sheetTexts = ArrayList<String>()
        readZipEntries(ctx, uri) { name, bytes ->
            if (Regex("xl/worksheets/sheet\\d+\\.xml").matches(name)) {
                sheetNames.add(name)
                sheetTexts.add(parseSheet(String(bytes, Charsets.UTF_8), shared))
            }
        }
        if (sheetTexts.isEmpty()) throw IllegalStateException("不是有效的 .xlsx（没有工作表）")

        val out = StringBuilder()
        for (i in sheetTexts.indices) {
            out.append("【工作表 ").append(i + 1).append("】\n")
            out.append(sheetTexts[i]).append("\n\n")
        }
        return out.toString().trim()
    }

    private fun parseSheet(xml: String, shared: List<String>): String {
        val rowRe = Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL)
        val cRe = Regex("<c\\b[^>]*?(?:/>|>.*?</c>)", RegexOption.DOT_MATCHES_ALL)
        val attrT = Regex("""t="([^"]*)"""")
        val attrR = Regex("""r="([A-Z]+)\d+"""")
        val vRe = Regex("<v[^>]*>(.*?)</v>", RegexOption.DOT_MATCHES_ALL)
        val tRe = Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL)

        val sb = StringBuilder()
        var rowCount = 0
        for (row in rowRe.findAll(xml)) {
            if (rowCount++ > 400) {
                sb.append("……（超过 400 行，已截断）\n")
                break
            }
            val cells = HashMap<Int, String>()
            var maxCol = -1
            for (cm in cRe.findAll(row.groupValues[1])) {
                val tag = cm.value
                val t = attrT.find(tag)?.groupValues?.get(1)
                val ref = attrR.find(tag)?.groupValues?.get(1)
                val col = colIndex(ref)
                if (col < 0) continue
                maxCol = maxOf(maxCol, col)
                var value = ""
                when (t) {
                    "s" -> {
                        val idx = vRe.find(tag)?.groupValues?.get(1)?.trim()?.toIntOrNull()
                        if (idx != null && idx in shared.indices) value = shared[idx]
                    }
                    "inlineStr" -> value = tRe.findAll(tag).joinToString("") { unescapeXml(it.groupValues[1]) }
                    else -> {
                        val v = vRe.find(tag)?.groupValues?.get(1)
                        if (v != null) value = unescapeXml(v.trim())
                    }
                }
                value = value.replace("\t", " ").replace("\n", " ").trim()
                cells[col] = value
            }
            if (maxCol < 0) continue
            for (col in 0..maxCol) {
                if (col > 0) sb.append('\t')
                sb.append(cells[col] ?: "")
            }
            sb.append('\n')
        }
        return sb.toString()
    }

    private fun colIndex(letters: String?): Int {
        if (letters.isNullOrEmpty()) return -1
        var n = 0
        for (ch in letters) {
            if (ch !in 'A'..'Z') return -1
            n = n * 26 + (ch - 'A' + 1)
        }
        return n - 1
    }

    // ---------------- PDF ----------------

    private fun parsePdf(ctx: Context, uri: Uri): Parsed {
        val pfd = ctx.contentResolver.openFileDescriptor(uri, "r")
            ?: throw IllegalStateException("无法打开 PDF")
        val urls = ArrayList<String>()
        pfd.use {
            PdfRenderer(it).use { renderer ->
                val count = minOf(MAX_PDF_PAGES, renderer.pageCount)
                for (i in 0 until count) {
                    renderer.openPage(i).use { page ->
                        val scale = PDF_RENDER_WIDTH.toFloat() / page.width
                        val w = (page.width * scale).toInt().coerceAtLeast(1)
                        val h = (page.height * scale).toInt().coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val bos = ByteArrayOutputStream()
                        bmp.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, bos)
                        bmp.recycle()
                        urls.add("data:image/jpeg;base64," + Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP))
                    }
                }
                val note = if (renderer.pageCount > MAX_PDF_PAGES)
                    "PDF 共 ${renderer.pageCount} 页，仅解析前 $MAX_PDF_PAGES 页。" else null
                return Parsed("image", imageUrls = urls, message = note)
            }
        }
    }

    // ---------------- zip 工具 ----------------

    private fun readZipEntry(ctx: Context, uri: Uri, want: (String) -> Boolean): String? {
        var result: String? = null
        readZipEntries(ctx, uri) { name, bytes ->
            if (result == null && want(name)) result = String(bytes, Charsets.UTF_8)
        }
        return result
    }

    private fun readZipEntries(ctx: Context, uri: Uri, each: (String, ByteArray) -> Unit) {
        ctx.contentResolver.openInputStream(uri).use { input: InputStream? ->
            if (input == null) throw IllegalStateException("无法读取文件")
            ZipInputStream(input).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory) {
                        val bos = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        while (true) {
                            val r = zis.read(buf)
                            if (r <= 0) break
                            bos.write(buf, 0, r)
                        }
                        each(entry.name, bos.toByteArray())
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        }
    }

    private fun unescapeXml(s: String): String {
        var x = s
        x = x.replace("&lt;", "<").replace("&gt;", ">")
            .replace("&quot;", "\"").replace("&apos;", "'")
            .replace("&amp;", "&")
        // 数字实体
        val re = Regex("&#(\\d+);|&#x([0-9a-fA-F]+);")
        x = re.replace(x) { m ->
            try {
                val code = m.groupValues[1].takeIf { it.isNotEmpty() }?.toInt()
                    ?: m.groupValues[2].toInt(16)
                String(Character.toChars(code))
            } catch (_: Throwable) {
                m.value
            }
        }
        return x
    }
}
