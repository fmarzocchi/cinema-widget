package it.fmarzocchi.cinemaroma

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

val ROMA: ZoneId = ZoneId.of("Europe/Rome")

/** Le sale sono fisse. */
enum class Sala(val chiave: String, val nome: String, val sigla: String) {
    PORTA("porta", "Porta di Roma", "PORTA"),
    TROISI("troisi", "Troisi", "TROISI"),
    ANDROMEDA("andromeda", "Andromeda", "ANDROM"),
    BARBERINI("barberini", "Barberini", "BARBER"),
}

enum class Ordine(val nome: String) {
    SMART("Smart"), VOTO("Voto"), USCITA("Uscita");

    fun dopo() = entries[(ordinal + 1) % entries.size]
}

data class Spettacolo(val ora: String, val etichetta: String?, val link: String?)

data class Film(
    val id: String,
    val titolo: String,
    val locandina: String?,
    val voto: Double?,
    val voti: Map<String, Double>,
    val uscita: LocalDate?,
    val spettacoli: Map<LocalDate, List<Spettacolo>>,
    val smart: Map<LocalDate, Int>,
    val postoVoto: Int = Int.MAX_VALUE,
    val postoUscita: Int = Int.MAX_VALUE,
) {
    /** Gli spettacoli di quel giorno non ancora iniziati. */
    fun futuri(giorno: LocalDate, adesso: LocalDateTime): List<Spettacolo> = when {
        giorno < adesso.toLocalDate() -> emptyList()
        giorno > adesso.toLocalDate() -> spettacoli[giorno].orEmpty()
        else -> {
            val ora = adesso.toLocalTime().format(ORA)
            spettacoli[giorno].orEmpty().filter { it.ora >= ora }
        }
    }
}

data class Recensione(val testata: String, val testo: String, val link: String)

const val REGIA = "Regia"
const val RECITAZIONE = "Recitazione"

/** Chi ha lavorato a un film. [ruolo] è il personaggio, per chi recita. */
data class Persona(val id: String, val nome: String, val ruolo: String?, val foto: String?)

data class Reparto(val nome: String, val persone: List<Persona>)

data class Opera(
    val id: String, val titolo: String, val data: LocalDate?, val serie: Boolean, val locandina: String?,
    val votanti: Int, val ruoli: List<String>, val personaggio: String?,
)

data class Carriera(val foto: String?, val nascita: LocalDate?, val morte: LocalDate?, val luogo: String?, val opere: List<Opera>)

data class Scheda(
    val trama: String?,
    val regista: String?,
    val durata: Int?,
    val immagine: String?,
    val trailer: String?,
    val critica: String?,
    val pubblico: String?,
    val recensioni: List<Recensione>,
    val ia: Boolean,
    val attori: List<Persona> = emptyList(),
    val troupe: List<Reparto> = emptyList(),
    val stagioni: Int? = null,
)

data class Programma(
    val aggiornato: Instant?,
    val sale: Map<Sala, List<Film>>,
    val schede: Map<String, Scheda>,
) {
    fun giorni(adesso: LocalDateTime, scelte: Collection<Sala> = Sala.entries): List<LocalDate> =
        scelte.flatMap { sale[it].orEmpty() }
            .flatMap { f -> f.spettacoli.keys.filter { f.futuri(it, adesso).isNotEmpty() } }
            .distinct().sorted()

    /**
     * La pagina UCI di quel giorno, quando per Porta di Roma i dati non hanno nemmeno un orario:
     * se UCI non risponde arrivano solo gli orari di oggi, e un giorno vuoto non vuol dire senza film.
     */
    fun sitoUci(sala: Sala, giorno: LocalDate): String? =
        if (sala != Sala.PORTA || sale[sala].orEmpty().any { !it.spettacoli[giorno].isNullOrEmpty() }) null
        else "https://ucicinemas.it/cinema/uci-cinemas-porta-di-roma-roma?day=$giorno"

    fun elenco(sala: Sala, giorno: LocalDate, ordine: Ordine, adesso: LocalDateTime): List<Film> {
        val perVoto = compareByDescending<Film> { it.voto ?: -1.0 }
        val perUscita = compareByDescending<Film> { it.uscita ?: LocalDate.MIN }
        val criterio = when (ordine) {
            Ordine.SMART -> compareByDescending<Film> { it.smart[giorno] ?: 0 }.then(perVoto)
            Ordine.VOTO -> perVoto.then(perUscita)
            Ordine.USCITA -> perUscita.then(perVoto)
        }
        return sale[sala].orEmpty().filter { it.futuri(giorno, adesso).isNotEmpty() }.sortedWith(criterio.thenBy { it.titolo })
    }

    /** Per il widget: ogni film sta in un giorno solo, il primo in cui si può ancora vedere. */
    fun perGiorno(sala: Sala, ordine: Ordine, adesso: LocalDateTime): Map<LocalDate, List<Film>> =
        sale[sala].orEmpty()
            .mapNotNull { f -> f.spettacoli.keys.sorted().firstOrNull { f.futuri(it, adesso).isNotEmpty() }?.let { it to f } }
            .groupBy({ it.first }, { it.second }).toSortedMap()
            .mapValues { (giorno, film) ->
                film.sortedWith(
                    when (ordine) {
                        Ordine.SMART -> compareByDescending<Film> { it.smart[giorno] ?: 0 }.thenBy { it.postoVoto }
                        Ordine.VOTO -> compareBy { it.postoVoto }
                        Ordine.USCITA -> compareBy { it.postoUscita }
                    },
                )
            }

    /** Chi ha una filmografia già pronta tra i dati pubblicati. */
    val persone: Set<String> by lazy { schede.values.flatMap { s -> s.attori + s.troupe.flatMap { it.persone } }.mapTo(HashSet()) { it.id } }

    fun film(id: String): Film? = sale.values.flatten().firstOrNull { it.id == id }
    fun film(id: String, sala: Sala): Film? = sale[sala].orEmpty().firstOrNull { it.id == id }
}

/* ------------------------------------------------------------- lettura -- */

internal fun JSONObject.testo(k: String): String? = if (isNull(k)) null else optString(k).trim().ifEmpty { null }
private fun JSONObject.web(k: String): String? = testo(k)?.takeIf { it.startsWith("https://") }
internal fun JSONArray?.oggetti(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
internal fun JSONArray?.parole(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it).trim() }.filter { it.isNotEmpty() }
internal fun data(s: String?): LocalDate? = runCatching { LocalDate.parse(s) }.getOrNull()

private fun leggiFilm(o: JSONObject): Film? {
    val titolo = o.testo("title") ?: return null
    val linkFilm = o.web("url")
    val spettacoli = o.optJSONObject("shows")?.let { s ->
        s.keys().asSequence().mapNotNull { k ->
            data(k)?.let { g ->
                g to s.optJSONArray(k).oggetti().mapNotNull { x ->
                    val ora = x.testo("time") ?: return@mapNotNull null
                    // Senza la pagina dello spettacolo si apre quella del film nel sito del cinema.
                    Spettacolo(ora, x.optJSONArray("tags").parole().joinToString("·").ifEmpty { null }, x.web("url") ?: linkFilm)
                }
            }
        }.toMap()
    }.orEmpty()
    val voti = o.optJSONObject("ratings")
    return Film(
        id = o.testo("id") ?: titolo.lowercase(Locale.ITALY),
        titolo = titolo,
        locandina = o.web("poster"),
        voto = o.optDouble("rating").takeIf { it > 0 },
        voti = voti?.keys()?.asSequence()?.associateWith { voti.optDouble(it) }?.filterValues { it > 0 }.orEmpty(),
        uscita = data(o.testo("releaseDate")),
        spettacoli = spettacoli,
        smart = o.optJSONObject("smart")?.let { s ->
            s.keys().asSequence().mapNotNull { k -> data(k)?.let { it to s.optInt(k) } }.toMap()
        }.orEmpty(),
        postoVoto = o.optInt("rankVoto", Int.MAX_VALUE),
        postoUscita = o.optInt("rankUscita", Int.MAX_VALUE),
    )
}

/** Se una sala elenca due volte lo stesso film (per esempio in un'edizione speciale), diventa una voce sola. */
private fun unisci(film: List<Film>): List<Film> = film.groupBy { it.id }.values.map { copie ->
    copie.first().copy(
        spettacoli = copie.flatMap { it.spettacoli.entries }.groupBy({ it.key }, { it.value })
            .mapValues { (_, liste) -> liste.flatten().distinct().sortedBy { it.ora } },
        smart = copie.flatMap { it.smart.entries }.groupBy({ it.key }, { it.value }).mapValues { it.value.max() },
    )
}

private fun leggiPersona(o: JSONObject): Persona? {
    val id = o.optLong("id").takeIf { it > 0 } ?: return null
    return Persona(id.toString(), o.testo("name") ?: return null, o.testo("role"), o.web("photo"))
}

fun leggiCarriera(testo: String): Carriera {
    val o = JSONObject(testo)
    return Carriera(
        foto = o.web("photo"), nascita = data(o.testo("born")), morte = data(o.testo("died")), luogo = o.testo("place"),
        opere = o.getJSONArray("works").oggetti().mapNotNull { w ->
            Opera(
                w.testo("id") ?: return@mapNotNull null, w.testo("title") ?: return@mapNotNull null, data(w.testo("date")), w.optBoolean("tv"),
                w.web("poster"), w.optInt("votes"), w.optJSONArray("roles").parole(), w.testo("character"),
            )
        }.distinctBy { it.id },
    )
}

fun leggiProgramma(cinema: String, schede: String?): Programma {
    val radice = JSONObject(cinema)
    val sale = radice.getJSONObject("cinemas")
    val dettagli = schede?.let { runCatching { JSONObject(it).getJSONObject("films") }.getOrNull() }
    return Programma(
        aggiornato = runCatching { Instant.parse(radice.getString("updatedAt")) }.getOrNull(),
        sale = Sala.entries.associateWith { unisci(sale.optJSONArray(it.chiave).oggetti().mapNotNull(::leggiFilm)) },
        schede = dettagli?.keys()?.asSequence()?.mapNotNull { id ->
            dettagli.optJSONObject(id)?.let { o ->
                id to Scheda(
                    trama = o.testo("plot"),
                    regista = o.testo("director"),
                    durata = o.optInt("runtime").takeIf { it > 0 },
                    immagine = o.web("backdrop"),
                    trailer = o.web("trailer"),
                    critica = o.testo("critic"),
                    pubblico = o.testo("audience"),
                    recensioni = o.optJSONArray("reviews").oggetti().mapNotNull { r ->
                        Recensione(r.testo("source") ?: return@mapNotNull null, r.testo("quote") ?: return@mapNotNull null, r.web("url") ?: return@mapNotNull null)
                    },
                    ia = o.optBoolean("ai"),
                    attori = o.optJSONArray("cast").oggetti().mapNotNull(::leggiPersona),
                    troupe = o.optJSONArray("crew").oggetti().mapNotNull { r ->
                        r.testo("job")?.let { Reparto(it, r.optJSONArray("people").oggetti().mapNotNull(::leggiPersona)) }?.takeIf { it.persone.isNotEmpty() }
                    },
                )
            }
        }?.toMap().orEmpty(),
    )
}

/* --------------------------------------------------------------- testi -- */

val ORA: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

fun adessoRoma(): LocalDateTime = LocalDateTime.now(ROMA)

fun Double?.voto(): String = if (this == null) "n.a." else String.format(Locale.ITALY, "%.1f", this)

fun nomeGiorno(g: LocalDate, oggi: LocalDate): String = when (ChronoUnit.DAYS.between(oggi, g)) {
    0L -> "Oggi"
    1L -> "Domani"
    in 2L..6L -> g.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ITALY).replaceFirstChar { it.uppercase() }
    else -> g.format(DateTimeFormatter.ofPattern("d MMM", Locale.ITALY))
}

/** Intestazione verticale del widget: "OGGI", "DOMANI" oppure "VEN" con sotto "25". */
fun siglaGiorno(g: LocalDate, oggi: LocalDate): Pair<String, String?> = when (ChronoUnit.DAYS.between(oggi, g)) {
    0L -> "OGGI" to null
    1L -> "DOMANI" to null
    else -> g.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ITALY).take(3).uppercase(Locale.ITALY) to g.dayOfMonth.toString()
}

/** "da 13 giorni" per i film usciti da poco; niente per i classici. */
fun daQuando(uscita: LocalDate?, oggi: LocalDate): String? {
    val giorni = ChronoUnit.DAYS.between(uscita ?: return null, oggi)
    return when {
        giorni < 0 -> "anteprima"
        giorni == 0L -> "esce oggi"
        giorni == 1L -> "da 1 giorno"
        giorni <= 60 -> "da $giorni giorni"
        else -> null
    }
}

fun oraAggiornamento(i: Instant?): String? = i?.atZone(ROMA)?.let {
    val giorno = if (it.toLocalDate() == LocalDate.now(ROMA)) "" else it.format(DateTimeFormatter.ofPattern("d MMM", Locale.ITALY)) + " "
    "aggiornato $giorno" + "alle " + it.format(ORA)
}
