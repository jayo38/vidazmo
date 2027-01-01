package io.github.jayo38.vidazmo

import android.content.Context
import android.content.SharedPreferences.OnSharedPreferenceChangeListener
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Environment
import android.os.SystemClock
import android.system.ErrnoException
import android.system.OsConstants
import androidx.core.content.FileProvider
import androidx.core.content.getSystemService
import androidx.core.net.toFile
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jellyfin.mobile.MainActivity
import org.jellyfin.mobile.R
import org.jellyfin.mobile.app.AppPreferences
import org.jellyfin.mobile.data.dao.DownloadDao
import org.jellyfin.mobile.data.entity.DownloadFiles
import org.jellyfin.mobile.downloads.DownloadFileType
import org.jellyfin.mobile.downloads.DownloadMethod
import org.jellyfin.mobile.downloads.DownloadStatus
import org.jellyfin.mobile.downloads.DownloadWorker
import org.jellyfin.mobile.utils.AndroidVersion
import org.jellyfin.mobile.utils.Constants
import org.jellyfin.sdk.model.UUID
import org.json.JSONObject
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import java.io.File

/** El servidor ha contestado que no: volver a pedirlo no lo arregla. */
class RespuestaMala(val codigo: Int) : Exception("HTTP $codigo")

/** A qué velocidad baja, suavizada para que el tiempo que queda no salte. */
class Ritmo(private var ms: Long, private var bytes: Long) {
    private var velocidad = 0.0
    private var medidas = 0

    /** Falso si es demasiado pronto para volver a medir. */
    fun apuntar(ahora: Long, bajado: Long): Boolean {
        if (ahora - ms < CADA_MS) return false
        val nueva = (bajado - bytes) * MS_POR_SEGUNDO / (ahora - ms)
        velocidad = if (medidas++ == 0) nueva else velocidad * (1 - PESO) + nueva * PESO
        ms = ahora
        bytes = bajado
        return true
    }

    fun segundos(falta: Long): Long? = if (medidas < MINIMAS || velocidad < 1) null else (falta / velocidad).toLong()

    private companion object {
        const val CADA_MS = 500L
        const val MS_POR_SEGUNDO = 1000.0
        const val PESO = 0.15
        const val MINIMAS = 6
    }
}

/** Lo que Jellyfin no cuenta de sus descargas: cuánto llevan, qué esperan y por qué fallan. Y que sigan solas. */
object Descargas : KoinComponent {
    enum class Estado { HECHA, BAJANDO, PREPARANDO, COLA, SIN_RED, ESPERA_WIFI, ITINERANCIA, SIN_SERVIDOR, PAUSA, ERROR }

    data class Avance(val id: Long, val bajado: Long, val total: Long, val segundos: Long?) {
        val parte get() = if (total > 0) bajado.toFloat() / total else 0f
    }

    data class Red(val hay: Boolean, val medida: Boolean = false, val itinerancia: Boolean = false)

    const val CON_AJUSTES = "ajustes"
    private const val ASENTAR_MS = 1500L
    private const val CIEN = 100
    private const val SIN_SESION = 401
    private const val PROHIBIDO = 403
    private const val NO_ESTA = 404

    private val context: Context by inject()
    private val appPreferences: AppPreferences by inject()
    private val downloadDao: DownloadDao by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val turno = Mutex()
    private val prefs get() = context.getSharedPreferences("vidazmo", Context.MODE_PRIVATE)

    private val _avance = MutableStateFlow<Avance?>(null)
    val avance: StateFlow<Avance?> = _avance
    private val _red = MutableStateFlow(Red(hay = true))
    val red: StateFlow<Red> = _red
    val metodo by lazy { MutableStateFlow(appPreferences.downloadMethod) }

    /** El último intento se cortó o no llegó al servidor. */
    val fallo = MutableStateFlow(false)
    private var ritmo = Ritmo(0, 0)
    private var vigilando = false

    fun estado(status: DownloadStatus, bajando: Boolean, red: Red, metodo: DownloadMethod, fallo: Boolean): Estado = when (status) {
        DownloadStatus.DOWNLOADED -> Estado.HECHA
        DownloadStatus.CANCELLED -> Estado.PAUSA
        DownloadStatus.ERROR -> Estado.ERROR
        else -> when {
            !red.hay -> Estado.SIN_RED
            metodo == DownloadMethod.WIFI_ONLY && red.medida -> Estado.ESPERA_WIFI
            metodo == DownloadMethod.MOBILE_DATA && red.itinerancia -> Estado.ITINERANCIA
            bajando -> Estado.BAJANDO
            fallo -> Estado.SIN_SERVIDOR
            status == DownloadStatus.DOWNLOADING -> Estado.PREPARANDO
            else -> Estado.COLA
        }
    }

    /* ---- Lo que avisa DownloadQueue ---- */

    fun empieza(bajado: Long) {
        ritmo = Ritmo(SystemClock.elapsedRealtime(), bajado)
    }

    fun avanza(id: Long, bajado: Long, total: Long) {
        if (!ritmo.apuntar(SystemClock.elapsedRealtime(), bajado)) return
        fallo.value = false
        _avance.value = Avance(id, bajado, total, ritmo.segundos(total - bajado))
    }

    fun para() {
        _avance.value = null
    }

    fun apuntarError(id: Long, error: Throwable) {
        Timber.e(error, "Vidazmo: descarga %d", id)
        val texto = when {
            sinSitio(error) -> R.string.vidazmo_des_sin_sitio
            error is RespuestaMala && error.codigo == SIN_SESION -> R.string.vidazmo_des_sin_sesion
            error is RespuestaMala && error.codigo == PROHIBIDO -> R.string.vidazmo_des_sin_permiso
            error is RespuestaMala && error.codigo == NO_ESTA -> R.string.vidazmo_des_no_esta
            error is RespuestaMala -> R.string.vidazmo_des_error
            else -> R.string.vidazmo_des_carpeta_mala
        }
        prefs.edit().putString("descarga_error:$id", context.getString(texto)).apply()
    }

    fun motivo(id: Long): String = prefs.getString("descarga_error:$id", null) ?: context.getString(R.string.vidazmo_des_error)

    fun olvidar(id: Long) = prefs.edit().remove("descarga_error:$id").apply()

    /** Sin sitio llega como un corte cualquiera, y reintentarlo no lo arregla. */
    fun sinSitio(error: Throwable): Boolean =
        generateSequence(error) { it.cause }.any { it is ErrnoException && it.errno == OsConstants.ENOSPC }

    /* ---- Archivos ---- */

    /** DocumentFile solo entiende las carpetas elegidas a mano (content://); la de siempre es una ruta normal. */
    fun documento(uri: Uri): DocumentFile? =
        if (uri.scheme == "file") DocumentFile.fromFile(uri.toFile()) else DocumentFile.fromSingleUri(context, uri)

    /** Otra app no puede abrir una ruta nuestra: se le presta. */
    fun paraOtraApp(uri: Uri): Uri =
        if (uri.scheme == "file") FileProvider.getUriForFile(context, "${context.packageName}.actualizacion", uri.toFile()) else uri

    /** Descargas/Vidazmo. Desde Android 11 una app puede guardar ahí lo suyo sin pedir permiso. */
    fun carpetaDeSiempre(): DocumentFile? {
        if (!AndroidVersion.isAtLeastR) return null
        val carpeta = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Vidazmo")
        return if (carpeta.isDirectory || carpeta.mkdirs()) DocumentFile.fromFile(carpeta) else null
    }

    fun nombreValido(texto: String): String =
        texto.replace(Regex("""[\\/:*?"<>|\x00-\x1f]"""), " ").replace(Regex(" +"), " ").trim().trimEnd('.').ifEmpty { "Vidazmo" }

    /** Lo que ya hay en el móvil de una que no ha terminado. */
    fun guardado(files: DownloadFiles): Avance? {
        val archivo = files.files.find { it.type == DownloadFileType.ITEM } ?: return null
        val total = archivo.size.takeIf { it > 0 } ?: return null
        return Avance(files.download.id, documento(archivo.uri)?.length() ?: 0, total, null)
    }

    /* ---- Que sigan solas ---- */

    @OptIn(FlowPreview::class)
    fun vigilar(activity: MainActivity) {
        activity.lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) = seguir()
            },
        )
        if (vigilando) return
        vigilando = true
        Ajustes.alCambiar(alCambiarAjuste)
        if (!AndroidVersion.isAtLeastN) return
        val gestor = context.getSystemService<ConnectivityManager>() ?: return
        _red.value = Red(hay = gestor.activeNetwork != null)
        gestor.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onLost(network: Network) {
                    _red.value = Red(hay = false)
                }

                override fun onCapabilitiesChanged(network: Network, c: NetworkCapabilities) {
                    _red.value = Red(
                        hay = true,
                        medida = !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED),
                        itinerancia = AndroidVersion.isAtLeastP && !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING),
                    )
                }
            },
        )
        // Android reintenta con esperas cada vez más largas: al volver la red no hay que esperarlas
        scope.launch {
            _red.map { it.hay }.distinctUntilChanged().filter { it }.debounce(ASENTAR_MS).collect { seguir() }
        }
    }

    // En una variable: Android solo guarda una referencia débil
    private val alCambiarAjuste = OnSharedPreferenceChangeListener { _, clave ->
        if (clave == Constants.PREF_DOWNLOAD_METHOD) {
            metodo.value = appPreferences.downloadMethod
            seguir(deNuevo = true)
        }
    }

    /** Arranca lo que esté en cola. [deNuevo]: aunque ya esté bajando, para que valga la red recién elegida. */
    private fun seguir(deNuevo: Boolean = false) {
        scope.launch {
            turno.withLock {
                if (downloadDao.getQueuedDownloads().isEmpty()) return@withLock
                if (deNuevo || !DownloadWorker.isActive(context)) DownloadWorker.start(context, appPreferences)
            }
        }
    }

    fun usarDatos() {
        appPreferences.downloadMethod = DownloadMethod.MOBILE_DATA
    }

    /** Para el botón de la ficha. Vacío si no está entre las descargas. */
    fun paraLaWeb(item: UUID): String {
        val download = downloadDao.getDownloadByItemId(item) ?: return ""
        val ahora = avance.value?.takeIf { it.id == download.id }
        val estado = estado(download.status, ahora != null, red.value, metodo.value, fallo.value)
        return JSONObject().put("estado", estado.name).put("parte", ((ahora?.parte ?: 0f) * CIEN).toInt()).toString()
    }
}
