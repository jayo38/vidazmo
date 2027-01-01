package io.github.jayo38.vidazmo

import android.content.Context
import android.net.Uri
import android.os.StatFs
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import org.jellyfin.mobile.app.ApiClientController
import org.jellyfin.mobile.app.AppPreferences
import org.jellyfin.mobile.data.dao.DownloadDao
import org.jellyfin.mobile.data.dao.ServerDao
import org.jellyfin.mobile.data.dao.UserDao
import org.jellyfin.mobile.downloads.DownloadManager
import org.jellyfin.mobile.downloads.DownloadStatus
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.extensions.itemsApi
import org.jellyfin.sdk.api.client.extensions.tvShowsApi
import org.jellyfin.sdk.model.UUID
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemSortBy
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import java.util.concurrent.TimeUnit

/**
 * Presets de calidad para descargas offline (siempre transcodificadas en MP4 H.264 + AAC;
 * ninguno baja el archivo original de 8-9 GB).
 */
enum class CalidadDescarga(
    val clave: String,
    val maxAncho: Int,
    val maxAlto: Int,
    val videoBitRate: Int,
    val audioBitRate: Int,
    val bytesPorHora: Long,
) {
    BAJA(
        clave = "baja",
        maxAncho = 1280,
        maxAlto = 720,
        videoBitRate = 1_500_000,
        audioBitRate = 128_000,
        bytesPorHora = 800_000_000L,
    ),
    MEDIA(
        clave = "media",
        maxAncho = 1920,
        maxAlto = 1080,
        videoBitRate = 3_500_000,
        audioBitRate = 192_000,
        bytesPorHora = 1_500_000_000L,
    ),
    ALTA(
        clave = "alta",
        maxAncho = 1920,
        maxAlto = 1080,
        videoBitRate = 7_000_000,
        audioBitRate = 256_000,
        bytesPorHora = 3_000_000_000L,
    );

    /** Tamaño estimado en bytes para una duración en ticks de Jellyfin (10_000_000 ticks = 1 s). */
    fun estimarBytes(runTimeTicks: Long?, esEpisodio: Boolean = false): Long {
        val horas = if (runTimeTicks != null && runTimeTicks > 0L) {
            runTimeTicks.toDouble() / 36_000_000_000.0
        } else {
            if (esEpisodio) 0.75 else 1.75
        }
        val bitrateTotalBytesSeg = (videoBitRate + audioBitRate) / 8.0
        val estimado = (horas * 3600.0 * bitrateTotalBytesSeg).toLong()
        return estimado.coerceAtLeast(150_000_000L)
    }

    companion object {
        val POR_DEFECTO = MEDIA

        fun desdeClave(clave: String?): CalidadDescarga =
            entries.find { it.clave == clave } ?: POR_DEFECTO
    }
}

/**
 * Calidad predeterminada de descargas + Autodescargas tipo Netflix (apagado de fábrica,
 * solo Wi-Fi y batería no baja, tope configurable por defecto 20 GB, limpieza automática
 * de lo ya visto sin tocar nunca las descargas manuales del usuario).
 */
object Autodescargas : KoinComponent {
    private const val PREF_CALIDAD = "descarga_calidad"
    private const val PREF_AUTO_ACTIVO = "autodescargas_activo"
    private const val PREF_AUTO_LIMITE_GB = "autodescargas_limite_gb"
    private const val PREF_AUTO_IDS = "autodescargas_ids"
    private const val TRABAJO_PERIODICO = "vidazmo_autodescargas"
    private const val TRABAJO_AHORA = "vidazmo_autodescargas_ahora"
    private const val MARGEN_LIBRE_BYTES = 2L * 1024L * 1024L * 1024L

    val LIMITES_GB = listOf(5, 10, 15, 20, 30, 50)
    const val LIMITE_POR_DEFECTO_GB = 20

    private val context: Context by inject()
    private val prefs get() = context.getSharedPreferences("vidazmo", Context.MODE_PRIVATE)

    private val _calidad by lazy { MutableStateFlow(CalidadDescarga.desdeClave(prefs.getString(PREF_CALIDAD, null))) }
    val calidad: StateFlow<CalidadDescarga> get() = _calidad

    private val _activas by lazy { MutableStateFlow(prefs.getBoolean(PREF_AUTO_ACTIVO, false)) }
    val activas: StateFlow<Boolean> get() = _activas

    private val _limiteGb by lazy { MutableStateFlow(prefs.getInt(PREF_AUTO_LIMITE_GB, LIMITE_POR_DEFECTO_GB)) }
    val limiteGb: StateFlow<Int> get() = _limiteGb

    private val _ejecutando = MutableStateFlow(false)
    val ejecutando: StateFlow<Boolean> get() = _ejecutando

    fun calidadActual(): CalidadDescarga = _calidad.value

    fun ponerCalidad(nueva: CalidadDescarga) {
        prefs.edit { putString(PREF_CALIDAD, nueva.clave) }
        _calidad.value = nueva
    }

    fun ponerActivas(si: Boolean) {
        prefs.edit { putBoolean(PREF_AUTO_ACTIVO, si) }
        _activas.value = si
        if (si) programar(context) else cancelar(context)
    }

    fun ponerLimiteGb(gb: Int) {
        val valido = gb.coerceIn(5, 100)
        prefs.edit { putInt(PREF_AUTO_LIMITE_GB, valido) }
        _limiteGb.value = valido
    }

    fun programarSiActivas(ctx: Context) {
        if (ctx.getSharedPreferences("vidazmo", Context.MODE_PRIVATE).getBoolean(PREF_AUTO_ACTIVO, false)) {
            programar(ctx)
        }
    }

    fun programar(ctx: Context) {
        val restricciones = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.UNMETERED)
            .setRequiresBatteryNotLow(true)
            .build()
        val tarea = PeriodicWorkRequestBuilder<AutodescargasWorker>(6, TimeUnit.HOURS)
            .setConstraints(restricciones)
            .build()
        WorkManager.getInstance(ctx.applicationContext)
            .enqueueUniquePeriodicWork(TRABAJO_PERIODICO, ExistingPeriodicWorkPolicy.UPDATE, tarea)
    }

    fun cancelar(ctx: Context) {
        WorkManager.getInstance(ctx.applicationContext).cancelUniqueWork(TRABAJO_PERIODICO)
    }

    /** Lanza una pasada manual inmediata si hay Wi-Fi. Devuelve false si no hay Wi-Fi. */
    fun ejecutarAhora(ctx: Context): Boolean {
        val red = Descargas.red.value
        if (!red.hay || red.medida) return false
        val restricciones = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.UNMETERED)
            .build()
        val tarea = OneTimeWorkRequestBuilder<AutodescargasWorker>()
            .setConstraints(restricciones)
            .build()
        WorkManager.getInstance(ctx.applicationContext)
            .enqueueUniqueWork(TRABAJO_AHORA, ExistingWorkPolicy.REPLACE, tarea)
        return true
    }

    /** Construye la URL de descarga transcodificada en MP4 (H.264 + AAC) según el preset elegido. */
    fun urlDescarga(api: ApiClient, item: BaseItemDto, preset: CalidadDescarga = calidadActual()): Uri {
        val base = api.baseUrl?.trimEnd('/') ?: error("Missing server baseUrl")
        val sourceId = item.mediaSources?.firstOrNull()?.id ?: item.id.toString()
        return Uri.parse("$base/Videos/${item.id}/stream.mp4").buildUpon()
            .appendQueryParameter("static", "false")
            .appendQueryParameter("mediaSourceId", sourceId)
            .appendQueryParameter("videoCodec", "h264")
            .appendQueryParameter("audioCodec", "aac")
            .appendQueryParameter("videoBitRate", preset.videoBitRate.toString())
            .appendQueryParameter("audioBitRate", preset.audioBitRate.toString())
            .appendQueryParameter("maxWidth", preset.maxAncho.toString())
            .appendQueryParameter("maxHeight", preset.maxAlto.toString())
            .appendQueryParameter("audioChannels", "2")
            .appendQueryParameter("transcodingMaxAudioChannels", "2")
            .appendQueryParameter("copyTimestamps", "true")
            .build()
    }

    /** Nombre de archivo MP4 limpio para guardar la descarga transcodificada. */
    fun nombreArchivoMp4(item: BaseItemDto): String {
        val base = item.path?.replace(Regex("^.*[\\\\/]"), "")
            ?.substringBeforeLast('.')
            ?.let(Descargas::nombreValido)
            ?.ifEmpty { null }
            ?: Descargas.nombreValido(item.name.orEmpty().ifEmpty { item.id.toString() })
        return "$base.mp4"
    }

    /* ---- Registro de descargas automáticas (para NO borrar nunca las manuales del usuario) ---- */

    fun idsAutomaticas(): Set<String> =
        prefs.getStringSet(PREF_AUTO_IDS, emptySet())?.toSet() ?: emptySet()

    fun esAutomatica(itemId: UUID): Boolean = itemId.toString() in idsAutomaticas()

    fun marcarAutomatica(itemId: UUID) {
        val nuevo = idsAutomaticas() + itemId.toString()
        prefs.edit { putStringSet(PREF_AUTO_IDS, nuevo) }
    }

    fun desmarcarAutomatica(itemId: UUID) {
        val actual = idsAutomaticas()
        val clave = itemId.toString()
        if (clave !in actual) return
        prefs.edit { putStringSet(PREF_AUTO_IDS, actual - clave) }
    }

    fun espacioLibreSeguroBytes(ctx: Context): Long {
        val libre = runCatching { StatFs(ctx.filesDir.path).availableBytes }.getOrDefault(0L)
        return (libre - MARGEN_LIBRE_BYTES).coerceAtLeast(0L)
    }

    internal fun marcarEjecutando(si: Boolean) {
        _ejecutando.value = si
    }
}

class AutodescargasWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params), KoinComponent {

    private val appPreferences: AppPreferences by inject()
    private val serverDao: ServerDao by inject()
    private val userDao: UserDao by inject()
    private val downloadDao: DownloadDao by inject()
    private val apiClientController: ApiClientController by inject()
    private val downloadManager: DownloadManager by inject()

    override suspend fun doWork(): Result {
        if (!Autodescargas.activas.value) return Result.success()
        Autodescargas.marcarEjecutando(true)
        try {
            val serverId = appPreferences.currentServerId ?: return Result.success()
            val userId = appPreferences.currentUserId ?: return Result.success()
            val server = serverDao.getServer(serverId) ?: return Result.success()
            val user = userDao.getUser(userId) ?: return Result.success()
            val api = apiClientController.getApiClient(server.id, user.id)
            val userUuid = user.userId

            val preset = Autodescargas.calidadActual()
            val todasInicial = downloadDao.getAllDownloadsWithFiles().first()

            // 1. Limpieza automática: borrar solo autodescargas ya vistas (nunca manuales)
            val autoIds = Autodescargas.idsAutomaticas()
            val autoDescargas = todasInicial.filter { it.download.itemId.toString() in autoIds }
            if (autoDescargas.isNotEmpty()) {
                val idsConsultar = autoDescargas.map { it.download.itemId }
                val remotos = runCatching {
                    api.itemsApi.getItems(userId = userUuid, ids = idsConsultar).content.items
                }.getOrDefault(emptyList()).associateBy { it.id }

                for (d in autoDescargas) {
                    val visto = remotos[d.download.itemId]?.userData?.played == true
                    if (visto) {
                        Timber.i("Vidazmo autodescargas: borrando vista %s", d.download.item.name)
                        downloadManager.delete(d.download.id, deleteFiles = true)
                        Autodescargas.desmarcarAutomatica(d.download.itemId)
                    }
                }
            }

            // 2. Calcular espacio usado por autodescargas y hueco disponible
            val todasAhora = downloadDao.getAllDownloadsWithFiles().first()
            val yaEnMovil = todasAhora.map { it.download.itemId }.toMutableSet()
            val autoIdsActuales = Autodescargas.idsAutomaticas()

            val limiteBytes = Autodescargas.limiteGb.value.toLong() * 1024L * 1024L * 1024L
            val usadoAutoBytes = todasAhora
                .filter { it.download.itemId.toString() in autoIdsActuales }
                .sumOf { d ->
                    val real = d.files.sumOf { it.size }
                    if (real > 0L) real else preset.estimarBytes(d.download.item.runTimeTicks, d.download.item.type == BaseItemKind.EPISODE)
                }

            val margenDisco = Autodescargas.espacioLibreSeguroBytes(applicationContext)
            var hueco = minOf((limiteBytes - usadoAutoBytes).coerceAtLeast(0L), margenDisco)
            if (hueco < 250_000_000L) return Result.success()

            // 3. Candidatos variados: Next Up (series en curso) + películas sin ver al azar
            val siguientes = runCatching {
                api.tvShowsApi.getNextUp(
                    userId = userUuid,
                    limit = 8,
                    fields = setOf(ItemFields.MEDIA_SOURCES),
                ).content.items
            }.getOrDefault(emptyList())

            val pelis = runCatching {
                api.itemsApi.getItems(
                    userId = userUuid,
                    includeItemTypes = listOf(BaseItemKind.MOVIE),
                    recursive = true,
                    isPlayed = false,
                    sortBy = listOf(ItemSortBy.RANDOM),
                    limit = 8,
                    fields = setOf(ItemFields.MEDIA_SOURCES),
                ).content.items
            }.getOrDefault(emptyList())

            // Intercalamos episodios de series en curso y películas sin ver ("un poco de todo")
            val cola = mutableListOf<BaseItemDto>()
            val max = maxOf(siguientes.size, pelis.size)
            for (i in 0 until max) {
                siguientes.getOrNull(i)?.let(cola::add)
                pelis.getOrNull(i)?.let(cola::add)
            }

            val paraBajar = mutableListOf<UUID>()
            for (item in cola) {
                if (item.id in yaEnMovil) continue
                val estimado = preset.estimarBytes(item.runTimeTicks, item.type == BaseItemKind.EPISODE)
                if (estimado > hueco) continue
                Autodescargas.marcarAutomatica(item.id)
                paraBajar.add(item.id)
                yaEnMovil.add(item.id)
                hueco -= estimado
                if (paraBajar.size >= 6 || hueco < 250_000_000L) break
            }

            if (paraBajar.isNotEmpty()) {
                Timber.i("Vidazmo autodescargas: encolando %d títulos", paraBajar.size)
                downloadManager.enqueueItems(server, user, paraBajar)
            }
            return Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            Timber.w(e, "Vidazmo autodescargas: error al actualizar")
            return Result.retry()
        } finally {
            Autodescargas.marcarEjecutando(false)
        }
    }
}
