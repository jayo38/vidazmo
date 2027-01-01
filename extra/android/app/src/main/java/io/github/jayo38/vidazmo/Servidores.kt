package io.github.jayo38.vidazmo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.jellyfin.mobile.app.AppPreferences
import org.jellyfin.mobile.data.dao.DownloadDao
import org.jellyfin.mobile.data.dao.ServerDao
import org.jellyfin.mobile.data.entity.ServerEntity
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/** Lecturas de la base de datos de la app. */
object Servidores : KoinComponent {
    private val appPreferences: AppPreferences by inject()
    private val serverDao: ServerDao by inject()
    private val downloadDao: DownloadDao by inject()

    /** El servidor elegido, con la dirección que se escribió al conectarse. */
    suspend fun guardado(): ServerEntity? = withContext(Dispatchers.IO) {
        appPreferences.currentServerId?.let(serverDao::getServer)
    }

    /** Elige la dirección que responde de un servidor, para descargar de él con la app cerrada. */
    suspend fun buscar(id: Long) {
        serverDao.getServer(id)?.let { Direcciones.resolver(it) }
    }

    suspend fun hayDescargas(): Boolean = downloadDao.getAllDownloads().first().isNotEmpty()
}
