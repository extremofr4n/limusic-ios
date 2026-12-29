package com.simohypers.limusic.logger

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoggerRedactionTest {
    @Test
    fun stripsURLQueriesAndCredentials() {
        val text =
            "failed GET https://rr4---sn.googlevideo.com/videoplayback?expire=1&sig=secret&itag=140 " +
                "Authorization: Bearer abc.def.ghi token=xyz cookie=a=b"

        val redacted = redactSecrets(text)

        assertFalse("secret" in redacted)
        assertFalse("sig=" in redacted)
        assertFalse("abc.def.ghi" in redacted)
        assertFalse("xyz" in redacted)
        assertFalse("cookie=a" in redacted)
        assertTrue("https://rr4---sn.googlevideo.com/videoplayback?[redacted]" in redacted)
        assertTrue("Bearer [redacted]" in redacted)
        assertTrue("token=[redacted]" in redacted)
    }

    @Test
    fun keepsErrorDomainCodesReadable() {
        val text = "Error Domain=NSURLErrorDomain Code=-1009 code=oauth-secret"

        val redacted = redactSecrets(text)

        assertTrue("Code=-1009" in redacted)
        assertFalse("oauth-secret" in redacted)
        assertTrue("code=[redacted]" in redacted)
    }

    @Test
    fun logSummaryNeverLogsSignedURL() {
        val failure =
            IllegalStateException(
                "Exception in http request: Error Domain=NSURLErrorDomain Code=-1009 " +
                    "NSErrorFailingURLStringKey=https://rr4---sn.googlevideo.com/videoplayback?sig=secret&expire=1",
            )

        val summary = failure.logSummary()

        assertEquals(
            "IllegalStateException: Exception in http request: Error Domain=NSURLErrorDomain Code=-1009 NSErrorFailingURLStringKey=[url]",
            summary,
        )
        assertFalse("secret" in summary)
    }
}
