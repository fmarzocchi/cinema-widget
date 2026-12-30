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

    @Test fun caratteriDiNothing() {
        fun f(vararg n: String) = Tipi.scegli(n.map { java.io.File("/system/fonts/$it") })?.let { it.first.name to it.second.name }
        assertNull(f("Roboto-Regular.ttf", "NDot57.otf"))
        assertEquals("NType82-Regular.otf" to "NType82-Headline.otf", f("NType82-Headline.otf", "NType82Mono-Regular.otf", "NType82-Regular.otf"))
        assertEquals("NType82.otf" to "NType82.otf", f("NType82.otf"))
    }

    @Test fun widgetUnSoloGiornoPerFilm() {
        val f = { id: String, giorni: String, voto: Int, uscita: Int -> """{"id":"$id","title":"$id","rankVoto":$voto,"rankUscita":$uscita,"shows":{$giorni}}""" }
        val h = { g: String, ora: String -> """"2026-12-$g":[{"time":"$ora","tags":["IMAX","VO"]}]""" }
        val p = leggiProgramma("""{"cinemas":{"porta":[${f("a", h("29", "21:00") + "," + h("30", "10:00"), 1, 0)},${f("b", h("29", "15:00") + "," + h("31", "10:00"), 0, 1)},${f("c", h("29", "22:00"), 0, 2)},${f("d", h("28", "22:00"), 0, 2)}]}}""", null)
        fun ids(o: Ordine) = p.perGiorno(Sala.PORTA, o, oggi.atTime(16, 0)).map { (g, l) -> g.dayOfMonth to l.map { it.id } }
        assertEquals(listOf(29 to listOf("c", "a"), 31 to listOf("b")), ids(Ordine.SMART))
        assertEquals(listOf(29 to listOf("a", "c"), 31 to listOf("b")), ids(Ordine.USCITA))
        assertEquals("IMAX·VO", p.film("a")!!.spettacoli[oggi]!!.single().etichetta)
        assertEquals("OGGI" to null, siglaGiorno(oggi, oggi)); assertEquals("GIO" to "31", siglaGiorno(oggi.plusDays(2), oggi))
    }

    @Test fun personeECarriera() {
        val schede = """{"films":{"a":{"cast":[{"id":7,"name":"Ada","role":"Volpe","photo":null},{"name":"senza id"}],
            "crew":[{"job":"Regia","people":[{"id":3,"name":"Bo"}]},{"job":"Suono","people":[]}]},"b":{}}}"""
        val p = leggiProgramma(cinema, schede)
        assertEquals(listOf(Persona("7", "Ada", "Volpe", null)), p.schede["a"]!!.attori)
        assertEquals(listOf(Reparto("Regia", listOf(Persona("3", "Bo", null, null)))), p.schede["a"]!!.troupe)
        assertEquals(emptyList<Persona>(), p.schede["b"]!!.attori)
        val c = leggiCarriera("""{"born":"1970-01-02","died":null,"works":[
            {"id":"tmdb-1","title":"X","date":"2020-05-01","tv":false,"votes":3,"roles":["Recitazione","Regia"],"character":"Tizio"},
            {"id":"tv-2","title":"Y","date":"","tv":true,"roles":["Nel ruolo di sé"]}]}""")
        assertEquals(listOf("Nel ruolo di Tizio, regia", "Nel ruolo di sé"), c.opere.map { it.descrizione() })
        assertNull(c.opere[1].data)
    }
}
