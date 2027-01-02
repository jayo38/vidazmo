package io.github.jayo38.vidazmo

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.BaseAdapter
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.lifecycle.LifecycleCoroutineScope
import coil3.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jellyfin.mobile.R
import org.jellyfin.mobile.utils.toast
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.exception.ApiClientException
import org.jellyfin.sdk.api.client.extensions.imageApi
import org.jellyfin.sdk.api.client.extensions.tvShowsApi
import org.jellyfin.sdk.model.UUID
import org.jellyfin.sdk.model.api.BaseItemDto
import org.jellyfin.sdk.model.api.ImageType
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import timber.log.Timber

/** Elegir otro episodio sin salir del vídeo: temporadas arriba y la lista debajo, abierta por el que se está viendo. */
@Suppress("MagicNumber")
object Episodios : KoinComponent {
    private val api: ApiClient by inject()

    fun abrir(contexto: Context, tareas: LifecycleCoroutineScope, actual: BaseItemDto, alCerrar: () -> Unit, alElegir: (List<BaseItemDto>, Int) -> Unit) {
        val serie = actual.seriesId ?: return alCerrar()
        val panel = Panel(contexto, actual.seriesName.orEmpty())
        val carga = ProgressBar(contexto)
        panel.cuerpo.addView(carga, LinearLayout.LayoutParams(panel.dp(40), panel.dp(40)).apply { gravity = Gravity.CENTER; setMargins(0, panel.dp(40), 0, panel.dp(40)) })
        val tarea = tareas.launch {
            val todos = try {
                // shortcut: la serie entera de una vez; con miles de episodios, pedirla por temporadas
                withContext(Dispatchers.IO) { api.tvShowsApi.getEpisodes(seriesId = serie, isMissing = false).content.items }
            } catch (e: ApiClientException) {
                Timber.w(e, "Vidazmo: no llegan los episodios")
                contexto.toast(R.string.vidazmo_episodios_fallo)
                return@launch panel.dismiss()
            }
            if (todos.isEmpty()) return@launch panel.dismiss()
            panel.cuerpo.removeView(carga)
            pintar(panel, todos, actual.id) { elegido ->
                panel.dismiss()
                if (todos[elegido].id != actual.id) alElegir(todos, elegido)
            }
        }
        panel.setOnDismissListener {
            tarea.cancel()
            alCerrar()
        }
        panel.show()
    }

    private fun pintar(panel: Panel, todos: List<BaseItemDto>, actual: UUID, alElegir: (Int) -> Unit) {
        val contexto = panel.context
        val temporadas = todos.groupBy { it.parentIndexNumber ?: 0 }.toSortedMap(compareBy { if (it == 0) Int.MAX_VALUE else it })
        val lista = ListView(contexto).apply { divider = null }
        val botones = LinearLayout(contexto).apply { setPadding(panel.dp(8), 0, panel.dp(8), panel.dp(8)) }

        fun poner(temporada: Int) {
            val suyos = temporadas.getValue(temporada)
            lista.adapter = Lista(panel, suyos, actual)
            lista.setOnItemClickListener { _, _, i, _ -> alElegir(todos.indexOf(suyos[i])) }
            lista.setSelection((suyos.indexOfFirst { it.id == actual } - 1).coerceAtLeast(0))
            temporadas.keys.forEachIndexed { i, t ->
                (botones.getChildAt(i) as? TextView)?.apply {
                    isSelected = t == temporada
                    setTextColor(if (isSelected) Color.BLACK else Color.WHITE)
                    background = GradientDrawable().apply {
                        cornerRadius = panel.dp(18).toFloat()
                        setColor(if (isSelected) Color.WHITE else Color.parseColor("#26FFFFFF"))
                    }
                }
            }
        }
        if (temporadas.size > 1) {
            temporadas.keys.forEach { t ->
                botones.addView(
                    TextView(contexto).apply {
                        text = if (t == 0) contexto.getString(R.string.vidazmo_especiales) else contexto.getString(R.string.vidazmo_temporada, t)
                        textSize = 14f
                        gravity = Gravity.CENTER
                        setPadding(panel.dp(14), 0, panel.dp(14), 0)
                        setOnClickListener { poner(t) }
                    },
                    LinearLayout.LayoutParams(WRAP_CONTENT, panel.dp(40)).apply { marginEnd = panel.dp(8) },
                )
            }
            panel.cuerpo.addView(HorizontalScrollView(contexto).apply { isHorizontalScrollBarEnabled = false; addView(botones) })
        }
        panel.cuerpo.addView(lista)
        poner(temporadas.entries.firstOrNull { t -> t.value.any { it.id == actual } }?.key ?: temporadas.firstKey())
    }

    private class Lista(private val panel: Panel, private val suyos: List<BaseItemDto>, private val actual: UUID) : BaseAdapter() {
        override fun getCount() = suyos.size
        override fun getItem(i: Int) = suyos[i]
        override fun getItemId(i: Int) = i.toLong()

        override fun getView(i: Int, vieja: View?, padre: ViewGroup): View {
            val fila = vieja as? LinearLayout ?: nueva()
            val e = suyos[i]
            val textos = fila.getChildAt(1) as LinearLayout
            val visto = e.userData?.playedPercentage?.toInt() ?: 0
            (fila.getChildAt(0) as ImageView).load(
                e.imageTags?.get(ImageType.PRIMARY)?.let { api.imageApi.getItemImageUrl(e.id, ImageType.PRIMARY, maxWidth = 320, tag = it) },
            )
            (textos.getChildAt(0) as TextView).apply {
                text = listOfNotNull(e.indexNumber?.toString(), e.name).joinToString(". ")
                setTypeface(null, if (e.id == actual) Typeface.BOLD else Typeface.NORMAL)
            }
            (textos.getChildAt(1) as TextView).text = listOfNotNull(
                e.runTimeTicks?.let { panel.context.getString(R.string.vidazmo_minutos, (it / 600_000_000).toInt().coerceAtLeast(1)) },
                panel.context.getString(R.string.vidazmo_visto).takeIf { e.userData?.played == true },
            ).joinToString(" · ")
            (textos.getChildAt(2) as ProgressBar).apply {
                isVisible = visto in 1..99
                progress = visto
            }
            fila.background = GradientDrawable().apply {
                cornerRadius = panel.dp(12).toFloat()
                setColor(if (e.id == actual) Color.parseColor("#299EC9FF") else Color.TRANSPARENT)
            }
            return fila
        }

        private fun nueva() = LinearLayout(panel.context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(panel.dp(8), panel.dp(8), panel.dp(8), panel.dp(8))
            addView(
                ImageView(context).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = GradientDrawable().apply {
                        cornerRadius = panel.dp(8).toFloat()
                        setColor(Color.parseColor("#26FFFFFF"))
                    }
                    clipToOutline = true
                },
                LinearLayout.LayoutParams(panel.dp(112), panel.dp(63)).apply { marginEnd = panel.dp(12) },
            )
            addView(
                LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(TextView(context).apply { setTextColor(Color.WHITE); textSize = 15f; maxLines = 2 })
                    addView(TextView(context).apply { setTextColor(Color.parseColor("#A0A0A0")); textSize = 13f })
                    addView(ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal), LinearLayout.LayoutParams(panel.dp(120), panel.dp(8)))
                },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
            )
        }
    }
}
