package io.github.jayo38.vidazmo

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.android.gms.cast.framework.CastContext
import kotlin.concurrent.thread

/** Recibe los avisos de Android para la actualización que va sola. */
class ReceptorActualizacion : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        when (intent.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED -> ActualizacionSola.actualizada(app)
            ActualizacionSola.ESTADO -> ActualizacionSola.respuesta(app, intent)
            ActualizacionSola.INTENTAR -> {
                val enviando = runCatching { CastContext.getSharedInstance()?.sessionManager?.currentCastSession != null }
                    .getOrDefault(false)
                val pendiente = goAsync()
                thread {
                    try {
                        ActualizacionSola.intentar(app, enviando)
                    } finally {
                        pendiente.finish()
                    }
                }
            }
        }
    }
}
