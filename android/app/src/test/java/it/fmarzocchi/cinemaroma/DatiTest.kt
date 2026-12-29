package it.fmarzocchi.cinemaroma

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class DatiTest {
    private val oggi = LocalDate.of(2026, 12, 29)
    private val cinema = """{"updatedAt":"2026-12-29T15:00:00Z","cinemas":{"porta":[
        {"id":"a","title":"A","rating":7.5,"ratings":{"imdb":7.8,"mubi":null},"releaseDate":"2026-12-16","url":"https://sala/a",
         "shows":{"2026-12-29":[{"time":"16:00","tags":[]},{"time":"21:00","tags":["IMAX"],"url":"https://sala/compra"}]},"smart":{"2026-12-29":1}},
        {"id":"b","title":"B","rating":null,"shows":{"2026-12-29":[{"time":"22:00","tags":[]}],"2026-12-30":[{"time":"10:00","tags":[]}]},"smart":{"2026-12-29":5}}
        ],"troisi":[],"andromeda":[]}}"""

    @Test fun orariPassatiELink() {
        val p = leggiProgramma(cinema, null)
        val a = p.film("a")!!
        assertEquals("https://sala/a", a.spettacoli[oggi]!![0].link)
        assertEquals(listOf(Spettacolo("21:00", "IMAX", "https://sala/compra")), a.futuri(oggi, LocalDateTime.of(2026, 12, 29, 16, 1)))
        assertEquals(mapOf("imdb" to 7.8), a.voti)
        assertEquals(listOf(LocalDate.of(2026, 12, 30)), p.giorni(LocalDateTime.of(2026, 12, 29, 23, 0)))
    }

    @Test fun doppioniUniti() {
        val f = { ora: String -> "{\"id\":\"x\",\"title\":\"X\",\"shows\":{\"2026-12-29\":[{\"time\":\"$ora\",\"tags\":[]}]}}" }
        val p = leggiProgramma("{\"cinemas\":{\"porta\":[${f("21:00")},${f("18:00")}]}}", null)
        assertEquals(listOf("18:00", "21:00"), p.sale[Sala.PORTA]!!.single().spettacoli[oggi]!!.map { it.ora })
    }

    @Test fun ordini() {
        val p = leggiProgramma(cinema, null)
        fun ids(o: Ordine) = p.elenco(Sala.PORTA, oggi, o, oggi.atTime(9, 0)).map { it.id }
        assertEquals(listOf("b", "a"), ids(Ordine.SMART))
        assertEquals(listOf("a", "b"), ids(Ordine.VOTO))
        assertEquals(listOf("a", "b"), ids(Ordine.USCITA))
    }

    @Test fun schedeRotteNonBloccano() {
        assertEquals(0, leggiProgramma(cinema, "non json").schede.size)
        val s = leggiProgramma(cinema, """{"films":{"a":{"plot":null,"critic":"Piace","trailer":"javascript:x","reviews":[{"source":"S"}],"ai":true}}}""").schede["a"]!!
        assertNull(s.trama); assertNull(s.trailer); assertEquals(0, s.recensioni.size); assertEquals("Piace", s.critica)
    }

    @Test fun testi() {
        assertEquals("n.a.", (null as Double?).voto())
        assertEquals("7,5", 7.5.voto())
        assertEquals("Domani", nomeGiorno(oggi.plusDays(1), oggi))
        assertEquals("Giovedì", nomeGiorno(oggi.plusDays(2), oggi))
        assertEquals("da 13 giorni", daQuando(LocalDate.of(2026, 12, 16), oggi))
        assertNull(daQuando(LocalDate.of(1999, 1, 1), oggi))
    }
}
