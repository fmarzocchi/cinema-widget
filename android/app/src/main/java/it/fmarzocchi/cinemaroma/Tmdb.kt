package it.fmarzocchi.cinemaroma

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.LocalDate

/** Manca la chiave di TMDB, o TMDB non la accetta. */
class SenzaChiave(val rifiutata: Boolean) : IOException("chiave TMDB")

/**
 * I film, le serie e le persone fuori dalla programmazione, chiesti a TMDB quando si toccano.
 * La chiave la incolla chi usa l'app e resta solo sul telefono, fuori dai backup: il repository è pubblico.
 */
object Tmdb {
    private const val API = "https://api.themoviedb.org/3"
    private const val FOTO = "https://image.tmdb.org/t/p"
    // TMDB vuole l'elenco delle lingue dei trailer prima di dire qual è quella del film.
    private const val LINGUE = "it,en,fr,es,de,ja,ko,zh,cn,pt,ru,hi,sv,da,no,fi,pl,tr,fa,ar,he,nl,el,hu,cs,ro,th,uk"

    private fun file(c: Context) = File(c.noBackupFilesDir, "tmdb")
    fun chiave(c: Context): String? = file(c).takeIf { it.exists() }?.readText()?.trim()?.ifEmpty { null }

    /** Vanno bene sia la "chiave API" (32 caratteri) sia il "token di accesso" (lungo, comincia con eyJ). */
    fun valida(testo: String): String? = testo.trim().takeIf { Regex("[0-9a-fA-F]{32}|eyJ[\\w-]+\\.[\\w-]+\\.[\\w-]+").matches(it) }
    fun salva(c: Context, chiave: String) = file(c).writeText(chiave)

    /** Chiama TMDB. Gli indirizzi con la chiave non finiscono mai in un messaggio d'errore. */
    fun chiedi(c: Context, percorso: String, parametri: String): String {
        val chiave = chiave(c) ?: throw SenzaChiave(false)
        val token = chiave.startsWith("eyJ")
        val url = "$API/$percorso?language=it-IT&$parametri" + if (token) "" else "&api_key=$chiave"
        try {
            return Archivio.leggi(url, if (token) mapOf("Authorization" to "Bearer $chiave") else emptyMap())
        } catch (e: Archivio.Rifiuto) {
            throw if (e.codice == 401) SenzaChiave(true) else e
        }
    }

    fun opera(c: Context, id: String): String {
        val (tipo, numero) = id.split('-', limit = 2).also { require(it.size == 2 && it[1].all(Char::isDigit)) }
        return if (tipo == "tv") chiedi(c, "tv/$numero", "append_to_response=videos,aggregate_credits,translations&include_video_language=$LINGUE")
        else chiedi(c, "movie/$numero", "append_to_response=videos,credits,translations&include_video_language=$LINGUE")
    }

    fun persona(c: Context, id: String): String = chiedi(c, "person/$id", "append_to_response=combined_credits")

    /* --------------------------------------------------------- lettura -- */

    /** I nomi italiani dei mestieri: lo stesso file che usa persone.mjs. */
    class Mestieri(testo: String) {
        private val radice = JSONObject(testo)
        val troupe: List<Pair<String, List<String>>> = radice.getJSONArray("troupe").let { a ->
            (0 until a.length()).map { i -> a.getJSONArray(i).let { it.getString(0) to it.getJSONArray(1).parole() } }
        }
        private val noti = troupe.flatMap { (nome, lavori) -> lavori.map { it to nome } }.toMap()
        private val altri = radice.getJSONObject("mestieri")
        private val reparti = radice.getJSONObject("reparti")
        fun italiano(lavoro: String?, reparto: String?): String? = when {
            lavoro in noti -> noti[lavoro]
            lavoro != null && altri.has(lavoro) -> altri.testo(lavoro)
            else -> reparto?.let { reparti.testo(it) }
        }
    }

    private var mestieri: Mestieri? = null
    fun mestieri(c: Context) = mestieri ?: Mestieri(c.assets.open("mestieri.json").bufferedReader().use { it.readText() }).also { mestieri = it }

    private fun JSONObject.immagine(k: String, misura: String) = testo(k)?.let { "$FOTO/$misura$it" }
    private fun personaggio(t: String?): String? = t
        ?.replace(Regex("\\s*\\((uncredited|archive footage|archive sound|credit only)\\)", RegexOption.IGNORE_CASE), "")
        ?.replace(Regex("\\(voice\\)", RegexOption.IGNORE_CASE), "(voce)")?.replace(Regex("\\s+"), " ")?.trim()?.ifEmpty { null }
    private val SE_STESSO = Regex("\\b(self|himself|herself|themselves)\\b", RegexOption.IGNORE_CASE)

    private fun persona(o: JSONObject, ruolo: String?): Persona? =
        o.testo("name")?.let { nome -> o.optLong("id").takeIf { it > 0 }?.let { Persona(it.toString(), nome, ruolo, o.immagine("profile_path", "w185")) } }

    /** Un film o una serie qualunque, nella stessa forma di quelli in sala ma senza spettacoli. */
    fun leggiOpera(id: String, testo: String, m: Mestieri): Pair<Film, Scheda> {
        val o = JSONObject(testo)
        val serie = id.startsWith("tv-")
        val titolo = o.testo(if (serie) "name" else "title") ?: throw IOException("titolo assente")
        val uscita = data(o.testo(if (serie) "first_air_date" else "release_date"))
        val voto = o.optDouble("vote_average").takeIf { it > 0 && o.optInt("vote_count") >= 5 }
        val crediti = o.optJSONObject(if (serie) "aggregate_credits" else "credits")
        val attori = crediti?.optJSONArray("cast").oggetti().sortedBy { it.optInt("order", 999) }.mapNotNull { p ->
            persona(p, personaggio(if (serie) p.optJSONArray("roles").oggetti().firstOrNull()?.testo("character") else p.testo("character")))
        }.distinctBy { it.id }.take(if (serie) 20 else 30)
        // Nelle serie ogni persona ha l'elenco dei suoi lavori; nei film c'è una voce per lavoro.
        val lavori = crediti?.optJSONArray("crew").oggetti().flatMap { p ->
            if (serie) p.optJSONArray("jobs").oggetti().sortedByDescending { it.optInt("episode_count") }.map { it.testo("job") to p } else listOf(p.testo("job") to p)
        }
        val ideatori = o.optJSONArray("created_by").oggetti().mapNotNull { persona(it, null) }
        val troupe = listOfNotNull(Reparto("Ideazione", ideatori).takeIf { ideatori.isNotEmpty() }) + m.troupe.mapNotNull { (nome, quali) ->
            quali.flatMap { q -> lavori.filter { it.first == q }.mapNotNull { persona(it.second, null) } }.distinctBy { it.id }.take(4)
                .takeIf { it.isNotEmpty() }?.let { Reparto(nome, it) }
        }
        val inglese = o.optJSONObject("translations")?.optJSONArray("translations").oggetti()
            .firstOrNull { it.testo("iso_639_1") == "en" }?.optJSONObject("data")?.testo("overview")
        val film = Film(
            id = id, titolo = titolo, locandina = o.immagine("poster_path", "w185"), voto = voto,
            voti = voto?.let { mapOf("tmdb" to it) }.orEmpty(), uscita = uscita, spettacoli = emptyMap(), smart = emptyMap(),
            postoVoto = Int.MAX_VALUE, postoUscita = Int.MAX_VALUE,
        )
        return film to Scheda(
            trama = o.testo("overview") ?: inglese,
            regista = troupe.firstOrNull { it.nome == if (serie) "Ideazione" else REGIA }?.persone?.take(2)?.joinToString(", ") { it.nome },
            durata = o.optInt("runtime").takeIf { it > 0 },
            immagine = o.immagine("backdrop_path", "w780"),
            trailer = trailer(o, titolo, uscita),
            critica = null, pubblico = null, recensioni = emptyList(), ia = false,
            attori = attori, troupe = troupe,
            stagioni = o.optInt("number_of_seasons").takeIf { serie && it > 0 },
        )
    }

    /** Come scegliTrailer in schede.mjs: lingua originale, poi inglese, mai doppiato; altrimenti la ricerca su YouTube. */
    private fun trailer(o: JSONObject, titolo: String, uscita: LocalDate?): String {
        val lingua = o.testo("original_language")
        val scelto = o.optJSONObject("videos")?.optJSONArray("results").oggetti()
            .filter { it.testo("site") == "YouTube" && it.testo("type") in listOf("Trailer", "Teaser") && Regex("[\\w-]{6,20}").matches(it.testo("key").orEmpty()) }
            .filter { it.testo("iso_639_1") == lingua || it.testo("iso_639_1") == "en" }
            .minByOrNull { v ->
                (if (v.testo("iso_639_1") == lingua) 0 else 8) + (if (v.testo("type") == "Trailer") 0 else 4) +
                    (if (v.testo("name").orEmpty().contains("final", true)) 2 else 0) + (if (v.optBoolean("official")) 0 else 1)
            }
        if (scelto != null) return "https://www.youtube.com/watch?v=${scelto.testo("key")}"
        val originale = o.testo("original_title") ?: o.testo("original_name") ?: titolo
        return "https://www.youtube.com/results?search_query=" + Uri.encode("$originale ${uscita?.year ?: ""} trailer ${if (lingua == "it") "ufficiale" else "original"}")
    }

    /** Come leggiPersona in persone.mjs: ogni opera una volta sola, con tutti i ruoli che ci ha avuto. */
    fun leggiCarriera(testo: String, m: Mestieri): Carriera {
        val o = JSONObject(testo)
        val crediti = o.optJSONObject("combined_credits")
        val opere = LinkedHashMap<String, Opera>()
        fun aggiungi(c: JSONObject, ruolo: String, personaggio: String? = null) {
            val titolo = c.testo("title") ?: c.testo("name") ?: return
            val generi = c.optJSONArray("genre_ids").let { g -> (0 until (g?.length() ?: 0)).map { g!!.optInt(it) } }
            if (c.optBoolean("adult") || generi.any { it in listOf(10763, 10764, 10767) }) return
            val serie = c.testo("media_type") == "tv"
            val id = (if (serie) "tv-" else "tmdb-") + c.optLong("id")
            val gia = opere[id] ?: Opera(
                id, titolo, data(c.testo("release_date") ?: c.testo("first_air_date")), serie, c.immagine("poster_path", "w185"), c.optInt("vote_count"), emptyList(), null,
            )
            opere[id] = gia.copy(ruoli = (gia.ruoli + ruolo).distinct(), personaggio = gia.personaggio ?: personaggio)
        }
        for (c in crediti?.optJSONArray("cast").oggetti()) {
            if (SE_STESSO.containsMatchIn(c.testo("character").orEmpty())) aggiungi(c, "Nel ruolo di sé") else aggiungi(c, RECITAZIONE, personaggio(c.testo("character")))
        }
        for (c in crediti?.optJSONArray("crew").oggetti()) m.italiano(c.testo("job"), c.testo("department"))?.let { aggiungi(c, it) }
        return Carriera(o.immagine("profile_path", "h632"), data(o.testo("birthday")), data(o.testo("deathday")), o.testo("place_of_birth"), opere.values.toList())
    }
}
