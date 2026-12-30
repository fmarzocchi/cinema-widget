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

    private val persone = LruCache<String, Carriera>(40)

    fun inMemoria(id: String): Carriera? = persone[id]

    /** La filmografia di una persona: dal telefono se è recente, altrimenti dalla rete; senza rete va bene anche vecchia. */
    suspend fun persona(c: Context, id: String): Carriera = withContext(Dispatchers.IO) {
        require(id.all { it.isDigit() })
        val copia = File(File(c.cacheDir, "persone").apply { mkdirs() }, "$id.json")
        val fresca = System.currentTimeMillis() - copia.lastModified() < 7 * 24 * 3_600_000L
        val salvata = { runCatching { leggiCarriera(copia.readText()) }.getOrNull() }
        val carriera = (if (fresca) salvata() else null) ?: try {
            val testo = scarica("persone/$id.json")
            leggiCarriera(testo).also { runCatching { copia.writeText(testo) } }
        } catch (e: IOException) {
            salvata() ?: throw e
        }
        carriera.also { persone.put(id, it) }
    }

    private fun salva(c: Context, nome: String, testo: String) {
        val provvisorio = File.createTempFile(nome, null, c.filesDir)
        provvisorio.writeText(testo)
        provvisorio.renameTo(file(c, nome))
    }

    private fun scarica(nome: String): String {
        val conn = URL("${BuildConfig.FEED}/$nome").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Cache-Control", "no-cache")
            if (conn.responseCode != 200) throw IOException("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
