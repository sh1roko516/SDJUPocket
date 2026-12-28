package com.sh1roko.sdjupocket.data.remote.study

import com.sh1roko.sdjupocket.data.remote.webViewComponentOrNull
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class StudyProviderTest {
    @Test fun unavailableSystemProviderDoesNotPreventReturningToTheAccountPage() {
        assertNull(webViewComponentOrNull<Any> { throw IllegalStateException("no WebView") })
        assertNull(webViewComponentOrNull<Any> { throw UnsatisfiedLinkError("provider missing") })
        val recovered = Any()
        assertSame(recovered, webViewComponentOrNull { recovered })
    }

    @Test fun cancellationAndSeriousErrorsAreNotReportedAsMissingWebView() {
        val cancelled = CancellationException()
        assertSame(cancelled, assertThrows(CancellationException::class.java) {
            webViewComponentOrNull<Any> { throw cancelled }
        })
        assertThrows(AssertionError::class.java) { webViewComponentOrNull<Any> { throw AssertionError() } }
    }
}
