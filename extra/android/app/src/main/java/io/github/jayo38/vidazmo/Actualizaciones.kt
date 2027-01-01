package io.github.jayo38.vidazmo

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import androidx.core.net.toUri
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.mobile.BuildConfig
import org.jellyfin.mobile.MainActivity
import org.jellyfin.mobile.R
import org.jellyfin.mobile.player.ui.PlayerFragment
import org.jellyfin.mobile.utils.AndroidVersion
import org.json.JSONObject
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Permite al instalador de Android leer la versión descargada. */
class ArchivoActualizacion : FileProvider()

/** Una versión publicada en GitHub. */
data class Version(
    val numero: Int,
    val nombre: String,
    val cambios: String,
    val enlace: String,
    val tamano: Long,
    val huella: String?,
)

/** Busca versiones nuevas de Vidazmo, las descarga y abre el instalador de Android. */
object Actualizaciones : KoinComponent {
    sealed interface Estado {
        data object SinComprobar : Estado
        data object Buscando : Estado
        data object AlDia : Estado
        data class Disponible(val version: Version) : Estado
        data class Descargando(val version: Version, val porcentaje: Int) : Estado
        data class Descargada(val version: Version) : Estado

        /** [version] es null si lo que ha fallado es la búsqueda. */
        data class Error(val version: Version?) : Estado
    }

    private const val ULTIMA = "https://api.github.com/repos/jayo38/vidazmo/releases/latest"
    private const val DESCARGAS = "https://github.com/jayo38/vidazmo/releases/download/"
    private const val ESPERA_MS = 15_000
    private const val CADA_MS = 12 * 60 * 60 * 1000L
    private const val TROZO = 65_536
    private const val CIEN = 100

    private val context: Context by inject()
    private val ambito = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _estado = MutableStateFlow<Estado>(Estado.SinComprobar)
    val estado: StateFlow<Estado> = _estado

    val instalada: Int = BuildConfig.VERSION_NAME.toIntOrNull() ?: 0
    private val carpeta get() = File(context.cacheDir, "actualizacion")
    private var ultimaBusqueda: Long? = null
    private var instalarAlVolver: Version? = null

    /** Al abrir la app se busca una versión nueva, y otra vez si lleva muchas horas abierta. */
    fun vigilar(activity: MainActivity) {
        activity.lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStop(owner: LifecycleOwner) = ActualizacionSola.alVerse(context, seVe = false)

                override fun onStart(owner: LifecycleOwner) {
                    ActualizacionSola.alVerse(context, seVe = true)
                    val antes = ultimaBusqueda
                    if (!Ajustes.avisarActualizaciones) return
                    if (antes == null || SystemClock.elapsedRealtime() - antes > CADA_MS) buscar(activity, aMano = false)
                }

                override fun onResume(owner: LifecycleOwner) {
                    // Vuelve de dar permiso para instalar
                    val version = instalarAlVolver ?: return
                    instalarAlVolver = null
                    if (puedeInstalar()) instalar(activity, version)
                }
            },
        )
    }

    /** «Comprobar actualizaciones»: si ya se sabe de una, se sigue con ella. */
    fun comprobar(activity: MainActivity) {
        val ahora = _estado.value
        val pendiente = ahora is Estado.Disponible || ahora is Estado.Descargando || ahora is Estado.Descargada ||
            (ahora as? Estado.Error)?.version != null
        if (pendiente) VentanaActualizacion.abrir(activity) else buscar(activity, aMano = true)
    }

    fun buscar(activity: MainActivity, aMano: Boolean) {
        val ahora = _estado.value
        if (ahora is Estado.Buscando || ahora is Estado.Descargando) return
        ultimaBusqueda = SystemClock.elapsedRealtime()
        _estado.value = Estado.Buscando
        ambito.launch {
            val nuevo = try {
                val version = withContext(Dispatchers.IO) {
                    val ultima = consultar()
                    limpiar(ultima.numero)
                    ultima
                }
                when {
                    version.numero <= instalada -> Estado.AlDia
                    archivo(version).exists() -> Estado.Descargada(version)
                    else -> Estado.Disponible(version)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                Timber.w(e, "Vidazmo: no se ha podido buscar actualizaciones")
                ultimaBusqueda = null
                if (aMano) Estado.Error(null) else Estado.SinComprobar
            }
            _estado.value = nuevo
            // Puede ir sola: se descarga y se instala al dejar de usar la app, sin ventanas
            val sola = when (nuevo) {
                is Estado.Disponible -> nuevo.version
                is Estado.Descargada -> nuevo.version
                else -> null
            }?.takeIf { !aMano && ActualizacionSola.permitida(context, archivo(it)) }
            if (sola != null) {
                if (nuevo is Estado.Descargada) ActualizacionSola.lista(context, archivo(sola)) else descargar(sola, sola = true)
                return@launch
            }
            val hayNueva = nuevo is Estado.Disponible || nuevo is Estado.Descargada
            val viendoVideo = activity.supportFragmentManager.fragments.any { it is PlayerFragment }
            if (hayNueva && !activity.isFinishing && !activity.isDestroyed && (aMano || !viendoVideo)) {
                VentanaActualizacion.abrir(activity)
                // Pedida a mano y sin nada sonando: directa, sin más preguntas
                val version = (nuevo as? Estado.Disponible)?.version ?: (nuevo as? Estado.Descargada)?.version
                if (aMano && !viendoVideo && version != null && ActualizacionSola.puede(context, archivo(version)) &&
                    !ActualizacionSola.reproduciendo(context)
                ) {
                    if (nuevo is Estado.Descargada) instalar(activity, version) else descargar(version)
                }
            }
        }
    }

    private fun consultar(): Version {
        val datos = JSONObject(conectar(ULTIMA) { it.inputStream.bufferedReader().readText() })
        val archivos = datos.getJSONArray("assets")
        val apk = (0 until archivos.length()).map(archivos::getJSONObject).first { it.getString("name").endsWith(".apk") }
        val enlace = apk.getString("browser_download_url")
        if (!enlace.startsWith(DESCARGAS)) throw IOException("Enlace inesperado")
        return Version(
            numero = datos.getString("tag_name").removePrefix("v").toInt(),
            nombre = datos.getString("name"),
            // El primer párrafo; el resto es el aviso de app no oficial
            cambios = datos.optString("body").replace("\r", "").substringBefore("\n\n").trim(),
            enlace = enlace,
            tamano = apk.getLong("size"),
            huella = apk.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"),
        )
    }

    fun descargar(version: Version, sola: Boolean = false) {
        if (_estado.value is Estado.Descargando) return
        _estado.value = Estado.Descargando(version, 0)
        ambito.launch {
            _estado.value = try {
                withContext(Dispatchers.IO) { bajar(version) }
                if (sola) ActualizacionSola.lista(context, archivo(version))
                Estado.Descargada(version)
            } catch (e: CancellationException) {
                throw e
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                Timber.w(e, "Vidazmo: no se ha podido descargar la actualización")
                Estado.Error(version)
            }
        }
    }

    private fun bajar(version: Version) {
        carpeta.mkdirs()
        val parte = File(carpeta, "descarga.parte")
        try {
            val huella = MessageDigest.getInstance("SHA-256")
            var leidos = 0L
            conectar(version.enlace) { conexion ->
                conexion.inputStream.use { entrada ->
                    parte.outputStream().use { salida ->
                        val trozo = ByteArray(TROZO)
                        while (true) {
                            val n = entrada.read(trozo)
                            if (n < 0) break
                            salida.write(trozo, 0, n)
                            huella.update(trozo, 0, n)
                            leidos += n
                            _estado.value = Estado.Descargando(version, (leidos * CIEN / version.tamano).toInt().coerceIn(0, CIEN))
                        }
                    }
                }
            }
            val calculada = huella.digest().joinToString("") { "%02x".format(it) }
            if (leidos != version.tamano) throw IOException("Descarga incompleta")
            if (version.huella != null && !calculada.equals(version.huella, ignoreCase = true)) throw IOException("Archivo alterado")
            if (!esVidazmoNueva(parte)) throw IOException("No es una versión nueva de Vidazmo")
            if (!parte.renameTo(archivo(version))) throw IOException("No se puede guardar")
        } finally {
            parte.delete()
        }
    }

    private fun esVidazmoNueva(apk: File): Boolean {
        val info = context.packageManager.getPackageArchiveInfo(apk.path, 0) ?: return false
        return info.packageName == context.packageName && PackageInfoCompat.getLongVersionCode(info) > BuildConfig.VERSION_CODE
    }

    /** Abre el instalador. La primera vez Android pide permiso para que Vidazmo instale. */
    @SuppressLint("InlinedApi")
    fun instalar(activity: Activity, version: Version) {
        val apk = archivo(version)
        if (!apk.exists()) {
            // El sistema puede vaciar la caché
            _estado.value = Estado.Disponible(version)
            return
        }
        // Con el permiso dado, Android 12 o más la instala sin preguntar
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && ActualizacionSola.puede(context, apk)) {
            ambito.launch {
                try {
                    withContext(Dispatchers.IO) { ActualizacionSola.instalar(context, apk, aMano = true) }
                } catch (e: CancellationException) {
                    throw e
                } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                    Timber.w(e, "Vidazmo: instalación directa imposible")
                    abrirInstalador(activity, version, apk)
                }
            }
            return
        }
        abrirInstalador(activity, version, apk)
    }

    @SuppressLint("InlinedApi")
    private fun abrirInstalador(activity: Activity, version: Version, apk: File) {
        val intent = when {
            !AndroidVersion.isAtLeastN -> Intent(Intent.ACTION_VIEW, version.enlace.toUri())
            !puedeInstalar() -> {
                instalarAlVolver = version
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())
            }
            else -> Intent(Intent.ACTION_VIEW)
                .setDataAndType(
                    FileProvider.getUriForFile(context, "${context.packageName}.actualizacion", apk),
                    "application/vnd.android.package-archive",
                )
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            activity.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Timber.w(e, "Vidazmo: no se puede abrir el instalador")
            _estado.value = Estado.Error(version)
        }
    }

    private fun puedeInstalar() = !AndroidVersion.isAtLeastO || context.packageManager.canRequestPackageInstalls()

    private fun archivo(version: Version) = File(carpeta, "Vidazmo-V${version.numero}.apk")

    /** Borra las descargas ya instaladas o superadas. */
    private fun limpiar(ultima: Int) {
        val vale = "Vidazmo-V$ultima.apk".takeIf { ultima > instalada }
        carpeta.listFiles()?.filter { it.name != vale }?.forEach { it.delete() }
    }

    private fun <T> conectar(url: String, leer: (HttpURLConnection) -> T): T {
        val conexion = URL(url).openConnection() as HttpURLConnection
        try {
            conexion.connectTimeout = ESPERA_MS
            conexion.readTimeout = ESPERA_MS
            conexion.setRequestProperty("User-Agent", "Vidazmo")
            if (conexion.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${conexion.responseCode}")
            return leer(conexion)
        } finally {
            conexion.disconnect()
        }
    }
}
