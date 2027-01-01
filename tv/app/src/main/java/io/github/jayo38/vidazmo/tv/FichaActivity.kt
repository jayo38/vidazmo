package io.github.jayo38.vidazmo.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import coil3.load
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Ficha completa de película o serie: tráiler, temporadas/episodios, reparto, audio/subs y reproducir. */
class FichaActivity : Activity() {
    private val tareas = MainScope()
    private val id by lazy { intent.getStringExtra("id").orEmpty() }
    private val ligero by lazy { Equipo.ligero(this) }

    private var datos: JSONObject? = null
    private var visto = false
    private var audioElegido: Int? = null
    private var subElegido: Int? = null
    private var temporadaActiva = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.ficha)
        findViewById<TextView>(R.id.titulo).text = intent.getStringExtra("titulo").orEmpty()
        findViewById<TextView>(R.id.btn_reproducir).background = Tema.botonBlanco(this)
        findViewById<TextView>(R.id.btn_trailer).background = Tema.botonOscuro(this)
        findViewById<TextView>(R.id.btn_pistas).background = Tema.botonOscuro(this)
        findViewById<TextView>(R.id.btn_visto).background = Tema.botonOscuro(this)
        findViewById<View>(R.id.btn_reproducir).requestFocus()
    }

    override fun onStart() {
        super.onStart()
        cargar()
    }

    override fun onDestroy() {
        tareas.cancel()
        super.onDestroy()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun cargar() {
        val aviso = findViewById<TextView>(R.id.aviso)
        if (datos == null) {
            aviso.setText(R.string.cargando)
            aviso.visibility = View.VISIBLE
        }
        tareas.launch {
            try {
                Avisos.esperar()
                val r = Servidor.objeto("GET", "Vidazmo/Tv/Ficha/$id")
                datos = r
                aviso.visibility = View.GONE
                pintar(r)
            } catch (_: Exception) {
                aviso.setText(R.string.sin_conexion)
                aviso.visibility = View.VISIBLE
            }
        }
    }

    private fun pintar(r: JSONObject) {
        val fondo = r.optString("fondo")
        if (fondo.isNotEmpty()) findViewById<ImageView>(R.id.fondo).load(Servidor.imagenUrl(fondo, if (ligero) 640 else 960))

        val logoUrl = r.optString("logo")
        val ivLogo = findViewById<ImageView>(R.id.logo)
        val tvTitulo = findViewById<TextView>(R.id.titulo)
        if (logoUrl.isNotEmpty()) {
            ivLogo.visibility = View.VISIBLE
            tvTitulo.visibility = View.GONE
            ivLogo.load(Servidor.imagenUrl(logoUrl, 360))
        } else {
            ivLogo.visibility = View.GONE
            tvTitulo.visibility = View.VISIBLE
            tvTitulo.text = r.optString("titulo")
        }

        val partes = mutableListOf<String>()
        val nota = r.optDouble("nota", 0.0)
        if (nota > 0) partes += String.format("★ %.1f", nota)
        val anio = r.optInt("anio", 0)
        if (anio > 0) partes += anio.toString()
        val dur = r.optInt("duracionMin", 0)
        if (dur > 0) partes += if (dur >= 60) "${dur / 60} h ${dur % 60} min" else "$dur min"
        val clas = r.optString("clasificacion")
        if (clas.isNotEmpty()) partes += clas
        findViewById<TextView>(R.id.metadatos).text = partes.joinToString("  ·  ")

        val generosArr = r.optJSONArray("generos") ?: JSONArray()
        val generos = (0 until generosArr.length()).map { generosArr.getString(it) }
        findViewById<TextView>(R.id.generos).text = generos.joinToString(" · ")
        findViewById<TextView>(R.id.sinopsis).text = r.optString("sinopsis")

        // Botón Reproducir / Continuar
        val rep = r.optJSONObject("reproducir")
        val btnRep = findViewById<TextView>(R.id.btn_reproducir)
        val posRep = rep?.optLong("posicion", 0L) ?: 0L
        val detRep = rep?.optString("detalle").orEmpty()
        btnRep.text = when {
            r.optString("tipo") == "Series" && detRep.isNotEmpty() ->
                (if (posRep > 0) "Continuar " else "Ver ") + detRep.substringBefore(" · ")
            posRep > 0 -> getString(R.string.continuar)
            else -> getString(R.string.ver)
        }
        btnRep.setOnClickListener {
            if (rep != null) {
                lanzarReproductor(
                    rep.getString("id").replace("-", ""),
                    rep.optString("titulo", r.optString("titulo")),
                    detRep,
                    posRep / 10_000,
                )
            }
        }

        // Tráiler
        val trailerUrl = r.optString("trailerUrl")
        val btnTrailer = findViewById<TextView>(R.id.btn_trailer)
        btnTrailer.visibility = if (trailerUrl.isNotEmpty()) View.VISIBLE else View.GONE
        btnTrailer.setOnClickListener {
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(trailerUrl)))
            }.onFailure {
                Toast.makeText(this, R.string.sin_trailer, Toast.LENGTH_SHORT).show()
            }
        }

        // Audio / Subtítulos
        val audios = r.optJSONArray("pistasAudio") ?: JSONArray()
        val subs = r.optJSONArray("pistasSubtitulos") ?: JSONArray()
        val btnPistas = findViewById<TextView>(R.id.btn_pistas)
        btnPistas.visibility = if (audios.length() > 0 || subs.length() > 0) View.VISIBLE else View.GONE
        btnPistas.setOnClickListener { elegirPistas(audios, subs) }

        // Marcar visto
        visto = r.optBoolean("visto", false)
        val btnVisto = findViewById<TextView>(R.id.btn_visto)
        fun actualizarVisto() {
            btnVisto.text = if (visto) "✓ Visto" else "Marcar visto"
        }
        actualizarVisto()
        btnVisto.setOnClickListener {
            val nuevo = !visto
            tareas.launch {
                runCatching { Servidor.marcarVisto(id, nuevo) }.onSuccess {
                    visto = nuevo
                    actualizarVisto()
                }
            }
        }

        // Temporadas y episodios
        val temporadas = r.optJSONArray("temporadas") ?: JSONArray()
        val bloqueTemp = findViewById<View>(R.id.bloque_temporadas)
        if (temporadas.length() > 0) {
            bloqueTemp.visibility = View.VISIBLE
            pintarTemporadas(r.optString("titulo"), temporadas)
        } else {
            bloqueTemp.visibility = View.GONE
        }

        // Reparto
        val reparto = r.optJSONArray("reparto") ?: JSONArray()
        val bloqueRep = findViewById<View>(R.id.bloque_reparto)
        if (reparto.length() > 0) {
            bloqueRep.visibility = View.VISIBLE
            pintarReparto(reparto)
        } else {
            bloqueRep.visibility = View.GONE
        }

        // Similares
        val similares = r.optJSONArray("similares") ?: JSONArray()
        val bloqueSim = findViewById<View>(R.id.bloque_similares)
        if (similares.length() > 0) {
            bloqueSim.visibility = View.VISIBLE
            pintarSimilares(similares)
        } else {
            bloqueSim.visibility = View.GONE
        }
    }

    private fun elegirPistas(audios: JSONArray, subs: JSONArray) {
        val opciones = mutableListOf<String>()
        val acciones = mutableListOf<() -> Unit>()
        for (i in 0 until audios.length()) {
            val a = audios.getJSONObject(i)
            val idx = a.getInt("indice")
            val vo = if (a.optBoolean("esVo")) " [VO]" else ""
            val marca = if (audioElegido == idx) "✓ " else ""
            opciones += "${marca}Audio: ${a.optString("titulo")}$vo"
            acciones += {
                audioElegido = idx
                Toast.makeText(this, "Audio: ${a.optString("titulo")}$vo", Toast.LENGTH_SHORT).show()
            }
        }
        opciones += (if (subElegido == -1) "✓ " else "") + "Subtítulos: Desactivados"
        acciones += {
            subElegido = -1
            Toast.makeText(this, "Subtítulos desactivados", Toast.LENGTH_SHORT).show()
        }
        for (i in 0 until subs.length()) {
            val s = subs.getJSONObject(i)
            val idx = s.getInt("indice")
            val marca = if (subElegido == idx) "✓ " else ""
            opciones += "${marca}Subs: ${s.optString("titulo")}"
            acciones += {
                subElegido = idx
                Toast.makeText(this, "Subs: ${s.optString("titulo")}", Toast.LENGTH_SHORT).show()
            }
        }
        AlertDialog.Builder(this)
            .setTitle("Audio y subtítulos")
            .setItems(opciones.toTypedArray()) { _, which -> acciones[which]() }
            .show()
    }

    private fun pintarTemporadas(nombreSerie: String, temporadas: JSONArray) {
        val tabs = findViewById<LinearLayout>(R.id.temporadas_tabs)
        tabs.removeAllViews()
        if (temporadaActiva >= temporadas.length()) temporadaActiva = 0

        for (i in 0 until temporadas.length()) {
            val t = temporadas.getJSONObject(i)
            val activo = i == temporadaActiva
            val btn = TextView(this).apply {
                text = t.optString("nombre", "Temporada ${i + 1}")
                textSize = 14f
                setTextColor(if (activo) Color.BLACK else Color.WHITE)
                background = if (activo) Tema.botonBlanco(this@FichaActivity) else Tema.botonOscuro(this@FichaActivity)
                isFocusable = true
                isClickable = true
                setPadding(dp(16), dp(8), dp(16), dp(8))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(10)
                }
                setOnClickListener {
                    temporadaActiva = i
                    pintarTemporadas(nombreSerie, temporadas)
                }
            }
            tabs.addView(btn)
        }

        val eps = temporadas.getJSONObject(temporadaActiva).optJSONArray("episodios") ?: JSONArray()
        val fila = findViewById<LinearLayout>(R.id.episodios_fila)
        fila.removeAllViews()
        for (i in 0 until eps.length()) {
            val e = eps.getJSONObject(i)
            val v = LayoutInflater.from(this).inflate(R.layout.tarjeta, fila, false)
            val ancho = dp(240)
            val alto = dp(135)
            v.layoutParams = LinearLayout.LayoutParams(ancho, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(14)
            }
            val marco = v.findViewById<View>(R.id.marco)
            marco.layoutParams = marco.layoutParams.apply { height = alto }
            marco.foreground = Tema.marcoFoco(this)
            val img = e.optString("imagen")
            if (img.isNotEmpty()) v.findViewById<ImageView>(R.id.imagen).load(Servidor.imagenUrl(img, if (ligero) 240 else 360))
            val prog = e.optDouble("progreso", 0.0)
            val barra = v.findViewById<ProgressBar>(R.id.progreso)
            barra.visibility = if (prog > 0) View.VISIBLE else View.GONE
            if (prog > 0) {
                barra.progressDrawable = Tema.barraProgreso(this)
                barra.progress = (prog * 1000).toInt()
            }
            val num = e.optInt("numero", i + 1)
            val temp = e.optInt("temporada", temporadaActiva + 1)
            val dur = e.optInt("duracionMin", 0)
            v.findViewById<TextView>(R.id.titulo).text = "E$num · ${e.optString("titulo")}"
            v.findViewById<TextView>(R.id.detalle).text = buildString {
                if (dur > 0) append("$dur min")
                if (e.optBoolean("visto")) append(if (isNotEmpty()) " · Visto" else "Visto")
            }
            v.setOnClickListener {
                lanzarReproductor(
                    e.getString("id").replace("-", ""),
                    nombreSerie,
                    "T$temp E$num · ${e.optString("titulo")}",
                    e.optLong("posicion", 0L) / 10_000,
                )
            }
            fila.addView(v)
        }
    }

    private fun pintarReparto(reparto: JSONArray) {
        val fila = findViewById<LinearLayout>(R.id.reparto_fila)
        fila.removeAllViews()
        for (i in 0 until reparto.length()) {
            val p = reparto.getJSONObject(i)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                isFocusable = true
                isClickable = true
                background = Tema.itemLista(this@FichaActivity)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(dp(120), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = dp(10)
                }
            }
            val iv = ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(104), dp(124))
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(Color.parseColor("#1A1C22"))
            }
            val img = p.optString("imagen")
            if (img.isNotEmpty()) iv.load(Servidor.imagenUrl(img, 180))
            card.addView(iv)
            card.addView(TextView(this).apply {
                text = p.optString("nombre")
                textSize = 12.5f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(Color.WHITE)
                setPadding(0, dp(6), 0, 0)
            })
            card.addView(TextView(this).apply {
                text = p.optString("papel")
                textSize = 11f
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(Color.parseColor("#A0A4AE"))
            })
            card.setOnClickListener {
                startActivity(
                    Intent(this, BuscarActivity::class.java)
                        .putExtra("consulta", p.optString("nombre")),
                )
            }
            fila.addView(card)
        }
    }

    private fun pintarSimilares(similares: JSONArray) {
        val fila = findViewById<LinearLayout>(R.id.similares_fila)
        fila.removeAllViews()
        for (i in 0 until similares.length()) {
            val t = Tarjeta(similares.getJSONObject(i))
            val v = LayoutInflater.from(this).inflate(R.layout.tarjeta, fila, false)
            v.layoutParams = LinearLayout.LayoutParams(dp(130), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(14)
            }
            val marco = v.findViewById<View>(R.id.marco)
            marco.layoutParams = marco.layoutParams.apply { height = dp(195) }
            marco.foreground = Tema.marcoFoco(this)
            if (t.imagen.isNotEmpty()) v.findViewById<ImageView>(R.id.imagen).load(Servidor.imagenUrl(t.imagen, 220))
            v.findViewById<View>(R.id.progreso).visibility = View.GONE
            v.findViewById<TextView>(R.id.titulo).text = t.titulo
            v.findViewById<TextView>(R.id.detalle).text = t.detalle
            v.setOnClickListener {
                startActivity(Intent(this, FichaActivity::class.java).putExtra("id", t.id).putExtra("titulo", t.titulo))
            }
            fila.addView(v)
        }
    }

    private fun lanzarReproductor(itemId: String, titulo: String, detalle: String, posicionMs: Long) {
        val intent = Intent(this, ReproductorActivity::class.java)
            .putExtra("id", itemId)
            .putExtra("titulo", titulo)
            .putExtra("detalle", detalle)
            .putExtra("posicion", posicionMs)
        audioElegido?.let { intent.putExtra("audioIndex", it) }
        subElegido?.let { intent.putExtra("subIndex", it) }
        startActivity(intent)
    }
}
