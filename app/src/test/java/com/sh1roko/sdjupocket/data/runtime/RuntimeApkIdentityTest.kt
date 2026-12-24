package com.sh1roko.sdjupocket.data.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeApkIdentityTest {
    private val pkg = "github.ryf5584.weappdev"
    private val cert = "03cf72f3de34a727c05aaa1f49cc8f243f1e9ab52bcc7832c32cd57dedc24549"

    @Test fun recognizesSupportedBuilds() {
        val beta = RuntimeApkIdentity.identify("4ac762d7a158303a9bb679cac04f82aa70424f9f434953d0545b0185caf9a520")
        val newer = RuntimeApkIdentity.identify("84ad3c819da6738aeca241291f3b936c338e88692d30e7fa8b6716c9f243a940")
        val latest = RuntimeApkIdentity.identify("b6cf90bf7219018049e591d5aecdc1d22cb687baa943feb6c48f1659dfd8d09f")
        assertEquals(RuntimeApkIdentity.BETA_110, beta)
        assertEquals(RuntimeApkIdentity.BETA_202, newer)
        assertEquals(RuntimeApkIdentity.STABLE_240, latest)
        assertTrue(beta!!.verifies(pkg, 110, cert))
        assertTrue(newer!!.verifies(pkg, 202, cert))
        assertTrue(latest!!.verifies(pkg, 240, cert))
        assertFalse(newer.verifies(pkg, 110, cert))
        assertFalse(beta.verifies(pkg, 202, cert))
        assertFalse(newer.hasLoginChannels)
        assertTrue(latest.hasLoginChannels)
    }

    @Test fun rejectsUnreviewedOrMismatchedInput() {
        assertNull(RuntimeApkIdentity.identify("0".repeat(64)))
        for (build in RuntimeApkIdentity.entries) {
            assertFalse(build.verifies("other", build.versionCode, cert))
            assertFalse(build.verifies(pkg, build.versionCode, null))
            assertFalse(build.verifies(pkg, build.versionCode, "0".repeat(64)))
        }
    }
}
