package com.uacspoofer.mobile.runtime

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OrphanReaperTest {
    private val pkg = "com.uacspoofer.mobile"
    private fun status(ppid: Int, uid: Int) = "Name:\tlibxray.so\nState:\tS (sleeping)\nPPid:\t$ppid\nUid:\t$uid\t$uid\t$uid\t$uid\n"

    @Test fun anInitParentedCoreOfOurUidIsAnOrphan() {
        assertTrue(OrphanReaper.isOrphan(status(1, 10123), "/data/app/x/lib/arm64/libxray.so\u0000run\u0000-config\u0000/f.json\u0000", 10123, pkg))
        // Started through the system linker.
        assertTrue(OrphanReaper.isOrphan(status(1, 10123), "/system/bin/linker64\u0000/data/app/x/libtor.so\u0000", 10123, pkg))
    }

    @Test fun liveSessionCoresAndAppProcessesAreNeverTouched() {
        // Parent is a live app process: part of a running session.
        assertFalse(OrphanReaper.isOrphan(status(4242, 10123), "/data/app/x/libxray.so\u0000", 10123, pkg))
        // Our own app processes.
        assertFalse(OrphanReaper.isOrphan(status(1, 10123), "$pkg\u0000", 10123, pkg))
        assertFalse(OrphanReaper.isOrphan(status(1, 10123), "$pkg:uacpow\u0000", 10123, pkg))
        // Another uid.
        assertFalse(OrphanReaper.isOrphan(status(1, 10999), "/data/app/x/libxray.so\u0000", 10123, pkg))
        // Kernel thread / empty cmdline / relative name.
        assertFalse(OrphanReaper.isOrphan(status(1, 10123), "", 10123, pkg))
        assertFalse(OrphanReaper.isOrphan(status(1, 10123), "sh\u0000-c\u0000", 10123, pkg))
        // Malformed status.
        assertFalse(OrphanReaper.isOrphan("Name:\tx\n", "/bin/x\u0000", 10123, pkg))
    }
}
