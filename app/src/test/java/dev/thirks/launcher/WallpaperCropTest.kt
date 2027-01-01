package dev.thirks.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class WallpaperCropTest {
    @Test fun wideWallpaperRetainsEnoughPixelsForA1080pCrop() {
        assertEquals(WallpaperCrop(2560, 1080, 1920, 1080), wallpaperCrop(5120, 2160, 1920, 1080))
    }

    @Test fun portraitWallpaperRetainsEnoughPixelsAcrossTheScreen() {
        assertEquals(WallpaperCrop(1920, 2880, 1920, 1080), wallpaperCrop(2400, 3600, 1920, 1080))
    }

    @Test fun undersizedPhotoKeepsItsFullCompositionWithoutUpscaling() {
        assertEquals(WallpaperCrop(540, 1080, 540, 1080), wallpaperCrop(720, 1440, 1920, 1080))
        assertEquals(WallpaperCrop(640, 360, 640, 360), wallpaperCrop(640, 360, 1920, 1080))
    }
}
