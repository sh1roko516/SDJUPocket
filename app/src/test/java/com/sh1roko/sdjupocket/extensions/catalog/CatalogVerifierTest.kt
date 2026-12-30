package com.sh1roko.sdjupocket.extensions.catalog

import com.sh1roko.sdjupocket.extensions.PluginCapability
import com.sh1roko.sdjupocket.extensions.PluginCodec
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogVerifierTest {
    private val signer = key()
    private val archive = archive()
    private val entry = entry()

    @Test fun confirmsIdentityAndChecksExactPackageAndPermissions() {
        val bytes = sign(body())
        val index = verify(bytes)
        assertEquals("community.examples", index.source)
        assertEquals(fingerprint(signer), index.fingerprint)
        assertEquals(1, index.sequence)
        val row = index.entries.single()
        assertTrue(row.compatible && row.installable)
        assertEquals(emptySet<String>(), row.permissions)
        assertEquals(PluginCodec.parse(archive), CatalogVerifier.verifyPackage(index, row, archive, NOW))
        assertFalse(index.blocks(row.id, row.version))
        val next = verify(sign(body(2)), index)
        assertEquals(2, next.sequence)
        rejects { CatalogVerifier.verifyPackage(next, row.copy(name = "Tampered"), archive, NOW) }
        rejects { CatalogVerifier.verifyPackage(index, row, archive, NOW + DAY) }
    }

    @Test fun rejectsInvalidSignaturesAndUnapprovedSignerChanges() {
        val other = key()
        val previous = verify(sign(body()))
        rejects { verify(sign(body(2), other), previous) }
        rejects { verify(sign(body(2, publisher = other), other), previous) }
        rejects { verify(sign(body(2).replace("community.examples", "community.other")), previous) }
        rejects { verify(sign(body(2).replace("Publisher", "Replacement")), previous) }
        rejects { verify(sign(body(2), kind = "plugin"), previous) }
        rejects { verify(sign(body(2), kind = "catalog rotation"), previous) }
        rejects { verify(sign(body(2), signed = body()), previous) }
        rejects { verify(sign(body(2).replace(b64(signer.public.encoded), "AA=="))) }
        val unsupported = key("secp384r1")
        rejects { verify(sign(body(publisher = unsupported), unsupported)) }
    }

    @Test fun rotationRequiresBothKeysAndRetirementCannotBeUndone() {
        val first = verify(sign(body()))
        val next = key()
        val other = key()
        val retired = fingerprint(signer)
        val nextEntry = entry(publisher = next)
        val payload = body(2, nextEntry, next, signer, retired)
        rejects { verify(sign(payload, next), first) }
        rejects { verify(sign(payload, next, other), first) }
        rejects { verify(sign(payload, other, signer), first) }
        rejects { verify(sign(payload.replace(retired, fingerprint(other)), next, signer), first) }
        val otherRotation = body(2, nextEntry, next, other, fingerprint(other))
        rejects { verify(sign(otherRotation, next, other), first) }
        val bytes = sign(payload, next, signer)
        val rotated = verify(bytes, first)
        assertEquals(fingerprint(next), rotated.fingerprint)
        val restored = CatalogVerifier.restore(bytes, rotated.fingerprint, 2)
        assertEquals(archive.size, restored.entries.single().size)
        CatalogVerifier.verifyPackage(restored, restored.entries.single(), archive, NOW)
        rejects { verify(sign(body(3)), restored) }
        rejects { verify(sign(body(3, nextEntry, next), next), restored) }
        val reused = body(3, entry, signer, next, fingerprint(next))
        rejects { verify(sign(reused, signer, next), restored) }
        verify(sign(body(3, nextEntry, next, retired = retired), next), restored)
    }

    @Test fun validityWindowReplayAndCachePinsAreIndependent() {
        val bytes = sign(body())
        val prior = verify(bytes)
        assertTrue(prior.isFresh(NOW))
        assertFalse(prior.isFresh(NOW - 1))
        assertFalse(prior.isFresh(NOW + DAY))
        rejects { CatalogVerifier.verify(bytes, nowMillis = NOW - 1) }
        rejects { CatalogVerifier.verify(bytes, nowMillis = NOW + DAY) }
        rejects { CatalogVerifier.restore(bytes, fingerprint(key()), 1) }
        rejects { CatalogVerifier.restore(bytes, fingerprint(signer), 2) }
        rejects { verify(bytes, prior) }
        val newer = verify(sign(body(2)), prior)
        rejects { verify(bytes, newer) }
        rejects { verify(sign(body(3, issued = NOW - 1)), newer) }
        rejects { verify(sign(body(expires = NOW))) }
        rejects { verify(sign(body(expires = NOW + 32 * DAY))) }
        rejects { verify(sign(body(2, entry.replace("1.0.0", "0.9.0"))), prior) }
        rejects { verify(sign(body(2, entry.replace(hash(archive), "a".repeat(64)))), prior) }
    }

    @Test fun delistingDoesNotBlockExistingVersionsButSecurityWithdrawalSurvivesExpiryAndUpdates() {
        val first = verify(sign(body()))
        val removed = verify(sign(body(2, entry(status = "delisted"))), first)
        val row = removed.entries.single()
        assertFalse(row.installable)
        assertFalse(removed.blocks(row.id, row.version))
        rejects { CatalogVerifier.verifyPackage(removed, row, archive, NOW) }
        val bytes = sign(body(3, entry(status = "revoked")))
        verify(bytes, removed)
        val cached = CatalogVerifier.restore(bytes, first.fingerprint, 3)
        assertFalse(cached.isFresh(NOW + DAY))
        assertTrue(cached.blocks(row.id, row.version))
        assertFalse(cached.blocks("community.other", row.version))
        rejects { verify(sign(body(4, "")), cached) }
        rejects { verify(sign(body(4)), cached) }
        val update = entry(version = "1.1.0", revoked = "1.0.0")
        val recovered = verify(sign(body(4, update)), cached)
        assertTrue(recovered.blocks(row.id, "1.0.0"))
        assertFalse(recovered.blocks(row.id, "1.1.0"))
        val newRow = recovered.entries.single()
        CatalogVerifier.verifyPackage(recovered, newRow, archive(version = "1.1.0"), NOW)
        val minimum = update.replace("0.1.0", "1.1.0")
        val secured = verify(sign(body(5, minimum)), recovered)
        assertTrue(secured.blocks(row.id, "1.0.1"))
        rejects { verify(sign(body(6, update)), secured) }
    }

    @Test fun channelsShareSecurityDecisionsAndPublisherIdentity() {
        val preview = entry.replace("stable", "preview")
        assertEquals(2, verify(sign(body(items = "$entry,$preview"))).entries.size)
        rejects { verify(sign(body(items = "$entry,$entry"))) }
        val conflictingRows = listOf(
            preview.replace("Publisher", "Other"),
            preview.replace(hash(archive), "b".repeat(64)),
            preview.replace("active", "revoked"),
        )
        conflictingRows.forEach { rejects { verify(sign(body(items = "$entry,$it"))) } }
        val unsupported = PluginCodec.API + 1
        val future = verify(sign(body(items = entry.replace(
            "\"apiMin\":1,\"apiMax\":1", "\"apiMin\":$unsupported,\"apiMax\":$unsupported",
        ))))
        assertFalse(future.entries.single().compatible)
        rejects { CatalogVerifier.verifyPackage(future, future.entries.single(), archive, NOW) }
    }

    @Test fun signedCoursePackagesMustAgreeWithTheDeclaredApiAndPermission() {
        val bytes = archive(course = true, requires = """{"schedule.next":">=1.0.0 <2.0.0"}""")
        val course = entry(bytes = bytes)
            .replace("\"apiMin\":1,\"apiMax\":1", "\"apiMin\":2,\"apiMax\":2")
            .replace("\"permissions\":[]", "\"permissions\":[\"schedule.next.read\"]")
        val index = verify(sign(body(items = course)))
        val pkg = CatalogVerifier.verifyPackage(index, index.entries.single(), bytes, NOW)
        assertEquals(setOf(PluginCodec.COURSE_READ), pkg.permissions)
        val wrongApi = verify(sign(body(items = course.replace("\"apiMin\":2", "\"apiMin\":1"))))
        assertFalse(wrongApi.entries.single().compatible)
        val different = verify(sign(body(items = course.replace("schedule.next.read", "academic.exams.read"))))
        rejects { CatalogVerifier.verifyPackage(different, different.entries.single(), bytes, NOW) }
    }

    @Test fun aSignedAssignmentReaderMustAdvertiseItsActualMinimumAndPermission() {
        val bytes = archive(assignments = true, requires = """{"study.assignments":">=1.0.0 <2.0.0"}""")
        val reader = entry(bytes = bytes)
            .replace("\"apiMin\":1,\"apiMax\":1", "\"apiMin\":5,\"apiMax\":5")
            .replace("\"permissions\":[]", "\"permissions\":[\"study.assignments.read\"]")
        val index = verify(sign(body(items = reader)))
        val pkg = CatalogVerifier.verifyPackage(index, index.entries.single(), bytes, NOW)
        assertEquals(setOf(PluginCodec.ASSIGNMENTS_READ), pkg.permissions)
        val old = verify(sign(body(items = reader.replace("\"apiMin\":5", "\"apiMin\":4"))))
        assertFalse(old.entries.single().compatible)
        val different = verify(sign(body(items = reader.replace("study.assignments.read", "schedule.next.read"))))
        rejects { CatalogVerifier.verifyPackage(different, different.entries.single(), bytes, NOW) }
    }

    @Test fun examSummaryCatalogRequiresApiSevenAndItsExactPermission() {
        val bytes = archive(examSummary = true, requires = """{"academic.exams.summary":">=1.0.0 <2.0.0"}""")
        val reader = entry(bytes = bytes)
            .replace(""""apiMin":1,"apiMax":1""", """"apiMin":7,"apiMax":7""")
            .replace(""""permissions":[]""", """"permissions":["academic.exams.summary.read"]""")
        val index = verify(sign(body(items = reader)))
        val pkg = CatalogVerifier.verifyPackage(index, index.entries.single(), bytes, NOW)
        assertEquals(setOf(PluginCodec.EXAM_SUMMARY_READ), pkg.permissions)
        val old = verify(sign(body(items = reader.replace(""""apiMin":7""", """"apiMin":6"""))))
        assertFalse(old.entries.single().compatible)
        val wrong = verify(sign(body(items = reader.replace("academic.exams.summary.read", "academic.exams.read"))))
        rejects { CatalogVerifier.verifyPackage(wrong, wrong.entries.single(), bytes, NOW) }
        val all = PluginCapability.entries.joinToString(",") { """"${it.permission}"""" }
        val extra = verify(sign(body(items = reader.replace(""""academic.exams.summary.read"""", all))))
        assertTrue(extra.entries.single().compatible)
        rejects { CatalogVerifier.verifyPackage(extra, extra.entries.single(), bytes, NOW) }
    }

    @Test fun signedWeekRequiresExactPermissionsOnCatalogAndArchive() {
        val bytes = archive(week = true, requires = """{"schedule.week":">=1.0.0 <2.0.0"}""")
        val reader = entry(bytes = bytes)
            .replace("\"apiMin\":1,\"apiMax\":1", "\"apiMin\":6,\"apiMax\":6")
            .replace("\"permissions\":[]", "\"permissions\":[\"schedule.week.read\"]")
        val index = verify(sign(body(items = reader)))
        val pkg = CatalogVerifier.verifyPackage(index, index.entries.single(), bytes, NOW)
        assertEquals(setOf(PluginCodec.WEEK_READ), pkg.permissions)
        val old = verify(sign(body(items = reader.replace("\"apiMin\":6", "\"apiMin\":5"))))
        assertFalse(old.entries.single().compatible)
        val different = verify(sign(body(items = reader.replace("schedule.week.read", "schedule.next.read"))))
        rejects { CatalogVerifier.verifyPackage(different, different.entries.single(), bytes, NOW) }
    }

    @Test fun independentSignaturesDigestSizeAndManifestMustAllMatch() {
        val index = verify(sign(body()))
        val row = index.entries.single()
        rejects { CatalogVerifier.verifyPackage(index, row, archive.copyOf(archive.size - 1), NOW) }
        rejects { CatalogVerifier.verifyPackage(index, row, archive.copyOf().apply { this[0] = 0 }, NOW) }
        listOf(
            entry(publisher = key()),
            entry.replace("\"apiMax\":1", "\"apiMax\":2"),
            entry.replace("community.hello", "other.hello"),
            entry.replace("1.0.0", "1.0.1"),
            entry.replace("Hello", "Other"),
            entry.replace("\"permissions\":[]", "\"permissions\":[\"academic.exams.read\"]"),
        ).forEach {
            val mismatch = verify(sign(body(items = it)))
            rejects { CatalogVerifier.verifyPackage(mismatch, mismatch.entries.single(), archive, NOW) }
        }
        val wrongSource = verify(sign(body().replace("community.examples", "community.other")))
        rejects { CatalogVerifier.verifyPackage(wrongSource, wrongSource.entries.single(), archive, NOW) }
        val missing = archive(requires = """{"academic.exams":">=2.0.0 <3.0.0"}""")
        val unavailable = verify(sign(body(items = entry(bytes = missing))))
        rejects { CatalogVerifier.verifyPackage(unavailable, unavailable.entries.single(), missing, NOW) }
    }

    @Test fun strictSchemaAndResourceBoundsRejectInvalidSignedMetadata() {
        val valid = body()
        listOf(
            valid.replace("\"schema\":1", "\"schema\":1,\"unknown\":0"),
            valid.replace("\"schema\":1", "\"schema\":1,\"\\u0073chema\":1"),
            valid.replace("\"schema\":1", "\"schema\":2"),
            valid.replace("\"sequence\":1", "\"sequence\":\"1\""),
            valid.replace("community.examples", "official.directory"),
            valid.replace("community.hello", "host.hello"),
            valid.replace("community.hello", "official.hello"),
            valid.replace("hello.sdplugin", "../hello.sdplugin"),
            valid.replace("hello.sdplugin", "https://invalid/hello.sdplugin"),
            valid.replace("Hello", "\\u202eFake"),
            valid.replace("1.0.0", "1.00.0"),
            valid.replace("stable", "experimental"),
            valid.replace("active", "unlisted"),
            valid.replace("\"size\":" + archive.size, "\"size\":4194305"),
            body(items = List(65) { entry }.joinToString(",")),
        ).forEach { rejects { verify(sign(it)) } }
        rejects { verify(byteArrayOf(0xff.toByte())) }
        rejects { verify(sign(valid) + 0) }
        rejects { verify(ByteArray(CatalogVerifier.MAX_INDEX_BYTES + 1)) }
    }

    @Test fun boundedReaderRejectsOversizeStalledAndInterruptedStreams() {
        val bytes = ByteArray(CatalogVerifier.MAX_INDEX_BYTES)
        assertArrayEquals(bytes, CatalogVerifier.read(bytes.inputStream()))
        val tooLarge = ByteArray(bytes.size + 5).inputStream()
        rejects { CatalogVerifier.read(tooLarge) }
        assertEquals(4, tooLarge.available())
        val stalled = object : InputStream() {
            override fun read() = -1
            override fun read(b: ByteArray, off: Int, len: Int) = 0
        }
        rejects { CatalogVerifier.read(stalled) }
        val interrupted = object : InputStream() {
            override fun read(): Int = throw IOException()
        }
        assertThrows(IOException::class.java) { CatalogVerifier.read(interrupted) }
    }

    private fun verify(bytes: ByteArray, old: CatalogSnapshot? = null) = CatalogVerifier.verify(bytes, old, NOW)
    private fun rejects(block: () -> Unit) = assertThrows(IllegalArgumentException::class.java) { block() }

    private fun key(curve: String = "secp256r1") = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec(curve))
    }.generateKeyPair()

    private fun b64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
    private fun fingerprint(key: KeyPair) = hash(key.public.encoded)
    private fun signature(key: KeyPair, kind: String, data: ByteArray): String {
        val algorithm = Signature.getInstance("SHA256withECDSA")
        algorithm.initSign(key.private)
        algorithm.update("SDJUPocket $kind v1\n".toByteArray())
        algorithm.update(data)
        return b64(algorithm.sign())
    }

    private fun sign(
        payload: String,
        publisher: KeyPair = signer,
        previous: KeyPair? = null,
        kind: String = "catalog",
        signed: String = payload,
    ): ByteArray {
        val chunks = b64(payload.toByteArray()).chunked(512).joinToString(",") { "\"$it\"" }
        val sig = signature(publisher, kind, signed.toByteArray())
        val old = if (previous == null) "" else ""","rotation":"${signature(previous, "catalog rotation", signed.toByteArray())}""""
        return """{"payload":[$chunks],"signature":"$sig"$old}""".toByteArray()
    }

    private fun body(
        sequence: Int = 1,
        items: String = entry,
        publisher: KeyPair = signer,
        previous: KeyPair? = null,
        retired: String? = null,
        issued: Long = NOW,
        expires: Long = NOW + DAY,
    ): String {
        val old = if (previous == null) "" else """"previousKey":"${b64(previous.public.encoded)}","""
        val retiredList = if (retired == null) "" else "\"$retired\""
        return """
            {"schema":1,"publicKey":"${b64(publisher.public.encoded)}",$old"retiredKeys":[$retiredList],
             "source":"community.examples","contact":"support@example.invalid","review":"Reviewed",
             "sequence":$sequence,"issuedAtMillis":"$issued","expiresAtMillis":"$expires","entries":[$items]}
        """.trimIndent()
    }

    private fun entry(
        version: String = "1.0.0",
        status: String = "active",
        revoked: String? = null,
        publisher: KeyPair = signer,
        bytes: ByteArray = if (version == "1.0.0") archive else archive(version),
    ): String {
        val withdrawn = if (revoked == null) "" else "\"$revoked\""
        return """
            {"id":"community.hello","name":"Hello","author":"Publisher","version":"$version",
             "file":"hello.sdplugin","sha256":"${hash(bytes)}","signature":"${signature(publisher, "plugin", bytes)}",
             "channel":"stable","minSafeVersion":"0.1.0","status":"$status","reason":"Details",
             "category":"Study","dataUse":"None","changes":"Release","apiMin":1,"apiMax":1,
             "size":${bytes.size},"updatedAtMillis":"${NOW - 100}","permissions":[],"revokedVersions":[$withdrawn]}
        """.trimIndent()
    }

    private fun archive(
        version: String = "1.0.0", requires: String = "{}", course: Boolean = false, assignments: Boolean = false,
        week: Boolean = false, examSummary: Boolean = false,
    ): ByteArray {
        val output = ByteArrayOutputStream()
        val (api, permissions, view) = when {
            examSummary -> Triple(7, """["academic.exams.summary.read"]""",
                """{"type":"examSummary","details":[["place","seat"],["type","count"]]}""")
            week -> Triple(6, """["schedule.week.read"]""", """{"type":"scheduleWeek"}""")
            assignments -> Triple(5, """["study.assignments.read"]""", """{"type":"nextAssignment"}""")
            course -> Triple(2, """["schedule.next.read"]""", """{"type":"nextCourse"}""")
            else -> Triple(1, "[]", """{"type":"text","text":"Hello"}""")
        }
        val manifest = """
            {"id":"community.hello","name":"Hello","source":"community.examples","version":"$version",
             "kind":"declarative","api":{"min":$api,"max":$api},"requires":$requires,"permissions":$permissions,"network":[],
             "cards":[{"id":"welcome","view":"views/hello.json"}]}
        """.trimIndent()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json").apply { time = 0L })
            zip.write(manifest.toByteArray())
            zip.putNextEntry(ZipEntry("views/hello.json").apply { time = 0L })
            zip.write(view.toByteArray())
        }
        return output.toByteArray()
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
        const val DAY = 86_400_000L
    }
}
