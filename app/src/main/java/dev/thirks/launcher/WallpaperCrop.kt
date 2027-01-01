package dev.thirks.launcher

import kotlin.math.roundToInt

internal data class WallpaperCrop(val width: Int, val height: Int, val cropWidth: Int, val cropHeight: Int)

internal fun wallpaperCrop(width: Int, height: Int, screenWidth: Int, screenHeight: Int): WallpaperCrop {
    // Cover the viewport before cropping. Fit-inside would discard pixels needed by a tall or wide crop.
    val widthScale = screenWidth.toDouble() / width
    val heightScale = screenHeight.toDouble() / height
    val cover = maxOf(widthScale, heightScale)
    val scale = if (cover <= 1.0) cover else minOf(widthScale, heightScale, 1.0)
    val scaledWidth = (width * scale).roundToInt().coerceAtLeast(1)
    val scaledHeight = (height * scale).roundToInt().coerceAtLeast(1)
    return WallpaperCrop(scaledWidth, scaledHeight, minOf(scaledWidth, screenWidth), minOf(scaledHeight, screenHeight))
}
