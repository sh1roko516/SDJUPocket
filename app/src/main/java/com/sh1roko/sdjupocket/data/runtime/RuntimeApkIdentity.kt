package com.sh1roko.sdjupocket.data.runtime

import java.io.File

/**
 * Verified identities of the WeAppDev samples that the runtime importer accepts.
 *
 * The imported native gate decrypts its core only when it can find an APK signed with the
 * release certificate. It locates that APK through `/proc/self/maps`, and its 2.x builds
 * classify every mapped `/base.apk` path before use: WebView directories and plain
 * file/cache directories are dropped, and a path outside `/data/app/` is accepted only when
 * it names the expected host identity. Staging the imported copy beneath
 * [HOST_DIRECTORY] satisfies that contract with a path the app itself owns, so no sample is
 * patched, redistributed or installed separately.
 */
internal enum class RuntimeApkIdentity(val versionCode: Long, val digest: String) {
    BETA_110(110, "4ac762d7a158303a9bb679cac04f82aa70424f9f434953d0545b0185caf9a520"),
    BETA_202(202, "84ad3c819da6738aeca241291f3b936c338e88692d30e7fa8b6716c9f243a940"),
    STABLE_240(240, "b6cf90bf7219018049e591d5aecdc1d22cb687baa943feb6c48f1659dfd8d09f");

    /** 2.4.0 moved login behind a per-attempt channel and the native channel policy. */
    val hasLoginChannels: Boolean get() = versionCode >= 240

    fun verifies(packageName: String, version: Long, certificate: String?): Boolean =
        packageName == PACKAGE_NAME && version == versionCode && certificate == CERTIFICATE

    companion object {
        const val PACKAGE_NAME = "github.ryf5584.weappdev"

        /** Path component that keeps the imported copy inside the gate's host contract. */
        const val HOST_DIRECTORY = PACKAGE_NAME

        private const val CERTIFICATE = "03cf72f3de34a727c05aaa1f49cc8f243f1e9ab52bcc7832c32cd57dedc24549"

        fun identify(sha256: String): RuntimeApkIdentity? = entries.singleOrNull { it.digest == sha256 }
    }
}

/**
 * Layout of one imported sample inside the app-private runtime directory.
 *
 * [baseApk] is the only file the runtime process maps as `/base.apk`, and its parent
 * directory is part of the gate's host contract described in [RuntimeApkIdentity].
 */
internal object RuntimeApkLayout {
    private const val ISOLATED_PREFIX = "runtime-v2-"

    fun newStaging(root: File): File = File(root, ISOLATED_PREFIX + java.util.UUID.randomUUID())

    fun hasIsolatedSession(staging: File): Boolean = staging.name.startsWith(ISOLATED_PREFIX)

    /** Old installations retain their session until a replacement has been committed. */
    fun sessionDirectory(noBackup: File, staging: File?): File =
        if (staging != null && hasIsolatedSession(staging)) File(staging, "session")
        else File(noBackup, "electricity-runtime-session")

    private val rejectedPathMarkers = listOf(
        "/app_xwalk", "/app_xweb", "/xwalk", "/xweb", "webview", "trichrome", "chrome",
        "/files/", "/cache/", "/code_cache/", "/app_",
    )

    fun hostDirectory(staging: File): File = File(staging, RuntimeApkIdentity.HOST_DIRECTORY)

    fun baseApk(staging: File): File = File(hostDirectory(staging), "base.apk")

    /** Small marker written by the importer so a later process knows which bridge is active. */
    fun identityFile(staging: File): File = File(staging, "identity")

    fun readIdentity(staging: File): RuntimeApkIdentity? {
        val label = identityFile(staging).takeIf { it.isFile }?.let { runCatching { it.readText().trim() }.getOrNull() }
            ?: return null
        return RuntimeApkIdentity.entries.firstOrNull { it.name == label }
    }

    /**
     * Returns the current [baseApk], first moving a copy imported before the host directory
     * existed. Older layouts stored the sample directly in the staging directory; that path
     * is no longer accepted by the 2.0.2 gate, so an upgrade would otherwise lose a working
     * import until the user selects the APK again.
     */
    fun migrateLegacy(staging: File): File {
        val current = baseApk(staging)
        if (current.isFile) return current
        val legacy = File(staging, "base.apk")
        if (!legacy.isFile || legacy.parentFile != staging) return current
        val host = hostDirectory(staging)
        if (!host.isDirectory && !host.mkdirs()) return current
        return if (legacy.renameTo(current)) current else legacy
    }

    /** Mirrors the path rules of the imported gate; diagnostics and tests only. */
    fun acceptedByGate(path: String): Boolean =
        path.contains(RuntimeApkIdentity.HOST_DIRECTORY) && rejectedPathMarkers.none(path::contains)
}
