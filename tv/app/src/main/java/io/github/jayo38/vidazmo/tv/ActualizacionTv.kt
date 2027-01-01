package io.github.jayo38.vidazmo.tv

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Comprueba e instala versiones nuevas de Vidazmo TV desde GitHub Releases.
 * Solo mira etiquetas «tv-v<N>» para no pisar ni mezclarse con «latest» de la app del móvil.
 */
object ActualizacionTv {
    private const val REPO = "jayo38/vidazmo"
    private const val PREFIJO_TAG = "tv-v"

    data class VersionTv(val numero: Int, val tag: String, val notas: String, val urlApk: String)

    /** Devuelve la versión más reciente tv-v* si es mayor que BuildConfig.VERSION_CODE, o null. */
    suspend fun buscar(): VersionTv? = withContext(Dispatchers.IO) {
        val c = URL("https://api.github.com/repos/$REPO/releases?per_page=25").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8_000
            c.readTimeout = 8_000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "VidazmoTV/${BuildConfig.VERSION_NAME}")
            if (c.responseCode !in 200..299) return@withContext null
            val arr = JSONArray(c.inputStream.bufferedReader().use { it.readText() })
            var mejor: VersionTv? = null
            for (i in 0 until arr.length()) {
                val r = arr.getJSONObject(i)
                if (r.optBoolean("draft")) continue
                val tag = r.optString("tag_name")
                if (!tag.startsWith(PREFIJO_TAG, ignoreCase = true)) continue
                val num = tag.substring(PREFIJO_TAG.length).takeWhile { it.isDigit() }.toIntOrNull() ?: continue
                if (num <= BuildConfig.VERSION_CODE) continue
                val assets = r.optJSONArray("assets") ?: continue
                var apkUrl = ""
                for (j in 0 until assets.length()) {
                    val a = assets.getJSONObject(j)
                    if (a.optString("name").endsWith(".apk", ignoreCase = true)) {
                        apkUrl = a.optString("browser_download_url")
                        break
                    }
                }
                if (apkUrl.isEmpty()) continue
                if (mejor == null || num > mejor.numero) {
                    mejor = VersionTv(num, tag, r.optString("body").trim(), apkUrl)
                }
            }
            mejor
        } finally {
            c.disconnect()
        }
    }

    /** Descarga el APK en caché interna y abre el instalador del sistema. */
    suspend fun descargarEInstalar(context: Context, version: VersionTv, alProgreso: (Int) -> Unit = {}): Boolean {
        val archivo = withContext(Dispatchers.IO) {
            context.cacheDir.listFiles { f -> f.name.startsWith("vidazmo-tv-") && f.name.endsWith(".apk") }
                ?.forEach { it.delete() }
            val destino = File(context.cacheDir, "vidazmo-tv-${version.tag}.apk")
            val c = URL(version.urlApk).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 10_000
                c.readTimeout = 30_000
                c.instanceFollowRedirects = true
                c.setRequestProperty("User-Agent", "VidazmoTV/${BuildConfig.VERSION_NAME}")
                if (c.responseCode !in 200..299) return@withContext null
                val total = c.contentLengthLong
                var bajado = 0L
                val buf = ByteArray(16_384)
                c.inputStream.use { entrada ->
                    destino.outputStream().use { salida ->
                        while (true) {
                            val n = entrada.read(buf)
                            if (n < 0) break
                            salida.write(buf, 0, n)
                            bajado += n
                            if (total > 0) alProgreso(((bajado * 100) / total).toInt())
                        }
                    }
                }
                destino
            } finally {
                c.disconnect()
            }
        } ?: return false

        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            val permiso = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(permiso)
            return false
        }

        val uri = FileProvider.getUriForFile(context, "${context.packageName}.archivos", archivo)
        val instalar = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(instalar)
        return true
    }
}
