package com.sh1roko.sdjupocket.data.runtime

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The imported gate only accepts a mapped sample under its own host-path contract. */
class RuntimeApkLayoutTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test fun discardedCandidateLeavesBothLegacyAndActiveSessionsUntouched() {
        val root = temp.newFolder()
        val old = RuntimeApkLayout.sessionDirectory(root, File(root, "runtime-old"))
        assertEquals(File(root, "electricity-runtime-session"), old)
        val active = RuntimeApkLayout.newStaging(root)
        val candidate = RuntimeApkLayout.newStaging(root)
        for (dir in listOf(old, RuntimeApkLayout.sessionDirectory(root, active),
            RuntimeApkLayout.sessionDirectory(root, candidate))) {
            assertTrue(dir.mkdirs())
            File(dir, "state").writeText(dir.path)
        }
        assertTrue(candidate.deleteRecursively())
        assertTrue(File(old, "state").isFile)
        assertTrue(File(active, "session/state").isFile)
    }

    @Test fun stagesSampleBelowHostDirectory() {
        val staging = File("electricity-runtime-import/runtime-1")
        val apk = RuntimeApkLayout.baseApk(staging)
        assertEquals("base.apk", apk.name)
        assertEquals(RuntimeApkIdentity.HOST_DIRECTORY, apk.parentFile?.name)
        assertEquals(RuntimeApkIdentity.PACKAGE_NAME, RuntimeApkIdentity.HOST_DIRECTORY)
    }

    @Test fun migratesLegacyLayoutOnce() {
        val staging = temp.newFolder("runtime-1")
        val legacy = File(staging, "base.apk").apply { writeText("sample") }
        val migrated = RuntimeApkLayout.migrateLegacy(staging)
        assertEquals(RuntimeApkLayout.baseApk(staging), migrated)
        assertTrue(migrated.isFile)
        assertEquals("sample", migrated.readText())
        assertFalse(legacy.exists())
        // Idempotent: an already migrated layout stays put.
        assertEquals(migrated, RuntimeApkLayout.migrateLegacy(staging))
        assertEquals("sample", migrated.readText())
    }

    @Test fun storesTheImportedRuntimeIdentityBesideTheStagingDirectory() {
        val staging = temp.newFolder("runtime-3")
        RuntimeApkLayout.identityFile(staging).writeText("STABLE_240")
        assertEquals(RuntimeApkIdentity.STABLE_240, RuntimeApkLayout.readIdentity(staging))
        assertTrue(RuntimeApkLayout.readIdentity(staging)!!.hasLoginChannels)
        RuntimeApkLayout.identityFile(staging).writeText("unknown")
        assertEquals(null, RuntimeApkLayout.readIdentity(staging))
    }

    @Test fun leavesMissingSampleMissing() {
        val staging = temp.newFolder("runtime-2")
        assertEquals(RuntimeApkLayout.baseApk(staging), RuntimeApkLayout.migrateLegacy(staging))
        assertFalse(RuntimeApkLayout.baseApk(staging).exists())
    }

    @Test fun acceptsOnlyInstallLikeOrHostNamedPaths() {
        // Path shape the gate accepts: an ownership-identifying component outside file caches.
        val staged = "/data/data/com.sh1roko.sdjupocket/no_backup/electricity-runtime-import/" +
            "runtime-1/github.ryf5584.weappdev/base.apk"
        assertTrue(RuntimeApkLayout.acceptedByGate(staged))
        assertTrue(
            RuntimeApkLayout.acceptedByGate(
                "/data/app/~~x==/github.ryf5584.weappdev-y==/base.apk",
            ),
        )
        // Rejected shapes: no host identity and a plain file/cache directory.
        assertFalse(RuntimeApkLayout.acceptedByGate("/data/data/com.sh1roko.sdjupocket/files/runtime-1/base.apk"))
        assertFalse(RuntimeApkLayout.acceptedByGate("/data/user/0/com.sh1roko.sdjupocket/no_backup/runtime-1/base.apk"))
        assertFalse(
            RuntimeApkLayout.acceptedByGate(
                "/storage/emulated/0/Android/data/com.sh1roko.sdjupocket/files/wad.apk",
            ),
        )
    }
}
