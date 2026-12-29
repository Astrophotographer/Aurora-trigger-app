package com.chanuk.auroratrigger.share

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.chanuk.auroratrigger.ui.isEnglish
import com.chanuk.auroratrigger.ui.stringsFor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Collections
import java.util.concurrent.Executors

/**
 * Snapshot of the tiny local share server, exposed to the UI.
 *
 * `url` is null while the server is off OR while no usable Wi-Fi / hotspot IPv4 address exists.
 */
data class ShareServerState(
    val running: Boolean = false,
    val port: Int = 0,
    val localIp: String? = null,
    val url: String? = null,
    val error: String? = null,
    val latestName: String? = null,
    val latestTimeMs: Long? = null,
    val recentCount: Int = 0,
    val requestsServed: Int = 0,
)

/**
 * Zero-dependency local HTTP server (plain java.net.ServerSocket) that lets another device on the
 * SAME Wi-Fi network / phone hotspot pull the latest aurora JPEG.
 *
 * It only listens while the user explicitly turns it on from the QR dialog — nothing runs (and no
 * socket is opened) while it is off. No data leaves the local network: the server binds to the
 * phone's local interfaces and is reachable only by devices on that network.
 *
 * Routes:
 *   GET /                  → tiny mobile HTML page (latest photo + last 10 shots)
 *   GET /latest.jpg        → raw JPEG of the newest shot in Pictures/AuroraTrigger (`?dl=1` = attachment)
 *   GET /photo/<index>     → raw JPEG of a recent shot (0 = newest), `?thumb=1` = downscaled preview
 */
class LocalQrShareServer(private val context: Context) {

    private val _state = MutableStateFlow(ShareServerState())
    val state: StateFlow<ShareServerState> = _state.asStateFlow()

    /** UI language ("ko" / "en") — the served download page uses the same language as the app. */
    @Volatile private var lang: String = "ko"

    /** Sets the language used by the served HTML page and HTTP error messages. */
    fun setLanguage(language: String) {
        lang = if (isEnglish(language)) "en" else "ko"
    }

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var acceptThread: Thread? = null
    private val statusExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "qr-share-status").apply { isDaemon = true }
    }

    data class ShareShot(
        val index: Int,
        val uri: Uri,
        val name: String,
        val timeMs: Long,
        val sizeBytes: Long,
    )

    // ------------------------------------------------------------------ lifecycle

    /** Starts the server on the first free port in 8080..8085. Idempotent. */
    @Synchronized
    fun start(): ShareServerState {
        if (_state.value.running) {
            refreshStatus()
            return _state.value
        }
        var bound: ServerSocket? = null
        var chosenPort = 0
        var lastError: Throwable? = null
        for (port in PORT_RANGE) {
            val s = ServerSocket()
            try {
                s.reuseAddress = true
                s.bind(InetSocketAddress(port), 8)
                bound = s
                chosenPort = port
                break
            } catch (t: Throwable) {
                lastError = t
                runCatching { s.close() }
            }
        }
        if (bound == null) {
            val t = stringsFor(lang)
            val st = _state.value.copy(
                running = false,
                port = 0,
                localIp = null,
                url = null,
                error = t.sharePortErrorFmt.format(PORT_RANGE.first, PORT_RANGE.last, lastError?.message ?: t.sharePortUnknown),
            )
            _state.value = st
            return st
        }
        serverSocket = bound
        val ip = discoverLocalIpv4()
        _state.value = ShareServerState(
            running = true,
            port = chosenPort,
            localIp = ip,
            url = ip?.let { "http://$it:$chosenPort/" },
            error = null,
            requestsServed = _state.value.requestsServed,
        )
        val t = Thread({ acceptLoop(bound) }, "qr-share-accept").apply {
            isDaemon = true
            start()
        }
        acceptThread = t
        refreshStatus()
        return _state.value
    }

    /** Closes the listening socket and stops accepting connections. */
    @Synchronized
    fun stop(): ShareServerState {
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptThread?.interrupt()
        acceptThread = null
        val st = _state.value.copy(
            running = false,
            port = 0,
            localIp = null,
            url = null,
            error = null,
        )
        _state.value = st
        return st
    }

    /**
     * Re-reads the phone's current local IPv4 (Wi-Fi / hotspot) and the latest saved shot, off the
     * main thread. Cheap enough to poll every couple of seconds while the QR dialog is visible.
     */
    fun refreshStatus() {
        if (!_state.value.running) return
        runCatching {
            statusExecutor.execute {
                if (!_state.value.running) return@execute
                val ip = discoverLocalIpv4()
                val shots = queryShots(GALLERY_LIMIT)
                val latest = shots.firstOrNull()
                _state.update { cur ->
                    if (!cur.running) cur
                    else cur.copy(
                        localIp = ip,
                        url = ip?.let { "http://$it:${cur.port}/" },
                        latestName = latest?.name,
                        latestTimeMs = latest?.timeMs,
                        recentCount = shots.size,
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------------ accept loop

    private fun acceptLoop(server: ServerSocket) {
        while (!server.isClosed) {
            val client = try {
                server.accept()
            } catch (_: Throwable) {
                break
            }
            Thread({ handleClient(client) }, "qr-share-client").apply {
                isDaemon = true
                start()
            }
        }
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = SOCKET_TIMEOUT_MS
            val input = BufferedInputStream(socket.getInputStream())
            val requestLine = readHttpLine(input) ?: return
            // Consume the remaining request headers (we only need the request line).
            while (true) {
                val line = readHttpLine(input) ?: break
                if (line.isEmpty()) break
            }
            val parts = requestLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val target = parts[1]
            val path = target.substringBefore('?')
            val query = parseQuery(target.substringAfter('?', ""))
            val head = method == "HEAD"
            val out = socket.getOutputStream()

            if (method != "GET" && method != "HEAD") {
                writeBytes(out, 405, "Method Not Allowed", "text/plain; charset=utf-8", "GET only".toByteArray(), head = false)
                return
            }
            when {
                path == "/" || path == "/index.html" -> {
                    writeBytes(out, 200, "OK", "text/html; charset=utf-8", buildIndexHtml().toByteArray(Charsets.UTF_8), head = head)
                }
                path == "/latest.jpg" -> serveShot(out, index = 0, download = query["dl"] == "1", thumb = false, head = head)
                path.startsWith("/photo/") -> {
                    val idx = path.removePrefix("/photo/").toIntOrNull()
                    if (idx == null || idx < 0) {
                        writeBytes(out, 404, "Not Found", "text/plain; charset=utf-8", "Not found".toByteArray(), head = head)
                    } else {
                        serveShot(out, index = idx, download = query["dl"] == "1", thumb = query["thumb"] == "1", head = head)
                    }
                }
                path == "/favicon.ico" -> writeBytes(out, 204, "No Content", "image/x-icon", ByteArray(0), head = head)
                else -> writeBytes(out, 404, "Not Found", "text/plain; charset=utf-8", "Not found".toByteArray(), head = head)
            }
            runCatching { out.flush() }
        } catch (_: Throwable) {
            // Client went away / timed out — nothing to do.
        } finally {
            runCatching { socket.close() }
            _state.update { it.copy(requestsServed = it.requestsServed + 1) }
        }
    }

    private fun serveShot(out: OutputStream, index: Int, download: Boolean, thumb: Boolean, head: Boolean) {
        val shots = queryShots(GALLERY_LIMIT)
        val shot = shots.getOrNull(index)
        if (shot == null) {
            val msg = stringsFor(lang).webErrNoPhoto
            writeBytes(out, 404, "Not Found", "text/plain; charset=utf-8", msg.toByteArray(Charsets.UTF_8), head = head)
            return
        }
        val raw = readShotBytes(shot)
        if (raw == null) {
            writeBytes(out, 500, "Internal Server Error", "text/plain; charset=utf-8", stringsFor(lang).webErrReadFail.toByteArray(Charsets.UTF_8), head = head)
            return
        }
        val body = if (thumb) makeThumb(raw) else raw
        val disposition = if (download) {
            val safe = shot.name.replace("\"", "").replace("\r", "").replace("\n", "")
            "Content-Disposition: attachment; filename=\"$safe\"\r\n"
        } else {
            ""
        }
        writeBytes(out, 200, "OK", "image/jpeg", body, extraHeaders = disposition, head = head)
    }

    // ------------------------------------------------------------------ photo source (MediaStore)

    /**
     * Recent shots saved by the app into Pictures/AuroraTrigger, newest first.
     * Android 10+ reads through MediaStore (own media needs no storage permission);
     * Android 8–9 falls back to the public Pictures/AuroraTrigger folder.
     */
    fun queryShots(limit: Int): List<ShareShot> {
        val out = ArrayList<ShareShot>()
        try {
            val resolver = context.contentResolver
            val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            val idCol = MediaStore.Images.Media._ID
            val nameCol = MediaStore.Images.Media.DISPLAY_NAME
            val timeCol = MediaStore.Images.Media.DATE_MODIFIED
            val sizeCol = MediaStore.Images.Media.SIZE
            val projection = arrayOf(idCol, nameCol, timeCol, sizeCol)
            val selection: String
            val args: Array<String>
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                selection = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
                args = arrayOf("${Environment.DIRECTORY_PICTURES}/AuroraTrigger%")
            } else {
                @Suppress("DEPRECATION")
                selection = "${MediaStore.Images.Media.DATA} LIKE ?"
                args = arrayOf("%/${Environment.DIRECTORY_PICTURES}/AuroraTrigger/%")
            }
            val sort = "$timeCol DESC, $idCol DESC"
            resolver.query(collection, projection, selection, args, sort)?.use { c ->
                val iId = c.getColumnIndexOrThrow(idCol)
                val iName = c.getColumnIndexOrThrow(nameCol)
                val iTime = c.getColumnIndexOrThrow(timeCol)
                val iSize = c.getColumnIndexOrThrow(sizeCol)
                while (c.moveToNext() && out.size < limit) {
                    val id = c.getLong(iId)
                    val uri = ContentUris.withAppendedId(collection, id)
                    val name = c.getString(iName) ?: "Aurora_$id.jpg"
                    val seconds = c.getLong(iTime)
                    out += ShareShot(
                        index = out.size,
                        uri = uri,
                        name = name,
                        timeMs = if (seconds > 0) seconds * 1000L else 0L,
                        sizeBytes = c.getLong(iSize),
                    )
                }
            }
        } catch (_: Throwable) {
            // fall through to the directory scan below
        }
        if (out.isEmpty() && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            try {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "AuroraTrigger")
                dir.listFiles { f -> f.isFile && f.name.endsWith(".jpg", ignoreCase = true) }
                    ?.sortedByDescending { it.lastModified() }
                    ?.take(limit)
                    ?.forEachIndexed { i, f ->
                        out += ShareShot(i, Uri.fromFile(f), f.name, f.lastModified(), f.length())
                    }
            } catch (_: Throwable) {
            }
        }
        return out
    }

    private fun readShotBytes(shot: ShareShot): ByteArray? = try {
        context.contentResolver.openInputStream(shot.uri)?.use { it.readBytes() }
    } catch (_: Throwable) {
        null
    }

    private fun makeThumb(jpeg: ByteArray, maxEdge: Int = THUMB_MAX_EDGE): ByteArray {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
            val w = bounds.outWidth
            val h = bounds.outHeight
            var sample = 1
            if (w > 0 && h > 0) {
                while (w / (sample * 2) >= maxEdge && h / (sample * 2) >= maxEdge) sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, opts) ?: return jpeg
            val scaled = if (maxOf(bmp.width, bmp.height) > maxEdge) {
                val scale = maxEdge.toFloat() / maxOf(bmp.width, bmp.height).toFloat()
                Bitmap.createScaledBitmap(
                    bmp,
                    (bmp.width * scale).toInt().coerceAtLeast(1),
                    (bmp.height * scale).toInt().coerceAtLeast(1),
                    true,
                )
            } else {
                bmp
            }
            val bos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 80, bos)
            if (scaled !== bmp) scaled.recycle()
            bmp.recycle()
            bos.toByteArray()
        } catch (_: Throwable) {
            jpeg
        }
    }

    // ------------------------------------------------------------------ HTML page

    private fun buildIndexHtml(): String {
        val t = stringsFor(lang)
        val shots = queryShots(GALLERY_LIMIT)
        val latest = shots.firstOrNull()
        val sb = StringBuilder()
        sb.append("<!DOCTYPE html><html lang=\"").append(if (isEnglish(lang)) "en" else "ko").append("\"><head><meta charset=\"utf-8\">")
        sb.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
        sb.append("<title>").append(t.webPageTitle).append("</title><style>")
        sb.append(CSS)
        sb.append("</style></head><body>")
        sb.append("<header><div class=\"brand\">🌌 Aurora Trigger</div>")
        sb.append("<div class=\"sub\">").append(t.webSubtitle).append("</div></header>")
        sb.append("<main>")

        if (latest == null) {
            sb.append("<div class=\"card\"><div class=\"empty\">")
            sb.append(t.webEmptyHtml)
            sb.append("</div></div>")
        } else {
            val cacheKey = Uri.encode(latest.name)
            sb.append("<div class=\"card\">")
            sb.append("<img class=\"shot\" alt=\"").append(t.webAltLatest).append("\" src=\"/latest.jpg?v=").append(cacheKey).append("\">")
            sb.append("<div class=\"name\">").append(escapeHtml(latest.name)).append("</div>")
            sb.append("<div class=\"meta\">").append(formatTime(latest.timeMs)).append(" · ")
                .append(formatSize(latest.sizeBytes)).append("</div>")
            sb.append("<a class=\"btn\" href=\"/latest.jpg?dl=1\">").append(t.webDownloadBtn).append("</a>")
            sb.append("</div>")

            sb.append("<h2>").append(t.webRecentFmt.format(shots.size)).append("</h2><div class=\"grid\">")
            shots.forEach { s ->
                val key = Uri.encode(s.name)
                sb.append("<a class=\"tile\" href=\"/photo/").append(s.index).append("?dl=1\">")
                sb.append("<img loading=\"lazy\" alt=\"").append(escapeHtml(s.name))
                    .append("\" src=\"/photo/").append(s.index).append("?thumb=1&v=").append(key).append("\">")
                sb.append("<div>").append(escapeHtml(s.name)).append("</div>")
                sb.append("<div class=\"t\">").append(formatTime(s.timeMs)).append(" · ")
                    .append(formatSize(s.sizeBytes)).append("</div></a>")
            }
            sb.append("</div>")
        }

        sb.append("<div class=\"note\">").append(t.webNoteHtml)
        sb.append("<a class=\"refresh\" href=\"/\">").append(t.webRefresh).append("</a></div>")
        sb.append("</main></body></html>")
        return sb.toString()
    }

    private fun formatTime(ms: Long): String =
        if (ms <= 0L) "-" else TIME_FMT.format(Instant.ofEpochMilli(ms))

    private fun formatSize(bytes: Long): String = when {
        bytes <= 0L -> "-"
        bytes >= 1_048_576L -> "%.1f MB".format(bytes / 1_048_576.0)
        bytes >= 1024L -> "%.0f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun escapeHtml(s: String): String = buildString(s.length) {
        for (ch in s) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    // ------------------------------------------------------------------ HTTP helpers

    private fun readHttpLine(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (buf.size() == 0) null else buf.toString("UTF-8")
            if (b == '\n'.code) {
                val bytes = buf.toByteArray()
                val len = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.UTF_8)
            }
            buf.write(b)
            if (buf.size() > 8192) return null
        }
    }

    private fun parseQuery(query: String): Map<String, String> {
        if (query.isEmpty()) return emptyMap()
        val out = HashMap<String, String>()
        query.split('&').forEach { pair ->
            if (pair.isEmpty()) return@forEach
            val k = pair.substringBefore('=')
            val v = pair.substringAfter('=', "")
            out[runCatching { URLDecoder.decode(k, "UTF-8") }.getOrDefault(k)] =
                runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
        }
        return out
    }

    private fun writeBytes(
        out: OutputStream,
        status: Int,
        reason: String,
        contentType: String,
        body: ByteArray,
        extraHeaders: String = "",
        head: Boolean = false,
    ) {
        val header = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Connection: close\r\n")
            append("Cache-Control: no-store\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append(extraHeaders)
            append("\r\n")
        }
        out.write(header.toByteArray(Charsets.UTF_8))
        if (!head && body.isNotEmpty()) out.write(body)
        out.flush()
    }

    // ------------------------------------------------------------------ network discovery

    companion object {
        val PORT_RANGE = 8080..8085
        const val GALLERY_LIMIT = 10
        private const val SOCKET_TIMEOUT_MS = 8000
        private const val THUMB_MAX_EDGE = 480

        private val TIME_FMT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())

        private const val CSS =
            ":root{color-scheme:dark}*{box-sizing:border-box}" +
                "body{margin:0;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',Roboto,'Noto Sans KR',sans-serif;background:#070b12;color:#e8f1ee}" +
                "header{padding:16px 16px 4px;display:flex;align-items:baseline;gap:8px}" +
                ".brand{font-size:18px;font-weight:700}" +
                ".sub{font-size:11px;color:#7f8c99;margin-left:auto}" +
                "main{padding:8px 16px 32px;max-width:560px;margin:0 auto}" +
                ".card{background:#0e1622;border:1px solid #1c2a3a;border-radius:16px;padding:12px;margin-bottom:16px}" +
                ".shot{width:100%;border-radius:10px;display:block;background:#000}" +
                ".name{font-size:13px;font-weight:600;margin-top:10px;word-break:break-all}" +
                ".meta{font-size:12px;color:#8fa0b2;margin-top:2px}" +
                ".btn{display:block;text-align:center;margin-top:12px;padding:14px;border-radius:12px;background:#39ff9a;color:#03170d;font-weight:700;text-decoration:none;font-size:16px}" +
                ".btn:active{opacity:.8}" +
                "h2{font-size:14px;color:#9fb0c0;margin:18px 0 8px}" +
                ".grid{display:grid;grid-template-columns:repeat(2,1fr);gap:10px}" +
                ".tile{display:block;background:#0e1622;border:1px solid #1c2a3a;border-radius:12px;overflow:hidden;text-decoration:none;color:inherit}" +
                ".tile img{width:100%;aspect-ratio:4/3;object-fit:cover;display:block;background:#000}" +
                ".tile div{padding:5px 8px 0;font-size:11px;color:#b8c7d4;word-break:break-all}" +
                ".tile .t{color:#6f8092;font-size:10px;padding-bottom:6px}" +
                ".empty{color:#8fa0b2;font-size:14px;padding:24px 0;text-align:center;line-height:1.6}" +
                ".note{font-size:11px;color:#6f8092;margin-top:18px;line-height:1.6}" +
                ".refresh{color:#39ff9a;text-decoration:none}"

        /**
         * Finds the phone's non-loopback IPv4 address, preferring Wi-Fi (`wlan*`, `swlan*`) and
         * Android mobile-hotspot interfaces (`ap*`, `softap*`, `swlan*`) over USB tethering etc.
         * Cellular interfaces (`rmnet*`, `ccmni*`) are skipped: they are not reachable from a
         * laptop on the hotspot/Wi-Fi.
         */
        fun discoverLocalIpv4(): String? {
            val found = ArrayList<Pair<String, String>>()
            try {
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return null
                for (nif in Collections.list(ifaces)) {
                    val name = nif.name.lowercase()
                    if (!nif.isUp || nif.isLoopback) continue
                    if (name.startsWith("rmnet") || name.startsWith("ccmni") || name.startsWith("tun") ||
                        name.startsWith("dummy") || name.startsWith("p2p")
                    ) continue
                    for (addr in Collections.list(nif.inetAddresses)) {
                        if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress &&
                            addr.isSiteLocalAddress
                        ) {
                            val host = addr.hostAddress ?: continue
                            found += name to host
                        }
                    }
                }
            } catch (_: Throwable) {
                return null
            }
            if (found.isEmpty()) return null

            fun score(name: String, ip: String): Int {
                var s = 0
                when {
                    name.startsWith("wlan") || name.startsWith("swlan") -> s += 100
                    name.startsWith("ap") || name.startsWith("softap") || name.startsWith("wifi") -> s += 90
                    name.startsWith("rndis") || name.startsWith("usb") -> s += 60
                    name.startsWith("eth") -> s += 50
                }
                if (ip.startsWith("192.168.")) s += 20
                else if (ip.startsWith("10.")) s += 15
                else if (ip.startsWith("172.")) s += 10
                return s
            }

            return found.maxByOrNull { score(it.first, it.second) }?.second
        }
    }
}
