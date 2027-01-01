package io.github.jayo38.vidazmo.tv

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.leanback.widget.VerticalGridView
import androidx.recyclerview.widget.RecyclerView
import coil3.load
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Cuadrícula completa de una biblioteca (Películas, Series, Anime…) con ordenación. */
class BibliotecaActivity : Activity() {
    private val tareas = MainScope()
    private val id by lazy { intent.getStringExtra("id").orEmpty() }
    private val nombre by lazy { intent.getStringExtra("nombre").orEmpty() }
    private val ligero by lazy { Equipo.ligero(this) }

    private var orden = "reciente"
    private var total = 0
    private var cargando = false
    private var trabajo: Job? = null
    private val items = mutableListOf<Tarjeta>()

    private lateinit var grid: VerticalGridView
    private lateinit var barraOrden: LinearLayout
    private lateinit var aviso: TextView
    private val adaptador = Adaptador()

    private val ordenes = listOf(
        "reciente" to "Recientes",
        "titulo" to "A–Z",
        "nota" to "Mejor nota",
        "anio" to "Año",
    )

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
            text = nombre
            textSize = 22f
            setTextColor(Color.WHITE)
            paint.isFakeBoldText = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        barraOrden = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        cab.addView(barraOrden)
        raiz.addView(cab)

        aviso = TextView(this).apply {
            textSize = 15f
            setTextColor(Color.parseColor("#B4BAC4"))
            setPadding(0, dp(24), 0, 0)
            visibility = View.GONE
        }
        raiz.addView(aviso)

        grid = VerticalGridView(this).apply {
            setNumColumns(5)
            setHorizontalSpacing(dp(16))
            setVerticalSpacing(dp(18))
            itemAnimator = null
            clipToPadding = false
            setPadding(0, dp(18), 0, dp(32))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            adapter = adaptador
        }
        raiz.addView(grid)
        setContentView(raiz)

        pintarOrden()
        cargar(reiniciar = true)
    }

    override fun onDestroy() {
        tareas.cancel()
        super.onDestroy()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun pintarOrden() {
        barraOrden.removeAllViews()
        for ((clave, etiqueta) in ordenes) {
            val activo = clave == orden
            barraOrden.addView(TextView(this).apply {
                text = etiqueta
                textSize = 13f
                setTextColor(if (activo) Color.BLACK else Color.WHITE)
                background = if (activo) Tema.botonBlanco(this@BibliotecaActivity) else Tema.botonOscuro(this@BibliotecaActivity)
                isFocusable = true
                isClickable = true
                setPadding(dp(14), dp(7), dp(14), dp(7))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(8)
                }
                setOnClickListener {
                    if (orden != clave) {
                        orden = clave
                        pintarOrden()
                        cargar(reiniciar = true)
                    }
                }
            })
        }
    }

    private fun cargar(reiniciar: Boolean) {
        if (cargando && !reiniciar) return
        if (reiniciar) {
            trabajo?.cancel()
            items.clear()
            adaptador.notifyDataSetChanged()
            aviso.setText(R.string.cargando)
            aviso.visibility = View.VISIBLE
        }
        cargando = true
        val inicio = items.size
        trabajo = tareas.launch {
            try {
                val r = Servidor.objeto("GET", "Vidazmo/Tv/Biblioteca/$id?orden=$orden&inicio=$inicio&limite=60")
                total = r.optInt("total", 0)
                val arr = r.optJSONArray("cosas")
                val nuevos = if (arr != null) (0 until arr.length()).map { Tarjeta(arr.getJSONObject(it)) } else emptyList()
                val antes = items.size
                items.addAll(nuevos)
                adaptador.notifyItemRangeInserted(antes, nuevos.size)
                aviso.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
                if (items.isEmpty()) aviso.text = "No hay títulos en esta biblioteca"
                if (reiniciar && items.isNotEmpty()) grid.requestFocus()
            } catch (_: Exception) {
                if (items.isEmpty()) {
                    aviso.setText(R.string.sin_conexion)
                    aviso.visibility = View.VISIBLE
                }
            } finally {
                cargando = false
            }
        }
    }

    private inner class Adaptador : RecyclerView.Adapter<Holder>() {
        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.tarjeta, parent, false))

        override fun onBindViewHolder(h: Holder, position: Int) {
            h.poner(items[position])
            if (position >= items.size - 10 && items.size < total && !cargando) {
                cargar(reiniciar = false)
            }
        }
    }

    private inner class Holder(v: View) : RecyclerView.ViewHolder(v) {
        private val marco = v.findViewById<View>(R.id.marco)
        private val imagen = v.findViewById<ImageView>(R.id.imagen)
        private val nota = v.findViewById<TextView>(R.id.nota)
        private val titulo = v.findViewById<TextView>(R.id.titulo)
        private val detalle = v.findViewById<TextView>(R.id.detalle)

        fun poner(t: Tarjeta) {
            itemView.layoutParams = RecyclerView.LayoutParams(dp(152), ViewGroup.LayoutParams.WRAP_CONTENT)
            marco.layoutParams = marco.layoutParams.apply { height = dp(224) }
            marco.foreground = Tema.marcoFoco(this@BibliotecaActivity)
            itemView.findViewById<View>(R.id.progreso).visibility = View.GONE
            if (t.imagen.isNotEmpty()) imagen.load(Servidor.imagenUrl(t.imagen, if (ligero) 200 else 260)) else imagen.setImageDrawable(null)
            nota.visibility = if (t.nota > 0) View.VISIBLE else View.GONE
            if (t.nota > 0) nota.text = "★ ${t.nota}"
            titulo.text = t.titulo
            detalle.text = t.detalle
            itemView.setOnClickListener {
                startActivity(Intent(this@BibliotecaActivity, FichaActivity::class.java).putExtra("id", t.id).putExtra("titulo", t.titulo))
            }
        }
    }
}
