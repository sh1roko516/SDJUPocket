package com.sh1roko.sdjupocket.data.runtime

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.security.MessageDigest

/** Validates and initializes a user-selected sample before activating its private copy. */
class RuntimeApkImporter(private val context: Context) {
    enum class Result {
        UNSUPPORTED_DEVICE, INVALID_FILE, FILE_TOO_LARGE, UNRECOGNIZED_PACKAGE,
        UNSUPPORTED_HOST, IO_ERROR, READY,
    }

    suspend fun import(uri: Uri): Result = withContext(Dispatchers.IO) { importMutex.withLock {
        if (!Build.SUPPORTED_ABIS.contains("arm64-v8a") || System.getProperty("os.arch") != "aarch64") return@withContext Result.UNSUPPORTED_DEVICE
        val directory = File(context.noBackupFilesDir, "electricity-runtime-import")
        var candidate: File? = null
        var stagedDirectory: File? = null
        var committed = false
        try {
            if (!directory.exists() && !directory.mkdirs()) return@withContext Result.IO_ERROR
            val activeName = File(directory, "active").takeIf { it.isFile }?.readText().orEmpty()
            directory.listFiles()?.filter { it.isDirectory && it.name.startsWith("runtime-") && it.name != activeName }
                ?.forEach { it.deleteRecursively() }
            directory.listFiles()?.filter { it.isFile && it.name.startsWith("candidate-") && it.name.endsWith(".apk") }
                ?.forEach { it.delete() }
            val temporaryFile = File.createTempFile("candidate-", ".apk", directory)
            candidate = temporaryFile
            val digest = MessageDigest.getInstance("SHA-256")
            val stream = context.contentResolver.openInputStream(uri) ?: return@withContext Result.INVALID_FILE
            stream.use { input ->
                temporaryFile.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        kotlin.coroutines.coroutineContext.ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > MAX_APK_BYTES) return@withContext Result.FILE_TOO_LARGE
                        digest.update(buffer, 0, count)
                        output.write(buffer, 0, count)
                    }
                }
            }
            val identity = RuntimeApkIdentity.identify(digest.digest().toHex())
                ?: return@withContext Result.UNRECOGNIZED_PACKAGE
            @Suppress("DEPRECATION")
            val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            @Suppress("DEPRECATION")
            val info = context.packageManager.getPackageArchiveInfo(temporaryFile.absolutePath, flags)
                ?: return@withContext Result.INVALID_FILE
            @Suppress("DEPRECATION")
            val version = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
            @Suppress("DEPRECATION")
            val signatures = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
            val certificate = signatures?.singleOrNull()?.toByteArray()
            val certificateHash = certificate?.let { MessageDigest.getInstance("SHA-256").digest(it).toHex() }
            if (!identity.verifies(info.packageName, version, certificateHash)) {
                return@withContext Result.UNRECOGNIZED_PACKAGE
            }
            // The native gate locates its APK through /proc/self/maps and classifies the
            // mapped path. Staging under the host directory keeps the copy inside that
            // contract; a plain cache/file path is rejected before decryption.
            val staging = File(directory, "runtime-" + java.util.UUID.randomUUID())
            stagedDirectory = staging
            val base = RuntimeApkLayout.baseApk(staging)
            if (!RuntimeApkLayout.hostDirectory(staging).mkdirs()) return@withContext Result.IO_ERROR
            if (!temporaryFile.renameTo(base)) {
                staging.deleteRecursively()
                return@withContext Result.IO_ERROR
            }
            // Remember which native bridge this staged sample has; a later runtime process
            // cannot infer the version from the opaque runtime-<uuid> directory name.
            RuntimeApkLayout.identityFile(staging).writeText(identity.name)
            // The native runtime keeps per-sample state (accounts, locks, its decrypted
            // libraries) under electricity-runtime-session. A changed sample or a previous
            // failed start leaves state the new build may not accept, so every import
            // starts that session from scratch.
            resetNativeSession()
            val client = RuntimeServiceClient(context)
            val initialized = try {
                val ready = client.request(
                    RuntimeService.INITIALIZE,
                    Bundle().apply { putString("path", base.absolutePath) },
                ) == "ready"
                val stopped = client.shutdownAfterCheck()
                android.util.Log.i("ElecRuntime", "stage=import-check ready=" + ready + " stopped=" + stopped)
                ready && stopped
            } finally {
                client.close()
            }
            if (!initialized) {
                staging.deleteRecursively()
                return@withContext Result.UNSUPPORTED_HOST
            }
            kotlin.coroutines.coroutineContext.ensureActive()
            val active = File(directory, "active")
            val previous = if (active.isFile) active.readText() else ""
            val marker = File(directory, "active.new")
            marker.writeText(staging.name)
            if (!marker.renameTo(active)) {
                staging.deleteRecursively()
                return@withContext Result.IO_ERROR
            }
            committed = true
            if (previous.startsWith("runtime-") && !previous.contains('/') && !previous.contains('\\')) {
                File(directory, previous).deleteRecursively()
            }
            Result.READY
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: SecurityException) {
            Result.IO_ERROR
        } catch (_: java.io.IOException) {
            Result.IO_ERROR
        } catch (_: IllegalArgumentException) {
            Result.INVALID_FILE
        } catch (_: IllegalStateException) {
            Result.IO_ERROR
        } finally {
            candidate?.delete()
            if (!committed) stagedDirectory?.deleteRecursively()
        }
    } }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

    /** Ends any previous native session and removes its per-sample state. */
    private suspend fun resetNativeSession() {
        val session = File(context.noBackupFilesDir, "electricity-runtime-session")
        if (!session.exists()) return
        val client = RuntimeServiceClient(context)
        try {
            client.request(RuntimeService.CLEAR)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Fall through to the file removal; a fresh process recreates the directory.
        } finally {
            client.close()
        }
        session.deleteRecursively()
    }

    suspend fun remove(): Boolean = withContext(Dispatchers.IO) { importMutex.withLock {
        val client = RuntimeServiceClient(context)
        try {
            if (client.request(RuntimeService.CLEAR) != "cleared") return@withContext false
            File(context.noBackupFilesDir, "electricity-runtime-import").deleteRecursively()
            ElectricityRenewalScheduler.refresh(context)
            true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        } finally {
            client.close()
        }
    } }

    companion object {
        private val importMutex = Mutex()
        private const val MAX_APK_BYTES = 256L * 1024 * 1024
    }
}
