package io.github.jayo38.vidazmo.tv

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import coil3.load
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Listado de solicitudes (Seerr) con Pendientes primero y botones Aprobar/Rechazar para administradores. */
class SolicitudesActivity : Activity() {
    private val tareas = MainScope()
    private var filtro = "pending"
    private var esAdmin = false

    private lateinit var btnPend: TextView
    private lateinit var btnTodas: TextView
    private lateinit var aviso: TextView
    private lateinit var lista: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(dp(36), dp(22), dp(36), dp(16))
        }

        val cab = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        cab.addView(ImageView(this).apply {
            setImageResource(R.drawable.icono)
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(12) }
        })
        cab.addView(TextView(this).apply {
            text = getString(R.string.solicitudes)
            textSize = 22f
            setTextColor(Color.WHITE)
            paint.isFakeBoldText = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })

        btnPend = TextView(this).apply {
            text = "Pendientes"
            textSize = 13.5f
            isFocusable = true
            isClickable = true
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setOnClickListener {
                filtro = "pending"
                actualizarTabs()
                cargar()
            }
        }
        btnTodas = TextView(this).apply {
            text = "Todas"
            textSize = 13.5f
            isFocusable = true
            isClickable = true
            setPadding(dp(16), dp(8), dp(16), dp(8))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8)
            }
            setOnClickListener {
                filtro = "all"
                actualizarTabs()
                cargar()
            }
        }
        cab.addView(btnPend)
        cab.addView(btnTodas)
        raiz.addView(cab)

        aviso = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.parseColor("#B4BAC4"))
            setPadding(0, dp(24), 0, 0)
            visibility = View.GONE
        }
        raiz.addView(aviso)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
        }
        lista = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(16), 0, dp(32))
        }
        scroll.addView(lista)
        raiz.addView(scroll)
        setContentView(raiz)

        actualizarTabs()
        cargar()
    }

    override fun onDestroy() {
        tareas.cancel()
        super.onDestroy()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun actualizarTabs() {
        val pend = filtro == "pending"
        btnPend.background = if (pend) Tema.botonBlanco(this) else Tema.botonOscuro(this)
        btnPend.setTextColor(if (pend) Color.BLACK else Color.WHITE)
        btnTodas.background = if (!pend) Tema.botonBlanco(this) else Tema.botonOscuro(this)
        btnTodas.setTextColor(if (!pend) Color.BLACK else Color.WHITE)
    }

    private fun cargar() {
        lista.removeAllViews()
        aviso.setText(R.string.cargando)
        aviso.visibility = View.VISIBLE
        tareas.launch {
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
                lista.getChildAt(0)?.requestFocus()
            } catch (_: Exception) {
                aviso.text = "No se pudieron cargar las solicitudes"
                aviso.visibility = View.VISIBLE
            }
        }
    }

    private fun filaSolicitud(s: JSONObject): LinearLayout {
        val id = s.optInt("id")
        val titulo = s.optString("titulo", "Sin título")
        val tipo = if (s.optString("tipo") == "tv") "Serie" else "Película"
        val anio = s.optString("anio")
        val quien = s.optString("solicitante")
        val estado = s.optInt("estado", 0)
        val estadoMedia = s.optInt("estadoMedia", 0)
        val poster = s.optString("poster")

        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#141519"))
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
                addView(TextView(this@SolicitudesActivity).apply {
                    text = "Aprobar"
                    textSize = 13.5f
                    setTextColor(Color.BLACK)
                    paint.isFakeBoldText = true
                    background = Tema.botonBlanco(this@SolicitudesActivity)
                    isFocusable = true
                    isClickable = true
                    setPadding(dp(16), dp(8), dp(16), dp(8))
                    setOnClickListener { resolver(id, aprobar = true, titulo = titulo) }
                })
                addView(TextView(this@SolicitudesActivity).apply {
                    text = "Rechazar"
                    textSize = 13.5f
                    setTextColor(Color.WHITE)
                    background = Tema.botonOscuro(this@SolicitudesActivity)
                    isFocusable = true
                    isClickable = true
                    setPadding(dp(16), dp(8), dp(16), dp(8))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(8)
                    }
                    setOnClickListener { resolver(id, aprobar = false, titulo = titulo) }
                })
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
                    Toast.makeText(this@SolicitudesActivity, if (aprobar) "Aprobada: $titulo" else "Rechazada: $titulo", Toast.LENGTH_SHORT).show()
                    cargar()
                }
                .onFailure {
                    Toast.makeText(this@SolicitudesActivity, "No se pudo completar la acción", Toast.LENGTH_LONG).show()
                }
        }
    }
}
