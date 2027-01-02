package com.swordfish.lemuroid.app.mobile.feature.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherLayoutTest {
    @Test
    fun parseFallsBackToTheme() {
        assertEquals(LauncherLayout.THEME, LauncherLayout.parse(null))
        assertEquals(LauncherLayout.GRID, LauncherLayout.parse("grade"))
        assertEquals(LauncherLayout.CAROUSEL_V, LauncherLayout.parse("carrossel-vertical"))
        assertEquals(LauncherLayout.THEME, LauncherLayout.parse("desconhecido"))
    }

    @Test
    fun gridColumnsFollowOrientationAndWidth() {
        // Em pé: 2/3/4 colunas conforme a largura.
        assertEquals(2, gridColumns(360, 800))
        assertEquals(3, gridColumns(480, 800))
        assertEquals(4, gridColumns(720, 1280))
        // Em paisagem: mais colunas na mesma largura.
        assertEquals(3, gridColumns(480, 320))
        assertEquals(4, gridColumns(600, 320))
        assertEquals(5, gridColumns(900, 320))
        assertEquals(6, gridColumns(1200, 320))
    }

    @Test
    fun gridColumnsNeverReturnsZero() {
        assertEquals(1, gridColumns(0, 800))
        assertEquals(1, gridColumns(-100, 800))
    }

    @Test
    fun twoPanelsOnlyInLandscapeAndNotTheme() {
        assertTrue(showTwoPanels(landscape = true, layout = LauncherLayout.GRID))
        assertTrue(showTwoPanels(landscape = true, layout = LauncherLayout.CAROUSEL_V))
        assertFalse(showTwoPanels(landscape = false, layout = LauncherLayout.GRID))
        assertFalse(showTwoPanels(landscape = true, layout = LauncherLayout.THEME))
    }

    @Test
    fun verticalCarouselIsVerticalOnlyWhenNotLandscape() {
        assertTrue(isVerticalLayout(LauncherLayout.CAROUSEL_V))
        assertFalse(isVerticalLayout(LauncherLayout.CAROUSEL_H))
        assertFalse(isVerticalLayout(LauncherLayout.GRID))
        assertFalse(isVerticalLayout(LauncherLayout.THEME))
    }
}