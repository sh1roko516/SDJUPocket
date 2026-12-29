package com.sh1roko.sdjupocket.extensions.catalog

import com.sh1roko.sdjupocket.core.network.BoundedTransport
import com.sh1roko.sdjupocket.core.network.NetworkAccessDenied
import com.sh1roko.sdjupocket.core.network.Reply
import com.sh1roko.sdjupocket.core.network.ResponseTooLarge
import com.sh1roko.sdjupocket.core.network.Transport
import com.sh1roko.sdjupocket.core.network.handleNetworkDenial
import com.sh1roko.sdjupocket.extensions.CatalogKind
import com.sh1roko.sdjupocket.extensions.PluginCodec
import com.sh1roko.sdjupocket.extensions.checkCatalogKind
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** Host-initiated only. No session interceptors, shared cookies, disk cache, or plugin-provided headers. */
internal object CatalogRemote {
    const val OFFICIAL_INDEX = OfficialReleases.LATEST
    const val MAX_URL_LENGTH = 2048
    private val archiveName = Regex("""[a-zA-Z0-9][a-zA-Z0-9._-]{0,119}\.sdplugin""")
    private val domainLabel = Regex("""[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?""")
    private val transport by lazy { createTransport(CatalogDns()) }
    private val official by lazy { OfficialReleases(createTransport(CatalogDns(official = true))) }

    private fun createTransport(dns: Dns) = BoundedTransport(
        OkHttpClient.Builder()
            .cookieJar(CookieJar.NO_COOKIES)
            .proxy(Proxy.NO_PROXY) // A proxy could resolve the hostname without our DNS policy.
            .dns(dns)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(35, TimeUnit.SECONDS)
            .handleNetworkDenial()
            .build(),
    )

    fun validateIndexUrl(url: String): String = checkedIndex(url).toString()

    private fun checkedIndex(url: String): HttpUrl {
        require(url.length <= MAX_URL_LENGTH && url.startsWith("https://", ignoreCase = true) &&
            url.none { it == '\\' || it.isISOControl() || it.isWhitespace() }) {
            "请输入完整的 HTTPS 目录文件地址"
        }
        val authority = url.substring(8).substringBefore('/')
        val index = requireNotNull(url.toHttpUrlOrNull()) { "无法识别目录地址，请检查网址" }
        require('@' !in authority && '%' !in authority && index.username.isEmpty() && index.password.isEmpty() &&
            index.query == null && index.fragment == null) { "目录地址不能包含账号、密码、查询参数或锚点" }
        // OkHttp normalizes dot segments (also percent-encoded ones). Reject rather than silently rebasing.
        require(url.count { it == '/' } == index.pathSize + 2 && index.pathSegments.all { segment ->
            segment.isNotEmpty() && segment.none { it.isISOControl() || it in "/\\%?#;" }
        }) { "请使用直接指向索引文件的地址，路径不能包含跳转或分隔符转义" }
        require(index.toString().length <= MAX_URL_LENGTH) { "目录地址过长" }
        val host = index.host
        val labels = host.split('.')
        val validHost = when {
            // HttpUrl emits only canonical numeric IPv6 here. Never look up a name during input validation.
            ':' in host -> publicAddress(InetAddress.getByName(host).address)
            labels.all { label -> label.all { it.isDigit() } } -> {
                val bytes = labels.mapNotNull { label ->
                    label.toIntOrNull()?.takeIf { it in 0..255 && it.toString() == label }
                }
                labels.size == 4 && bytes.size == 4 && publicAddress(ByteArray(4) { bytes[it].toByte() })
            }
            else -> labels.size > 1 && labels.all(domainLabel::matches) && host.length <= 253 &&
                labels.last().any { it.isLetter() } && labels.last() !in setOf("localhost", "local", "internal", "lan") &&
                host != "home.arpa" && !host.endsWith(".home.arpa")
        }
        require(validHost) { "请使用公网目录地址，不能访问本机或局域网" }
        return index
    }

    suspend fun index(indexUrl: String): ByteArray = fetch(indexUrl, null, transport)

    suspend fun download(indexUrl: String, entry: CatalogEntry): ByteArray = fetch(indexUrl, entry, transport)

    suspend fun officialIndex(): ByteArray {
        val result = official.index()
        val index = CatalogVerifier.verify(result.bytes)
        checkCatalogKind(CatalogKind.Official, index)
        result.checkSequence(index.sequence)
        return result.bytes
    }

    suspend fun officialDownload(index: CatalogSnapshot, entry: CatalogEntry): ByteArray {
        checkCatalogKind(CatalogKind.Official, index)
        require(index.isFresh() && entry in index.entries && !index.blocks(entry.id, entry.version)) {
            "官方目录已失效或条目已变化，请先更新目录"
        }
        return official.download(index.sequence, entry)
    }

    /** Returned bytes must go through the same preview and commit checks as a local file. */
    internal suspend fun fetch(indexUrl: String, entry: CatalogEntry?, source: Transport): ByteArray {
        val index = checkedIndex(indexUrl)
        val target = if (entry == null) index else {
            checkDownload(entry)
            index.newBuilder().setPathSegment(index.pathSize - 1, entry.file).build()
        }
        return body(request(source, target, entry), entry)
    }

    internal fun checkDownload(entry: CatalogEntry) {
        require(entry.installable && entry.size in 1..PluginCodec.MAX_ARCHIVE_BYTES &&
            archiveName.matches(entry.file) && ".." !in entry.file) { "该扩展包不可下载" }
    }

    internal suspend fun request(source: Transport, target: HttpUrl, entry: CatalogEntry?): Reply {
        val request = Request.Builder().url(target).header("Cache-Control", "no-cache").build()
        val limit = entry?.size ?: CatalogVerifier.MAX_INDEX_BYTES
        return try {
            source.fetch(request, limit)
        } catch (error: IOException) {
            val message = when (error) {
                is NonPublicHost -> "目录指向本机或局域网，已停止下载"
                is ResponseTooLarge -> "下载内容超出允许的大小"
                is NetworkAccessDenied -> "系统已限制网络访问，请检查网络权限"
                is SSLException -> "无法验证目录站点的安全连接"
                is InterruptedIOException -> "下载超时，请稍后重试"
                is UnknownHostException -> "无法解析目录地址，请检查网址或网络"
                else -> "下载失败，请检查网络或改用本地文件"
            }
            throw IllegalArgumentException(message)
        }
    }

    internal fun body(reply: Reply, entry: CatalogEntry?): ByteArray {
        val limit = entry?.size ?: CatalogVerifier.MAX_INDEX_BYTES
        require(!reply.redirect && reply.status !in 300..399) { "目录不支持跳转，请使用文件直链" }
        require(reply.status == 200) { "下载失败（HTTP ${reply.status}），请检查发布地址" }
        require(reply.bytes.size in 1..limit && (entry == null || reply.bytes.size == entry.size)) {
            "文件为空或大小与目录不符，请重新下载"
        }
        return reply.bytes
    }
}

private class NonPublicHost : IOException()

/** Check the answers OkHttp will actually connect to, not a separate preflight DNS lookup. */
internal class CatalogDns(private val resolver: Dns = Dns.SYSTEM, private val official: Boolean = false) : Dns {
    override fun lookup(hostname: String): List<InetAddress> = resolver.lookup(hostname).also { answers ->
        // Keep VPN synthetic DNS restricted to raw feeds and the official release client.
        val github = hostname == "raw.githubusercontent.com" ||
            official && (hostname == "github.com" || hostname in OfficialReleases.ASSET_HOSTS)
        val syntheticGitHub = github && answers.all {
            val ip = it.address
            ip.size == 4 && (ip[0].toInt() and 255) == 198 && (ip[1].toInt() and 255) in 18..19
        }
        if (!syntheticGitHub && answers.any { !publicAddress(it.address) }) throw NonPublicHost()
    }
}

private fun publicAddress(bytes: ByteArray): Boolean {
    fun octet(i: Int) = bytes[i].toInt() and 255
    val a = octet(0)
    val b = octet(1)
    val c = octet(2)
    if (bytes.size == 4) {
        return when (a) {
            0, 10, 127, in 224..255 -> false
            100 -> b !in 64..127
            169 -> b != 254
            172 -> b !in 16..31
            192 -> b != 168 && !(b == 0 && (c == 0 || c == 2)) && !(b == 88 && c == 99)
            198 -> b !in 18..19 && !(b == 51 && c == 100)
            203 -> !(b == 0 && c == 113)
            else -> true
        }
    }
    // IPv6 global unicast only. Allow the standard NAT64 prefix for public IPv4 on mobile networks.
    if (a == 0 && b == 0x64 && c == 0xff && octet(3) == 0x9b && (4..11).all { octet(it) == 0 }) {
        return publicAddress(bytes.copyOfRange(12, 16))
    }
    return a in 0x20..0x3f && !(a == 0x20 && b == 1 && (c <= 1 || c == 0x0d && octet(3) == 0xb8)) &&
        !(a == 0x20 && b == 2) && !(a == 0x3f && b == 0xff && c < 16)
}
