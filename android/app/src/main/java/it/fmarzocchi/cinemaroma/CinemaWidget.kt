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
        inSecondoPiano { disegna(c) }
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
        private const val MEMORIA = 10_000_000 // Android rifiuta widget con immagini oltre 1,5 volte lo schermo
        private val turno = Mutex()

        private fun scelte(c: Context) = c.getSharedPreferences("widget", Context.MODE_PRIVATE)
        private fun sala(c: Context) = Sala.entries[scelte(c).getInt("sala", 0).coerceIn(0, 2)]
        private fun ordine(c: Context) = Ordine.entries[scelte(c).getInt("ordine", 0).coerceIn(0, 2)]

        suspend fun disegna(c: Context) = turno.withLock {
            val m = AppWidgetManager.getInstance(c)
            val ids = m.getAppWidgetIds(ComponentName(c, CinemaWidget::class.java))
            if (ids.isEmpty()) return@withLock
            val programma = Archivio.locale(c)
            for (id in ids) m.updateAppWidget(id, viste(c, m.getAppWidgetOptions(id), programma))
        }

        private suspend fun viste(c: Context, o: Bundle, programma: Programma?): RemoteViews {
            val larghezza = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: 351
            val altezza = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: 165
            // Gli stessi margini di layout/widget.xml: 10+10 ai lati; 3+36 sopra, 15+4 sotto.
            val corpoL = (larghezza - 20).coerceAtLeast(120)
            val corpoA = (altezza - 58).coerceIn(60, 260)

            val p = Pennello(c)
            val sala = sala(c)
            val v = RemoteViews(c.packageName, R.layout.widget)

            listOf(R.id.sala0, R.id.sala1, R.id.sala2).forEachIndexed { n, vista ->
                val s = Sala.entries[n]
                v.setImageViewBitmap(vista, p.linguetta(s.sigla, s == sala))
                v.setContentDescription(vista, s.nome)
                v.setOnClickPendingIntent(vista, comando(c, SALA, n))
            }
            v.setImageViewBitmap(R.id.ordine, p.bottone(ordine(c).nome.uppercase()))
            v.setContentDescription(R.id.ordine, "Ordina: ${ordine(c).nome}")
            v.setOnClickPendingIntent(R.id.ordine, comando(c, ORDINE, 0))
            v.setOnClickPendingIntent(R.id.aggiorna, comando(c, AGGIORNA, 0))
            val piede = oraAggiornamento(programma?.aggiornato)
            v.setImageViewBitmap(R.id.piede, p.scritta(piede ?: " ", 9.5f, GRIGIO))
            v.setContentDescription(R.id.piede, piede ?: "")

            v.setViewLayoutWidth(R.id.elenco, corpoA.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
            v.setViewLayoutHeight(R.id.elenco, corpoL.toFloat(), TypedValue.COMPLEX_UNIT_DIP)

            val adesso = adessoRoma()
            val voci = programma?.let { voci(c, p, it, sala, ordine(c), adesso, corpoA) }.orEmpty()
            val vuoto = voci.isEmpty()
            v.setViewVisibility(R.id.elenco, if (vuoto) View.GONE else View.VISIBLE)
            v.setViewVisibility(R.id.vuoto, if (vuoto) View.VISIBLE else View.GONE)
            if (vuoto) {
                val testo = if (programma == null) "Tocca ↻ per scaricare i film" else "Nessuno spettacolo in programma"
                v.setImageViewBitmap(R.id.vuoto, p.scritta(testo, 13f, GRIGIO))
                v.setContentDescription(R.id.vuoto, testo)
            }
            val elenco = RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1).setHasStableIds(true)
            voci.forEachIndexed { n, voce ->
                elenco.addItem(n.toLong(), RemoteViews(c.packageName, R.layout.widget_scheda).apply {
                    setImageViewBitmap(R.id.scheda, voce.immagine)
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

        private class Voce(val immagine: Bitmap, val descrizione: String, val giorno: LocalDate, val film: Film?)

        /** Oggi e domani (o i primi due giorni con spettacoli), ciascuno con la sua scritta verticale. */
        private suspend fun voci(
            c: Context, p: Pennello, programma: Programma, sala: Sala, ordine: Ordine, adesso: LocalDateTime, altezza: Int,
        ): List<Voce> {
            val giorni = programma.giorni(adesso, listOf(sala)).take(2)
            val film = giorni.associateWith { programma.elenco(sala, it, ordine, adesso) }
            val locandine = coroutineScope {
                film.values.flatten().mapNotNull { it.locandina }.distinct().take(24)
                    .map { url -> async { url to withTimeoutOrNull(6_000) { locandina(c, url) } } }.awaitAll().toMap()
            }
            val out = mutableListOf<Voce>()
            var memoria = 0
            for ((giorno, elenco) in film) {
                val nome = nomeGiorno(giorno, adesso.toLocalDate())
                out += Voce(p.giorno(nome.uppercase(), altezza), nome, giorno, null)
                for (f in elenco) {
                    val orari = f.futuri(giorno, adesso)
                    val b = p.scheda(f, orari, locandine[f.locandina], adesso.toLocalDate(), altezza)
                    memoria += b.byteCount
                    if (memoria > MEMORIA) return out
                    out += Voce(b, "${f.titolo}, voto ${f.voto.voto()}, $nome alle ${orari.joinToString(", ") { it.ora }}", giorno, f)
                }
            }
            return out
        }

        private suspend fun locandina(c: Context, url: String): Bitmap? =
            (c.imageLoader.execute(ImageRequest.Builder(c).data(url).allowHardware(false).size(190, 285).build()).drawable as? BitmapDrawable)?.bitmap
    }
}

private const val BIANCO = 0xFFFFFFFF.toInt()
private const val GRIGIO = 0xFF85858B.toInt()
private const val BORDO = 0xFF66666B.toInt()
private const val ROSSO = 0xFFFF4D55.toInt()

/** Disegna i pezzi del widget. Le misure sono in dp. */
class Pennello(c: Context) {
    private val densita = c.resources.displayMetrics.densityDpi
    private val k = min(c.resources.displayMetrics.density, 2.6f)
    private val serif = c.resources.getFont(R.font.besley)

    private fun testo(dp: Float, colore: Int, stringi: Float = 0f) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = serif; textSize = dp; color = colore; letterSpacing = stringi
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

    fun linguetta(s: String, attiva: Boolean): Bitmap {
        val t = testo(11.5f, if (attiva) BIANCO else GRIGIO)
        val l = t.measureText(s)
        return tela(l + 10, 22f) {
            drawText(s, 0f, 13f, t)
            if (attiva) drawRoundRect(0f, 18f, l, 20f, 1f, 1f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GRIGIO })
        }
    }

    private fun Canvas.riquadro(r: RectF, raggio: Float) =
        drawRoundRect(r, raggio, raggio, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = BORDO })

    fun bottone(s: String): Bitmap {
        val t = testo(10f, 0xFF96969C.toInt(), 0.04f)
        val l = t.measureText(s) + 13
        return tela(l + 1, 19f) {
            riquadro(RectF(.5f, .5f, l, 18f), 4f)
            drawText(s, 6.5f, 12.8f, t)
        }
    }

    /** "OGGI" in verticale accanto alla barretta. */
    fun giorno(s: String, altezza: Int): Bitmap = ruota(tela(19f, altezza.toFloat()) {
        val t = testo(9.5f, BIANCO).apply { textAlign = Paint.Align.CENTER }
        val passo = min(11.5f, (altezza - 8f) / s.length)
        drawRoundRect(0f, 4f, 2f, 6f + passo * s.length, 1f, 1f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF77777C.toInt() })
        s.forEachIndexed { i, lettera -> drawText(lettera.toString(), 11f, 13f + passo * i, t) }
    })

    fun scheda(f: Film, orari: List<Spettacolo>, locandina: Bitmap?, oggi: LocalDate, altezza: Int): Bitmap {
        val a = altezza.toFloat()
        val margine = 6f
        val altoLoc = a - margine * 2
        val largoLoc = altoLoc * 2 / 3
        val x = margine + largoLoc + 9
        val ora = testo(15f, BIANCO, -0.05f)
        val nota = testo(7.5f, BIANCO)

        // Orari su due righe, dall'alto in basso e poi verso destra; più righe se il widget è alto.
        val righe = max(2, ((a - 62) / 20).toInt())
        val colonne = orari.chunked(righe).map { col ->
            col to col.maxOf { ora.measureText(it.ora) + (it.etichetta?.let { e -> nota.measureText(e) + 2 } ?: 0f) }
        }
        val largoOrari = colonne.sumOf { it.second.toDouble() }.toFloat() + (colonne.size - 1).coerceAtLeast(0) * 10

        val titolo = testo(14f, BIANCO, -0.045f)
        val largoTesto = max(largoOrari, min(titolo.measureText(f.titolo) + 1, 92f)).coerceAtLeast(76f)
        val righeTitolo = StaticLayout.Builder.obtain(f.titolo, 0, f.titolo.length, titolo, ceil(largoTesto).toInt())
            .setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0f, 0.9f).build()

        return ruota(tela(x + ceil(largoTesto) + 10, a) {
            val fondo = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { color = 0xFF252527.toInt() }
            drawRoundRect(0f, 0f, width / k, a, 10f, 10f, fondo)

            val riquadro = RectF(margine, margine, margine + largoLoc, margine + altoLoc)
            save()
            clipPath(Path().apply { addRoundRect(riquadro, 6f, 6f, Path.Direction.CW) })
            if (locandina != null) {
                val scala = max(riquadro.width() / locandina.width, riquadro.height() / locandina.height)
                val l = (riquadro.width() / scala / 2).toInt()
                val h = (riquadro.height() / scala / 2).toInt()
                val cx = locandina.width / 2
                val cy = locandina.height / 2
                drawBitmap(locandina, Rect(cx - l, cy - h, cx + l, cy + h), riquadro, fondo)
            } else {
                drawColor(0xFF38383B.toInt())
            }
            restore()

            save(); translate(x, margine + 1); righeTitolo.draw(this); restore()
            var y = margine + 1 + righeTitolo.height + 15
            stella(x, y - 10, 11f)
            val voto = testo(14f, BIANCO, -0.04f)
            drawText(f.voto.voto(), x + 14, y, voto)
            f.uscita?.let { java.time.temporal.ChronoUnit.DAYS.between(it, oggi) }?.takeIf { it in 0..999 }?.let {
                val g = testo(9.5f, 0xFF96969C.toInt())
                val sx = x + 14 + voto.measureText(f.voto.voto()) + 6
                drawText("${it}g", sx + 4, y - 1, g)
                riquadro(RectF(sx, y - 11.5f, sx + 8 + g.measureText("${it}g"), y + 2.5f), 3.5f)
            }
            y += 19
            var cx = x
            for ((col, largo) in colonne) {
                col.forEachIndexed { i, s ->
                    drawText(s.ora, cx, y + i * 20, ora)
                    s.etichetta?.let {
                        nota.color = if (it == "VO") 0xFFB0B0B6.toInt() else ROSSO
                        drawText(it, cx + ora.measureText(s.ora) + 1.5f, y + i * 20 - 5.5f, nota)
                    }
                }
                cx += largo + 10
            }
        })
    }

    private fun Canvas.stella(x: Float, y: Float, lato: Float) {
        val s = lato / 24
        val punti = floatArrayOf(12f, 1.8f, 15f, 9f, 22.8f, 9.6f, 16.8f, 14.6f, 18.7f, 22.2f, 12f, 18f, 5.3f, 22.2f, 7.2f, 14.6f, 1.2f, 9.6f, 9f, 9f)
        val via = Path().apply {
            moveTo(x + punti[0] * s, y + punti[1] * s)
            for (i in 2 until punti.size step 2) lineTo(x + punti[i] * s, y + punti[i + 1] * s)
            close()
        }
        drawPath(via, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BIANCO })
    }

    /** L'elenco del widget è ruotato di -90 gradi: le schede vanno girate di +90 per vedersi dritte. */
    private fun ruota(b: Bitmap): Bitmap =
        Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(90f) }, false).also { it.density = b.density }
}
