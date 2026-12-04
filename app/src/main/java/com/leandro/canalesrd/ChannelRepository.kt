package com.leandro.canalesrd

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Lista de canales con tres niveles:
 *  1. JSON remoto (GitHub), si hay conexión.
 *  2. Última copia buena descargada (caché en el TiVo).
 *  3. Copia incluida en el APK.
 */
class ChannelRepository(private val context: Context, private val remoteUrl: String) {

    private val cacheFile = File(context.filesDir, "channels_cache.json")

    fun loadLocal(): List<Channel> {
        if (cacheFile.exists()) {
            try {
                val list = parse(cacheFile.readText())
                if (list.isNotEmpty()) return list
            } catch (e: Exception) {
                Log.w(TAG, "Caché de canales inválida", e)
            }
        }
        return try {
            context.assets.open("channels.json").bufferedReader().use { parse(it.readText()) }
        } catch (e: Exception) {
            Log.e(TAG, "No se pudo leer channels.json del APK", e)
            emptyList()
        }
    }

    /** Descarga la lista remota en segundo plano. Llama a onResult solo si es válida. */
    fun refreshRemote(onResult: (List<Channel>) -> Unit) {
        if (remoteUrl.isBlank()) return
        Thread {
            var conn: HttpURLConnection? = null
            try {
                conn = URL(remoteUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 8000
                conn.readTimeout = 8000
                conn.useCaches = false
                if (conn.responseCode == 200) {
                    val text = conn.inputStream.bufferedReader().use { it.readText() }
                    val list = parse(text)
                    if (list.isNotEmpty()) {
                        cacheFile.writeText(text)
                        onResult(list)
                    }
                } else {
                    Log.w(TAG, "Lista remota: HTTP ${conn.responseCode}")
                }
            } catch (e: Exception) {
                Log.w(TAG, "No se pudo descargar la lista remota", e)
            } finally {
                conn?.disconnect()
            }
        }.start()
    }

    companion object {
        private const val TAG = "CanalesRD"

        fun parse(text: String): List<Channel> {
            val trimmed = text.trim()
            val array: JSONArray = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                JSONObject(trimmed).getJSONArray("channels")
            }
            val result = ArrayList<Channel>()
            for (i in 0 until array.length()) {
                try {
                    val o = array.getJSONObject(i)
                    val fb = o.optJSONObject("fallback")
                    result.add(
                        Channel(
                            number = o.getInt("number"),
                            name = o.getString("name"),
                            logo = o.optString("logo", ""),
                            primary = Source(o.optString("type", "hls").lowercase(), o.getString("url")),
                            enabled = o.optBoolean("enabled", true),
                            fallback = fb?.let { Source(it.optString("type", "web").lowercase(), it.getString("url")) }
                        )
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "Canal $i ignorado: entrada mal formada", e)
                }
            }
            return result
        }
    }
}
