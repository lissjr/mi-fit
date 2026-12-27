package com.hanxing.mifit

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 把 Bitmap 保存到公共相册 Pictures/<album>；低版本无权限时落到应用私有图片目录。 */
object MediaSaver {

    @JvmStatic
    @JvmOverloads
    fun saveBitmap(
        ctx: Context,
        bmp: Bitmap,
        prefix: String = "mifit_image",
        album: String = "Mifit"
    ): String {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val name = "${prefix}_$stamp.png"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val cv = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + album)
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = ctx.contentResolver.insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv
                ) ?: throw IllegalStateException("无法创建相册文件")
                ctx.contentResolver.openOutputStream(uri)?.use {
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
                } ?: throw IllegalStateException("无法写入图片")
                cv.clear()
                cv.put(MediaStore.Images.Media.IS_PENDING, 0)
                ctx.contentResolver.update(uri, cv, null, null)
                "已保存到相册 Pictures/$album"
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    album
                )
                if (!dir.exists()) dir.mkdirs()
                FileOutputStream(File(dir, name)).use {
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
                "已保存到 Pictures/$album"
            }
        } catch (_: Throwable) {
            val dir = File(ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES), album)
            if (!dir.exists()) dir.mkdirs()
            FileOutputStream(File(dir, name)).use {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            "已保存到应用图片目录：Android/data/${ctx.packageName}/files/Pictures/$album"
        }
    }
}
