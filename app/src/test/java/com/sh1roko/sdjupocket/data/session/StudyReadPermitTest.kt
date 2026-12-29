package com.sh1roko.sdjupocket.data.session

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.*
import org.junit.Test

class StudyReadPermitTest {
    @Test fun aQueuedEndpointSeesRevocationAndASecondConsumerCanKeepItsOwnRequest() = runBlocking {
        var allowed = true
        val permit = StudyReadPermit { allowed }
        withContext(Dispatchers.IO + permit) {
            val queued = checkNotNull(coroutineContext[StudyReadPermit])
            queued.check()
            allowed = false
            assertThrows(CancellationException::class.java) { queued.check() }
            permit.join { true }
            queued.check()
        }
    }

    @Test fun aNativeReaderDoesNotInheritAnUnrelatedPluginLifetime() {
        val permit = StudyReadPermit { false }
        permit.join(null)
        permit.join { false }
        permit.check()
    }
}
