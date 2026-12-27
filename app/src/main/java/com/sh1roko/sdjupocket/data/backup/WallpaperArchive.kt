package com.sh1roko.sdjupocket.data.backup

import com.sh1roko.sdjupocket.data.local.WallpaperAssets
import com.sh1roko.sdjupocket.data.local.WallpaperImportFailure
import com.sh1roko.sdjupocket.data.local.WallpaperStore
import java.io.File

internal interface WallpaperArchive {
    suspend fun <T> export(includeOriginal: Boolean, block: (WallpaperFiles?) -> T): T
    suspend fun <T> stage(block: suspend (File) -> T): T

    /** Verify before the database merge. Run the returned action under the account gate inside stage. */
    fun prepare(files: WallpaperFiles): () -> Unit
}

internal class LocalWallpaperArchive(private val store: WallpaperStore) : WallpaperArchive {
    override suspend fun <T> export(includeOriginal: Boolean, block: (WallpaperFiles?) -> T): T =
        store.exportFiles(includeOriginal) { assets ->
            block(assets?.let { WallpaperFiles(it.crop, it.original, it.seed) })
        }

    override suspend fun <T> stage(block: suspend (File) -> T): T = try {
        store.stageImport(block)
    } catch (error: WallpaperImportFailure) {
        throw BackupFailure(error.reason)
    }

    override fun prepare(files: WallpaperFiles): () -> Unit {
        val assets = WallpaperAssets(files.crop, files.original, files.seed)
        val prepared = store.prepareImport(assets)
        return { store.installImport(assets, prepared) }
    }
}
