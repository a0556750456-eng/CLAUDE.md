package com.manul.lock

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.LruCache

/**
 * Real app icons for every launcher surface. The old loader only tried
 * getApplicationIcon and only caught NameNotFound: any other failure
 * (hidden/suspended package, vendor drawable error) left a permanent
 * purple letter tile, which also made hidden apps recognisable. Now we
 * try the launcher activity icon, the application icon and the
 * ApplicationInfo icon, catch everything, draw adaptive layers
 * full-bleed, and peek() lets composition show a cached icon instantly
 * with no placeholder flash.
 */
internal object LauncherIconCache {
    private val cache = object : LruCache<String, Bitmap>(32 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val versions = HashMap<String, Long>()

    fun peek(packageName: String): Bitmap? = cache.get(packageName)

    fun load(context: Context, packageName: String): Bitmap? {
        val pm = context.packageManager
        val version = runCatching {
            @Suppress("DEPRECATION") pm.getPackageInfo(packageName, 0).lastUpdateTime
        }.getOrDefault(0L)
        synchronized(versions) {
            cache.get(packageName)?.let { cached ->
                if (versions[packageName] == version) return cached
            }
        }
        val drawable = loadDrawable(context, packageName) ?: return null
        val bitmap = runCatching { render(drawable, 192) }.getOrNull() ?: return null
        synchronized(versions) { versions[packageName] = version }
        cache.put(packageName, bitmap)
        return bitmap
    }

    private fun loadDrawable(context: Context, packageName: String): Drawable? {
        val pm = context.packageManager
        // 1) The launcher activity's own icon (aliases included).
        runCatching {
            val probe = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName)
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(
                    probe,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(probe, PackageManager.MATCH_ALL)
            }
            resolved.firstOrNull()?.loadIcon(pm)
        }.getOrNull()?.let { return it }
        // 2) Application icon.
        runCatching { pm.getApplicationIcon(packageName) }.getOrNull()?.let { return it }
        // 3) ApplicationInfo icon (MATCH_ALL sees hidden/disabled too).
        runCatching {
            pm.getApplicationInfo(packageName, PackageManager.MATCH_ALL).loadIcon(pm)
        }.getOrNull()?.let { return it }
        return null
    }

    private fun render(drawable: Drawable, size: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val icon = drawable.mutate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && icon is AdaptiveIconDrawable) {
            val inset = (size * (1f - 108f / 72f) / 2f).toInt()
            listOfNotNull(icon.background, icon.foreground).forEach { layer ->
                layer.setBounds(inset, inset, size - inset, size - inset)
                layer.draw(canvas)
            }
        } else {
            icon.setBounds(0, 0, size, size)
            icon.draw(canvas)
        }
        return bitmap
    }
}
