package io.github.jayo38.vidazmo.tv

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import coil3.load
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Listado de solicitudes (Seerr) con Pendientes primero y botones Aprobar/Rechazar para administradores. */
class SolicitudesActivity : Pantalla() {
    private var trabajo: Job? = null
    private var filtro = "pending"
    private var esAdmin = false

    private lateinit var btnPend: TextView
    private lateinit var btnTodas: TextView
    private lateinit var aviso: TextView
    private lateinit var lista: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val (raiz, arriba) = cabecera(getString(R.string.solicitudes))
        btnPend = boton("Pendientes") { filtrar("pending") }
        btnTodas = boton("Todas") { filtrar("all") }
        arriba.addView(btnPend)
        arriba.addView(btnTodas)

        aviso = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.parseColor("#B4BAC4"))
            setPadding(dp(40), dp(24), dp(40), 0)
            visibility = View.GONE
        }
        raiz.addView(aviso)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
        }
        lista = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(40), dp(16), dp(40), dp(28))
        }
        scroll.addView(lista)
        raiz.addView(scroll)
        setContentView(raiz)

        filtrar(filtro)
    }

    private fun filtrar(cual: String) {
        filtro = cual
        btnPend.isSelected = cual == "pending"
        btnTodas.isSelected = cual == "all"
        cargar()
    }

    private fun cargar() {
        lista.removeAllViews()
        aviso.setText(R.string.cargando)
        aviso.visibility = View.VISIBLE
        trabajo?.cancel()
        trabajo = tareas.launch {
            try {
                val r = Servidor.objeto("GET", "Vidazmo/Solicitudes/Lista?filtro=$filtro&limite=60")
                esAdmin = r.optBoolean("esAdmin", Servidor.esAdmin)
                val pend = r.optInt("pendientesTotal", 0)
                btnPend.text = if (pend > 0) "Pendientes ($pend)" else "Pendientes"
                val arr = r.optJSONArray("solicitudes") ?: JSONArray()
                if (arr.length() == 0) {
                    aviso.text = if (filtro == "pending") "No hay solicitudes pendientes" else "No hay solicitudes"
                    aviso.visibility = View.VISIBLE
                    return@launch
                }
                aviso.visibility = View.GONE
                for (i in 0 until arr.length()) {
                    lista.addView(filaSolicitud(arr.getJSONObject(i)))
                }
                if (esAdmin) lista.getChildAt(0)?.requestFocus()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                aviso.text = "No se pudieron cargar las solicitudes"
                aviso.visibility = View.VISIBLE
            }
        }
    }

    private fun filaSolicitud(s: JSONObject): LinearLayout {
        val id = s.optInt("id")
        val titulo = s.texto("titulo", "Sin título")
        val tipo = if (s.texto("tipo") == "tv") "Serie" else "Película"
        val anio = s.texto("anio")
        val quien = s.texto("solicitante")
        val estado = s.optInt("estado", 0)
        val estadoMedia = s.optInt("estadoMedia", 0)
        val poster = s.texto("poster")

        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.redondo)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }

            val iv = ImageView(this@SolicitudesActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(64)).apply { marginEnd = dp(14) }
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(Color.parseColor("#22252D"))
            }
            if (poster.isNotEmpty()) iv.load(poster)
            addView(iv)

            val info = LinearLayout(this@SolicitudesActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            info.addView(TextView(this@SolicitudesActivity).apply {
                text = titulo
                textSize = 15.5f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
            })
            info.addView(TextView(this@SolicitudesActivity).apply {
                text = listOf(tipo, anio, if (quien.isNotEmpty()) "Pedida por $quien" else "").filter { it.isNotEmpty() }.joinToString(" · ")
                textSize = 12.5f
                setTextColor(Color.parseColor("#A0A4AE"))
                setPadding(0, dp(2), 0, 0)
            })
            addView(info)

            if (esAdmin && estado == 1) {
                addView(boton("Aprobar", R.drawable.ic_visto) { resolver(id, aprobar = true, titulo = titulo) })
                addView(boton("Rechazar") { resolver(id, aprobar = false, titulo = titulo) })
            } else {
                val txtEstado = when {
                    estadoMedia == 5 -> "Disponible"
                    estado == 1 -> "Pendiente"
                    estado == 2 -> "Aprobada"
                    estado == 3 -> "Rechazada"
                    else -> "En curso"
                }
                addView(TextView(this@SolicitudesActivity).apply {
                    text = txtEstado
                    textSize = 12.5f
                    setTextColor(if (estadoMedia == 5) Color.parseColor("#34D399") else Tema.acento)
                    paint.isFakeBoldText = true
                    setPadding(dp(12), dp(6), dp(12), dp(6))
                })
            }
        }
    }

    private fun resolver(id: Int, aprobar: Boolean, titulo: String) {
        tareas.launch {
            val ruta = if (aprobar) "Vidazmo/Solicitudes/$id/Aprobar" else "Vidazmo/Solicitudes/$id/Rechazar"
            runCatching { Servidor.pedir("POST", ruta, JSONObject()) }
                .onSuccess {
                    avisar(if (aprobar) "Aprobada: $titulo" else "Rechazada: $titulo")
                    cargar()
                }
                .onFailure {
                    avisar("No se pudo completar la acción")
                }
        }
    }
}
