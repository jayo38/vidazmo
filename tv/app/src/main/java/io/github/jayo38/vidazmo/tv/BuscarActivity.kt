package io.github.jayo38.vidazmo.tv

import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Busca a la vez en el servidor, entre actores y en Seerr (para pedir lo que no está). */
class BuscarActivity : Pantalla() {
    private var busqueda: Job? = null
    private lateinit var campo: EditText
    private lateinit var estado: TextView
    private lateinit var resultados: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val (raiz, arriba) = cabecera("")
        campo = EditText(this).apply {
            setHint(R.string.buscar_pista)
            setHintTextColor(getColor(R.color.suave))
            setTextColor(getColor(R.color.texto))
            textSize = 16f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setBackgroundResource(R.drawable.campo)
            setPadding(dp(16), 0, dp(16), 0)
            setOnEditorActionListener { _, _, _ -> buscar(); false }
        }
        // En el sitio del título
        arriba.removeViewAt(1)
        arriba.addView(campo, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(10) })
        arriba.addView(boton(getString(R.string.buscar), R.drawable.ic_buscar) { buscar() })

        estado = TextView(this).apply {
            textSize = 16f
            setTextColor(getColor(R.color.suave))
            setPadding(dp(40), dp(18), dp(40), 0)
            visibility = View.GONE
        }
        raiz.addView(estado)
        resultados = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            setPadding(0, 0, 0, dp(28))
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(resultados)
        }
        raiz.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(8) })
        setContentView(raiz)
        seguirFoco(scroll, resultados)

        campo.setText(intent.getStringExtra("consulta"))
        if (campo.text.isNotEmpty()) buscar() else campo.requestFocus()
    }

    private fun decir(texto: String?) {
        estado.text = texto
        estado.visibility = if (texto == null) View.GONE else View.VISIBLE
    }

    private fun fila(titulo: String, cosas: List<Tarjeta>, forma: String = "cartel", alPulsar: (Tarjeta) -> Unit) {
        if (cosas.isEmpty()) return
        val f = FilaVista(this, LayoutInflater.from(this).inflate(R.layout.fila, resultados, false))
        f.poner(titulo, cosas, forma, alPulsar)
        resultados.addView(f.vista)
    }

    /** Vacía la pantalla, pide y pinta. Solo cuenta lo último que se ha pedido. */
    private fun pedir(aviso: String, nada: String, que: suspend () -> Unit) {
        busqueda?.cancel()
        resultados.removeAllViews()
        decir(aviso)
        busqueda = tareas.launch {
            try {
                que()
                decir(if (resultados.childCount == 0) nada else null)
                resultados.getChildAt(0)?.requestFocus()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                decir(getString(R.string.no_cargado))
            }
        }
    }

    private fun buscar() {
        val q = campo.text.toString().trim()
        if (q.length < 2) return decir("Escribe al menos 2 letras")
        // El teclado de la tele no se va solo y tapa los resultados
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(campo.windowToken, 0)
        val enc = Uri.encode(q)
        pedir("Buscando «$q»…", "No hay nada con «$q»") {
            // Sin Seerr se busca igual en el servidor
            val fuera = tareas.async { runCatching { Servidor.objeto("GET", "Vidazmo/Solicitudes/Buscar?q=$enc") }.getOrNull() }
            val local = Servidor.objeto("GET", "Vidazmo/Tv/Buscar?q=$enc")
            val seerr = fuera.await()?.optJSONArray("resultados").objetos()
            fila("En tu servidor", local.optJSONArray("titulos").objetos().map(::Tarjeta), alPulsar = ::abrirFicha)

            val deFuera = seerr.filter { it.texto("tipo") == "person" }.take(10).map { Tarjeta(it.optInt("id").toString(), "Seerr", it.texto("titulo"), it.texto("sinopsis"), it.texto("poster")) }
            val deCasa = local.optJSONArray("actores").objetos().map { Tarjeta(it.getString("id").replace("-", ""), "Person", it.texto("nombre"), "En tu servidor", it.texto("imagen")) }
            fila("Actores y directores", (deFuera + deCasa).filter { it.titulo.isNotEmpty() }.distinctBy { it.titulo.lowercase() }, "persona", ::abrirPersona)
            seerr("Pedir", seerr.filter { it.texto("tipo") != "person" })
        }
    }

    private fun abrirPersona(p: Tarjeta) = pedir("Cargando lo de ${p.titulo}…", "No hay nada de ${p.titulo}") {
        if (p.tipo == "Person") {
            fila("En tu servidor · ${p.titulo}", Servidor.objeto("GET", "Vidazmo/Tv/Actor/${p.id}").optJSONArray("titulos").objetos().map(::Tarjeta), alPulsar = ::abrirFicha)
        } else {
            val (casa, fuera) = Servidor.objeto("GET", "Vidazmo/Solicitudes/Persona/${p.id}").optJSONArray("filmografia").objetos().partition { it.texto("localId").isNotEmpty() }
            fila("En tu servidor · ${p.titulo}", casa.map {
                Tarjeta(it.texto("localId").replace("-", ""), if (it.texto("tipo") == "tv") "Series" else "Movie", it.texto("titulo"), it.texto("anio"), it.texto("poster"))
            }.distinctBy { it.id }, alPulsar = ::abrirFicha)
            seerr("Pedir · ${p.titulo}", fuera)
        }
    }

    private fun seerr(titulo: String, lista: List<JSONObject>) {
        var cosas = lista.take(20).map {
            val serie = it.texto("tipo") == "tv"
            Tarjeta(
                "${it.texto("tipo")}-${it.optInt("id")}", it.texto("tipo"), it.texto("titulo"),
                listOf(if (serie) "Serie" else "Película", it.texto("anio")).filter { t -> t.isNotEmpty() }.joinToString(" · "), it.texto("poster"),
                etiqueta = when (it.optInt("estadoMedia")) { 5 -> DISPONIBLE; 2, 3, 4 -> PEDIDA; else -> "" },
            )
        }.distinctBy { it.id }
        if (cosas.isEmpty()) return
        val f = FilaVista(this, LayoutInflater.from(this).inflate(R.layout.fila, resultados, false))
        fun pintar() {
            f.poner(titulo, cosas, "cartel") { t ->
                if (t.etiqueta.isNotEmpty()) avisar("${t.titulo}: ${t.etiqueta.lowercase()}") else preguntar(t) {
                    cosas = cosas.map { if (it.id == t.id) it.copy(etiqueta = PEDIDA) else it }
                    pintar()
                }
            }
        }
        pintar()
        resultados.addView(f.vista)
    }

    private fun preguntar(t: Tarjeta, hecho: () -> Unit) = Panel(this, "¿Pedir «${t.titulo}»?", t.detalle).apply {
        fila("Pedir", R.drawable.ic_solicitudes) {
            tareas.launch {
                try {
                    Servidor.pedir("POST", "Vidazmo/Solicitudes/Pedir", JSONObject().put("tipo", t.tipo).put("mediaId", t.id.substringAfter('-').toInt()).put("is4k", false))
                    hecho()
                    avisar("Pedida: ${t.titulo}")
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    avisar("No se ha podido pedir")
                }
            }
        }
        fila(getString(R.string.cancelar)) {}
    }.ver()

    private companion object {
        const val DISPONIBLE = "Disponible"
        const val PEDIDA = "Pedida"
    }
}
