package io.github.jayo38.vidazmo

import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import io.github.jayo38.vidazmo.Actualizaciones.Estado
import kotlinx.coroutines.launch
import org.jellyfin.mobile.MainActivity
import org.jellyfin.mobile.R

/** Ventana de actualización: pregunta, enseña el progreso y lleva al instalador. */
object VentanaActualizacion {
    private var abierta: AlertDialog? = null

    @Suppress("MagicNumber")
    fun abrir(activity: MainActivity) {
        abierta?.dismiss()
        val margen = (24 * activity.resources.displayMetrics.density).toInt()
        val texto = TextView(activity).apply { textSize = 16f }
        val barra = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        val contenido = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(margen, margen / 2, margen, 0)
            addView(texto)
            addView(barra, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, margen))
        }
        val ventana = AlertDialog.Builder(activity)
            .setTitle(R.string.vidazmo_act_titulo)
            .setView(contenido)
            .setPositiveButton(R.string.vidazmo_act_actualizar, null)
            .setNegativeButton(R.string.vidazmo_act_mas_tarde, null)
            .create()
        ventana.setCanceledOnTouchOutside(false)
        ventana.show()
        abierta = ventana

        var descargando = false
        val tarea = activity.lifecycleScope.launch {
            Actualizaciones.estado.collect { estado ->
                pintar(activity, ventana, texto, estado)
                barra.isVisible = estado is Estado.Descargando
                if (estado is Estado.Descargando) barra.progress = estado.porcentaje
                // Recién descargada: se pasa directamente al instalador
                if (descargando && estado is Estado.Descargada) Actualizaciones.instalar(activity, estado.version)
                descargando = estado is Estado.Descargando
            }
        }
        ventana.setOnDismissListener {
            tarea.cancel()
            if (abierta === ventana) abierta = null
        }
        activity.lifecycle.addObserver(
            object : androidx.lifecycle.DefaultLifecycleObserver {
                override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) = ventana.dismiss()
            },
        )
    }

    private fun pintar(activity: MainActivity, ventana: AlertDialog, texto: TextView, estado: Estado) {
        val si = ventana.getButton(AlertDialog.BUTTON_POSITIVE)
        val no = ventana.getButton(AlertDialog.BUTTON_NEGATIVE)
        si.isVisible = estado !is Estado.Descargando
        no.setText(if (estado is Estado.Descargando) R.string.vidazmo_act_ocultar else R.string.vidazmo_act_mas_tarde)
        when (estado) {
            is Estado.Disponible -> {
                texto.text = activity.getString(
                    R.string.vidazmo_act_pregunta,
                    estado.version.nombre,
                    estado.version.cambios,
                    Actualizaciones.instalada,
                )
                si.setText(R.string.vidazmo_act_actualizar)
                si.setOnClickListener { Actualizaciones.descargar(estado.version) }
            }
            is Estado.Descargando ->
                texto.text = activity.getString(R.string.vidazmo_act_progreso, estado.version.numero, estado.porcentaje)
            is Estado.Descargada -> {
                texto.text = activity.getString(R.string.vidazmo_act_descargada, estado.version.numero)
                si.setText(R.string.vidazmo_act_instalar)
                si.setOnClickListener { Actualizaciones.instalar(activity, estado.version) }
            }
            is Estado.Error -> {
                texto.setText(R.string.vidazmo_act_error_descarga)
                si.setText(R.string.vidazmo_act_reintentar)
                si.setOnClickListener { estado.version?.let(Actualizaciones::descargar) }
            }
            else -> ventana.dismiss()
        }
    }
}
