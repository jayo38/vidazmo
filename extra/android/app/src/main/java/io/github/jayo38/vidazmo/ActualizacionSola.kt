package io.github.jayo38.vidazmo

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageInstaller
import android.net.ConnectivityManager
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.core.content.IntentCompat
import androidx.core.content.getSystemService
import org.jellyfin.mobile.R
import timber.log.Timber
import java.io.File

/**
 * Instala la versión descargada sin preguntar. Android 12 o más lo permite a una app que se actualiza a sí misma
 * si tiene permiso para instalar. Al instalar, Android cierra la app: se espera a que lleve un rato sin usarse.
 */
object ActualizacionSola {
    const val INTENTAR = "io.github.jayo38.vidazmo.ACTUALIZAR"
    const val ESTADO = "io.github.jayo38.vidazmo.ACTUALIZACION_ESTADO"
    private const val RECEPTOR = "io.github.jayo38.vidazmo.ReceptorActualizacion"
    private const val ARCHIVO = "archivo"
    private const val FALLO = "fallo"
    private const val A_MANO = "a_mano"
    private const val CANAL = "vidazmo_actualizada"
    private const val AVISO = 7803
    private const val ESPERA_MS = 30 * 1000L
    private const val ESPERA_EN_USO_MS = 30 * 60 * 1000L
    private const val MAX_SERVICIOS = 100

    private var visible = false

    private fun datos(context: Context): SharedPreferences =
        context.getSharedPreferences("vidazmo_actualizacion", Context.MODE_PRIVATE)

    /** Android dejaría instalar esta versión sin preguntar. */
    fun puede(context: Context, apk: File): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && context.packageManager.canRequestPackageInstalls() &&
            datos(context).getString(FALLO, null) != apk.name

    /** Con el ajuste encendido y, si falta descargarla, sin gastar datos móviles cuando no se quiere. */
    fun permitida(context: Context, apk: File): Boolean = Ajustes.actualizarSola && puede(context, apk) &&
        (apk.exists() || Ajustes.actualizarConDatos || context.getSystemService<ConnectivityManager>()?.isActiveNetworkMetered == false)

    /** Ya descargada: espera a que se deje de usar la app. */
    fun lista(context: Context, apk: File) {
        datos(context).edit().putString(ARCHIVO, apk.path).apply()
        if (!visible) programar(context, ESPERA_MS)
    }

    fun alVerse(context: Context, seVe: Boolean) {
        visible = seVe
        when {
            seVe -> context.getSystemService<AlarmManager>()?.cancel(aviso(context))
            esperando(context) != null -> programar(context, ESPERA_MS)
        }
    }

    private fun esperando(context: Context): File? =
        datos(context).getString(ARCHIVO, null)?.let(::File)?.takeIf { it.exists() }

    private fun orden(context: Context, accion: String) = Intent(accion).setClassName(context, RECEPTOR)

    private fun aviso(context: Context) = PendingIntent.getBroadcast(
        context,
        1,
        orden(context, INTENTAR),
        PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0,
    )

    private fun programar(context: Context, espera: Long) {
        context.getSystemService<AlarmManager>()
            ?.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + espera, aviso(context))
    }

    /** Lleva un rato sin usarse. [enviando] = se está viendo algo en la tele. */
    fun intentar(context: Context, enviando: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val apk = esperando(context) ?: return
        when {
            visible || !permitida(context, apk) -> Unit
            enviando || reproduciendo(context) -> programar(context, ESPERA_EN_USO_MS)
            else -> try {
                instalar(context, apk, aMano = false)
            } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
                Timber.w(e, "Vidazmo: no se ha podido instalar la actualización")
            }
        }
    }

    /** Vídeo, música o descargas: hay un servicio propio en primer plano. */
    @Suppress("DEPRECATION")
    fun reproduciendo(context: Context) =
        context.getSystemService<ActivityManager>()?.getRunningServices(MAX_SERVICIOS).orEmpty()
            .any { it.foreground && it.service.packageName == context.packageName }

    /** Entrega el archivo a Android, que solo lo acepta con la misma firma. */
    @SuppressLint("RequestInstallPackagesPolicy")
    @RequiresApi(Build.VERSION_CODES.S)
    fun instalar(context: Context, apk: File, aMano: Boolean) {
        val instalador = context.packageManager.packageInstaller
        instalador.mySessions.forEach { runCatching { instalador.abandonSession(it.sessionId) } }
        val sesion = instalador.createSession(
            PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                setSize(apk.length())
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            },
        )
        try {
            instalador.openSession(sesion).use { abierta ->
                abierta.openWrite("vidazmo", 0, apk.length()).use { salida ->
                    apk.inputStream().use { it.copyTo(salida) }
                    abierta.fsync(salida)
                }
                datos(context).edit().putString(ARCHIVO, apk.path).putBoolean(A_MANO, aMano).commit()
                val respuesta = PendingIntent.getBroadcast(
                    context,
                    2,
                    orden(context, ESTADO),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
                abierta.commit(respuesta.intentSender)
            }
        } catch (@Suppress("TooGenericExceptionCaught") e: Exception) {
            runCatching { instalador.abandonSession(sesion) }
            throw e
        }
    }

    fun respuesta(context: Context, intent: Intent) {
        val estado = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (estado == PackageInstaller.STATUS_SUCCESS) return
        val confirmar = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
        if (estado == PackageInstaller.STATUS_PENDING_USER_ACTION && visible && confirmar != null) {
            context.startActivity(confirmar.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        // No ha podido, o la ha bloqueado Play Protect: la próxima vez se pregunta como siempre,
        // para no repetirlo cada vez que se sale de la app
        datos(context).edit().putString(FALLO, esperando(context)?.name).remove(ARCHIVO).apply()
    }

    /** Ya es la versión nueva. Si se pidió a mano, avisa, porque Android ha cerrado la app. */
    fun actualizada(context: Context) {
        val aMano = datos(context).getBoolean(A_MANO, false)
        esperando(context)?.delete()
        datos(context).edit().clear().apply()
        val abrir = context.packageManager.getLaunchIntentForPackage(context.packageName)
        if (!aMano || abrir == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val avisos = context.getSystemService<NotificationManager>() ?: return
        avisos.createNotificationChannel(
            NotificationChannel(CANAL, context.getString(R.string.vidazmo_act_canal), NotificationManager.IMPORTANCE_DEFAULT),
        )
        avisos.notify(
            AVISO,
            Notification.Builder(context, CANAL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(context.getString(R.string.vidazmo_act_hecha))
                .setContentText(context.getString(R.string.vidazmo_act_abrir))
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(context, AVISO, abrir, PendingIntent.FLAG_IMMUTABLE))
                .build(),
        )
    }
}
