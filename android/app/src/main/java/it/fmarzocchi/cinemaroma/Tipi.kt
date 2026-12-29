package it.fmarzocchi.cinemaroma

import android.content.Context
import android.graphics.Typeface
import android.graphics.fonts.SystemFonts
import java.io.File

/**
 * Il carattere elegante di Nothing, NType 82, è proprietario: non sta nell'app né nel repository.
 * Lo si legge dal telefono, se c'è; altrimenti si usa Cinema Serif (Besley ristretto, licenza OFL).
 */
class Tipi private constructor(val testo: Typeface, val titolo: Typeface, val originale: Boolean) {
    companion object {
        private val CARTELLE = listOf("/system/fonts", "/product/fonts", "/system_ext/fonts", "/system/product/fonts", "/vendor/fonts")

        @Volatile private var pronti: Tipi? = null

        fun di(c: Context): Tipi = pronti ?: carica(c).also { pronti = it }

        private fun carica(c: Context): Tipi {
            val trovati = scegli(file())
            val testo = trovati?.first?.let(::apri)
            val titolo = trovati?.second?.let(::apri)
            if (testo != null || titolo != null) return Tipi(testo ?: titolo!!, titolo ?: testo!!, true)
            val riserva = c.resources.getFont(R.font.cinema_serif)
            return Tipi(riserva, riserva, false)
        }

        private fun file(): List<File> =
            runCatching { SystemFonts.getAvailableFonts().mapNotNull { it.file } }.getOrDefault(emptyList()) +
                CARTELLE.flatMap { runCatching { File(it).listFiles()?.toList() }.getOrNull().orEmpty() }

        /** Il file per i testi (Regular) e quello per i titoli grandi (Headline). */
        internal fun scegli(file: List<File>): Pair<File, File>? {
            val n = file.filter { f ->
                val nome = f.name.lowercase().filter(Char::isLetterOrDigit)
                nome.startsWith("ntype82") && "mono" !in nome && "italic" !in nome
            }.distinctBy { it.name }.sortedBy { it.name.length }
            if (n.isEmpty()) return null
            val testo = n.firstOrNull { "regular" in it.name.lowercase() } ?: n.first()
            return testo to (n.firstOrNull { "headline" in it.name.lowercase() } ?: testo)
        }

        private fun apri(f: File): Typeface? = runCatching { Typeface.Builder(f).build() }.getOrNull()
    }
}
