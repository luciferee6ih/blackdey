package com.uacspoofer.mobile.ui

import androidx.compose.ui.text.style.TextDirection
import com.uacspoofer.mobile.ui.shell.AppIcon
import com.uacspoofer.mobile.ui.shell.LogoChoice
import com.uacspoofer.mobile.ui.shell.shellTextDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class ShellTextDirectionTest {
    @Test fun persianSentenceStartingWithALatinNameIsRtl() {
        val note = "URnetwork یک SOCKS5 محلی روی گوشی باز می‌کند و ترافیک دستگاه از آن رد می‌شود."
        assertEquals(TextDirection.Rtl, shellTextDirection(note, ltr = false, english = false))
    }

    @Test fun latinOnlyLabelsKeepTheirDirection() {
        assertEquals(TextDirection.Content, shellTextDirection("Call of Duty", ltr = false, english = false))
        assertEquals(TextDirection.Content, shellTextDirection("127.0.0.1:1080", ltr = false, english = false))
    }

    @Test fun englishUiAndForcedLtrAreUntouched() {
        assertEquals(TextDirection.Content, shellTextDirection("Psiphon over DIRECT", ltr = false, english = true))
        assertEquals(TextDirection.Ltr, shellTextDirection("vless://…", ltr = true, english = false))
    }

    @Test fun splashLogoFollowsTheAppIconByDefault() {
        assertEquals(AppIcon.NEON, LogoChoice.FOLLOW_APP.iconFor(AppIcon.NEON))
        assertEquals(AppIcon.DEFAULT, LogoChoice.TULIP.iconFor(AppIcon.NEON))
        assertEquals(AppIcon.NIGHT, LogoChoice.SIMORGH_NIGHT.iconFor(AppIcon.DEFAULT))
        // Every launcher icon is offered as a splash logo too.
        assertEquals(AppIcon.entries.toSet(), LogoChoice.entries.mapNotNull { it.icon }.toSet())
    }
}
