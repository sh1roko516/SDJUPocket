package com.sh1roko.sdjupocket.data.map

import android.content.Context
import android.net.ConnectivityManager
import android.util.AtomicFile
import com.sh1roko.sdjupocket.contracts.map.CampusMapCache
import com.sh1roko.sdjupocket.contracts.map.MapCampus
import com.sh1roko.sdjupocket.contracts.map.MapResource
import com.sh1roko.sdjupocket.core.network.BoundedTransport
import com.sh1roko.sdjupocket.core.network.ResponseTooLarge
import com.sh1roko.sdjupocket.core.network.handleNetworkDenial
import com.sh1roko.sdjupocket.data.session.AccountOperation
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request

/** Only public map files are shared across logins, outside system backups. */
internal class CampusMapStore(
    context: Context,
    private val checkCurrent: () -> Unit,
    private val activation: AccountOperation,
) : CampusMapCache {
    private val folder = File(context.noBackupFilesDir, "campus-maps")
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    private fun file(campus: MapCampus, resource: MapResource): AtomicFile {
        if (campus !is Campus) throw IOException("校区与地图来源不匹配")
        val suffix = when (resource) {
            MapResource.Base -> ".geojson"
            MapResource.Places -> "-places.json"
        }
        return AtomicFile(File(folder, "zone-${campus.mapId}$suffix"))
    }

    override fun read(campus: MapCampus, resource: MapResource): ByteArray = synchronized(files) {
        checkCurrent()
        file(campus, resource).openRead().use { input ->
            if (input.channel.size() !in 1L..resource.byteLimit.toLong()) throw IOException("离线地图大小异常")
            input.readBytes()
        }
    }

    override fun write(campus: MapCampus, resource: MapResource, bytes: ByteArray): Unit = synchronized(files) {
        checkCurrent()
        if (bytes.size !in 1..resource.byteLimit) throw IOException("离线地图大小异常")
        val destination = file(campus, resource)
        val output = destination.startWrite()
        try {
            output.write(bytes)
            // Serialize only publication with account and module revocation, never the download.
            activation.commit(EmptyCoroutineContext) {
                checkCurrent()
                destination.finishWrite(output)
            }
        } catch (failure: Throwable) {
            destination.failWrite(output)
            throw failure
        }
        if (destination.baseFile.length() != bytes.size.toLong()) throw IOException("未能保存离线地图")
    }

    suspend fun download(url: String, maxBytes: Int): ByteArray {
        currentCoroutineContext().ensureActive()
        checkCurrent()
        val checked = MapAccess.checkedUrl(url, maxBytes)
        val response = try {
            if (connectivity?.activeNetwork == null) throw IOException("无可用网络")
            transport.fetch(Request.Builder().url(checked).build(), maxBytes)
        } catch (denied: SecurityException) {
            throw IOException("地图网络访问受限", denied)
        } catch (_: ResponseTooLarge) {
            throw IOException("地图文件过大")
        }
        checkCurrent()
        if (response.status !in 200..299) throw IOException("地图下载失败")
        return response.bytes
    }

    private companion object {
        // AtomicFile requires serialization even when read during a module off/on cycle.
        val files = Any()
        val transport by lazy {
            BoundedTransport(
                OkHttpClient.Builder().handleNetworkDenial().callTimeout(24, TimeUnit.SECONDS)
                    .followRedirects(false).build(),
            )
        }
    }
}
