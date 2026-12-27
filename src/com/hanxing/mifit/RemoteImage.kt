package com.hanxing.mifit

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.LruCache
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** 助手消息里的网络图片：内存缓存 + 端侧下载，点击全屏查看/保存。 */
object RemoteImages {

    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 8).toInt().coerceAtLeast(4 * 1024 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun cached(url: String): Bitmap? = cache.get(url)

    fun put(url: String, bmp: Bitmap) {
        if (cache.get(url) == null) cache.put(url, bmp)
    }

    fun decode(url: String): Bitmap? {
        if (url.startsWith("data:image")) {
            val comma = url.indexOf(',')
            if (comma < 0) return null
            val bytes = Base64.decode(url.substring(comma + 1), Base64.DEFAULT)
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 20000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) MiFitAssistant")
            }
            if (conn.responseCode !in 200..299) return null
            val input = conn.inputStream ?: return null
            val bos = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (true) {
                val r = input.read(buf)
                if (r <= 0) break
                total += r
                if (total > 12 * 1024 * 1024) break
                bos.write(buf, 0, r)
            }
            input.close()
            val bytes = bos.toByteArray()
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            val maxEdge = maxOf(bounds.outWidth, bounds.outHeight).coerceAtLeast(1)
            while (maxEdge / sample > 2048) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Throwable) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}

@Composable
fun RemoteImage(url: String, alt: String, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var bmp by remember(url) { mutableStateOf(RemoteImages.cached(url)) }
    var failed by remember(url) { mutableStateOf(false) }
    var viewer by remember { mutableStateOf(false) }

    LaunchedEffect(url) {
        if (bmp != null) return@LaunchedEffect
        val loaded = withContext(Dispatchers.IO) { RemoteImages.decode(url) }
        if (loaded != null) {
            RemoteImages.put(url, loaded)
            bmp = loaded
        } else {
            failed = true
        }
    }

    when {
        failed -> Box(
            modifier = modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0x14000000))
                .padding(12.dp)
        ) {
            BasicText(
                if (alt.isNotBlank()) "图片加载失败：$alt" else "图片加载失败，点击链接查看",
                style = TextStyle(fontSize = 12.sp, color = Color(0xFF86909C))
            )
        }
        bmp == null -> Box(
            modifier = modifier
                .fillMaxWidth()
                .height(140.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(Color(0x14000000)),
            contentAlignment = Alignment.Center
        ) {
            BasicText("图片加载中…", style = TextStyle(fontSize = 12.sp, color = Color(0xFF86909C)))
        }
        else -> {
            val b = bmp!!
            Image(
                bitmap = b.asImageBitmap(),
                contentDescription = alt,
                contentScale = ContentScale.Fit,
                modifier = modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0x0D000000))
                    .clickable { viewer = true }
            )
            if (viewer) {
                ImageViewerDialog(b) { viewer = false }
            }
        }
    }
}

@Composable
private fun ImageViewerDialog(bmp: Bitmap, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xF2000000))
        ) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .clickable { onClose() }
            )
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(20.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (busy) Color(0x66F07A2F) else Color(0xFFF07A2F))
                        .clickable(enabled = !busy) {
                            busy = true
                            scope.launch {
                                val msg = withContext(Dispatchers.IO) {
                                    MediaSaver.saveBitmap(ctx, bmp, "mifit_ai_image")
                                }
                                busy = false
                                Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                            }
                        }
                        .padding(horizontal = 26.dp, vertical = 11.dp)
                ) {
                    BasicText(
                        if (busy) "保存中…" else "保存图片",
                        style = TextStyle(fontSize = 14.sp, color = Color.White, fontWeight = FontWeight.Bold)
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x33FFFFFF))
                        .clickable { onClose() }
                        .padding(horizontal = 26.dp, vertical = 11.dp)
                ) {
                    BasicText("关闭", style = TextStyle(fontSize = 14.sp, color = Color.White))
                }
            }
        }
    }
}
