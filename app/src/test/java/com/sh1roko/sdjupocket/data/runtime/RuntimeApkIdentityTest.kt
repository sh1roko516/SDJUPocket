package com.sh1roko.sdjupocket.data.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeApkIdentityTest {
    private val pkg = "github.ryf5584.weappdev"
    private val cert = "03cf72f3de34a727c05aaa1f49cc8f243f1e9ab52bcc7832c32cd57dedc24549"

    @Test fun distinguishesRecognizedButIncompatibleBuild() {
        val beta = RuntimeApkIdentity.identify("4ac762d7a158303a9bb679cac04f82aa70424f9f434953d0545b0185caf9a520")
        val newer = RuntimeApkIdentity.identify("84ad3c819da6738aeca241291f3b936c338e88692d30e7fa8b6716c9f243a940")
        assertEquals(RuntimeApkIdentity.BETA_110, beta)
        assertEquals(RuntimeApkIdentity.HOST_RESTRICTED_202, newer)
        assertTrue(beta!!.verifies(pkg, 110, cert))
        assertTrue(newer!!.verifies(pkg, 202, cert))
        assertFalse(newer.verifies(pkg, 110, cert))
        assertFalse(beta.verifies(pkg, 202, cert))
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
