package io.github.jayo38.vidazmo

import android.content.Context
import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.View
import android.widget.TextView
import androidx.appcompat.widget.Toolbar
import androidx.core.view.isVisible
import org.jellyfin.mobile.R
import org.jellyfin.mobile.player.source.JellyfinMediaSource
import org.jellyfin.mobile.player.source.RemoteJellyfinMediaSource
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.MediaStream
import org.jellyfin.sdk.model.api.MediaStreamType
import java.util.Locale

/** Los botones propios del reproductor: saltos, tres puntos y episodios. Van en exo_player_control_view.xml. */
class Mandos(private val raiz: View) {
    private val contexto = raiz.context

    fun alSaltar(atras: () -> Unit, adelante: () -> Unit) {
        boton(R.id.vidazmo_atras)?.setOnClickListener { atras() }
        boton(R.id.vidazmo_adelante)?.setOnClickListener { adelante() }
    }

    fun alPulsarMas(opciones: () -> List<Opcion>, alAbrir: () -> Unit, alCerrar: () -> Unit) {
        boton(R.id.vidazmo_mas)?.setOnClickListener {
            alAbrir()
            val panel = Panel(contexto, contexto.getString(R.string.vidazmo_mas))
            opciones().forEach { o -> panel.cuerpo.addView(panel.fila(contexto.getString(o.nombre), o.valor, null, o.alPulsar)) }
            panel.setOnDismissListener { alCerrar() }
            panel.show()
        }
    }

    fun alPulsarEpisodios(abrir: () -> Unit) = boton(R.id.vidazmo_episodios)?.setOnClickListener { abrir() }

    /** Cuántos segundos salta cada uno lo decide cada usuario en la web. */
    fun saltos(atrasMs: Long, adelanteMs: Long) {
        for ((id, ms, dice) in listOf(
            Triple(R.id.vidazmo_atras, atrasMs, R.string.vidazmo_salto_atras),
            Triple(R.id.vidazmo_adelante, adelanteMs, R.string.vidazmo_salto_adelante),
        )) {
            val segundos = (ms / MS).toInt()
            (boton(id) as? TextView)?.apply {
                text = segundos.toString()
                contentDescription = contexto.getString(dice, segundos)
            }
        }
    }

    fun nuevoVideo(fuente: JellyfinMediaSource, hayOtro: Boolean) {
        val capitulo = fuente.item?.type == BaseItemKind.EPISODE
        boton(R.id.vidazmo_episodios)?.isVisible = capitulo && fuente is RemoteJellyfinMediaSource
        boton(R.id.previous_button)?.isVisible = capitulo || hayOtro
        boton(R.id.next_button)?.apply {
            isVisible = capitulo || hayOtro
            alpha = if (hayOtro) 1f else APAGADO
        }
    }

    private fun boton(id: Int): View? = raiz.findViewById(id)

    class Opcion(val nombre: Int, val valor: CharSequence?, val alPulsar: () -> Unit)

    companion object {
        private const val MS = 1_000L
        private const val APAGADO = 0.35f
        private val GRIS = Color.parseColor("#A0A0A0")
        private val VO = Regex("""(^|[^\p{L}])(VO|Original)($|[^\p{L}])""")
        private val CODECS = mapOf("ac3" to "Dolby Digital", "eac3" to "Dolby Digital+", "truehd" to "Dolby TrueHD", "dts" to "DTS", "pgssub" to "PGS", "subrip" to "SRT")

        /** La serie arriba y el episodio debajo, en vez de todo seguido y cortado. */
        fun titular(barra: Toolbar, fuente: JellyfinMediaSource, contexto: Context) {
            val item = fuente.item
            val capitulo = item?.type == BaseItemKind.EPISODE && !item.seriesName.isNullOrEmpty()
            barra.title = if (capitulo) item?.seriesName else fuente.getName(contexto)
            barra.subtitle = if (!capitulo) null else listOfNotNull(
                item?.parentIndexNumber?.let { "T$it" },
                item?.indexNumber?.let { "E$it" },
                item?.name,
            ).joinToString(" · ")
        }

        /** «Japonés (VO)» y debajo, en gris, lo técnico. La VO la marca el servidor en el nombre de la pista. */
        fun pista(s: MediaStream): CharSequence {
            val entero = s.displayTitle.orEmpty()
            val codigo = s.language.orEmpty()
            val idioma = Locale.forLanguageTag(codigo).displayLanguage
                .takeUnless { codigo.isEmpty() || it.equals(codigo, true) || codigo.lowercase() in setOf("und", "mis", "mul", "zxx") }
                ?.replaceFirstChar(Char::uppercase)
                ?: return entero.ifEmpty { "${s.language} (${s.codec})" }
            val audio = s.type == MediaStreamType.AUDIO
            val detalle = listOfNotNull(
                s.title?.trim()?.takeUnless { it.isEmpty() || it.equals(idioma, true) },
                "Forzados".takeIf { s.isForced },
                "Para sordos".takeIf { s.isHearingImpaired },
                s.codec?.let { CODECS[it.lowercase()] ?: it.uppercase() },
                s.channelLayout?.replace("stereo", "estéreo")?.takeIf { audio },
            ).joinToString(" · ")
            return SpannableStringBuilder(idioma).apply {
                if (audio && VO.containsMatchIn(entero)) append(" (VO)")
                val desde = length
                append("\n").append(detalle)
                setSpan(RelativeSizeSpan(0.8f), desde, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(GRIS), desde, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }
}
