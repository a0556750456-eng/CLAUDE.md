package com.manul.lock

import org.junit.Assert.assertEquals
import org.junit.Test

class WallpaperCountTest {
    @Test
    fun twelveWallpapersWithNewPhotosAfterGradients() {
        assertEquals(12, POCO_WALLPAPER_COUNT)
        assertEquals(12, MANUL_WALLPAPER_COUNT)
        assertEquals("שחר על הים", wallpaperName(8, hebrew = true))
        assertEquals("ירח במדבר", wallpaperName(11, hebrew = true))
        // Existing choices keep their index.
        assertEquals("אגם הזוהר", wallpaperName(0, hebrew = true))
        assertEquals("ורוד ערפל", wallpaperName(7, hebrew = true))
    }
}
