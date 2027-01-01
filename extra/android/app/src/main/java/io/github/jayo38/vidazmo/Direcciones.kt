package io.github.jayo38.vidazmo

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import androidx.core.content.getSystemService
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jellyfin.mobile.MainActivity
import org.jellyfin.mobile.R
import org.jellyfin.mobile.data.entity.ServerEntity
import org.jellyfin.mobile.player.ui.PlayerFragment
import org.jellyfin.mobile.utils.AndroidVersion
import org.json.JSONObject
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/**
 * Elige por qué dirección hablar con el servidor: la primera de los ajustes que responda y sea el mismo servidor.
 * En la base de datos de la app sigue habiendo un solo servidor; solo cambia la dirección que se usa.
 */
object Direcciones : KoinComponent {
    private const val ESPERA_MS = 1800
    private const val GRACIA_MS = 500L
    private const val VALIDEZ_MS = 4000L
    private const val ESPERA_SIN_RESPUESTA_MS = 4000L
    private const val PASO_MS = 25L
    private const val ASENTAR_RED_MS = 1500L

    private val context: Context by inject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs get() = context.getSharedPreferences("vidazmo", Context.MODE_PRIVATE)
    private val elegidas = ConcurrentHashMap<Long, String>()
    private var ultimaEleccion = 0L

    /** Ninguna dirección respondió la última vez que se miró. */
    @Volatile
    var sinRespuesta = false
        private set

    /** Apunta qué servidor (Id) hay en una dirección con la sesión iniciada. */
    fun recordar(direccion: String, idServidor: String) {
        prefs.edit().putString("id:${direccion.trimEnd('/')}", idServidor).apply()
    }

    /** El mismo servidor, con la dirección que toca usar ahora. */
    fun actual(server: ServerEntity): ServerEntity =
        elegidas[server.id]?.let { server.copy(hostname = it) } ?: server

    /** Mira qué direcciones responden y elige. Tarda como mucho unos 2 segundos. */
    suspend fun resolver(server: ServerEntity): ServerEntity {
        val ahora = System.currentTimeMillis()
        if (elegidas.containsKey(server.id) && !sinRespuesta && ahora - ultimaEleccion < VALIDEZ_MS) return actual(server)

        val propia = server.hostname.trimEnd('/')
        val esperado = prefs.getString("id:$propia", null)
        // Sin saber qué servidor es, no se prueba ninguna otra: podría no ser el tuyo
        val candidatas = if (esperado == null) listOf(propia) else (Ajustes.direcciones + propia).distinct()
        val ganadora = primeraQueResponde(candidatas, esperado)
        sinRespuesta = ganadora == null
        if (ganadora != null) elegidas[server.id] = ganadora
        ultimaEleccion = System.currentTimeMillis()
        Timber.i("Vidazmo: dirección %d de %d", candidatas.indexOf(ganadora) + 1, candidatas.size)
        return actual(server)
    }

    /** Tiempo que se espera a la página: menos si nadie ha respondido. */
    fun espera(normal: Long): Long = if (sinRespuesta) minOf(normal, ESPERA_SIN_RESPUESTA_MS) else normal

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun primeraQueResponde(candidatas: List<String>, esperado: String?): String? {
        val pruebas: List<Deferred<Boolean>> = candidatas.map { scope.async { responde(it, esperado) } }
        var primeraEn = 0L
        while (true) {
            val buena = pruebas.indexOfFirst { it.isCompleted && it.getCompleted() }
            if (buena >= 0) {
                val ahora = System.currentTimeMillis()
                if (primeraEn == 0L) primeraEn = ahora
                // Un margen corto para las que van antes en la lista
                if (pruebas.take(buena).all { it.isCompleted } || ahora - primeraEn > GRACIA_MS) return candidatas[buena]
            } else if (pruebas.all { it.isCompleted }) {
                return null
            }
            delay(PASO_MS)
        }
    }

    private fun responde(direccion: String, esperado: String?): Boolean = runCatching {
        val conexion = URL("$direccion/System/Info/Public").openConnection() as HttpURLConnection
        try {
            conexion.connectTimeout = ESPERA_MS
            conexion.readTimeout = ESPERA_MS
            conexion.useCaches = false
            val id = JSONObject(conexion.inputStream.bufferedReader().use { it.readText() }).getString("Id")
            esperado == null || id == esperado
        } finally {
            conexion.disconnect()
        }
    }.getOrDefault(false)

    enum class Prueba { BIEN, NO_RESPONDE, OTRO_SERVIDOR }

    /** Para quien escribe una dirección: si responde, y si es el servidor de siempre. */
    suspend fun probar(direccion: String): Prueba {
        val esperado = Servidores.guardado()?.let { prefs.getString("id:${it.hostname.trimEnd('/')}", null) }
        return scope.async {
            when {
                responde(direccion, esperado) -> Prueba.BIEN
                esperado != null && responde(direccion, null) -> Prueba.OTRO_SERVIDOR
                else -> Prueba.NO_RESPONDE
            }
        }.await()
    }

    /** Al cambiar de red, si la dirección en uso deja de responder se pasa a otra. Nunca con un vídeo abierto. */
    fun vigilar(activity: MainActivity) {
        if (!AndroidVersion.isAtLeastN) return
        val gestor = activity.getSystemService<ConnectivityManager>() ?: return
        var tarea: Job? = null

        fun revisar() {
            tarea?.cancel()
            tarea = activity.lifecycleScope.launch {
                delay(ASENTAR_RED_MS)
                cambiarSiHaceFalta(activity)
            }
        }

        val aviso = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = activity.runOnUiThread { revisar() }
        }
        gestor.registerDefaultNetworkCallback(aviso)
        activity.lifecycle.addObserver(
            object : androidx.lifecycle.DefaultLifecycleObserver {
                override fun onStart(owner: androidx.lifecycle.LifecycleOwner) = revisar()
                override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) = gestor.unregisterNetworkCallback(aviso)
            },
        )
        activity.supportFragmentManager.registerFragmentLifecycleCallbacks(
            object : FragmentManager.FragmentLifecycleCallbacks() {
                override fun onFragmentDestroyed(fm: FragmentManager, f: Fragment) {
                    if (f is PlayerFragment) revisar()
                }
            },
            false,
        )
    }

    private suspend fun cambiarSiHaceFalta(activity: MainActivity) {
        val fragmentos = activity.supportFragmentManager
        if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        if (fragmentos.fragments.any { it is PlayerFragment }) return
        val enUso = activity.mainViewModel.serverState.value.server ?: return
        val sinConexion = fragmentos.findFragmentById(R.id.fragment_container) is SinConexionFragment

        val direccion = enUso.hostname.trimEnd('/')
        val esperado = prefs.getString("id:$direccion", null)
        val candidatas = if (esperado == null) listOf(direccion) else (Ajustes.direcciones + direccion).distinct()
        val esLaPrimera = candidatas.firstOrNull() == direccion
        if (!sinConexion && esLaPrimera && scope.async { responde(direccion, esperado) }.await()) return

        val guardado = Servidores.guardado() ?: return
        ultimaEleccion = 0
        val nuevo = resolver(guardado)
        if (sinRespuesta || (!sinConexion && nuevo.hostname == enUso.hostname)) return
        if (fragmentos.isStateSaved) return
        if (sinConexion) fragmentos.popBackStackImmediate()
        activity.mainViewModel.switchServer(guardado.hostname)
    }
}
