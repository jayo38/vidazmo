package io.github.jayo38.vidazmo.tv

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/** Ficha de película o serie: reproducir, visto, audio y subtítulos, tráiler, capítulos, reparto y parecidas. */
class FichaActivity : Pantalla() {
    private val id by lazy { intent.getStringExtra("id").orEmpty() }

    private var cargada = false
    private var visto = false
    private var audioElegido: Int? = null
    private var subElegido: Int? = null

    private lateinit var temporadas: TemporadasVista
    private lateinit var reparto: FilaVista
    private lateinit var similares: FilaVista

    private fun texto(id: Int) = findViewById<TextView>(id)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.ficha)
        texto(R.id.titulo).text = intent.getStringExtra("titulo").orEmpty()
        temporadas = TemporadasVista(this, findViewById(R.id.bloque_temporadas))
        reparto = FilaVista(this, findViewById(R.id.reparto))
        similares = FilaVista(this, findViewById(R.id.similares))
        seguirFoco(findViewById(R.id.scroll), findViewById(R.id.bloques))
        texto(R.id.btn_reproducir).requestFocus()
    }

    override fun onStart() {
        super.onStart()
        cargar()
    }

    private fun cargar() {
        val aviso = texto(R.id.aviso)
        tareas.launch {
            try {
                Avisos.esperar()
                pintar(Servidor.objeto("GET", "Vidazmo/Tv/Ficha/$id"))
                cargada = true
                aviso.visibility = View.GONE
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (!cargada) {
                    aviso.setText(R.string.sin_conexion_ficha)
                    aviso.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun pintar(r: JSONObject) {
        findViewById<ImageView>(R.id.fondo).poner(r.texto("fondo"), if (Equipo.ligero(this)) 640 else 1280)
        val conLogo = r.texto("logo").isNotEmpty()
        findViewById<ImageView>(R.id.logo).apply {
            visibility = if (conLogo) View.VISIBLE else View.GONE
            poner(r.texto("logo"), 480)
        }
        texto(R.id.titulo).visibility = if (conLogo) View.GONE else View.VISIBLE
        texto(R.id.titulo).text = r.texto("titulo")

        val nota = r.optDouble("nota", 0.0)
        val dura = if (r.texto("tipo") == "Series") 0 else r.optInt("duracionMin", 0) // en una serie es la del capítulo
        texto(R.id.metadatos).text = listOf(
            if (nota > 0) String.format(java.util.Locale.ROOT, "★ %.1f", nota) else "",
            r.optInt("anio", 0).takeIf { it > 0 }?.toString().orEmpty(),
            if (dura >= 60) "${dura / 60} h ${dura % 60} min" else if (dura > 0) "$dura min" else "",
            r.texto("clasificacion"),
        ).filter { it.isNotEmpty() }.joinToString("  ·  ")
        texto(R.id.sinopsis).text = r.texto("sinopsis")

        val generos = findViewById<LinearLayout>(R.id.generos)
        generos.removeAllViews()
        r.optJSONArray("generos")?.let { g -> (0 until minOf(g.length(), 5)).map(g::getString) }?.forEach { nombre ->
            generos.addView(
                TextView(this).apply {
                    text = nombre
                    textSize = 12.5f
                    setTextColor(getColor(R.color.suave))
                    setBackgroundResource(R.drawable.chapa)
                    setPadding(dp(9), dp(3), dp(9), dp(3))
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(6) },
            )
        }

        val que = r.optJSONObject("reproducir")
        val posicion = que?.optLong("posicion") ?: 0
        val detalle = que?.texto("detalle").orEmpty()
        texto(R.id.btn_reproducir).apply {
            val capitulo = if (r.texto("tipo") == "Series") " " + detalle.substringBefore(" · ") else ""
            text = (getString(if (posicion > 0) R.string.continuar else R.string.ver) + capitulo).trim()
            setOnClickListener { if (que != null) reproducir(que.getString("id").replace("-", ""), que.texto("titulo", r.texto("titulo")), detalle, posicion) }
        }

        visto = r.optBoolean("visto", false)
        pintarVisto()
        texto(R.id.btn_visto).setOnClickListener {
            val nuevo = !visto
            tareas.launch {
                try {
                    Servidor.marcarVisto(id, nuevo)
                    visto = nuevo
                    pintarVisto()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    avisar(R.string.no_enviada)
                }
            }
        }

        val audios = r.optJSONArray("pistasAudio").objetos()
        val subs = r.optJSONArray("pistasSubtitulos").objetos()
        texto(R.id.btn_pistas).apply {
            visibility = if (audios.size > 1 || subs.isNotEmpty()) View.VISIBLE else View.GONE
            setOnClickListener {
                tareas.launch {
                    // La ficha no trae con qué distinguirlas. Si tarda, se enseñan con el nombre del servidor
                    val nombres = try {
                        withTimeoutOrNull(ESPERA_PISTAS_MS) { Servidor.objeto("GET", "Items/${que?.getString("id")}?userId=${Servidor.usuario}").optJSONArray("MediaStreams").objetos() }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }.orEmpty().associate { it.optInt("Index") to nombrePista(it, it.texto("DisplayTitle")) }
                    elegirPistas(audios, subs, nombres)
                }
            }
        }

        val trailer = r.texto("trailerUrl")
        texto(R.id.btn_trailer).apply {
            visibility = if (trailer.isNotEmpty()) View.VISIBLE else View.GONE
            setOnClickListener { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(trailer))) }.onFailure { avisar(R.string.sin_trailer) } }
        }

        temporadas.poner(r.optJSONArray("temporadas").objetos(), que?.texto("id").orEmpty()) { e ->
            reproducir(e.getString("id").replace("-", ""), r.texto("titulo"), nombreEpisodio(e), e.optLong("posicion"))
        }
        // El mismo actor puede salir dos veces, con dos papeles
        reparto.poner(getString(R.string.reparto), r.optJSONArray("reparto").objetos().distinctBy { it.texto("id") }.map {
            Tarjeta(it.texto("id"), "Person", it.texto("nombre"), it.texto("papel"), it.texto("imagen"))
        }, "persona") { startActivity(Intent(this, BuscarActivity::class.java).putExtra("consulta", it.titulo)) }
        similares.poner(getString(R.string.similares), r.optJSONArray("similares").objetos().map(::Tarjeta), "cartel", ::abrirFicha)
    }

    private fun pintarVisto() = texto(R.id.btn_visto).setText(if (visto) R.string.visto else R.string.marcar_visto).also {
        texto(R.id.btn_visto).isSelected = visto
    }

    private fun elegirPistas(audios: List<JSONObject>, subs: List<JSONObject>, nombres: Map<Int, String>) = Panel(this, getString(R.string.audio_y_subtitulos)).apply {
        if (audios.isNotEmpty()) rotulo(getString(R.string.audio))
        for (a in audios) {
            val i = a.getInt("indice")
            fila(nombres[i] ?: a.texto("titulo"), marcada = audioElegido == i) { audioElegido = i }
        }
        rotulo(getString(R.string.subtitulos))
        fila(getString(R.string.desactivados), marcada = subElegido == -1) { subElegido = -1 }
        for (s in subs) {
            val i = s.getInt("indice")
            fila(nombres[i] ?: s.texto("titulo"), marcada = subElegido == i) { subElegido = i }
        }
    }.ver()

    private fun reproducir(cual: String, titulo: String, detalle: String, posicion: Long) {
        val intent = Intent(this, ReproductorActivity::class.java)
            .putExtra("id", cual).putExtra("titulo", titulo).putExtra("detalle", detalle).putExtra("posicion", posicion / 10_000)
        audioElegido?.let { intent.putExtra("audioIndex", it) }
        subElegido?.let { intent.putExtra("subIndex", it) }
        startActivity(intent)
    }

    private companion object {
        const val ESPERA_PISTAS_MS = 1_500L
    }
}
