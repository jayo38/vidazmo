package io.github.jayo38.vidazmo

import android.content.Context
import org.jellyfin.sdk.model.UUID
import org.jellyfin.sdk.model.api.BaseItemDto
import org.json.JSONArray
import org.json.JSONObject
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.io.File

/** Lo que hace falta para enseñar una película o serie descargada como en su biblioteca, sin conexión. */
class FichaGuardada(val cartel: File?, val fondo: File?, val logo: File?, val sinopsis: String, val nota: String?, val ano: String?, val generos: List<String>) {
    companion object : KoinComponent {
        private const val MAXIMO_GENEROS = 2
        private val context: Context by inject()

        private fun archivo(id: UUID, cual: String) = File(context.filesDir, "descargas/$id$cual")
        fun cartel(id: UUID) = archivo(id, ".webp")
        fun fondo(id: UUID) = archivo(id, "-fondo.webp")
        fun logo(id: UUID) = archivo(id, "-logo.webp")
        private fun datos(id: UUID) = archivo(id, ".json")

        fun guardar(item: BaseItemDto) {
            val json = JSONObject()
                .put("sinopsis", item.overview.orEmpty())
                .put("nota", item.communityRating?.let { "%.1f".format(it) })
                .put("ano", item.productionYear?.toString())
                .put("generos", JSONArray(item.genres.orEmpty().take(MAXIMO_GENEROS)))
            datos(item.id).apply { parentFile?.mkdirs() }.writeText(json.toString())
        }

        fun leer(id: UUID): FichaGuardada? = runCatching {
            val json = JSONObject(datos(id).readText())
            val generos = json.getJSONArray("generos")
            FichaGuardada(
                cartel(id).takeIf { it.exists() },
                fondo(id).takeIf { it.exists() },
                logo(id).takeIf { it.exists() },
                json.getString("sinopsis"),
                json.optString("nota").ifEmpty { null },
                json.optString("ano").ifEmpty { null },
                List(generos.length()) { generos.getString(it) },
            )
        }.getOrNull()

        fun borrar(id: UUID) = listOf(cartel(id), fondo(id), logo(id), datos(id)).forEach { it.delete() }
    }
}
