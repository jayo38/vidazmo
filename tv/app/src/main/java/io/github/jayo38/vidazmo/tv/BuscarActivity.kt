package io.github.jayo38.vidazmo.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import coil3.load
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Búsqueda unificada: servidor local + actores (filmografía) + Seerr (solicitar). */
class BuscarActivity : Activity() {
    private val tareas = MainScope()
    private var busqueda: Job? = null

    private lateinit var campo: EditText
    private lateinit var estado: TextView
    private lateinit var resultados: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(dp(36), dp(22), dp(36), dp(16))
        }

        val barra = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        barra.addView(ImageView(this).apply {
            setImageResource(R.drawable.icono)
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(12) }
        })
        campo = EditText(this).apply {
            hint = "Buscar películas, series, actores o solicitar…"
            setHintTextColor(Color.parseColor("#8A909E"))
            setTextColor(Color.WHITE)
            textSize = 15f
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = Tema.botonOscuro(this@BuscarActivity, 8)
            setPadding(dp(16), dp(10), dp(16), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
            setOnEditorActionListener { _, _, _ ->
                lanzarBusqueda(text.toString())
                true
            }
        }
        barra.addView(campo)

        val btnBuscar = TextView(this).apply {
            text = getString(R.string.buscar)
            textSize = 14f
            setTextColor(Color.BLACK)
            paint.isFakeBoldText = true
            background = Tema.botonBlanco(this@BuscarActivity, 8)
            gravity = Gravity.CENTER
            isFocusable = true
            isClickable = true
            setPadding(dp(20), 0, dp(20), 0)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)).apply {
                marginStart = dp(10)
            }
            setOnClickListener { lanzarBusqueda(campo.text.toString()) }
        }
        barra.addView(btnBuscar)
        raiz.addView(barra)

        estado = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#B4BAC4"))
            setPadding(0, dp(14), 0, dp(4))
            visibility = View.GONE
        }
        raiz.addView(estado)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
        }
        resultados = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(32))
        }
        scroll.addView(resultados)
        raiz.addView(scroll)
        setContentView(raiz)

        val inicial = intent.getStringExtra("consulta").orEmpty()
        if (inicial.isNotEmpty()) {
            campo.setText(inicial)
            lanzarBusqueda(inicial)
        } else {
            campo.requestFocus()
        }
    }

    override fun onDestroy() {
        tareas.cancel()
        super.onDestroy()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun lanzarBusqueda(textoRaw: String) {
        val q = textoRaw.trim()
        if (q.length < 2) {
            estado.text = "Escribe al menos 2 letras"
            estado.visibility = View.VISIBLE
            return
        }
        busqueda?.cancel()
        resultados.removeAllViews()
        estado.text = "Buscando «$q»…"
        estado.visibility = View.VISIBLE

        busqueda = tareas.launch {
            val enc = Uri.encode(q)
            val dLocal = async { runCatching { Servidor.objeto("GET", "Vidazmo/Tv/Buscar?q=$enc") }.getOrNull() }
            val dSeerr = async { runCatching { Servidor.objeto("GET", "Vidazmo/Solicitudes/Buscar?q=$enc") }.getOrNull() }
            val local = dLocal.await()
            val seerr = dSeerr.await()

            resultados.removeAllViews()
            var total = 0

            // 1. En tu servidor
            val locales = local?.optJSONArray("titulos") ?: JSONArray()
            if (locales.length() > 0) {
                total += locales.length()
                anadirSeccionLocal("En tu servidor", locales)
            }

            // 2. Actores / Personas (Seerr + locales)
            val actoresLocales = local?.optJSONArray("actores") ?: JSONArray()
            val seerrTodos = seerr?.optJSONArray("resultados") ?: JSONArray()
            val personasSeerr = (0 until seerrTodos.length())
                .map { seerrTodos.getJSONObject(it) }
                .filter { it.optString("tipo") == "person" }
            val titulosSeerr = (0 until seerrTodos.length())
                .map { seerrTodos.getJSONObject(it) }
                .filter { it.optString("tipo") != "person" }

            if (personasSeerr.isNotEmpty() || actoresLocales.length() > 0) {
                total += personasSeerr.size + actoresLocales.length()
                anadirSeccionActores(actoresLocales, personasSeerr)
            }

            // 3. Solicitar (Seerr)
            if (titulosSeerr.isNotEmpty()) {
                total += titulosSeerr.size
                anadirSeccionSeerr("Solicitar (Seerr)", titulosSeerr)
            }

            if (total == 0) {
                estado.text = "Sin resultados para «$q»"
                estado.visibility = View.VISIBLE
            } else {
                estado.visibility = View.GONE
            }
        }
    }

    private fun tituloSeccion(texto: String): TextView = TextView(this).apply {
        text = texto
        textSize = 16.5f
        setTextColor(Color.WHITE)
        paint.isFakeBoldText = true
        setPadding(0, dp(14), 0, dp(8))
    }

    private fun filaHorizontal(): Pair<HorizontalScrollView, LinearLayout> {
        val h = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val l = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        h.addView(l)
        return h to l
    }

    private fun anadirSeccionLocal(titulo: String, arr: JSONArray) {
        resultados.addView(tituloSeccion(titulo))
        val (h, fila) = filaHorizontal()
        for (i in 0 until arr.length()) {
            val t = Tarjeta(arr.getJSONObject(i))
            val v = LayoutInflater.from(this).inflate(R.layout.tarjeta, fila, false)
            v.layoutParams = LinearLayout.LayoutParams(dp(132), ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(14) }
            val marco = v.findViewById<View>(R.id.marco)
            marco.layoutParams = marco.layoutParams.apply { height = dp(196) }
            marco.foreground = Tema.marcoFoco(this)
            v.findViewById<View>(R.id.progreso).visibility = View.GONE
            if (t.imagen.isNotEmpty()) v.findViewById<ImageView>(R.id.imagen).load(Servidor.imagenUrl(t.imagen, 220))
            v.findViewById<TextView>(R.id.titulo).text = t.titulo
            v.findViewById<TextView>(R.id.detalle).text = t.detalle
            v.setOnClickListener {
                startActivity(Intent(this, FichaActivity::class.java).putExtra("id", t.id).putExtra("titulo", t.titulo))
            }
            fila.addView(v)
        }
        resultados.addView(h)
    }

    private fun anadirSeccionActores(locales: JSONArray, seerrPersonas: List<JSONObject>) {
        resultados.addView(tituloSeccion("Actores y directores"))
        val (h, fila) = filaHorizontal()
        val nombresVistos = mutableSetOf<String>()

        for (p in seerrPersonas.take(10)) {
            val nombre = p.optString("titulo")
            if (nombre.isEmpty() || !nombresVistos.add(nombre.lowercase())) continue
            val idSeerr = p.optInt("id", 0)
            fila.addView(tarjetaActor(nombre, p.optString("sinopsis"), p.optString("poster")) {
                abrirActorSeerr(idSeerr, nombre)
            })
        }
        for (i in 0 until locales.length()) {
            val p = locales.getJSONObject(i)
            val nombre = p.optString("nombre")
            if (nombre.isEmpty() || !nombresVistos.add(nombre.lowercase())) continue
            val idLocal = p.getString("id").replace("-", "")
            fila.addView(tarjetaActor(nombre, "En tu servidor", Servidor.imagenUrl(p.optString("imagen"), 180)) {
                abrirActorLocal(idLocal, nombre)
            })
        }
        resultados.addView(h)
    }

    private fun tarjetaActor(nombre: String, sub: String, fotoUrl: String, alPulsar: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isClickable = true
            background = Tema.botonOscuro(this@BuscarActivity, 10)
            setPadding(dp(10), dp(8), dp(14), dp(8))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(10)
            }
            val iv = ImageView(this@BuscarActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(10) }
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(Color.parseColor("#2B2F3A"))
            }
            if (fotoUrl.isNotEmpty()) iv.load(fotoUrl)
            addView(iv)
            val col = LinearLayout(this@BuscarActivity).apply { orientation = LinearLayout.VERTICAL }
            col.addView(TextView(this@BuscarActivity).apply {
                text = nombre
                textSize = 13.5f
                setTextColor(Color.WHITE)
                paint.isFakeBoldText = true
                maxLines = 1
            })
            if (sub.isNotEmpty()) {
                col.addView(TextView(this@BuscarActivity).apply {
                    text = sub
                    textSize = 11f
                    setTextColor(Color.parseColor("#A0A4AE"))
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    maxWidth = dp(180)
                })
            }
            addView(col)
            setOnClickListener { alPulsar() }
        }

    private fun abrirActorLocal(idLocal: String, nombre: String) {
        estado.text = "Cargando filmografía de $nombre…"
        estado.visibility = View.VISIBLE
        tareas.launch {
            runCatching { Servidor.objeto("GET", "Vidazmo/Tv/Actor/$idLocal") }.onSuccess { r ->
                resultados.removeAllViews()
                estado.visibility = View.GONE
                val arr = r.optJSONArray("titulos") ?: JSONArray()
                if (arr.length() > 0) anadirSeccionLocal("En tu servidor · $nombre", arr)
                else {
                    estado.text = "Sin títulos locales de $nombre"
                    estado.visibility = View.VISIBLE
                }
            }.onFailure {
                estado.text = "No se pudo cargar a $nombre"
            }
        }
    }

    private fun abrirActorSeerr(idSeerr: Int, nombre: String) {
        estado.text = "Cargando filmografía de $nombre…"
        estado.visibility = View.VISIBLE
        tareas.launch {
            runCatching { Servidor.objeto("GET", "Vidazmo/Solicitudes/Persona/$idSeerr") }.onSuccess { r ->
                resultados.removeAllViews()
                estado.visibility = View.GONE
                val film = r.optJSONArray("filmografia") ?: JSONArray()
                val listaSeerr = mutableListOf<JSONObject>()
                val listaLocal = JSONArray()
                for (i in 0 until film.length()) {
                    val f = film.getJSONObject(i)
                    val localId = f.optString("localId")
                    if (localId.isNotEmpty()) {
                        listaLocal.put(
                            JSONObject()
                                .put("id", localId)
                                .put("tipo", if (f.optString("tipo") == "tv") "Series" else "Movie")
                                .put("titulo", f.optString("titulo"))
                                .put("detalle", f.optString("anio"))
                                .put("imagen", f.optString("poster")),
                        )
                    } else {
                        listaSeerr += f
                    }
                }
                if (listaLocal.length() > 0) anadirSeccionLocal("En tu servidor · $nombre", listaLocal)
                if (listaSeerr.isNotEmpty()) anadirSeccionSeerr("Solicitar · $nombre", listaSeerr)
                if (listaLocal.length() == 0 && listaSeerr.isEmpty()) {
                    estado.text = "Sin filmografía para $nombre"
                    estado.visibility = View.VISIBLE
                }
            }.onFailure {
                estado.text = "No se pudo cargar la filmografía de $nombre"
            }
        }
    }

    private fun anadirSeccionSeerr(titulo: String, lista: List<JSONObject>) {
        resultados.addView(tituloSeccion(titulo))
        val (h, fila) = filaHorizontal()
        for (item in lista.take(20)) {
            val v = LayoutInflater.from(this).inflate(R.layout.tarjeta, fila, false)
            v.layoutParams = LinearLayout.LayoutParams(dp(132), ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(14) }
            val marco = v.findViewById<View>(R.id.marco)
            marco.layoutParams = marco.layoutParams.apply { height = dp(196) }
            marco.foreground = Tema.marcoFoco(this)
            v.findViewById<View>(R.id.progreso).visibility = View.GONE
            val poster = item.optString("poster")
            if (poster.isNotEmpty()) v.findViewById<ImageView>(R.id.imagen).load(poster)

            val estadoMedia = item.optInt("estadoMedia", 0)
            val badgeText = when (estadoMedia) {
                5 -> "Disponible"
                2, 3, 4 -> "Solicitada"
                else -> "Pedir"
            }
            val etiq = v.findViewById<TextView>(R.id.etiqueta)
            etiq.visibility = View.VISIBLE
            etiq.text = badgeText
            etiq.background = Tema.pastillaAcento(this, 4)

            val nombre = item.optString("titulo")
            val tipo = item.optString("tipo")
            val anio = item.optString("anio")
            v.findViewById<TextView>(R.id.titulo).text = nombre
            v.findViewById<TextView>(R.id.detalle).text = listOf(if (tipo == "tv") "Serie" else "Película", anio).filter { it.isNotEmpty() }.joinToString(" · ")

            v.setOnClickListener {
                if (estadoMedia in 2..5) {
                    Toast.makeText(this, "$nombre: $badgeText", Toast.LENGTH_SHORT).show()
                } else {
                    confirmarPedido(item.optInt("id"), tipo, nombre, etiq)
                }
            }
            fila.addView(v)
        }
        resultados.addView(h)
    }

    private fun confirmarPedido(mediaId: Int, tipo: String, titulo: String, badge: TextView) {
        AlertDialog.Builder(this)
            .setTitle("Solicitar «$titulo»")
            .setMessage("Se enviará la solicitud a Seerr.")
            .setNegativeButton(R.string.cancelar, null)
            .setPositiveButton("Pedir") { _, _ ->
                tareas.launch {
                    val cuerpo = JSONObject()
                        .put("tipo", tipo)
                        .put("mediaId", mediaId)
                        .put("is4k", false)
                    runCatching { Servidor.pedir("POST", "Vidazmo/Solicitudes/Pedir", cuerpo) }
                        .onSuccess {
                            badge.text = "Solicitada"
                            Toast.makeText(this@BuscarActivity, "Solicitud enviada: $titulo", Toast.LENGTH_SHORT).show()
                        }
                        .onFailure {
                            Toast.makeText(this@BuscarActivity, "No se pudo enviar la solicitud", Toast.LENGTH_LONG).show()
                        }
                }
            }
            .show()
    }
}
