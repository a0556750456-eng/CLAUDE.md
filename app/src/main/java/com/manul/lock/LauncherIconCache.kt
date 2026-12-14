package com.manul.lock

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache

internal object LauncherIconCache {
    private val cache = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun load(context: Context, packageName: String): Bitmap? {
        val pm = context.packageManager
        return try {
            @Suppress("DEPRECATION")
            val version = pm.getPackageInfo(packageName, 0).lastUpdateTime
            val size = (96 * context.resources.displayMetrics.density).toInt().coerceIn(192, 384)
            val key = "$packageName:$version:$size"
            cache.get(key) ?: pm.getApplicationIcon(packageName).mutate().let { drawable ->
                val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                drawable.setBounds(0, 0, size, size)
                drawable.draw(Canvas(bitmap))
                cache.put(key, bitmap)
                bitmap
            }
        } catch (error: PackageManager.NameNotFoundException) {
            android.util.Log.w("LauncherIcon", "Package disappeared: $packageName")
            null
        }
    }
}
