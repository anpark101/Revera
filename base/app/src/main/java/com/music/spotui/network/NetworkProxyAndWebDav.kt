/*
 * Adapted from BitChord (https://github.com/kushagrasinghx/BitChord), GPL-3.0-or-later,
 * shared/data/proxy/{ProxyConfig,ProxyRouter}.kt and
 * app/data/webdav/{WebDavAuth,WebDavConfig,WebDavClient,WebDavRepository}.kt (v1.12).
 * Integrated for Revera (OkHttp + LocalPlayer + ReveraBackup cloud sync).
 */
package com.music.spotui.network

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.music.spotui.data.local.LocalTrack
import com.music.spotui.data.preferences.ReveraBackup
import com.music.spotui.di.Graph
import com.music.spotui.di.LocalPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.Authenticator
import okhttp3.ConnectionPool
import okhttp3.Credentials
import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.ProtocolException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import java.net.Authenticator as JavaAuthenticator

@Serializable
enum class ProxyProtocol { HTTP, HTTPS, SOCKS5 }

@Serializable
enum class ProxyMode { INHERIT, DIRECT, CUSTOM }

enum class ProxyValidationError {
    HOST_REQUIRED,
    HOST_INVALID,
    PORT_REQUIRED,
    PORT_INVALID,
}

@Serializable
data class ProxyConfig(
    val enabled: Boolean = false,
    val protocol: ProxyProtocol = ProxyProtocol.HTTP,
    val host: String = "",
    val port: Int = 0,
    val username: String = "",
    val password: String = "",
) {
    fun normalized(): ProxyConfig = copy(
        host = normalizeProxyHost(host),
        username = username.trim(),
    )

    fun validationError(requireConfigured: Boolean = enabled): ProxyValidationError? {
        if (!requireConfigured) return null
        val h = normalizeProxyHost(host)
        if (h.isBlank()) return ProxyValidationError.HOST_REQUIRED
        if (!isValidProxyHost(h)) return ProxyValidationError.HOST_INVALID
        if (port == 0) return ProxyValidationError.PORT_REQUIRED
        if (port !in 1..65535) return ProxyValidationError.PORT_INVALID
        return null
    }

    val isConfigured: Boolean
        get() = validationError(requireConfigured = true) == null

    val isUsable: Boolean
        get() = enabled && isConfigured

    fun toJavaProxy(): Proxy {
        val type = when (protocol) {
            ProxyProtocol.HTTP, ProxyProtocol.HTTPS -> Proxy.Type.HTTP
            ProxyProtocol.SOCKS5 -> Proxy.Type.SOCKS
        }
        return Proxy(type, InetSocketAddress.createUnresolved(normalizeProxyHost(host), port))
    }

    override fun toString(): String =
        "ProxyConfig(enabled=$enabled, protocol=$protocol, host=$host, port=$port, " +
            "username=${if (username.isEmpty()) "" else "***"}, " +
            "password=${if (password.isEmpty()) "" else "***"})"
}

fun normalizeProxyHost(raw: String): String {
    val trimmed = raw.trim()
    return if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
        trimmed.substring(1, trimmed.length - 1)
    } else {
        trimmed
    }
}

fun isValidProxyHost(raw: String): Boolean {
    val host = normalizeProxyHost(raw).trimEnd('.')
    if (host.isEmpty() || host.length > 253) return false
    if (host.contains(':')) {
        return runCatching { InetAddress.getByName(host) is Inet6Address }.getOrDefault(false)
    }
    val labels = host.split('.')
    if (labels.any { label ->
            label.isEmpty() ||
                label.length > 63 ||
                !label.first().isAsciiAlnum() ||
                !label.last().isAsciiAlnum() ||
                label.any { !it.isAsciiAlnum() && it != '-' }
        }
    ) {
        return false
    }
    if (labels.all { it.all(Char::isDigit) }) {
        return labels.size == 4 && labels.all { (it.toIntOrNull() ?: -1) in 0..255 }
    }
    return true
}

private fun Char.isAsciiAlnum(): Boolean =
    this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'

class ProxyConfigurationException(message: String) : ProtocolException(message)

/**
 * BitChord's centralized HTTP/SOCKS5 proxy router & authenticator.
 */
object ProxyRouter {
    @Volatile
    private var global: ProxyConfig = ProxyConfig()

    @Volatile
    internal var temporaryAuth: ProxyConfig? = null

    val currentConfig: ProxyConfig get() = global

    private val systemSelector: ProxySelector? = runCatching { ProxySelector.getDefault() }.getOrNull()

    fun updateGlobal(config: ProxyConfig) {
        global = config.normalized()
        installSocksAuthenticatorIfNeeded()
        applyJvmSystemProperties(global)
        runCatching {
            ProxySelector.setDefault(if (global.enabled && global.isConfigured) selector else systemSelector)
        }
    }

    val selector: ProxySelector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            val cfg = global
            if (!cfg.enabled || !cfg.isConfigured) return listOf(Proxy.NO_PROXY)
            return listOf(cfg.toJavaProxy())
        }

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
    }

    val failClosedInterceptor: Interceptor = Interceptor { chain ->
        val cfg = global
        if (cfg.enabled) {
            val err = cfg.validationError(requireConfigured = true)
            if (err != null) {
                throw ProxyConfigurationException("Proxy is enabled but invalid: $err")
            }
        }
        chain.proceed(chain.request())
    }

    val authenticator: Authenticator = Authenticator { route, response ->
        if (response.request.header("Proxy-Authorization") != null) return@Authenticator null
        val proxyAddr = route?.proxy?.address() as? InetSocketAddress
        val cfg = listOfNotNull(temporaryAuth, global).firstOrNull { candidate ->
            candidate.enabled &&
                candidate.username.isNotEmpty() &&
                (proxyAddr == null || (normalizeProxyHost(candidate.host).equals(proxyAddr.hostString, ignoreCase = true) && candidate.port == proxyAddr.port))
        } ?: return@Authenticator null
        response.request.newBuilder()
            .header("Proxy-Authorization", Credentials.basic(cfg.username, cfg.password))
            .build()
    }

    fun configureBuilder(builder: OkHttpClient.Builder): OkHttpClient.Builder =
        builder
            .proxySelector(selector)
            .proxyAuthenticator(authenticator)
            .addInterceptor(failClosedInterceptor)

    private fun installSocksAuthenticatorIfNeeded() {
        val configs = listOfNotNull(temporaryAuth, global).filter {
            it.enabled && it.protocol == ProxyProtocol.SOCKS5 && it.username.isNotEmpty()
        }
        if (configs.isEmpty()) return
        runCatching {
            JavaAuthenticator.setDefault(object : JavaAuthenticator() {
                override fun getPasswordAuthentication(): PasswordAuthentication? {
                    val reqHost = requestingHost.orEmpty()
                    val reqPort = requestingPort
                    val match = listOfNotNull(temporaryAuth, global).firstOrNull { c ->
                        c.enabled &&
                            c.protocol == ProxyProtocol.SOCKS5 &&
                            c.username.isNotEmpty() &&
                            (reqHost.isEmpty() || normalizeProxyHost(c.host).equals(reqHost, ignoreCase = true)) &&
                            (reqPort <= 0 || c.port == reqPort)
                    } ?: return null
                    return PasswordAuthentication(match.username, match.password.toCharArray())
                }
            })
        }
    }

    private fun applyJvmSystemProperties(cfg: ProxyConfig) {
        runCatching {
            if (cfg.isUsable && cfg.protocol != ProxyProtocol.SOCKS5) {
                System.setProperty("http.proxyHost", normalizeProxyHost(cfg.host))
                System.setProperty("http.proxyPort", cfg.port.toString())
                System.setProperty("https.proxyHost", normalizeProxyHost(cfg.host))
                System.setProperty("https.proxyPort", cfg.port.toString())
            } else {
                System.clearProperty("http.proxyHost")
                System.clearProperty("http.proxyPort")
                System.clearProperty("https.proxyHost")
                System.clearProperty("https.proxyPort")
            }
        }
    }
}

object ProxyTester {
    const val DEFAULT_TEST_URL = "https://www.gstatic.com/generate_204"

    suspend fun test(config: ProxyConfig, targetUrl: String = DEFAULT_TEST_URL): Result<Long> =
        withContext(Dispatchers.IO) {
            val normalized = config.normalized()
            if (normalized.enabled) {
                val err = normalized.validationError(requireConfigured = true)
                if (err != null) return@withContext Result.failure(IllegalArgumentException(err.name))
            }
            val client = OkHttpClient.Builder()
                .connectionPool(ConnectionPool())
                .proxy(if (normalized.enabled) normalized.toJavaProxy() else Proxy.NO_PROXY)
                .proxyAuthenticator { _, response ->
                    if (!normalized.enabled || normalized.username.isEmpty() ||
                        response.request.header("Proxy-Authorization") != null
                    ) {
                        null
                    } else {
                        response.request.newBuilder()
                            .header("Proxy-Authorization", Credentials.basic(normalized.username, normalized.password))
                            .build()
                    }
                }
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .callTimeout(20, TimeUnit.SECONDS)
                .build()

            ProxyRouter.temporaryAuth = normalized.takeIf { it.enabled }
            val t0 = System.currentTimeMillis()
            try {
                client.newCall(Request.Builder().url(targetUrl).head().build()).execute().use { resp ->
                    if (resp.code == 407) {
                        Result.failure(IOException("Proxy authentication failed (HTTP 407)"))
                    } else {
                        Result.success((System.currentTimeMillis() - t0).coerceAtLeast(1L))
                    }
                }
            } catch (e: Exception) {
                Result.failure(e)
            } finally {
                ProxyRouter.temporaryAuth = null
                client.connectionPool.evictAll()
            }
        }
}

// ---------------------------------------------------------------------------
// WebDAV Cloud Music Library & Backup Sync
// ---------------------------------------------------------------------------

object WebDavAuth {
    @Volatile var host: String? = null
    @Volatile var authHeader: String? = null

    fun update(url: String, username: String, password: String) {
        host = WebDavConfig.hostOf(url)
        authHeader = WebDavConfig.basicAuthHeader(username, password)
    }

    fun shouldAuthorize(requestHost: String): Boolean {
        val expected = host ?: return false
        val header = authHeader ?: return false
        return header.isNotBlank() && requestHost.equals(expected, ignoreCase = true)
    }
}

object WebDavConfig {
    const val BROWSE_ID = "local:webdav"

    val audioExtensions = setOf(
        "mp3", "m4a", "flac", "ogg", "opus", "aac", "wav", "wma", "aif", "aiff", "webm",
    )

    fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("http://", ignoreCase = true) ||
            trimmed.startsWith("https://", ignoreCase = true)
        ) {
            trimmed
        } else {
            "https://$trimmed"
        }
    }

    fun isConfigured(url: String): Boolean {
        val normalized = normalizeUrl(url)
        if (!normalized.startsWith("http://", ignoreCase = true) &&
            !normalized.startsWith("https://", ignoreCase = true)
        ) {
            return false
        }
        return hostOf(normalized) != null
    }

    fun basicAuthHeader(username: String, password: String): String? {
        if (username.isBlank() && password.isBlank()) return null
        val encoded = Base64.getEncoder().encodeToString("$username:$password".toByteArray(Charsets.UTF_8))
        return "Basic $encoded"
    }

    fun hostOf(url: String): String? = runCatching {
        URI(normalizeUrl(url)).host?.lowercase(Locale.ROOT)
    }.getOrNull()?.takeIf { it.isNotBlank() }

    fun isAudioFile(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase(Locale.ROOT) in audioExtensions

    fun idFor(fileUrl: String): String = "webdav:$fileUrl"
}

object WebDavClient {
    data class Entry(
        val url: String,
        val displayName: String,
        val isCollection: Boolean,
        val contentType: String? = null,
    )

    data class Listing(val audio: List<Entry>, val images: List<Entry>)

    private val PROPFIND_XML = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:">
  <d:prop>
    <d:displayname/>
    <d:resourcetype/>
    <d:getcontenttype/>
  </d:prop>
</d:propfind>
""".trimIndent().toRequestBody("application/xml; charset=utf-8".toMediaType())

    private fun httpClient(): OkHttpClient = ProxyRouter.configureBuilder(
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true),
    ).build()

    suspend fun testConnection(url: String, username: String, password: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val target = WebDavConfig.normalizeUrl(url)
                require(WebDavConfig.isConfigured(target)) { "Enter a valid http(s) WebDAV server URL" }
                val req = propfindRequest(target, "0", username, password)
                httpClient().newCall(req).execute().use { resp ->
                    if (resp.code !in 200..299 && resp.code != 207) {
                        throw IOException("WebDAV server answered HTTP ${resp.code}")
                    }
                }
            }
        }

    suspend fun listLibrary(
        baseUrl: String,
        username: String,
        password: String,
        maxFiles: Int = 5_000,
    ): Result<Listing> = withContext(Dispatchers.IO) {
        runCatching {
            val root = WebDavConfig.normalizeUrl(baseUrl)
            require(WebDavConfig.isConfigured(root)) { "WebDAV server is not configured" }
            val client = httpClient()
            val foundAudio = LinkedHashMap<String, Entry>()
            val foundImages = LinkedHashMap<String, Entry>()
            val dirs = ArrayDeque<String>()
            dirs.add(root)
            val visited = HashSet<String>()
            while (dirs.isNotEmpty() && foundAudio.size < maxFiles) {
                val dir = dirs.removeFirst()
                if (!visited.add(dir.lowercase(Locale.ROOT))) continue
                val entries = propfind(client, dir, username, password)
                for (entry in entries) {
                    if (entry.isCollection) {
                        if (!visited.contains(entry.url.lowercase(Locale.ROOT))) dirs.add(entry.url)
                    } else {
                        val name = entry.displayName.ifBlank { entry.url }
                        when {
                            WebDavConfig.isAudioFile(name) -> foundAudio.putIfAbsent(entry.url, entry)
                            isImageFile(name) -> foundImages.putIfAbsent(entry.url, entry)
                        }
                    }
                }
            }
            Listing(foundAudio.values.toList(), foundImages.values.toList())
        }
    }

    suspend fun putBytes(
        fileUrl: String,
        bytes: ByteArray,
        mimeType: String,
        username: String,
        password: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val body = StreamBody(ByteArrayInputStream(bytes), bytes.size.toLong(), mimeType.toMediaType())
            val builder = Request.Builder().url(fileUrl).put(body)
            WebDavConfig.basicAuthHeader(username, password)?.let { builder.header("Authorization", it) }
            httpClient().newCall(builder.build()).execute().use { resp ->
                if (resp.code !in 200..299) throw IOException("WebDAV PUT failed: HTTP ${resp.code}")
            }
        }
    }

    suspend fun getBytes(
        fileUrl: String,
        username: String,
        password: String,
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            val builder = Request.Builder().url(fileUrl).get()
            WebDavConfig.basicAuthHeader(username, password)?.let { builder.header("Authorization", it) }
            httpClient().newCall(builder.build()).execute().use { resp ->
                if (resp.code !in 200..299) throw IOException("WebDAV GET failed: HTTP ${resp.code}")
                resp.body?.bytes() ?: throw IOException("Empty WebDAV response")
            }
        }
    }

    fun joinUrl(root: String, segment: String): String {
        val encoded = URLEncoder.encode(segment, "UTF-8").replace("+", "%20")
        return "${root.trimEnd('/')}/$encoded"
    }

    private fun isImageFile(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext == "jpg" || ext == "jpeg" || ext == "png" || ext == "webp"
    }

    private fun propfindRequest(url: String, depth: String, username: String, password: String): Request {
        val builder = Request.Builder().url(url).header("Depth", depth).method("PROPFIND", PROPFIND_XML)
        WebDavConfig.basicAuthHeader(username, password)?.let { builder.header("Authorization", it) }
        return builder.build()
    }

    private fun propfind(client: OkHttpClient, dirUrl: String, username: String, password: String): List<Entry> {
        val xml = client.newCall(propfindRequest(dirUrl, "1", username, password)).execute().use { resp ->
            if (resp.code !in 200..299 && resp.code != 207) {
                throw IOException("PROPFIND failed with HTTP ${resp.code}")
            }
            resp.body?.byteStream()?.readBytes() ?: return emptyList()
        }
        return parsePropfindXml(dirUrl, xml)
    }

    internal fun parsePropfindXml(baseUrl: String, xmlBytes: ByteArray): List<Entry> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        }
        val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(xmlBytes))
        val responses = doc.getElementsByTagNameNS("*", "response")
        val out = ArrayList<Entry>(responses.length)
        for (i in 0 until responses.length) {
            val el = responses.item(i) as? Element ?: continue
            val href = el.getElementsByTagNameNS("*", "href").item(0)?.textContent?.trim().orEmpty()
            if (href.isEmpty()) continue
            val resolved = resolveHref(baseUrl, href)
            if (resolved.trimEnd('/').equals(baseUrl.trimEnd('/'), ignoreCase = true)) continue
            val isCol = el.getElementsByTagNameNS("*", "collection").length > 0
            val disp = el.getElementsByTagNameNS("*", "displayname").item(0)?.textContent?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: decodedName(resolved)
            val ctype = el.getElementsByTagNameNS("*", "getcontenttype").item(0)?.textContent?.trim()
            out += Entry(url = resolved, displayName = disp, isCollection = isCol, contentType = ctype)
        }
        return out
    }

    internal fun resolveHref(baseUrl: String, href: String): String {
        val trimmed = href.trim()
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) {
            return trimmed
        }
        val base = WebDavConfig.normalizeUrl(baseUrl)
        val schemeEnd = base.indexOf("://")
        if (schemeEnd < 0) return trimmed
        val pathStart = base.indexOf('/', schemeEnd + 3)
        val origin = if (pathStart < 0) base else base.substring(0, pathStart)
        return if (trimmed.startsWith("/")) "$origin$trimmed" else "$base/$trimmed"
    }

    private fun decodedName(url: String): String = runCatching {
        URLDecoder.decode(url.trimEnd('/').substringAfterLast('/'), "UTF-8")
    }.getOrDefault(url.trimEnd('/').substringAfterLast('/'))

    private class StreamBody(
        private val stream: InputStream,
        private val length: Long,
        private val mime: MediaType?,
    ) : RequestBody() {
        override fun contentType(): MediaType? = mime
        override fun contentLength(): Long = length
        override fun writeTo(sink: BufferedSink) {
            stream.use { input ->
                input.source().use { src -> sink.writeAll(src) }
            }
        }
    }
}

/**
 * Persistent preferences & runtime controller for Proxy and WebDAV in Revera.
 */
object NetworkAndWebDavPrefs {
    private const val PREFS = "bitchord_network_webdav"
    private const val BACKUP_FILENAME = "revera-cloud-backup.json"

    private fun sp(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun safeSp() = runCatching { sp(Graph.app) }.getOrNull()

    var proxyEnabled by mutableStateOf(safeSp()?.getBoolean("proxy_enabled", false) ?: false)
        private set
    var proxyProtocol by mutableStateOf(
        runCatching { ProxyProtocol.valueOf(safeSp()?.getString("proxy_protocol", "HTTP") ?: "HTTP") }
            .getOrDefault(ProxyProtocol.HTTP),
    )
        private set
    var proxyHost by mutableStateOf(safeSp()?.getString("proxy_host", "").orEmpty())
        private set
    var proxyPort by mutableStateOf(safeSp()?.getInt("proxy_port", 8080) ?: 8080)
        private set
    var proxyUsername by mutableStateOf(safeSp()?.getString("proxy_user", "").orEmpty())
        private set
    var proxyPassword by mutableStateOf(safeSp()?.getString("proxy_pass", "").orEmpty())
        private set

    var webDavUrl by mutableStateOf(safeSp()?.getString("webdav_url", "").orEmpty())
        private set
    var webDavUsername by mutableStateOf(safeSp()?.getString("webdav_user", "").orEmpty())
        private set
    var webDavPassword by mutableStateOf(safeSp()?.getString("webdav_pass", "").orEmpty())
        private set

    private val _webDavTracks = MutableStateFlow<List<LocalTrack>>(emptyList())
    val webDavTracks: StateFlow<List<LocalTrack>> = _webDavTracks.asStateFlow()

    init {
        runCatching {
            ProxyRouter.updateGlobal(currentProxyConfig())
            WebDavAuth.update(webDavUrl, webDavUsername, webDavPassword)
        }
    }

    fun currentProxyConfig(): ProxyConfig = ProxyConfig(
        enabled = proxyEnabled,
        protocol = proxyProtocol,
        host = proxyHost,
        port = proxyPort,
        username = proxyUsername,
        password = proxyPassword,
    ).normalized()

    fun saveProxy(
        context: Context,
        enabled: Boolean,
        protocol: ProxyProtocol,
        host: String,
        port: Int,
        username: String,
        password: String,
    ) {
        proxyEnabled = enabled
        proxyProtocol = protocol
        proxyHost = normalizeProxyHost(host)
        proxyPort = port.coerceIn(0, 65535)
        proxyUsername = username.trim()
        proxyPassword = password
        sp(context).edit()
            .putBoolean("proxy_enabled", proxyEnabled)
            .putString("proxy_protocol", proxyProtocol.name)
            .putString("proxy_host", proxyHost)
            .putInt("proxy_port", proxyPort)
            .putString("proxy_user", proxyUsername)
            .putString("proxy_pass", proxyPassword)
            .apply()
        ProxyRouter.updateGlobal(currentProxyConfig())
    }

    fun saveWebDav(context: Context, url: String, username: String, password: String) {
        webDavUrl = WebDavConfig.normalizeUrl(url)
        webDavUsername = username.trim()
        webDavPassword = password
        sp(context).edit()
            .putString("webdav_url", webDavUrl)
            .putString("webdav_user", webDavUsername)
            .putString("webdav_pass", webDavPassword)
            .apply()
        WebDavAuth.update(webDavUrl, webDavUsername, webDavPassword)
    }

    suspend fun scanWebDavLibrary(): Result<List<LocalTrack>> {
        val res = WebDavClient.listLibrary(webDavUrl, webDavUsername, webDavPassword)
        return res.map { listing ->
            val coversByFolder = listing.images.associateBy {
                it.url.substringBeforeLast('/', "").lowercase(Locale.ROOT)
            }
            val tracks = listing.audio.mapIndexed { idx, entry ->
                val folder = entry.url.substringBeforeLast('/', "")
                val folderName = runCatching {
                    URLDecoder.decode(folder.substringAfterLast('/'), "UTF-8")
                }.getOrDefault(folder.substringAfterLast('/')).ifBlank { "WebDAV Cloud" }
                val rawName = entry.displayName.substringBeforeLast('.')
                val (artist, title) = if (" - " in rawName) {
                    rawName.substringBefore(" - ").trim() to rawName.substringAfter(" - ").trim()
                } else {
                    "WebDAV Library" to rawName.trim()
                }
                val coverUrl = coversByFolder[folder.lowercase(Locale.ROOT)]?.url
                LocalTrack(
                    id = -900_000L - idx,
                    uri = Uri.parse(entry.url),
                    title = title.ifBlank { entry.displayName },
                    artist = artist,
                    album = folderName,
                    durationMs = 0L,
                    artUri = coverUrl?.let(Uri::parse) ?: Uri.EMPTY,
                )
            }
            _webDavTracks.value = tracks
            tracks
        }
    }

    fun playWebDavTrack(index: Int) {
        val list = _webDavTracks.value
        if (index !in list.indices) return
        LocalPlayer.play(
            list = list,
            index = index,
            shuffle = false,
            context = "WebDAV Cloud",
            contextUri = WebDavConfig.BROWSE_ID,
        )
    }

    suspend fun uploadCloudBackup(context: Context): Result<String> {
        val root = WebDavConfig.normalizeUrl(webDavUrl)
        if (!WebDavConfig.isConfigured(root)) {
            return Result.failure(IllegalStateException("Configure WebDAV URL first"))
        }
        val json = ReveraBackup.exportJson(context).toByteArray(Charsets.UTF_8)
        val target = WebDavClient.joinUrl(root, BACKUP_FILENAME)
        return WebDavClient.putBytes(target, json, "application/json", webDavUsername, webDavPassword)
            .map { target }
    }

    suspend fun restoreCloudBackup(context: Context): Result<Int> {
        val root = WebDavConfig.normalizeUrl(webDavUrl)
        if (!WebDavConfig.isConfigured(root)) {
            return Result.failure(IllegalStateException("Configure WebDAV URL first"))
        }
        val target = WebDavClient.joinUrl(root, BACKUP_FILENAME)
        return WebDavClient.getBytes(target, webDavUsername, webDavPassword)
            .map { bytes -> ReveraBackup.importJson(context, bytes.toString(Charsets.UTF_8)) }
    }
}
