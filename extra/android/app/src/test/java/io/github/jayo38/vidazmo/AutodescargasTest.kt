package io.github.jayo38.vidazmo

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AutodescargasTest {
    @Test
    fun `calidad por defecto es MEDIA y ninguno es original`() {
        assertEquals(CalidadDescarga.MEDIA, CalidadDescarga.POR_DEFECTO)
        assertEquals(CalidadDescarga.MEDIA, CalidadDescarga.desdeClave(null))
        assertEquals(CalidadDescarga.BAJA, CalidadDescarga.desdeClave("baja"))
        assertEquals(CalidadDescarga.ALTA, CalidadDescarga.desdeClave("alta"))
        assertTrue(CalidadDescarga.BAJA.videoBitRate < CalidadDescarga.MEDIA.videoBitRate)
        assertTrue(CalidadDescarga.MEDIA.videoBitRate < CalidadDescarga.ALTA.videoBitRate)
    }

    @Test
    fun `estimacion de bytes escala con la duracion y calidad`() {
        val dosHorasTicks = 2L * 3600L * 10_000_000L
        val baja = CalidadDescarga.BAJA.estimarBytes(dosHorasTicks)
        val media = CalidadDescarga.MEDIA.estimarBytes(dosHorasTicks)
        val alta = CalidadDescarga.ALTA.estimarBytes(dosHorasTicks)
        assertTrue(baja in 1_000_000_000L..2_000_000_000L)
        assertTrue(media in 2_500_000_000L..4_000_000_000L)
        assertTrue(alta in 5_500_000_000L..7_500_000_000L)
        assertTrue(baja < media && media < alta)
    }
}
