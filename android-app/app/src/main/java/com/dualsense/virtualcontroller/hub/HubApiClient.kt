package com.dualsense.virtualcontroller.hub

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors

data class PcGameItem(
    val id: String,
    val name: String,
    val exePath: String,
    val category: String,
    val source: String
)

data class PcBrowseEntry(
    val name: String,
    val fullPath: String,
    val isDir: Boolean
)

data class PcBrowseResult(
    val currentPath: String,
    val parentPath: String?,
    val entries: List<PcBrowseEntry>
)

data class PcLibrarySnapshot(
    val pcName: String,
    val runningGameId: String?,
    val watchFolders: List<String>,
    val games: List<PcGameItem>
)

class HubApiClient {

    private val executor = Executors.newFixedThreadPool(4)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val imageCache = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun clearImageCache() {
        imageCache.evictAll()
    }

    fun fetchLibraryRawJson(
        ip: String,
        port: Int,
        callback: (Result<String>) -> Unit
    ) {
        executor.execute {
            val res = runCatching {
                httpRequest("GET", "http://$ip:$port/api/games", null)
            }
            mainHandler.post { callback(res) }
        }
    }

    fun browsePcRawJson(
        ip: String,
        port: Int,
        path: String,
        callback: (Result<String>) -> Unit
    ) {
        executor.execute {
            val res = runCatching {
                val encoded = URLEncoder.encode(path, "UTF-8")
                httpRequest("GET", "http://$ip:$port/api/browse?path=$encoded", null)
            }
            mainHandler.post { callback(res) }
        }
    }

    fun fetchLibrary(
        ip: String,
        port: Int,
        callback: (Result<PcLibrarySnapshot>) -> Unit
    ) {
        executor.execute {
            val res = runCatching {
                val jsonText = httpRequest("GET", "http://$ip:$port/api/games", null)
                val obj = JSONObject(jsonText)
                val pcName = obj.optString("pcName", ip)
                val runningId = obj.optString("runningGameId", "").ifBlank { null }
                val foldersArr = obj.optJSONArray("watchFolders") ?: JSONArray()
                val folders = mutableListOf<String>()
                for (i in 0 until foldersArr.length()) {
                    folders.add(foldersArr.optString(i))
                }
                val gamesArr = obj.optJSONArray("games") ?: JSONArray()
                val games = mutableListOf<PcGameItem>()
                for (i in 0 until gamesArr.length()) {
                    val g = gamesArr.getJSONObject(i)
                    games.add(
                        PcGameItem(
                            id = g.optString("id"),
                            name = g.optString("name"),
                            exePath = g.optString("exePath"),
                            category = g.optString("category", "Ação"),
                            source = g.optString("source", "Manual")
                        )
                    )
                }
                PcLibrarySnapshot(pcName, runningId, folders, games)
            }
            mainHandler.post { callback(res) }
        }
    }

    fun fetchImage(
        ip: String,
        port: Int,
        urlPath: String,
        cacheKey: String,
        maxDimension: Int,
        callback: (Bitmap?) -> Unit
    ) {
        val cached = imageCache.get(cacheKey)
        if (cached != null && !cached.isRecycled) {
            callback(cached)
            return
        }
        executor.execute {
            val bmp = try {
                val url = URL("http://$ip:$port$urlPath")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 2500
                    readTimeout = 3500
                    requestMethod = "GET"
                }
                try {
                    if (conn.responseCode == 200) {
                        val raw = conn.inputStream.use { input ->
                            val out = ByteArrayOutputStream()
                            val buf = ByteArray(8192)
                            while (true) {
                                val r = input.read(buf)
                                if (r <= 0) break
                                out.write(buf, 0, r)
                            }
                            out.toByteArray()
                        }
                        decodeSampledBitmap(raw, maxDimension)
                    } else null
                } finally {
                    conn.disconnect()
                }
            } catch (_: Throwable) {
                null
            }
            if (bmp != null) {
                imageCache.put(cacheKey, bmp)
            }
            mainHandler.post { callback(bmp) }
        }
    }

    fun launchGame(
        ip: String,
        port: Int,
        gameId: String,
        callback: (ok: Boolean, message: String) -> Unit
    ) {
        executor.execute {
            var ok = false
            var msg = "Falha ao abrir jogo no PC."
            try {
                val resp = httpRequest("POST", "http://$ip:$port/api/launch/$gameId", "{}")
                val obj = JSONObject(resp)
                ok = obj.optBoolean("ok", false)
                msg = obj.optString("message", msg)
            } catch (t: Throwable) {
                msg = t.message ?: msg
            }
            mainHandler.post { callback(ok, msg) }
        }
    }

    fun stopRunningGame(ip: String, port: Int, callback: (Boolean) -> Unit) {
        executor.execute {
            val ok = try {
                val resp = httpRequest("POST", "http://$ip:$port/api/stop-game", "{}")
                JSONObject(resp).optBoolean("ok", true)
            } catch (_: Throwable) {
                false
            }
            mainHandler.post { callback(ok) }
        }
    }

    fun addGame(
        ip: String,
        port: Int,
        name: String,
        exePath: String,
        category: String,
        callback: (ok: Boolean, message: String) -> Unit
    ) {
        executor.execute {
            var ok = false
            var msg = "Erro ao adicionar jogo."
            try {
                val body = JSONObject().apply {
                    put("name", name)
                    put("exePath", exePath)
                    put("category", category)
                }.toString()
                val resp = httpRequest("POST", "http://$ip:$port/api/games/add", body)
                val obj = JSONObject(resp)
                ok = obj.optBoolean("ok", false)
                msg = obj.optString("message", if (ok) "Jogo adicionado!" else msg)
            } catch (t: Throwable) {
                msg = t.message ?: msg
            }
            mainHandler.post { callback(ok, msg) }
        }
    }

    fun addWatchFolder(
        ip: String,
        port: Int,
        folderPath: String,
        callback: (ok: Boolean, addedCount: Int) -> Unit
    ) {
        executor.execute {
            var ok = false
            var added = 0
            try {
                val body = JSONObject().apply {
                    put("folderPath", folderPath)
                }.toString()
                val resp = httpRequest("POST", "http://$ip:$port/api/folders/add", body)
                val obj = JSONObject(resp)
                ok = obj.optBoolean("ok", false)
                added = obj.optInt("added", 0)
            } catch (_: Throwable) {
            }
            mainHandler.post { callback(ok, added) }
        }
    }

    fun removeWatchFolder(
        ip: String,
        port: Int,
        folderPath: String,
        callback: (Boolean) -> Unit
    ) {
        executor.execute {
            val ok = try {
                val body = JSONObject().apply {
                    put("folderPath", folderPath)
                }.toString()
                val resp = httpRequest("POST", "http://$ip:$port/api/folders/delete", body)
                JSONObject(resp).optBoolean("ok", false)
            } catch (_: Throwable) {
                false
            }
            mainHandler.post { callback(ok) }
        }
    }

    fun rescanWatchFolders(
        ip: String,
        port: Int,
        callback: (ok: Boolean, added: Int) -> Unit
    ) {
        executor.execute {
            var ok = false
            var added = 0
            try {
                val resp = httpRequest("POST", "http://$ip:$port/api/folders/rescan", "{}")
                val obj = JSONObject(resp)
                ok = obj.optBoolean("ok", false)
                added = obj.optInt("added", 0)
            } catch (_: Throwable) {
            }
            mainHandler.post { callback(ok, added) }
        }
    }

    fun deleteGame(ip: String, port: Int, gameId: String, callback: (Boolean) -> Unit) {
        executor.execute {
            val ok = try {
                val resp = httpRequest("POST", "http://$ip:$port/api/games/delete/$gameId", "{}")
                JSONObject(resp).optBoolean("ok", false)
            } catch (_: Throwable) {
                false
            }
            mainHandler.post { callback(ok) }
        }
    }

    fun scanSteam(ip: String, port: Int, callback: (ok: Boolean, added: Int) -> Unit) {
        executor.execute {
            var ok = false
            var added = 0
            try {
                val resp = httpRequest("POST", "http://$ip:$port/api/scan-steam", "{}")
                val obj = JSONObject(resp)
                ok = obj.optBoolean("ok", false)
                added = obj.optInt("added", 0)
            } catch (_: Throwable) {
            }
            mainHandler.post { callback(ok, added) }
        }
    }

    fun browsePc(ip: String, port: Int, path: String, callback: (Result<PcBrowseResult>) -> Unit) {
        executor.execute {
            val res = runCatching {
                val encoded = URLEncoder.encode(path, "UTF-8")
                val resp = httpRequest("GET", "http://$ip:$port/api/browse?path=$encoded", null)
                val obj = JSONObject(resp)
                val current = obj.optString("currentPath", "")
                val parent = if (obj.isNull("parentPath")) null else obj.optString("parentPath")
                val arr = obj.optJSONArray("entries") ?: JSONArray()
                val entries = mutableListOf<PcBrowseEntry>()
                for (i in 0 until arr.length()) {
                    val e = arr.getJSONObject(i)
                    entries.add(
                        PcBrowseEntry(
                            name = e.optString("name"),
                            fullPath = e.optString("fullPath"),
                            isDir = e.optBoolean("isDir", false)
                        )
                    )
                }
                PcBrowseResult(current, parent, entries)
            }
            mainHandler.post { callback(res) }
        }
    }

    fun shutdown() {
        executor.shutdownNow()
    }

    private fun httpRequest(method: String, urlStr: String, jsonBody: String?): String {
        val url = URL(urlStr)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 2500
            readTimeout = 4500
            useCaches = false
            if (jsonBody != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (jsonBody != null) {
                OutputStreamWriter(conn.outputStream, StandardCharsets.UTF_8).use { w ->
                    w.write(jsonBody)
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream ?: conn.inputStream
            BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { br ->
                val sb = StringBuilder()
                while (true) {
                    val line = br.readLine() ?: break
                    sb.append(line)
                }
                return sb.toString()
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun decodeSampledBitmap(raw: ByteArray, maxDim: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, opts)
        var sample = 1
        while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(raw, 0, raw.size, decodeOpts)
    }
}
