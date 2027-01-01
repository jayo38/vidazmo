package io.github.jayo38.vidazmo.tv

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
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

/**
 * Pantalla de Ajustes y Cambio de perfil de Vidazmo TV:
 * - Autoactualización desde la propia app (canal tv-v*, sin pisar latest del móvil)
 * - Tono de apoyo configurable (Azul Vidazmo, Violeta, Índigo, Esmeralda, Rojo, Ámbar)
 * - Preferencias de audio (VO), subtítulos, saltar intro
 * - Cambiar perfil (Users/Public) y enviar info del dispositivo
 */
class AjustesActivity : Activity() {
    private val tareas = MainScope()
    private var pestana = "ajustes"

    private lateinit var btnTabAjustes: TextView
    private lateinit var btnTabPerfiles: TextView
    private lateinit var cuerpo: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pestana = intent.getStringExtra("pestana") ?: "ajustes"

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
            text = "Vidazmo TV"
            textSize = 22f
            setTextColor(Color.WHITE)
            paint.isFakeBoldText = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })

        btnTabAjustes = TextView(this).apply {
            text = getString(R.string.ajustes)
            textSize = 13.5f
            isFocusable = true
            isClickable = true
            setPadding(dp(16), dp(8), dp(16), dp(8))
            setOnClickListener {
                pestana = "ajustes"
                pintar()
            }
        }
        btnTabPerfiles = TextView(this).apply {
            text = "Cambiar perfil"
            textSize = 13.5f
            isFocusable = true
            isClickable = true
            setPadding(dp(16), dp(8), dp(16), dp(8))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8)
            }
            setOnClickListener {
                pestana = "perfiles"
                pintar()
            }
        }
        cab.addView(btnTabAjustes)
        cab.addView(btnTabPerfiles)
        raiz.addView(cab)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
        }
        cuerpo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(18), 0, dp(32))
        }
        scroll.addView(cuerpo)
        raiz.addView(scroll)
        setContentView(raiz)

        pintar()
    }

    override fun onDestroy() {
        tareas.cancel()
        super.onDestroy()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun pintar() {
        val esAjustes = pestana == "ajustes"
        btnTabAjustes.background = if (esAjustes) Tema.botonBlanco(this) else Tema.botonOscuro(this)
        btnTabAjustes.setTextColor(if (esAjustes) Color.BLACK else Color.WHITE)
        btnTabPerfiles.background = if (!esAjustes) Tema.botonBlanco(this) else Tema.botonOscuro(this)
        btnTabPerfiles.setTextColor(if (!esAjustes) Color.BLACK else Color.WHITE)

        cuerpo.removeAllViews()
        if (esAjustes) pintarAjustes() else pintarPerfiles()
    }

    // ---- Pestaña Ajustes ----

    private fun pintarAjustes() {
        // 1. Actualización (lo más importante, arriba del todo)
        cuerpo.addView(seccion("Actualización de la app (canal tv-v*)"))
        cuerpo.addView(
            filaAjuste(
                "Comprobar actualizaciones",
                "Instalada: ${BuildConfig.VERSION_NAME} (código ${BuildConfig.VERSION_CODE}) · Solo busca etiquetas tv-v*, sin tocar la app del móvil",
                "Comprobar",
                destacado = true,
            ) { comprobarActualizacionManual() },
        )

        // 2. Aspecto y tono de apoyo
        cuerpo.addView(seccion("Aspecto"))
        cuerpo.addView(
            filaAjuste(
                "Tono de apoyo",
                "Fondo negro puro + color de foco, progreso y acentos",
                Tema.nombreTono,
            ) { elegirTono() },
        )

        // 3. Reproducción
        cuerpo.addView(seccion("Reproducción"))
        val txtAudio = when (Tema.audioPreferido) {
            "vo" -> "Versión original (VO)"
            "es" -> "Español"
            else -> "Automático"
        }
        cuerpo.addView(
            filaAjuste("Audio preferido", "Pista seleccionada al abrir un vídeo", txtAudio) {
                val opciones = arrayOf("Automático", "Versión original (VO)", "Español")
                val valores = arrayOf("auto", "vo", "es")
                AlertDialog.Builder(this).setTitle("Audio preferido").setItems(opciones) { _, i ->
                    Tema.audioPreferido = valores[i]
                    pintar()
                }.show()
            },
        )

        val txtSubs = when (Tema.subtitulosPreferidos) {
            "off" -> "Desactivados"
            "forzados" -> "Español (forzados)"
            else -> "Español"
        }
        cuerpo.addView(
            filaAjuste("Subtítulos", "Idioma predeterminado", txtSubs) {
                val opciones = arrayOf("Español", "Español (forzados)", "Desactivados")
                val valores = arrayOf("es", "forzados", "off")
                AlertDialog.Builder(this).setTitle("Subtítulos").setItems(opciones) { _, i ->
                    Tema.subtitulosPreferidos = valores[i]
                    pintar()
                }.show()
            },
        )

        val txtTam = when (Tema.tamanoSubs) {
            "normal" -> "Normal"
            "enorme" -> "Enorme"
            else -> "Grande"
        }
        cuerpo.addView(
            filaAjuste("Tamaño de subtítulos", "Grande de fábrica para leer cómodamente desde el sofá", txtTam) {
                val opciones = arrayOf("Normal", "Grande", "Enorme")
                val valores = arrayOf("normal", "grande", "enorme")
                AlertDialog.Builder(this).setTitle("Tamaño de subtítulos").setItems(opciones) { _, i ->
                    Tema.tamanoSubs = valores[i]
                    pintar()
                }.show()
            },
        )

        val txtIntro = when (Tema.saltarIntro) {
            "auto" -> "Saltar sola"
            "off" -> "Desactivado"
            else -> "Mostrar botón (OK)"
        }
        cuerpo.addView(
            filaAjuste("Saltar intro", "Usa los segmentos de intro del servidor", txtIntro) {
                val opciones = arrayOf("Mostrar botón (OK)", "Saltar sola", "Desactivado")
                val valores = arrayOf("boton", "auto", "off")
                AlertDialog.Builder(this).setTitle("Saltar intro").setItems(opciones) { _, i ->
                    Tema.saltarIntro = valores[i]
                    pintar()
                }.show()
            },
        )

        // 4. Dispositivo y cuenta
        cuerpo.addView(seccion("Dispositivo y cuenta"))
        cuerpo.addView(
            filaAjuste(
                getString(R.string.enviar_info),
                "Envía modelo, Android, RAM, resolución, HDR, wifi y códecs al servidor",
                "Enviar",
            ) { enviarInfo() },
        )
        cuerpo.addView(
            filaAjuste(
                getString(R.string.salir),
                "Servidor: ${Servidor.direccion} · Usuario: ${Servidor.nombreUsuario.ifEmpty { "actual" }}",
                "Salir",
            ) { cerrarSesion() },
        )

        cuerpo.getChildAt(1)?.requestFocus()
    }

    private fun elegirTono() {
        val nombres = Tema.tonos.map { t -> (if (t.id == Tema.tonoId) "✓ " else "") + t.nombre }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Tono de apoyo")
            .setItems(nombres) { _, i ->
                Tema.tonoId = Tema.tonos[i].id
                pintar()
                Toast.makeText(this, "Tono aplicado: ${Tema.nombreTono}", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun comprobarActualizacionManual() {
        Toast.makeText(this, "Buscando versiones tv-v*…", Toast.LENGTH_SHORT).show()
        tareas.launch {
            val nueva = runCatching { ActualizacionTv.buscar() }.getOrElse {
                Toast.makeText(this@AjustesActivity, R.string.actualizar_error, Toast.LENGTH_LONG).show()
                return@launch
            }
            if (nueva == null) {
                Toast.makeText(this@AjustesActivity, getString(R.string.actualizar_al_dia, BuildConfig.VERSION_NAME), Toast.LENGTH_LONG).show()
                return@launch
            }
            AlertDialog.Builder(this@AjustesActivity)
                .setTitle(getString(R.string.actualizar_titulo, nueva.tag))
                .setMessage(nueva.notas.ifEmpty { "Se descargará e instalará ${nueva.tag}." })
                .setNegativeButton(R.string.cancelar, null)
                .setPositiveButton(R.string.actualizar_ahora) { _, _ ->
                    Toast.makeText(this@AjustesActivity, "Descargando ${nueva.tag}…", Toast.LENGTH_LONG).show()
                    tareas.launch {
                        val ok = runCatching { ActualizacionTv.descargarEInstalar(this@AjustesActivity, nueva) }.getOrDefault(false)
                        if (!ok) Toast.makeText(this@AjustesActivity, R.string.actualizar_permiso, Toast.LENGTH_LONG).show()
                    }
                }
                .show()
        }
    }

    private fun enviarInfo() {
        val info = Equipo.info(this)
        val texto = info.keys().asSequence().joinToString("\n") { k ->
            "$k: " + (info.optJSONArray(k)?.let { a -> (0 until a.length()).joinToString(", ") { a.getString(it) } } ?: info.get(k))
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.enviar_info)
            .setMessage(texto)
            .setNegativeButton(R.string.cancelar, null)
            .setPositiveButton(R.string.enviar) { _, _ ->
                tareas.launch {
                    val ok = runCatching { Servidor.pedir("POST", "Vidazmo/Tv/Equipo", info) }.isSuccess
                    Toast.makeText(this@AjustesActivity, if (ok) R.string.enviada else R.string.no_enviada, Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }

    private fun cerrarSesion() {
        AlertDialog.Builder(this)
            .setTitle(R.string.salir)
            .setMessage(R.string.salir_pregunta)
            .setNegativeButton(R.string.cancelar, null)
            .setPositiveButton(R.string.salir) { _, _ ->
                tareas.launch {
                    runCatching { Servidor.pedir("POST", "Sessions/Logout") }
                    Servidor.olvidar()
                    startActivity(Intent(this@AjustesActivity, EntradaActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                    finish()
                }
            }
            .show()
    }

    // ---- Pestaña Cambiar perfil ----

    private fun pintarPerfiles() {
        val cargando = TextView(this).apply {
            setText(R.string.cargando)
            textSize = 15f
            setTextColor(Color.parseColor("#B4BAC4"))
        }
        cuerpo.addView(cargando)

        tareas.launch {
            val usuarios = runCatching { Servidor.lista("GET", "Users/Public") }.getOrNull()
            cuerpo.removeAllViews()
            cuerpo.addView(seccion("Elige un perfil"))

            val fila = LinearLayout(this@AjustesActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, dp(16))
            }

            if (usuarios != null && usuarios.length() > 0) {
                for (i in 0 until usuarios.length()) {
                    val u = usuarios.getJSONObject(i)
                    val uid = u.getString("Id").replace("-", "")
                    val nombre = u.optString("Name", "Usuario")
                    val tieneClave = u.optBoolean("HasPassword", true)
                    val tag = u.optString("PrimaryImageTag")
                    val actual = uid.equals(Servidor.usuario.replace("-", ""), true)

                    val card = LinearLayout(this@AjustesActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        isFocusable = true
                        isClickable = true
                        background = Tema.itemLista(this@AjustesActivity, actual)
                        setPadding(dp(18), dp(18), dp(18), dp(16))
                        layoutParams = LinearLayout.LayoutParams(dp(150), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            marginEnd = dp(14)
                        }
                    }

                    if (tag.isNotEmpty()) {
                        card.addView(ImageView(this@AjustesActivity).apply {
                            layoutParams = LinearLayout.LayoutParams(dp(72), dp(72))
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            load(Servidor.imagenUrl("Users/$uid/Images/Primary?tag=$tag", 180))
                        })
                    } else {
                        card.addView(TextView(this@AjustesActivity).apply {
                            text = nombre.firstOrNull()?.uppercaseChar()?.toString() ?: "U"
                            textSize = 26f
                            setTextColor(Color.WHITE)
                            paint.isFakeBoldText = true
                            gravity = Gravity.CENTER
                            layoutParams = LinearLayout.LayoutParams(dp(72), dp(72))
                            background = GradientDrawable().apply {
                                shape = GradientDrawable.OVAL
                                setColor(if (actual) Tema.acento else Color.parseColor("#34363E"))
                            }
                        })
                    }

                    card.addView(TextView(this@AjustesActivity).apply {
                        text = nombre
                        textSize = 15f
                        setTextColor(Color.WHITE)
                        paint.isFakeBoldText = true
                        setPadding(0, dp(10), 0, 0)
                    })
                    card.addView(TextView(this@AjustesActivity).apply {
                        text = if (actual) "Activo" else if (tieneClave) "Con clave" else "Entrar"
                        textSize = 11.5f
                        setTextColor(if (actual) Tema.acento else Color.parseColor("#A0A4AE"))
                    })

                    card.setOnClickListener {
                        if (actual) {
                            finish()
                        } else if (!tieneClave) {
                            entrarConClave(nombre, "")
                        } else {
                            pedirClavePerfil(nombre)
                        }
                    }
                    fila.addView(card)
                }
            }
            cuerpo.addView(fila)

            cuerpo.addView(
                filaAjuste(
                    "Entrar con código desde el móvil",
                    "Abre QuickConnect para iniciar sesión con cualquier cuenta",
                    "Código",
                ) {
                    Servidor.olvidar()
                    startActivity(Intent(this@AjustesActivity, EntradaActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
                    finish()
                },
            )
            fila.getChildAt(0)?.requestFocus()
        }
    }

    private fun pedirClavePerfil(nombre: String) {
        val input = EditText(this).apply {
            hint = "Contraseña de $nombre"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("Entrar como $nombre")
            .setView(input)
            .setNegativeButton(R.string.cancelar, null)
            .setPositiveButton("Entrar") { _, _ -> entrarConClave(nombre, input.text.toString()) }
            .show()
    }

    private fun entrarConClave(nombre: String, clave: String) {
        tareas.launch {
            val cuerpo = JSONObject().put("Username", nombre).put("Pw", clave)
            runCatching { Servidor.objeto("POST", "Users/AuthenticateByName", cuerpo) }
                .onSuccess { resp ->
                    Servidor.entrar(resp)
                    startActivity(
                        Intent(this@AjustesActivity, InicioActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                    )
                    finish()
                }
                .onFailure {
                    Toast.makeText(this@AjustesActivity, "Contraseña incorrecta o error de conexión", Toast.LENGTH_LONG).show()
                }
        }
    }

    // ---- Componentes visuales ----

    private fun seccion(titulo: String): TextView = TextView(this).apply {
        text = titulo.uppercase()
        textSize = 11.5f
        setTextColor(Color.parseColor("#8A909E"))
        paint.isFakeBoldText = true
        setPadding(dp(4), dp(14), 0, dp(6))
    }

    private fun filaAjuste(
        titulo: String,
        subtitulo: String,
        valor: String,
        destacado: Boolean = false,
        alPulsar: () -> Unit,
    ): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = true
        isClickable = true
        background = Tema.itemLista(this@AjustesActivity, activo = destacado)
        setPadding(dp(16), dp(12), dp(16), dp(12))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        }

        val col = LinearLayout(this@AjustesActivity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(this@AjustesActivity).apply {
            text = titulo
            textSize = 15f
            setTextColor(Color.WHITE)
            paint.isFakeBoldText = true
        })
        col.addView(TextView(this@AjustesActivity).apply {
            text = subtitulo
            textSize = 12f
            setTextColor(Color.parseColor("#A0A4AE"))
            setPadding(0, dp(2), 0, 0)
        })
        addView(col)

        addView(TextView(this@AjustesActivity).apply {
            text = valor
            textSize = 13f
            setTextColor(if (destacado) Color.BLACK else Tema.acento)
            paint.isFakeBoldText = true
            if (destacado) {
                background = Tema.pastillaAcento(this@AjustesActivity, 6)
                setPadding(dp(12), dp(6), dp(12), dp(6))
            } else {
                setPadding(dp(12), 0, 0, 0)
            }
        })

        setOnClickListener { alPulsar() }
    }
}
