package io.github.jayo38.vidazmo.tv

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Ajustes de este aparato y, con el extra «perfiles», la pantalla para cambiar de persona. */
class AjustesActivity : Pantalla() {
    private lateinit var cuerpo: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val perfiles = intent.getBooleanExtra("perfiles", false)
        val (raiz, _) = cabecera(getString(if (perfiles) R.string.cambiar_perfil else R.string.ajustes))
        cuerpo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(40), dp(6), dp(40), dp(28))
        }
        raiz.addView(
            ScrollView(this).apply {
                isVerticalScrollBarEnabled = false
                addView(cuerpo)
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(10) },
        )
        setContentView(raiz)
        if (perfiles) pintarPerfiles() else pintarAjustes()
    }

    // ---- Ajustes ----

    private fun pintarAjustes() {
        fila(getString(R.string.comprobar), "Versión instalada: ${BuildConfig.VERSION_NAME}") { comprobarActualizacion(aMano = true) }

        cuerpo.addView(rotulo("Reproducción"))
        opcion("Audio preferido", "Automático: el de tu cuenta y, si no está, versión original", listOf("auto" to "Automático", "vo" to "Versión original", "es" to "Español"), { Tema.audioPreferido }) { Tema.audioPreferido = it }
        opcion("Subtítulos", "Automático: solo si no se oye en tu idioma", listOf("auto" to "Automático", "es" to "Español", "forzados" to "Español, solo forzados", "off" to "Desactivados"), { Tema.subtitulosPreferidos }) { Tema.subtitulosPreferidos = it }
        opcion("Tamaño de los subtítulos", "", listOf("normal" to "Normal", "grande" to "Grande", "enorme" to "Enorme"), { Tema.tamanoSubs }) { Tema.tamanoSubs = it }
        opcion("Saltar intro", "En las series que la tienen marcada en el servidor", listOf("boton" to "Con un botón", "auto" to "Saltar sola", "off" to "No"), { Tema.saltarIntro }) { Tema.saltarIntro = it }
        opcion("Datos técnicos", "Calidad, red y paradas, arriba en el reproductor", listOf("no" to "No", "si" to "Sí"), { if (Tema.datosTecnicos) "si" else "no" }) { Tema.datosTecnicos = it == "si" }

        cuerpo.addView(rotulo("Pantalla"))
        opcion("Color", "El del marco, las barras y los detalles", Tema.tonos.map { it.id to it.nombre }, { Tema.tonoId }) { Tema.tonoId = it }
        opcion("Margen de los bordes", "Si tu tele corta los bordes de la imagen, súbelo", listOf("0" to "Sin margen", "2" to "Pequeño", "4" to "Mediano", "6" to "Grande"), { Tema.margen.toString() }) {
            Tema.margen = it.toInt()
            onStart() // para verlo aquí mismo
        }

        cuerpo.addView(rotulo("Aparato y cuenta"))
        fila(getString(R.string.enviar_info), "Modelo, pantalla, wifi y formatos que abre, para arreglar fallos") { enviarInfo() }
        fila(getString(R.string.salir), "${Servidor.nombreUsuario} · ${Servidor.direccion}") { cerrarSesion() }
        cuerpo.getChildAt(0).requestFocus()
    }

    private fun opcion(titulo: String, detalle: String, opciones: List<Pair<String, String>>, leer: () -> String, guardar: (String) -> Unit) {
        fun actual() = opciones.indexOfFirst { it.first == leer() }
        lateinit var valor: TextView
        valor = fila(titulo, detalle, opciones.getOrNull(actual())?.second.orEmpty()) {
            Panel.elegir(this, titulo, opciones.map { it.second }, actual()) { i ->
                guardar(opciones[i].first)
                valor.text = opciones[i].second
            }
        }
    }

    /** Devuelve el texto de la derecha, para poder cambiarlo. */
    private fun fila(titulo: String, detalle: String, valor: String = "", alPulsar: () -> Unit): TextView {
        // Los colores siguen al foco de la fila: en blanco, letra negra
        fun letra(texto: String, tamano: Float, color: Int) = TextView(this).apply {
            text = texto
            textSize = tamano
            isDuplicateParentStateEnabled = true
            setTextColor(android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_focused), intArrayOf()), intArrayOf(Color.BLACK, color)))
        }
        val derecha = letra(valor, 14.5f, getColor(R.color.suave))
        cuerpo.addView(
            LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                isFocusable = true
                isClickable = true
                setBackgroundResource(R.drawable.fila_panel)
                setPadding(dp(12), dp(9), dp(14), dp(9))
                minimumHeight = dp(50)
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        isDuplicateParentStateEnabled = true
                        addView(letra(titulo, 16f, Color.WHITE))
                        if (detalle.isNotEmpty()) addView(letra(detalle, 12.5f, getColor(R.color.suave)))
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(derecha)
                setOnClickListener { alPulsar() }
            },
        )
        return derecha
    }

    private fun enviarInfo() {
        val info = Equipo.info(this)
        Panel(this, getString(R.string.enviar_info)).apply {
            fila(getString(R.string.enviar)) {
                tareas.launch {
                    val ok = runCatching { Servidor.pedir("POST", "Vidazmo/Tv/Equipo", info) }.isSuccess
                    avisar(if (ok) R.string.enviada else R.string.no_enviada)
                }
            }
            fila(getString(R.string.cancelar)) {}
            texto("\n" + info.keys().asSequence().joinToString("\n") { k ->
                "$k: " + (info.optJSONArray(k)?.let { a -> (0 until a.length()).joinToString(", ") { a.getString(it) } } ?: info.get(k))
            })
        }.ver()
    }

    private fun cerrarSesion() = Panel(this, getString(R.string.salir)).apply {
        texto(getString(R.string.salir_pregunta))
        fila(getString(R.string.cancelar)) {}
        fila(getString(R.string.salir), R.drawable.ic_salir) {
            tareas.launch {
                runCatching { Servidor.pedir("POST", "Sessions/Logout") }
                Servidor.olvidar()
                empezarEn(EntradaActivity::class.java)
            }
        }
    }.ver()

    private fun empezarEn(pantalla: Class<*>) {
        startActivity(Intent(this, pantalla).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        finish()
    }

    // ---- Cambiar de perfil ----

    private fun pintarPerfiles() {
        val aviso = TextView(this).apply {
            setText(R.string.cargando)
            textSize = 16f
            setTextColor(getColor(R.color.suave))
        }
        cuerpo.addView(aviso)
        tareas.launch {
            val usuarios = try {
                Servidor.lista("GET", "Users/Public").objetos()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            cuerpo.removeView(aviso)
            val caras = LinearLayout(this@AjustesActivity).apply { setPadding(0, dp(40), 0, dp(40)) }
            usuarios.forEach { caras.addView(perfil(it)) }
            if (usuarios.isNotEmpty()) cuerpo.addView(HorizontalScrollView(this@AjustesActivity).apply {
                isHorizontalScrollBarEnabled = false
                addView(caras)
            })
            fila("Entrar con otra cuenta", "Con un código, desde el móvil") {
                Servidor.olvidar()
                empezarEn(EntradaActivity::class.java)
            }
            (caras.getChildAt(0) ?: cuerpo.getChildAt(0)).requestFocus()
        }
    }

    private fun perfil(u: JSONObject) = LinearLayout(this).apply {
        val id = u.getString("Id").replace("-", "")
        val nombre = u.texto("Name")
        val actual = id == Servidor.usuario.replace("-", "")
        val foto = u.texto("PrimaryImageTag").let { if (it.isEmpty()) "" else "Users/$id/Images/Primary?tag=$it" }
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        isFocusable = true
        isClickable = true
        setPadding(dp(14), 0, dp(14), 0)
        val aro = cara(nombre, foto, letra = 40f)
        aro.foreground = Tema.marcoFoco(context, 48)
        aro.isDuplicateParentStateEnabled = true
        addView(aro, LinearLayout.LayoutParams(dp(96), dp(96)))
        addView(TextView(context).apply {
            text = nombre
            textSize = 16f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(0, dp(12), 0, 0)
        })
        if (actual) addView(TextView(context).apply {
            text = "Ahora"
            gravity = Gravity.CENTER
            textSize = 12.5f
            setTextColor(Tema.acento)
        })
        setOnClickListener {
            when {
                actual -> finish()
                u.optBoolean("HasPassword", true) -> pedirClave(nombre)
                else -> entrar(nombre, "")
            }
        }
    }

    private fun pedirClave(nombre: String) {
        val campo = EditText(this).apply {
            hint = "Contraseña"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setBackgroundResource(R.drawable.campo)
            setPadding(dp(14), 0, dp(14), 0)
            id = View.generateViewId()
        }
        Panel(this, nombre, cara = cara(nombre, "")).apply {
            vista(campo, dp(48))
            fila("Entrar") { entrar(nombre, campo.text.toString()) }
            fila(getString(R.string.cancelar)) {}
            // Si no se cierra, el teclado de la tele se queda delante y se come las teclas
            campo.setOnEditorActionListener { _, _, _ ->
                cerrar()
                entrar(nombre, campo.text.toString())
                true
            }
        }.ver()
        campo.requestFocus()
    }

    private fun entrar(nombre: String, clave: String) {
        tareas.launch {
            try {
                Servidor.entrar(Servidor.objeto("POST", "Users/AuthenticateByName", JSONObject().put("Username", nombre).put("Pw", clave)))
                empezarEn(InicioActivity::class.java)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Rechazo) {
                avisar(if (e.codigo == 401) "Contraseña incorrecta" else getString(R.string.no_cargado))
            } catch (_: Exception) {
                avisar(R.string.sin_conexion)
            }
        }
    }
}
