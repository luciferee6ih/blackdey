package com.uacspoofer.mobile.ui

import com.uacspoofer.mobile.ui.shell.HomeCard
import com.uacspoofer.mobile.ui.shell.ShellPrefs
import com.uacspoofer.mobile.ui.shell.UiDesign
import com.uacspoofer.mobile.ui.shell.homeRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRowsTest {
    @Test fun defaultOrderPairsTheFourSmallCards() {
        val rows = homeRows(HomeCard.entries.toList())
        assertEquals(
            listOf(
                listOf(HomeCard.LOCATION), listOf(HomeCard.SHORTCUTS), listOf(HomeCard.MAP), listOf(HomeCard.SPEED),
                listOf(HomeCard.TIME, HomeCard.USAGE), listOf(HomeCard.AUTOCONNECT, HomeCard.ENGINE),
            ),
            rows,
        )
    }

    @Test fun aSmallCardAloneTakesTheWholeRow() {
        val rows = homeRows(listOf(HomeCard.TIME, HomeCard.MAP, HomeCard.ENGINE, HomeCard.USAGE, HomeCard.AUTOCONNECT))
        assertEquals(listOf(listOf(HomeCard.TIME), listOf(HomeCard.MAP), listOf(HomeCard.ENGINE, HomeCard.USAGE), listOf(HomeCard.AUTOCONNECT)), rows)
    }

    @Test fun everyCardShowsByDefaultAndOnlyTwoDesignsRemain() {
        assertTrue(ShellPrefs().hidden.isEmpty())
        assertEquals(listOf(UiDesign.BLACKDEY, UiDesign.CLASSIC), UiDesign.entries.toList())
        assertEquals(UiDesign.BLACKDEY, ShellPrefs().design)
    }
}
