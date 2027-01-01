package io.github.jayo38.vidazmo

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** La pared de carteles del último servidor, guardada: al escribir la dirección todavía no hay a quién pedírsela. */
object Portada : KoinComponent {
    private const val ESPERA_MS = 10_000
    private val context: Context by inject()
    private var puesta = ""

    fun archivo(): File? = File(context.filesDir, "portada.jpg").takeIf { it.exists() }

    /** Una vez por servidor y arranque. Si el servidor ya no la da, se quita. */
    fun alDia(direccion: String) {
        if (puesta == direccion) return
        puesta = direccion
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val conexion = URL("${direccion.trimEnd('/')}/Vidazmo/Portada").openConnection() as HttpURLConnection
                conexion.connectTimeout = ESPERA_MS
                conexion.readTimeout = ESPERA_MS
                val destino = File(context.filesDir, "portada.jpg")
                when (conexion.responseCode) {
                    HttpURLConnection.HTTP_OK -> {
                        val nueva = File(context.filesDir, "portada.nueva")
                        conexion.inputStream.use { de -> nueva.outputStream().use { de.copyTo(it) } }
                        nueva.renameTo(destino)
                    }
                    HttpURLConnection.HTTP_NOT_FOUND -> destino.delete()
                }
                conexion.disconnect()
            } catch (e: java.io.IOException) {
                Timber.d(e, "Sin portada")
                puesta = ""
            }
        }
    }
}
