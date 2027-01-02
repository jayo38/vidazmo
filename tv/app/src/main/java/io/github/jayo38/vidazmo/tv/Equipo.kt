package io.github.jayo38.vidazmo.tv

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.net.wifi.WifiManager
import android.os.Build
import android.view.Display
import android.view.WindowManager
import android.webkit.WebView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioCapabilities
import org.json.JSONArray
import org.json.JSONObject

/** Qué es este aparato y qué sabe abrir. */
@androidx.annotation.OptIn(UnstableApi::class)
object Equipo {
    private const val MB = 1024L * 1024
    private const val POCA_RAM_MB = 1500

    private class Video(val nombre: String, val mime: String, val ancho: Int, val alto: Int, val diezBits: Boolean)

    private val decodificadores by lazy { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder } }

    /** Los que abre el chip. Por programa irían a tirones, así que no cuentan. */
    private val videos: List<Video> by lazy {
        listOf("h264" to "video/avc", "hevc" to "video/hevc", "vp9" to "video/x-vnd.on2.vp9", "av1" to "video/av01").mapNotNull { (nombre, mime) ->
            decodificadores
                .filter { c -> c.supportedTypes.any { it.equals(mime, true) } && delChip(c) }
                .mapNotNull { c ->
                    runCatching {
                        val puede = c.getCapabilitiesForType(mime)
                        val perfiles = puede.profileLevels.map { it.profile }
                        Video(
                            nombre, mime, puede.videoCapabilities!!.supportedWidths.upper, puede.videoCapabilities!!.supportedHeights.upper,
                            when (nombre) {
                                "hevc" -> CodecProfileLevel.HEVCProfileMain10 in perfiles
                                "vp9" -> CodecProfileLevel.VP9Profile2 in perfiles
                                "av1" -> CodecProfileLevel.AV1ProfileMain10 in perfiles
                                else -> false
                            },
                        )
                    }.getOrNull()
                }
                .maxByOrNull { it.ancho }
        }
    }

    private fun delChip(c: android.media.MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= 29) c.isHardwareAccelerated
        else !c.name.startsWith("OMX.google.", true) && !c.name.startsWith("c2.android.", true)

    private fun memoria(context: Context) = context.getSystemService(ActivityManager::class.java)

    private fun ramMb(context: Context): Int =
        (ActivityManager.MemoryInfo().also(memoria(context)::getMemoryInfo).totalMem / MB).toInt()

    /** Imágenes pequeñas y sin animaciones. El servidor puede corregirlo para un modelo. */
    fun ligero(context: Context): Boolean {
        val corregido = Servidor.ajustes
        return if (corregido.has("ligero") && !corregido.isNull("ligero")) corregido.getBoolean("ligero")
        else memoria(context).isLowRamDevice || ramMb(context) < POCA_RAM_MB
    }

    /** Vídeo que se guarda por delante, en bytes. */
    fun reserva(context: Context): Int {
        val corregida = Servidor.ajustes.optInt("reservaMb")
        val mb = if (corregida > 0) corregida.coerceAtMost(memoria(context).memoryClass / 2) else (memoria(context).memoryClass / 5).coerceIn(16, 32)
        return (mb * MB).toInt()
    }

    @Suppress("DEPRECATION")
    private fun pantalla(context: Context): Display = context.getSystemService(WindowManager::class.java).defaultDisplay

    @Suppress("DEPRECATION")
    private fun hdr(context: Context): List<String> = pantalla(context).hdrCapabilities?.supportedHdrTypes.orEmpty().toList().map {
        when (it) {
            Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION -> "Dolby Vision"
            Display.HdrCapabilities.HDR_TYPE_HDR10 -> "HDR10"
            Display.HdrCapabilities.HDR_TYPE_HLG -> "HLG"
            else -> "HDR10+"
        }
    }

    private fun IntArray?.orEmpty() = this ?: IntArray(0)

    // Lo que no abra el aparato lo abre el decodificador que lleva la app
    private const val SONIDOS = "aac,mp3,flac,opus,vorbis,alac,pcm_s16le,pcm_s24le,ac3,eac3,dts,truehd,mlp"

    /** Los que abre el propio aparato, para la info. */
    private fun sonidos(context: Context): List<String> {
        val salida = AudioCapabilities.getCapabilities(context, AudioAttributes.DEFAULT, null)
        fun abre(mime: String, codificado: Int) =
            salida.supportsEncoding(codificado) || decodificadores.any { c -> c.supportedTypes.any { it.equals(mime, true) } }
        return listOf("aac", "mp3", "flac", "opus", "vorbis", "pcm_s16le", "pcm_s24le") + listOfNotNull(
            "ac3".takeIf { abre("audio/ac3", C.ENCODING_AC3) },
            "eac3".takeIf { abre("audio/eac3", C.ENCODING_E_AC3) },
            "dts".takeIf { abre("audio/vnd.dts", C.ENCODING_DTS) },
            "truehd".takeIf { abre("audio/true-hd", C.ENCODING_DOLBY_TRUEHD) },
        )
    }

    /** Lo que Jellyfin necesita para saber si puede enviar el original. */
    fun perfil(context: Context): JSONObject {
        val sin = Servidor.ajustes.optJSONArray("sinCodecs") ?: JSONArray()
        val malos = (0 until sin.length()).map { sin.getString(it).lowercase() }
        val buenos = videos.filter { it.nombre !in malos }
        val rango = listOfNotNull("SDR", "DOVIWithSDR", "HDR10|HDR10Plus|DOVIWithHDR10".takeIf { "HDR10" in hdr(context) }, "HLG|DOVIWithHLG".takeIf { "HLG" in hdr(context) })
        fun condicion(que: String, como: String, valor: Any) =
            JSONObject().put("Property", que).put("Condition", como).put("Value", valor.toString()).put("IsRequired", false)
        return JSONObject()
            .put("Name", "Vidazmo TV")
            .put("DirectPlayProfiles", JSONArray().put(
                JSONObject().put("Type", "Video").put("Container", "mp4,m4v,mov,mkv,webm,ts")
                    .put("VideoCodec", (buenos.map { it.nombre } + "h264").distinct().joinToString(","))
                    .put("AudioCodec", SONIDOS),
            ))
            .put("TranscodingProfiles", JSONArray().put(
                JSONObject().put("Type", "Video").put("Context", "Streaming").put("Protocol", "hls").put("Container", "ts")
                    .put("VideoCodec", "h264").put("AudioCodec", "aac").put("MaxAudioChannels", "2").put("MinSegments", 1),
            ))
            .put("CodecProfiles", JSONArray(buenos.map { v ->
                JSONObject().put("Type", "Video").put("Codec", v.nombre).put("Conditions", JSONArray()
                    .put(condicion("Width", "LessThanEqual", v.ancho))
                    .put(condicion("VideoBitDepth", "LessThanEqual", if (v.diezBits) 10 else 8))
                    .put(condicion("VideoRangeType", "EqualsAny", rango.joinToString("|"))))
            }))
            // Los de texto los pinta la app. Sin esto, el servidor convierte el vídeo entero para pegarlos en la imagen
            .put("SubtitleProfiles", JSONArray(listOf("srt", "vtt").map { JSONObject().put("Format", it).put("Method", "External") }))
    }

    /** Lo que se envía con el botón. Nunca número de serie, MAC, IP, nombre de la wifi ni cuenta. */
    fun info(context: Context): JSONObject {
        val modo = pantalla(context).mode
        return JSONObject()
            .put("marca", Build.MANUFACTURER)
            .put("modelo", Build.MODEL)
            .put("android", "${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT})")
            .put("webView", runCatching { WebView.getCurrentWebViewPackage()?.versionName }.getOrNull() ?: "no")
            .put("procesador", listOfNotNull(if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else null, Build.HARDWARE, Build.BOARD, Build.SUPPORTED_ABIS.first()).distinct().joinToString(" / "))
            .put("ramMb", ramMb(context))
            .put("memoriaAppMb", memoria(context).memoryClass)
            .put("resolucion", "${modo.physicalWidth}x${modo.physicalHeight} ${modo.refreshRate.toInt()} Hz, ${medidas(context)}")
            .put("hdr", hdr(context).joinToString(", ").ifEmpty { "no" })
            .put("wifi", banda(context))
            .put("app", BuildConfig.VERSION_NAME)
            .put("codecs", JSONArray(videos.map { "${it.nombre} ${it.ancho}x${it.alto}" + if (it.diezBits) " 10 bits" else "" } + sonidos(context)))
    }

    /** Las del aparato, no las que se pone la app (Pantalla.kt). */
    private fun medidas(context: Context): String {
        val r = context.applicationContext.resources
        return "densidad ${r.displayMetrics.densityDpi}, app ${r.displayMetrics.widthPixels}x${r.displayMetrics.heightPixels}, letra ${r.configuration.fontScale}"
    }

    @Suppress("DEPRECATION")
    private fun banda(context: Context): String {
        val red = context.applicationContext.getSystemService(WifiManager::class.java)?.connectionInfo
        return when (val f = red?.frequency ?: -1) {
            in 2_400..2_500 -> "2,4 GHz, ${red?.linkSpeed} Mb/s"
            in 4_900..7_200 -> "${if (f < 5_925) "5" else "6"} GHz, ${red?.linkSpeed} Mb/s"
            else -> "por cable o no se sabe"
        }
    }
}
