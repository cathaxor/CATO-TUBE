package com.cathaxor.catotube

import android.content.res.Configuration
import android.graphics.Color

internal enum class Appearance(val label: String) {
    SYSTEM("System"), LIGHT("Light"), DARK("Dark");

    fun useDarkPalette(configuration: Configuration): Boolean = when (this) {
        SYSTEM -> configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        LIGHT -> false
        DARK -> true
    }
}

internal data class CatoPalette(
    val backdrop: Int,
    val panel: Int,
    val border: Int,
    val ink: Int,
    val muted: Int,
    val accent: Int,
    val action: Int,
    val onAction: Int,
    val nav: Int,
)

internal val darkPalette = CatoPalette(
    0xFF100F1C.toInt(), 0xFF1C1A2B.toInt(), 0xFF38334D.toInt(), 0xFFFAF7FF.toInt(),
    0xFFC0B8D4.toInt(), 0xFFD3B9FF.toInt(), 0xFFC4A4FF.toInt(), 0xFF291448.toInt(),
    0xFF171525.toInt(),
)

internal val lightPalette = CatoPalette(
    0xFFF8F5FF.toInt(), 0xFFFFFFFF.toInt(), 0xFFDFD7EE.toInt(), 0xFF211533.toInt(),
    0xFF5C516F.toInt(), 0xFF5D2FB1.toInt(), 0xFF6233C0.toInt(), Color.WHITE,
    0xFFFFFDFF.toInt(),
)

internal enum class UiTone(val bright: Int, private val deep: Int, private val pastel: Int, private val shadow: Int) {
    VIOLET(0xFFD3B4FF.toInt(), 0xFF4F279C.toInt(), 0xFFF0E4FF.toInt(), 0xFF34234D.toInt()),
    BLUE(0xFF9DD8FF.toInt(), 0xFF145789.toInt(), 0xFFE2F2FF.toInt(), 0xFF20374D.toInt()),
    CORAL(0xFFFFB2BA.toInt(), 0xFFA12855.toInt(), 0xFFFFE6ED.toInt(), 0xFF432538.toInt()),
    MINT(0xFF94F1CD.toInt(), 0xFF12634A.toInt(), 0xFFDFF9ED.toInt(), 0xFF203B37.toInt()),
    GOLD(0xFFFFD780.toInt(), 0xFF80510D.toInt(), 0xFFFFF0C7.toInt(), 0xFF432F23.toInt());

    fun foreground(dark: Boolean) = if (dark) bright else deep
    fun background(dark: Boolean) = if (dark) shadow else pastel
    fun filled(dark: Boolean) = if (dark) bright else deep
    fun onFilled(dark: Boolean) = if (dark) 0xFF24152F.toInt() else Color.WHITE
}
