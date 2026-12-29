package it.fmarzocchi.cinemaroma

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

class CinemaWidget : AppWidgetProvider() {
    override fun onEnabled(c: Context) = Aggiornatore.programma(c)
    override fun onDisabled(c: Context) = Aggiornatore.ferma(c)

    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) {
        Aggiornatore.programma(c)
        Aggiornatore.ora(c, subito = false)
        inSecondoPiano { disegna(c) }
    }

    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, o: Bundle) = inSecondoPiano { disegna(c) }

    override fun onReceive(c: Context, i: Intent) {
        val scelte = scelte(c)
        when (i.action) {
            SALA -> scelte.edit().putInt("sala", i.getIntExtra("n", 0)).commit()
            ORDINE -> scelte.edit().putInt("ordine", ordine(c).dopo().ordinal).commit()
            AGGIORNA -> return Aggiornatore.ora(c, subito = true)
            else -> return super.onReceive(c, i)
        }
        inSecondoPiano { disegna(c, daCapo = true) }
    }

    private fun inSecondoPiano(lavoro: suspend () -> Unit) {
        val attesa = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                withTimeoutOrNull(9_000) { lavoro() }
            } finally {
                attesa?.finish()
            }
        }
    }

    companion object {
        private const val SALA = "it.fmarzocchi.cinemaroma.SALA"
        private const val ORDINE = "it.fmarzocchi.cinemaroma.ORDINE"
        private const val AGGIORNA = "it.fmarzocchi.cinemaroma.AGGIORNA"
        private const val MEMORIA = 13_000_000 // Android rifiuta widget con immagini oltre 1,5 volte lo schermo
        private const val INGRANDITO = 2.5f // l'inverso di scaleX e scaleY in layout/widget.xml
        private val turno = Mutex()

        private fun scelte(c: Context) = c.getSharedPreferences("widget", Context.MODE_PRIVATE)
        private fun sala(c: Context) = Sala.entries[scelte(c).getInt("sala", 0).coerceIn(0, 2)]
        private fun ordine(c: Context) = Ordine.entries[scelte(c).getInt("ordine", 0).coerceIn(0, 2)]

        /** [daCapo]: cinema o ordine cambiati, l'elenco torna al primo film. */
        suspend fun disegna(c: Context, daCapo: Boolean = false) = turno.withLock {
            val m = AppWidgetManager.getInstance(c)
            val ids = m.getAppWidgetIds(ComponentName(c, CinemaWidget::class.java))
            if (ids.isEmpty()) return@withLock
            val programma = Archivio.locale(c)
            for (id in ids) {
                m.updateAppWidget(id, viste(c, m.getAppWidgetOptions(id), programma))
                if (daCapo) m.partiallyUpdateAppWidget(id, RemoteViews(c.packageName, R.layout.widget).apply { setScrollPosition(R.id.elenco, 0) })
            }
        }

        private suspend fun viste(c: Context, o: Bundle, programma: Programma?): RemoteViews {
            val larghezza = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: 351
            val altezza = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: 165
            // Gli stessi margini di layout/widget.xml: 10+10 ai lati; 3+36 sopra, 15+4 sotto.
            val corpoL = (larghezza - 20).coerceAtLeast(120)
            val corpoA = (altezza - 58).coerceIn(60, 260)

            val p = Pennello(c)
            fun RemoteViews.disegno(vista: Int, chiaro: Bitmap, scuro: Bitmap) =
                setIcon(vista, "setImageIcon", Icon.createWithBitmap(chiaro), Icon.createWithBitmap(scuro))
            fun RemoteViews.disegno(vista: Int, crea: (Tinte) -> Bitmap) = disegno(vista, crea(CHIARO), crea(SCURO))
            val sala = sala(c)
            val v = RemoteViews(c.packageName, R.layout.widget)

            listOf(R.id.sala0, R.id.sala1, R.id.sala2).forEachIndexed { n, vista ->
                val s = Sala.entries[n]
                v.disegno(vista) { p.linguetta(s.sigla, s == sala, it) }
                v.setContentDescription(vista, s.nome)
                v.setOnClickPendingIntent(vista, comando(c, SALA, n))
            }
            v.disegno(R.id.ordine) { p.bottone(ordine(c).nome.uppercase(), it) }
            v.setContentDescription(R.id.ordine, "Ordina: ${ordine(c).nome}")
            v.setOnClickPendingIntent(R.id.ordine, comando(c, ORDINE, 0))
            v.setOnClickPendingIntent(R.id.aggiorna, comando(c, AGGIORNA, 0))
            val piede = oraAggiornamento(programma?.aggiornato)
            v.disegno(R.id.piede) { p.scritta(piede ?: " ", 9.5f, it.tenue) }
            v.setContentDescription(R.id.piede, piede ?: "")

            v.setViewLayoutWidth(R.id.elenco, corpoA * INGRANDITO, TypedValue.COMPLEX_UNIT_DIP)
            v.setViewLayoutHeight(R.id.elenco, corpoL * INGRANDITO, TypedValue.COMPLEX_UNIT_DIP)

            val adesso = adessoRoma()
            val voci = programma?.let { voci(c, p, it, sala, ordine(c), adesso, corpoA) }.orEmpty()
            val vuoto = voci.isEmpty()
            v.setViewVisibility(R.id.elenco, if (vuoto) View.GONE else View.VISIBLE)
            v.setViewVisibility(R.id.vuoto, if (vuoto) View.VISIBLE else View.GONE)
            if (vuoto) {
                val testo = if (programma == null) "Tocca ↻ per scaricare i film" else "Nessuno spettacolo in programma"
                v.disegno(R.id.vuoto) { p.scritta(testo, 13f, it.tenue) }
                v.setContentDescription(R.id.vuoto, testo)
            }
            val elenco = RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1).setHasStableIds(true)
            voci.forEachIndexed { n, voce ->
                elenco.addItem(n.toLong(), RemoteViews(c.packageName, R.layout.widget_scheda).apply {
                    voce.locandina?.let { setImageViewBitmap(R.id.locandina, it) }
                    setViewVisibility(R.id.locandina, if (voce.locandina == null) View.GONE else View.VISIBLE)
                    setInt(R.id.scheda, "setBackgroundResource", if (voce.film == null) 0 else R.drawable.widget_scheda)
                    disegno(R.id.testi, voce.chiaro, voce.scuro)
                    setContentDescription(R.id.scheda, voce.descrizione)
                    voce.film?.let { setOnClickFillInIntent(R.id.scheda, MainActivity.dati(it, sala, voce.giorno)) }
                })
            }
            v.setRemoteAdapter(R.id.elenco, elenco.build())
            v.setPendingIntentTemplate(
                R.id.elenco,
                PendingIntent.getActivity(
                    c, 1, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                ),
            )
            return v
        }

        private fun comando(c: Context, azione: String, n: Int): PendingIntent = PendingIntent.getBroadcast(
            c, n, Intent(c, CinemaWidget::class.java).setAction(azione).setData(Uri.parse("cinema://$n")).putExtra("n", n),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        private class Voce(val locandina: Bitmap?, val chiaro: Bitmap, val scuro: Bitmap, val descrizione: String, val giorno: LocalDate, val film: Film?)

        /** Per ogni giorno la sua scritta verticale, poi i film che si possono vedere da quel giorno. */
        private suspend fun voci(
            c: Context, p: Pennello, programma: Programma, sala: Sala, ordine: Ordine, adesso: LocalDateTime, altezza: Int,
        ): List<Voce> {
            val film = programma.perGiorno(sala, ordine, adesso)
            val locandine = coroutineScope {
                film.values.flatten().mapNotNull { it.locandina }.distinct().take(30)
                    .map { url -> async { url to withTimeoutOrNull(6_000) { locandina(c, url) } } }.awaitAll().toMap()
            }
            val out = mutableListOf<Voce>()
            var memoria = 0
            for ((giorno, elenco) in film) {
                val nome = nomeGiorno(giorno, adesso.toLocalDate())
                val sigla = siglaGiorno(giorno, adesso.toLocalDate())
                out += Voce(null, p.giorno(sigla, altezza, CHIARO), p.giorno(sigla, altezza, SCURO), nome, giorno, null)
                for (f in elenco) {
                    val orari = f.futuri(giorno, adesso)
                    val l = p.locandina(locandine[f.locandina], altezza)
                    val chiaro = p.testi(f, orari, adesso.toLocalDate(), altezza, CHIARO)
                    val scuro = p.testi(f, orari, adesso.toLocalDate(), altezza, SCURO)
                    memoria += l.byteCount + chiaro.byteCount + scuro.byteCount
                    if (memoria > MEMORIA) return out
                    out += Voce(l, chiaro, scuro, "${f.titolo}, voto ${f.voto.voto()}, $nome alle ${orari.joinToString(", ") { it.ora }}", giorno, f)
                }
            }
            return out
        }

        private suspend fun locandina(c: Context, url: String): Bitmap? =
            (c.imageLoader.execute(ImageRequest.Builder(c).data(url).allowHardware(false).size(190, 285).build()).drawable as? BitmapDrawable)?.bitmap
    }
}

/** I colori dei testi: il widget segue da solo il tema chiaro o scuro del telefono. */
class Tinte(val testo: Int, val tenue: Int, val bordo: Int, val accento: Int, val vo: Int)

private val SCURO = Tinte(0xFFFFFFFF.toInt(), 0xFF96969C.toInt(), 0xFF66666B.toInt(), 0xFFFF4D55.toInt(), 0xFFBDBDBD.toInt())
private val CHIARO = Tinte(0xFF1B1B1D.toInt(), 0xFF66666B.toInt(), 0xFF97979D.toInt(), 0xFFC4141C.toInt(), 0xFF66666B.toInt())

private const val MARGINE = 6f

/** Disegna i pezzi del widget. Le misure sono in dp. */
class Pennello(c: Context) {
    private val densita = c.resources.displayMetrics.densityDpi
    private val k = min(c.resources.displayMetrics.density, 2.6f)
    private val tipi = Tipi.di(c)
    private val serif = tipi.testo

    private fun testo(dp: Float, colore: Int, stringi: Float = 0f) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = serif; textSize = dp; color = colore; letterSpacing = if (tipi.originale) stringi / 2 else stringi
    }

    /** Un'immagine grande l x a dp, che sullo schermo misura proprio l x a dp. */
    private fun tela(l: Float, a: Float, disegno: Canvas.() -> Unit): Bitmap {
        val b = Bitmap.createBitmap(ceil(l * k).toInt().coerceAtLeast(1), ceil(a * k).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        b.density = (160 * k).toInt()
        Canvas(b).apply { density = Bitmap.DENSITY_NONE; scale(k, k); disegno() }
        return b
    }

    fun scritta(s: String, dp: Float, colore: Int): Bitmap {
        val t = testo(dp, colore)
        return tela(t.measureText(s) + 1, dp * 1.4f) { drawText(s, 0f, dp * 1.05f, t) }
    }

    fun linguetta(s: String, attiva: Boolean, tinte: Tinte): Bitmap {
        val t = testo(11.5f, if (attiva) tinte.testo else tinte.tenue)
        val l = t.measureText(s)
        return tela(l + 10, 22f) {
            drawText(s, 0f, 13f, t)
            if (attiva) drawRoundRect(0f, 18f, l, 20f, 1f, 1f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tinte.bordo })
        }
    }

    private fun Canvas.riquadro(r: RectF, raggio: Float, tinte: Tinte) =
        drawRoundRect(r, raggio, raggio, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = tinte.bordo })

    fun bottone(s: String, tinte: Tinte): Bitmap {
        val t = testo(10f, tinte.tenue, 0.04f)
        val l = t.measureText(s) + 13
        return tela(l + 1, 19f) {
            riquadro(RectF(.5f, .5f, l, 18f), 4f, tinte)
            drawText(s, 6.5f, 12.8f, t)
        }
    }

    /** "OGGI" in verticale accanto alla barretta; negli altri giorni "VEN" e sotto, dritto, "25". */
    fun giorno(sigla: Pair<String, String?>, altezza: Int, tinte: Tinte): Bitmap = ruota(tela(18f, altezza.toFloat()) {
        val (nome, numero) = sigla
        val t = testo(9.5f, tinte.testo).apply { textAlign = Paint.Align.CENTER }
        val righe = nome.map { it.toString() } + listOfNotNull(numero)
        val passo = min(11.5f, (altezza - 8f) / righe.size)
        drawRoundRect(0f, 4f, 2f, 6f + passo * righe.size, 1f, 1f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tinte.bordo })
        righe.forEachIndexed { i, r -> drawText(r, 10.5f, 13f + passo * i, t) }
    })

    /** La locandina con il suo margine: parte sinistra della scheda. */
    fun locandina(immagine: Bitmap?, altezza: Int): Bitmap {
        val alto = altezza - MARGINE * 2
        val riquadro = RectF(MARGINE, MARGINE, MARGINE + alto * 2 / 3, MARGINE + alto)
        return ruota(tela(riquadro.right, altezza.toFloat()) {
            clipPath(Path().apply { addRoundRect(riquadro, 6f, 6f, Path.Direction.CW) })
            if (immagine == null) return@tela drawColor(0xFF77777C.toInt())
            val scala = max(riquadro.width() / immagine.width, riquadro.height() / immagine.height)
            val l = (riquadro.width() / scala / 2).toInt()
            val h = (riquadro.height() / scala / 2).toInt()
            val cx = immagine.width / 2
            val cy = immagine.height / 2
            drawBitmap(immagine, Rect(cx - l, cy - h, cx + l, cy + h), riquadro, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        })
    }

    /** Titolo, voto, badge e orari: parte destra della scheda, larga quanto serve agli orari. */
    fun testi(f: Film, orari: List<Spettacolo>, oggi: LocalDate, altezza: Int, tinte: Tinte): Bitmap {
        val a = altezza.toFloat()
        val x = 9f
        val ora = testo(15f, tinte.testo, -0.02f)
        val nota = testo(7.5f, tinte.testo)

        // Orari su due righe, dall'alto in basso e poi verso destra; più righe se il widget è alto.
        val righe = max(2, ((a - 62) / 20).toInt())
        val colonne = orari.chunked(righe).map { col ->
            col to col.maxOf { ora.measureText(it.ora) + (it.etichetta?.let { e -> nota.measureText(e) + 2 } ?: 0f) }
        }
        val largoOrari = colonne.sumOf { it.second.toDouble() }.toFloat() + (colonne.size - 1).coerceAtLeast(0) * 8

        val titolo = testo(14f, tinte.testo, -0.02f)
        val largoTesto = max(largoOrari, min(titolo.measureText(f.titolo) + 1, 112f)).coerceAtLeast(76f)
        val righeTitolo = StaticLayout.Builder.obtain(f.titolo, 0, f.titolo.length, titolo, ceil(largoTesto).toInt())
            .setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, 0.9f).build()

        return ruota(tela(x + ceil(largoTesto) + 10, a) {
            save(); translate(x, MARGINE + 1); righeTitolo.draw(this); restore()
            var y = MARGINE + 1 + righeTitolo.height + 15
            stella(x, y - 10, 11f, tinte.testo)
            val scritto = f.voto?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "n.a."
            val voto = testo(14f, if (f.voto == null) tinte.tenue else tinte.testo, -0.02f)
            drawText(scritto, x + 14, y, voto)
            val badge = f.uscita?.let { java.time.temporal.ChronoUnit.DAYS.between(it, oggi) }
                ?.let { if (it < 0) "PRESTO" else if (it == 0L) "NUOVO" else if (it <= 999) "${it}g" else null }
            if (badge != null) {
                val g = testo(if (badge.length > 4) 8f else 9.5f, tinte.tenue)
                val sx = x + 14 + voto.measureText(scritto) + 6
                drawText(badge, sx + 4, y - 1.3f, g)
                riquadro(RectF(sx, y - 11.5f, sx + 8 + g.measureText(badge), y + 2.5f), 3.5f, tinte)
            }
            y += 19
            var cx = x
            for ((col, largo) in colonne) {
                col.forEachIndexed { i, s ->
                    drawText(s.ora, cx, y + i * 20, ora)
                    s.etichetta?.let {
                        nota.color = if (it == "VO") tinte.vo else tinte.accento
                        drawText(it, cx + ora.measureText(s.ora) + 1.5f, y + i * 20 - 5.5f, nota)
                    }
                }
                cx += largo + 8
            }
        })
    }

    private fun Canvas.stella(x: Float, y: Float, lato: Float, tinta: Int) {
        val s = lato / 24
        val punti = floatArrayOf(12f, 1.8f, 15f, 9f, 22.8f, 9.6f, 16.8f, 14.6f, 18.7f, 22.2f, 12f, 18f, 5.3f, 22.2f, 7.2f, 14.6f, 1.2f, 9.6f, 9f, 9f)
        val via = Path().apply {
            moveTo(x + punti[0] * s, y + punti[1] * s)
            for (i in 2 until punti.size step 2) lineTo(x + punti[i] * s, y + punti[i + 1] * s)
            close()
        }
        drawPath(via, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tinta })
    }

    /** L'elenco del widget è ruotato di -90 gradi: le schede vanno girate di +90 per vedersi dritte. */
    private fun ruota(b: Bitmap): Bitmap =
        Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(90f) }, false).also { it.density = b.density }
}
