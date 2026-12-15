package com.streamnext.app.core

import org.junit.Assert.assertTrue
import org.junit.Test

class CrashGuardTest {

    @Test
    fun formatCrashReport_includesThreadTimestampAndStack() {
        val report = CrashGuard.formatCrashReport(
            threadName = "main",
            throwable = IllegalStateException("boom de prueba"),
            timestampMs = 123_456L
        )
        assertTrue(report.contains("timestamp=123456"))
        assertTrue(report.contains("thread=main"))
        assertTrue(report.contains("IllegalStateException"))
        assertTrue(report.contains("boom de prueba"))
        assertTrue(report.length <= CrashGuard.MAX_REPORT_CHARS + 700)
    }

    @Test
    fun formatCrashReport_includesCauses() {
        val report = CrashGuard.formatCrashReport(
            threadName = "StreamNext-LocalProxy",
            throwable = RuntimeException("outer", IllegalStateException("inner cause")),
            timestampMs = 42L
        )
        assertTrue(report.contains("Caused by"))
        assertTrue(report.contains("inner cause"))
    }
}
