package io.github.jayo38.vidazmo.tv

import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.leanback.widget.VerticalGridView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Una biblioteca entera (Películas, Series, Anime…), con orden. */
class BibliotecaActivity : Pantalla() {
    private val id by lazy { intent.getStringExtra("id").orEmpty() }

    private var orden = "reciente"
    private var total = 0
    private var trabajo: Job? = null
    private var cosas: List<Tarjeta> = emptyList()

    private lateinit var grid: VerticalGridView
    private lateinit var aviso: TextView
    private val tarjetas by lazy { Tarjetas(this, "cartel", ::abrirFicha) }

    private val ordenes = listOf("reciente" to "Recientes", "titulo" to "A–Z", "nota" to "Mejor nota", "anio" to "Año")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val (raiz, arriba) = cabecera(intent.getStringExtra("nombre").orEmpty())
        val botones = ordenes.map { (clave, nombre) -> boton(nombre) { if (orden != clave) ordenar(clave) } }
        botones.forEach(arriba::addView)
        aviso = TextView(this).apply {
            textSize = 16f
            setTextColor(getColor(R.color.suave))
            setPadding(dp(40), dp(24), dp(40), 0)
        }
        raiz.addView(aviso)
        grid = VerticalGridView(this).apply {
            setNumColumns(COLUMNAS)
            // Seis carteles de lado a lado, con los mismos márgenes que el resto
            setHorizontalSpacing((dp(960 - 80) - COLUMNAS * dp(Tarjetas.ANCHO_CARTEL)) / (COLUMNAS - 1))
            setVerticalSpacing(dp(18))
            itemAnimator = null
            clipToPadding = false
            clipChildren = false
            setPadding(dp(40), dp(18), dp(40), dp(28))
            adapter = tarjetas
        }
        raiz.addView(grid, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(raiz)
        tarjetas.alFinal = { if (cosas.size < total && trabajo?.isActive != true) cargar() }
        pintarOrden = { ordenes.forEachIndexed { i, (clave, _) -> botones[i].isSelected = clave == orden } }
        ordenar(orden)
    }

    private var pintarOrden: () -> Unit = {}

    private fun ordenar(clave: String) {
        orden = clave
        pintarOrden()
        trabajo?.cancel()
        cosas = emptyList()
        tarjetas.submitList(null)
        aviso.setText(R.string.cargando)
        aviso.visibility = View.VISIBLE
        cargar()
    }

    private fun cargar() {
        trabajo = tareas.launch {
            try {
                val primera = cosas.isEmpty()
                val r = Servidor.objeto("GET", "Vidazmo/Tv/Biblioteca/$id?orden=$orden&inicio=${cosas.size}&limite=60")
                val nuevas = r.optJSONArray("cosas").objetos().map(::Tarjeta)
                cosas = (cosas + nuevas).distinctBy { it.id }
                // Si no llega nada, se acabó, diga lo que diga el total
                total = if (nuevas.isEmpty()) 0 else r.optInt("total", 0)
                aviso.visibility = if (cosas.isEmpty()) View.VISIBLE else View.GONE
                aviso.text = getString(R.string.biblioteca_vacia)
                tarjetas.submitList(cosas) {
                    if (primera && cosas.isNotEmpty()) {
                        grid.scrollToPosition(0)
                        grid.requestFocus()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (cosas.isEmpty()) aviso.setText(R.string.sin_conexion_ficha)
            }
        }
    }

    private companion object {
        const val COLUMNAS = 6
    }
}
