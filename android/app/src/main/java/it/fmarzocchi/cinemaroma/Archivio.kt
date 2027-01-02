package it.fmarzocchi.cinemaroma

import android.content.Context
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Scarica i dati pubblicati su GitHub Pages e ne tiene una copia, così l'app si apre anche senza rete. */
object Archivio {
    private fun file(c: Context, nome: String) = File(c.filesDir, nome)

    suspend fun locale(c: Context): Programma? = withContext(Dispatchers.IO) {
        runCatching {
            leggiProgramma(file(c, "cinema.json").readText(), file(c, "schede.json").takeIf { it.exists() }?.readText())
        }.getOrNull()
    }

    /** Millisecondi dall'ultimo scaricamento riuscito. */
    fun eta(c: Context): Long = System.currentTimeMillis() - file(c, "cinema.json").lastModified()

    suspend fun aggiorna(c: Context): Programma = withContext(Dispatchers.IO) {
        coroutineScope {
            val cinema = async { scarica("cinema.json") }
            // Le schede sono un di più: se mancano, la programmazione si vede lo stesso.
            val schede = async { runCatching { scarica("schede.json") }.getOrNull() }
            val testo = cinema.await()
            val testoSchede = schede.await() ?: file(c, "schede.json").takeIf { it.exists() }?.readText()
            val programma = leggiProgramma(testo, testoSchede)
            salva(c, "cinema.json", testo)
            testoSchede?.let { salva(c, "schede.json", it) }
            programma
        }
    }

    private val persone = LruCache<String, Carriera>(200)
    private val opere = LruCache<String, Pair<Film, Scheda>>(200)

    fun personaInMemoria(id: String): Carriera? = persone[id]
    fun operaInMemoria(id: String): Pair<Film, Scheda>? = opere[id]

    /** La filmografia di una persona: già pronta se è [inSala], cioè se ha lavorato a un film in programma, altrimenti da TMDB. */
    suspend fun persona(c: Context, id: String, inSala: Boolean): Carriera = withContext(Dispatchers.IO) {
        require(id.all { it.isDigit() })
        val daTmdb = suspend { conCopia(c, "persona-$id", { Tmdb.persona(c, id) }) { Tmdb.leggiCarriera(it, Tmdb.mestieri(c)) } }
        val carriera = if (!inSala) daTmdb() else try {
            conCopia(c, "pronta-$id", { scarica("persone/$id.json") }, ::leggiCarriera)
        } catch (e: Rifiuto) {
            daTmdb()
        }
        carriera.also { persone.put(id, it) }
    }

    /** Un film o una serie fuori programmazione. */
    suspend fun opera(c: Context, id: String): Pair<Film, Scheda> = withContext(Dispatchers.IO) {
        conCopia(c, "opera-$id", { Tmdb.opera(c, id) }) { Tmdb.leggiOpera(id, it, Tmdb.mestieri(c)) }.also { opere.put(id, it) }
    }

    private const val COPIE = 400

    /** Dal telefono se la copia ha meno di una settimana, altrimenti dalla rete; senza rete va bene anche vecchia. */
    private fun <T> conCopia(c: Context, nome: String, prendi: () -> String, leggi: (String) -> T): T {
        val cartella = File(c.cacheDir, "opere").apply { mkdirs() }
        val copia = File(cartella, "$nome.json")
        val salvata = { runCatching { leggi(copia.readText()) }.getOrNull() }
        if (System.currentTimeMillis() - copia.lastModified() < 7 * 24 * 3_600_000L) salvata()?.let { return it }
        val testo = try {
            prendi()
        } catch (e: IOException) {
            return salvata() ?: throw e
        }
        return leggi(testo).also {
            runCatching {
                copia.writeText(testo)
                cartella.listFiles()?.takeIf { it.size > COPIE }?.sortedBy { it.lastModified() }?.take(COPIE / 4)?.forEach { it.delete() }
            }
        }
    }

    private fun salva(c: Context, nome: String, testo: String) {
        val provvisorio = File.createTempFile(nome, null, c.filesDir)
        provvisorio.writeText(testo)
        provvisorio.renameTo(file(c, nome))
    }

    class Rifiuto(val codice: Int) : IOException("HTTP $codice")

    private fun scarica(nome: String): String = leggi("${BuildConfig.FEED}/$nome", mapOf("Cache-Control" to "no-cache"))

    internal fun leggi(indirizzo: String, intestazioni: Map<String, String>): String {
        val conn = URL(indirizzo).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            for ((nome, valore) in intestazioni) conn.setRequestProperty(nome, valore)
            if (conn.responseCode != 200) throw Rifiuto(conn.responseCode)
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
