package io.github.jayo38.vidazmo

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.jellyfin.mobile.MainActivity
import org.jellyfin.mobile.R
import org.json.JSONObject
import timber.log.Timber
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit

/**
 * Comprueba en segundo plano (cada 15 min) si hay solicitudes pendientes de aprobar (solo administradores)
 * y lanza una notificación Android que abre directamente esa solicitud.
 */
object AvisosSolicitudes {
    const val EXTRA_SOLICITUD_ID = "vidazmo_solicitud_id"
    private const val TRABAJO = "vidazmo_solicitudes"
    private const val CANAL = "vidazmo_solicitudes"
    private const val PREF_ULTIMO = "solicitudes_ultimo_id"

    @Volatile
    private var pendienteId: Int = 0

    fun programar(context: Context) {
        val restricciones = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val tarea = PeriodicWorkRequestBuilder<SolicitudesWorker>(15, TimeUnit.MINUTES)
            .setConstraints(restricciones)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(TRABAJO, ExistingPeriodicWorkPolicy.KEEP, tarea)
    }

    fun alAbrir(activity: MainActivity, intent: Intent?) {
        val id = intent?.getIntExtra(EXTRA_SOLICITUD_ID, 0) ?: 0
        if (id <= 0) return
        intent?.removeExtra(EXTRA_SOLICITUD_ID)
        pendienteId = id
        Timber.i("Vidazmo: abrir solicitud %d desde notificación", id)
    }

    fun consumirPendiente(): Int {
        val id = pendienteId
        pendienteId = 0
        return id
    }

    internal fun mostrarNotificacion(context: Context, id: Int, titulo: String, tipo: String, solicitante: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CANAL) == null) {
                val canal = NotificationChannel(CANAL, "Solicitudes pendientes", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Avisos de películas y series pendientes de aprobar"
                }
                nm.createNotificationChannel(canal)
            }
        }

        val abrir = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_SOLICITUD_ID, id)
        }
        val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val pendingIntent = PendingIntent.getActivity(context, 40_000 + id, abrir, piFlags)

        val queEs = if (tipo == "tv") "Serie" else "Película"
        val texto = "$queEs · Pedido por $solicitante"
        val notif = NotificationCompat.Builder(context, CANAL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(titulo)
            .setContentText(texto)
            .setStyle(NotificationCompat.BigTextStyle().bigText(texto))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        NotificationManagerCompat.from(context).notify(40_000 + id, notif)
    }

    internal fun leerUltimoId(context: Context): Int =
        context.getSharedPreferences("vidazmo", Context.MODE_PRIVATE).getInt(PREF_ULTIMO, 0)

    internal fun guardarUltimoId(context: Context, id: Int) {
        context.getSharedPreferences("vidazmo", Context.MODE_PRIVATE)
            .edit()
            .putInt(PREF_ULTIMO, id)
            .apply()
    }
}

class SolicitudesWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences("vidazmo", Context.MODE_PRIVATE)
        val copia = prefs.getString("sesion", null) ?: return Result.success()
        val origen = prefs.getString("sesion_origen", null)?.trimEnd('/') ?: return Result.success()
        val token = extraerToken(copia) ?: return Result.success()

        val candidatas = (Ajustes.direcciones + origen).map { it.trimEnd('/') }.filter { it.isNotEmpty() }.distinct()
        var respuesta: JSONObject? = null
        for (base in candidatas) {
            val res = consultar(base, token)
            if (res != null) {
                respuesta = res
                break
            }
        }
        val datos = respuesta ?: return Result.success()
        if (!datos.optBoolean("activo", false)) return Result.success()

        val lista = datos.optJSONArray("pendientes") ?: return Result.success()
        val ultimo = AvisosSolicitudes.leerUltimoId(applicationContext)
        var maxId = ultimo

        for (i in 0 until lista.length()) {
            val item = lista.optJSONObject(i) ?: continue
            val id = item.optInt("id", 0)
            if (id <= ultimo) continue
            val titulo = item.optString("titulo").ifEmpty { "Solicitud #$id" }
            val tipo = item.optString("tipo", "movie")
            val solicitante = item.optString("solicitante").ifEmpty { "Usuario" }
            AvisosSolicitudes.mostrarNotificacion(applicationContext, id, titulo, tipo, solicitante)
            if (id > maxId) maxId = id
        }

        if (maxId > ultimo) {
            AvisosSolicitudes.guardarUltimoId(applicationContext, maxId)
        }
        return Result.success()
    }

    private fun extraerToken(copia: String): String? = runCatching {
        val datos = JSONObject(copia)
        val creds = JSONObject(datos.getString("jellyfin_credentials"))
        creds.getJSONArray("Servers").getJSONObject(0).optString("AccessToken").ifEmpty { null }
    }.getOrNull()

    private fun consultar(base: String, token: String): JSONObject? = runCatching {
        val con = URL("$base/Vidazmo/Solicitudes/Pendientes").openConnection() as HttpURLConnection
        try {
            con.connectTimeout = 5000
            con.readTimeout = 8000
            con.useCaches = false
            con.setRequestProperty("Authorization", "MediaBrowser Token=\"$token\"")
            val code = con.responseCode
            if (code == 200) {
                JSONObject(con.inputStream.bufferedReader().use { it.readText() })
            } else {
                // 401/403/404: no es admin o está apagado, no reintentamos otras URLs
                if (code == 401 || code == 403 || code == 404) JSONObject().put("activo", false) else null
            }
        } finally {
            con.disconnect()
        }
    }.getOrNull()
}
