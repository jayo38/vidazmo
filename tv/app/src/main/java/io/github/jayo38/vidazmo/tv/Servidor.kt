package io.github.jayo38.vidazmo.tv

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.core.content.edit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/** El servidor ha contestado, pero no lo que se le pedía. */
class Rechazo(val codigo: Int) : IOException("HTTP $codigo")

/** La dirección, la sesión y las peticiones. Se guarda solo en el aparato. */
object Servidor {
    private const val ESPERA_MS = 8_000
    private const val PRUEBA_CORTA = 250_000
    private const val PRUEBA_LARGA = 2_000_000
    private const val PRUEBA_LENTA_S = 0.3
    private const val RECUERDO_MS = 30 * 60_000L
    private const val PRUDENTE = 3_000_001L
    private const val MINIMO = 900_001L

    private lateinit var datos: SharedPreferences

    fun empezar(context: Context) {
        datos = context.getSharedPreferences("servidor", Context.MODE_PRIVATE)
        if (aparato.isEmpty()) datos.edit { putString("aparato", UUID.randomUUID().toString()) }
        Tema.empezar(context)
    }

    val direccion: String get() = datos.getString("direccion", "").orEmpty()
    val usuario: String get() = datos.getString("usuario", "").orEmpty()
    var nombreUsuario: String
        get() = datos.getString("nombreUsuario", "").orEmpty()
        set(v) = datos.edit { putString("nombreUsuario", v) }
    var esAdmin: Boolean
        get() = datos.getBoolean("esAdmin", false)
        set(v) = datos.edit { putBoolean("esAdmin", v) }
    val aparato: String get() = datos.getString("aparato", "").orEmpty()
    private val clave: String get() = datos.getString("clave", "").orEmpty()
    val dentro: Boolean get() = direccion.isNotEmpty() && clave.isNotEmpty()

    /** El último inicio y los últimos ajustes, para abrir sin esperar al servidor. */
    var inicio: String
        get() = datos.getString("inicio", "").orEmpty()
        set(v) = datos.edit { putString("inicio", v) }
    var ajustes: JSONObject
        get() = runCatching { JSONObject(datos.getString("ajustes", "").orEmpty()) }.getOrDefault(JSONObject())
        set(v) = datos.edit { putString("ajustes", v.toString()) }

    val cabecera: String
        get() {
            val nombre = Build.MODEL.filter { it.code in 32..126 && it !in "\"\\," }
            return "MediaBrowser Client=\"Vidazmo TV\", Device=\"$nombre\", DeviceId=\"$aparato\", Version=\"${BuildConfig.VERSION_NAME}\"" +
                if (clave.isEmpty()) "" else ", Token=\"$clave\""
        }

    fun imagenUrl(ruta: String, maxWidth: Int): String {
        if (ruta.isEmpty()) return ""
        if (ruta.startsWith("http://") || ruta.startsWith("https://")) return ruta
        val sep = if ('?' in ruta) "&" else "?"
        return "$direccion/$ruta${sep}maxWidth=$maxWidth"
    }

    /** Prueba lo escrito y, si falta, con http, el puerto de Jellyfin y https. Devuelve si alguna responde. */
    suspend fun buscar(escrita: String): Boolean {
        val limpia = escrita.trim().trimEnd('/')
        if (limpia.isEmpty()) return false
        val posibles = if ("://" in limpia) listOf(limpia) else listOf("http://$limpia:8096", "http://$limpia", "https://$limpia")
        for (d in posibles) {
            val ok = runCatching { JSONObject(pedir("GET", "System/Info/Public", raiz = d)).getString("Id") }.isSuccess
            if (ok) {
                datos.edit { putString("direccion", d).remove("inicio") }
                return true
            }
        }
        return false
    }

    fun entrar(respuesta: JSONObject) = datos.edit {
        val u = respuesta.getJSONObject("User")
        putString("clave", respuesta.getString("AccessToken"))
        putString("usuario", u.getString("Id"))
        putString("nombreUsuario", u.texto("Name"))
        putBoolean("esAdmin", u.optJSONObject("Policy")?.optBoolean("IsAdministrator") == true)
        remove("inicio")
    }

    /** Olvida la sesión. La dirección se queda. */
    fun olvidar() = datos.edit {
        remove("clave").remove("usuario").remove("nombreUsuario").remove("esAdmin").remove("inicio")
    }

    suspend fun pedir(metodo: String, ruta: String, cuerpo: Any? = null, raiz: String = direccion): String = withContext(Dispatchers.IO) {
        val c = URL("$raiz/$ruta").openConnection() as HttpURLConnection
        try {
            c.requestMethod = metodo
            c.connectTimeout = ESPERA_MS
            c.readTimeout = ESPERA_MS
            c.setRequestProperty("Authorization", cabecera)
            if (metodo == "POST" || metodo == "PUT") {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(cuerpo?.toString().orEmpty().toByteArray()) }
            }
            if (c.responseCode !in 200..299) throw Rechazo(c.responseCode)
            c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    suspend fun objeto(metodo: String, ruta: String, cuerpo: Any? = null) = JSONObject(pedir(metodo, ruta, cuerpo))

    suspend fun lista(metodo: String, ruta: String) = JSONArray(pedir(metodo, ruta))

    /** Qué capítulo toca de una serie: el siguiente o, si ya la ha visto entera, el primero. */
    suspend fun capitulo(serie: String): JSONObject? {
        fun primero(r: JSONObject): JSONObject? = (r.optJSONArray("Items") ?: JSONArray()).optJSONObject(0)
        return primero(objeto("GET", "Shows/NextUp?seriesId=$serie&userId=$usuario&limit=1"))
            ?: primero(objeto("GET", "Shows/$serie/Episodes?userId=$usuario&limit=1"))
    }

    /** «T1 E3 · Nombre» */
    fun nombreCapitulo(c: JSONObject): String =
        (if (c.has("ParentIndexNumber") && c.has("IndexNumber")) "T${c.optInt("ParentIndexNumber")} E${c.optInt("IndexNumber")} · " else "") + c.texto("Name")

    /** La serie de este capítulo, o vacío si es una película. */
    suspend fun serie(id: String): String = objeto("GET", "Items/$id?userId=$usuario").texto("SeriesId").replace("-", "")

    /** El capítulo que va después de este, o null si es el último. */
    suspend fun siguiente(id: String, serie: String): JSONObject? {
        val cerca = objeto("GET", "Shows/$serie/Episodes?adjacentTo=$id&userId=$usuario").optJSONArray("Items").objetos()
        val aqui = cerca.indexOfFirst { it.texto("Id").replace("-", "") == id.replace("-", "") }
        return if (aqui < 0) null else cerca.getOrNull(aqui + 1)
    }

    /** Marca o desmarca un título como visto. */
    suspend fun marcarVisto(id: String, visto: Boolean) {
        pedir(if (visto) "POST" else "DELETE", "Users/$usuario/PlayedItems/$id")
    }

    /** Lo que da la conexión ahora, en b/s, o null si no llega nada. */
    suspend fun medir(): Long? = withContext(Dispatchers.IO) {
        var resultado: Long? = null
        for (bytes in listOf(PRUEBA_CORTA, PRUEBA_LARGA)) {
            val inicio = System.nanoTime()
            val leidos = runCatching {
                val c = URL("$direccion/Playback/BitrateTest?Size=$bytes").openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = ESPERA_MS
                    c.readTimeout = ESPERA_MS
                    c.setRequestProperty("Authorization", cabecera)
                    val trozo = ByteArray(16_384)
                    c.inputStream.use { entrada -> generateSequence { entrada.read(trozo).takeIf { it >= 0 } }.sumOf { it.toLong() } }
                } finally {
                    c.disconnect()
                }
            }.getOrNull() ?: break
            val segundos = (System.nanoTime() - inicio) / 1e9
            resultado = (leidos * 8 / segundos).toLong()
            if (segundos > PRUEBA_LENTA_S) break
        }
        resultado
    }

    /** Lo que se le dice al servidor que cabe: lo medido, sin pasar de lo que aguantó hace poco la última vez que se paró. */
    fun cabe(medido: Long?): Long {
        val fresco = System.currentTimeMillis() - datos.getLong("aguantoCuando", 0) in 0..RECUERDO_MS
        val recuerdo = if (fresco) datos.getLong("aguanto", 0).takeIf { it > 0 } else null
        val cabe = minOf(medido ?: recuerdo ?: PRUDENTE, recuerdo ?: Long.MAX_VALUE).coerceIn(MINIMO, 119_000_001L)
        // El servidor toma un número redondo por una calidad elegida a mano
        return if (cabe % 1000 == 0L) cabe + 1 else cabe
    }

    fun recordar(aguanto: Long) = datos.edit {
        putLong("aguanto", aguanto)
        putLong("aguantoCuando", System.currentTimeMillis())
    }
}
