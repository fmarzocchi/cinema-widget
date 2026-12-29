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

/** I film uno sotto l'altro: con i gesti in verticale la Home non può cambiare pagina. */
class CinemaWidgetVerticale : CinemaWidget()

open class CinemaWidget : AppWidgetProvider() {
    override fun onEnabled(c: Context) = Aggiornatore.programma(c)
    override fun onDisabled(c: Context) {
        if (TIPI.all { AppWidgetManager.getInstance(c).getAppWidgetIds(ComponentName(c, it)).isEmpty() }) Aggiornatore.ferma(c)
    }

    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) {
        Aggiornatore.programma(c)
        Aggiornatore.ora(c, subito = false)
        inSecondoPiano { disegna(c) }
    }

    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, o: Bundle) = inSecondoPiano { disegna(c) }

    override fun onReceive(c: Context, i: Intent) {
        val scelte = scelte(c)
        when (if (i.action == TASTO) i.getStringExtra("tasto") else i.action) {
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
        private const val TASTO = "it.fmarzocchi.cinemaroma.TASTO"
        private const val SALA = "it.fmarzocchi.cinemaroma.SALA"
        private const val ORDINE = "it.fmarzocchi.cinemaroma.ORDINE"
        private const val AGGIORNA = "it.fmarzocchi.cinemaroma.AGGIORNA"
        private const val INGRANDITO = 5f // l'inverso di scaleX e scaleY in layout/widget.xml
        private const val INGRANDITO_TASTI = 4f
        private val TIPI = listOf(CinemaWidget::class.java, CinemaWidgetVerticale::class.java)
        private val turno = Mutex()

        private fun scelte(c: Context) = c.getSharedPreferences("widget", Context.MODE_PRIVATE)
        private fun sala(c: Context) = Sala.entries[scelte(c).getInt("sala", 0).coerceIn(0, 2)]
        private fun ordine(c: Context) = Ordine.entries[scelte(c).getInt("ordine", 0).coerceIn(0, 2)]

        /** [daCapo]: cinema o ordine cambiati, l'elenco torna al primo film. */
        suspend fun disegna(c: Context, daCapo: Boolean = false) = turno.withLock {
            val m = AppWidgetManager.getInstance(c)
            val ids = TIPI.flatMap { t -> m.getAppWidgetIds(ComponentName(c, t)).map { it to (t == CinemaWidgetVerticale::class.java) } }
            if (ids.isEmpty()) return@withLock
            val programma = Archivio.locale(c)
            for ((id, verticale) in ids) {
                m.updateAppWidget(id, viste(c, m.getAppWidgetOptions(id), programma, verticale))
                if (daCapo) m.partiallyUpdateAppWidget(id, RemoteViews(c.packageName, if (verticale) R.layout.widget_verticale else R.layout.widget).apply { setScrollPosition(R.id.elenco, 0) })
            }
        }

        private suspend fun viste(c: Context, o: Bundle, programma: Programma?, verticale: Boolean): RemoteViews {
            val larghezza = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: 351
            val altezza = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: 165
            // Il modello è 351 x 165: se sul telefono il widget è più grande, cresce tutto in proporzione.
            // In verticale conta solo la larghezza: un widget più alto mostra più film.
            val u = (if (verticale) larghezza / 351f else min(larghezza / 351f, altezza / 165f)).coerceIn(0.6f, 1.6f)
            val corpoA = if (verticale) 106 else (altezza / u - TESTA - PIEDE).toInt().coerceIn(60, 260)

            val sala = sala(c)
            val adesso = adessoRoma()
            // Android rifiuta widget con immagini oltre 1,5 volte lo schermo: se i film non ci stanno
            // tutti, si ridisegnano un po' meno fitti invece di toglierne qualcuno.
            val schermo = c.resources.displayMetrics
            val memoria = (schermo.widthPixels.toLong() * schermo.heightPixels * 4 * 1.5 * 0.85).toLong().coerceIn(6_000_000, 18_000_000)
            var p = Pennello(c, u, min(schermo.density, 3f), !verticale)
            var voci = emptyList<Voce>()
            if (programma != null) for (passo in 0..4) {
                p = Pennello(c, u, min(schermo.density, 3f) * (1 - passo * 0.1f), !verticale)
                val (tutte, elenco) = voci(c, p, programma, sala, ordine(c), adesso, corpoA, memoria, if (verticale) (larghezza / u - 38 - corpoA * 2 / 3f) else null)
                voci = elenco
                if (tutte) break
            }
            fun RemoteViews.disegno(vista: Int, chiaro: Bitmap, scuro: Bitmap) =
                setIcon(vista, "setImageIcon", Icon.createWithBitmap(chiaro), Icon.createWithBitmap(scuro))
            fun RemoteViews.disegno(vista: Int, crea: (Tinte) -> Bitmap) = disegno(vista, crea(CHIARO), crea(SCURO))
            val v = RemoteViews(c.packageName, if (verticale) R.layout.widget_verticale else R.layout.widget)

            val sale = Sala.entries.map { s -> Tasto(s.nome, Intent().putExtra("n", s.ordinal)) { p.linguetta(s.sigla, s == sala, it, s == Sala.entries.first()) } }
            v.tasti(c, p, u, R.id.sale, R.id.elenco_sale, SALA, sale)
            v.tasti(c, p, u, R.id.tasti, R.id.elenco_tasti, TASTO, listOf(
                Tasto("Ordina: ${ordine(c).nome}", Intent().putExtra("tasto", ORDINE)) { p.bottone(ordine(c).nome.uppercase(), it) },
                Tasto("Aggiorna", Intent().putExtra("tasto", AGGIORNA)) { p.giro(it) },
            ))
            val piede = oraAggiornamento(programma?.aggiornato)
            if (verticale) {
                v.setViewLayoutMargin(R.id.elenco, RemoteViews.MARGIN_TOP, TESTA * u, TypedValue.COMPLEX_UNIT_DIP)
            } else {
                v.disegno(R.id.piede) { p.scritta(piede ?: " ", PIEDINO, it.tenue) }
                v.setContentDescription(R.id.piede, piede ?: "")
                v.setViewLayoutHeight(R.id.piede, PIEDE * u, TypedValue.COMPLEX_UNIT_DIP)
                v.setViewLayoutWidth(R.id.elenco, altezza * INGRANDITO, TypedValue.COMPLEX_UNIT_DIP)
                v.setViewLayoutHeight(R.id.elenco, larghezza * INGRANDITO, TypedValue.COMPLEX_UNIT_DIP)
            }

            val vuoto = voci.isEmpty()
            v.setViewVisibility(R.id.vuoto, if (vuoto) View.VISIBLE else View.GONE)
            if (vuoto) {
                val testo = if (programma == null) "Tocca ↻ per scaricare i film" else "Nessuno spettacolo in programma"
                v.disegno(R.id.vuoto) { p.scritta(testo, TITOLO, it.tenue) }
                v.setContentDescription(R.id.vuoto, testo)
            }
            val elenco = RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1).setHasStableIds(true)
            voci.forEachIndexed { n, voce ->
                elenco.addItem(n.toLong(), RemoteViews(c.packageName, if (verticale) R.layout.widget_riga else R.layout.widget_scheda).apply {
                    voce.locandina?.let { setImageViewBitmap(R.id.locandina, it) }
                    setViewVisibility(R.id.locandina, if (voce.locandina == null) View.GONE else View.VISIBLE)
                    if (verticale) {
                        val sigla = siglaGiorno(voce.giorno, adesso.toLocalDate())
                        disegno(R.id.giorno) { p.giorno(sigla, corpoA, it, true) }
                    } else {
                        setViewLayoutWidth(R.id.scheda, corpoA * u * INGRANDITO, TypedValue.COMPLEX_UNIT_DIP)
                        setViewLayoutMargin(R.id.scheda, RemoteViews.MARGIN_RIGHT, TESTA * u * INGRANDITO, TypedValue.COMPLEX_UNIT_DIP)
                    }
                    setInt(R.id.scheda, "setBackgroundResource", if (voce.film == null) 0 else if (verticale) R.drawable.widget_riga else R.drawable.widget_scheda)
                    disegno(R.id.testi, voce.chiaro, voce.scuro)
                    setContentDescription(R.id.scheda, voce.descrizione)
                    voce.film?.let { setOnClickFillInIntent(R.id.scheda, MainActivity.dati(it, sala, voce.giorno)) }
                })
            }
            // Un elenco trattiene il gesto solo dove c'è una voce: l'ultima, vuota, riempie lo spazio che avanza.
            elenco.addItem(voci.size.toLong(), RemoteViews(c.packageName, if (verticale) R.layout.widget_riga else R.layout.widget_scheda).apply {
                if (verticale) {
                    val alto = max(PIEDE, (altezza / u - TESTA) - voci.size * (corpoA + 5))
                    setInt(R.id.riga, "setMinimumHeight", ceil(alto * u * schermo.density).toInt())
                    if (!vuoto && piede != null) disegno(R.id.testi) { p.scritta("  $piede", PIEDINO, it.tenue) }
                } else {
                    val largo = max(5f, larghezza / u - voci.sumOf { ((it.locandina?.let(p::lungo) ?: 0f) + p.lungo(it.chiaro) + 5).toDouble() }.toFloat())
                    setViewLayoutHeight(R.id.scheda, largo * u * INGRANDITO, TypedValue.COMPLEX_UNIT_DIP)
                }
            })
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

        private class Tasto(val descrizione: String, val dati: Intent, val disegno: (Tinte) -> Bitmap)

        /** Un gruppo di pulsanti, che per Android è un elenco con una voce sola: strisciarci sopra non muove la Home. */
        private fun RemoteViews.tasti(c: Context, p: Pennello, u: Float, riquadro: Int, elenco: Int, azione: String, tasti: List<Tasto>) {
            var largo = 0f
            val voce = RemoteViews(c.packageName, R.layout.widget_tasti)
            listOf(R.id.tasto0, R.id.tasto1, R.id.tasto2).forEachIndexed { n, vista ->
                val t = tasti.getOrNull(n) ?: return@forEachIndexed voce.setViewVisibility(vista, View.GONE)
                val chiaro = t.disegno(CHIARO)
                largo += p.unita(chiaro)
                voce.setIcon(vista, "setImageIcon", Icon.createWithBitmap(p.gira(chiaro)), Icon.createWithBitmap(p.gira(t.disegno(SCURO))))
                voce.setContentDescription(vista, t.descrizione)
                voce.setOnClickFillInIntent(vista, t.dati)
            }
            setViewLayoutWidth(riquadro, largo * u, TypedValue.COMPLEX_UNIT_DIP)
            setViewLayoutHeight(riquadro, TESTA * u, TypedValue.COMPLEX_UNIT_DIP)
            setViewLayoutWidth(elenco, TESTA * u * INGRANDITO_TASTI, TypedValue.COMPLEX_UNIT_DIP)
            setViewLayoutHeight(elenco, largo * u * INGRANDITO_TASTI, TypedValue.COMPLEX_UNIT_DIP)
            setRemoteAdapter(elenco, RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1).setHasStableIds(true).addItem(0, voce).build())
            setPendingIntentTemplate(elenco, PendingIntent.getBroadcast(
                c, 0, Intent(c, CinemaWidget::class.java).setAction(azione), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            ))
        }

        private class Voce(val locandina: Bitmap?, val chiaro: Bitmap, val scuro: Bitmap, val descrizione: String, val giorno: LocalDate, val film: Film?)

        /** Per ogni giorno la sua scritta verticale, poi i film che si possono vedere da quel giorno. Falso se non ci stanno tutti. */
        private suspend fun voci(
            c: Context, p: Pennello, programma: Programma, sala: Sala, ordine: Ordine, adesso: LocalDateTime, altezza: Int, massimo: Long, largoTesti: Float?,
        ): Pair<Boolean, List<Voce>> {
            val film = programma.perGiorno(sala, ordine, adesso)
            val locandine = coroutineScope {
                film.values.flatten().mapNotNull { it.locandina }.distinct().take(30)
                    .map { url -> async { url to withTimeoutOrNull(6_000) { locandina(c, url) } } }.awaitAll().toMap()
            }
            val out = mutableListOf<Voce>()
            var memoria = 0L
            for ((giorno, elenco) in film) {
                val nome = nomeGiorno(giorno, adesso.toLocalDate())
                val sigla = siglaGiorno(giorno, adesso.toLocalDate())
                if (largoTesti == null) out += Voce(null, p.giorno(sigla, altezza, CHIARO, out.isEmpty()), p.giorno(sigla, altezza, SCURO, out.isEmpty()), nome, giorno, null)
                for (f in elenco) {
                    val orari = f.futuri(giorno, adesso)
                    val l = p.locandina(locandine[f.locandina], altezza)
                    val chiaro = p.testi(f, orari, adesso.toLocalDate(), altezza, CHIARO, largoTesti)
                    val scuro = p.testi(f, orari, adesso.toLocalDate(), altezza, SCURO, largoTesti)
                    memoria += l.byteCount + chiaro.byteCount + scuro.byteCount
                    if (memoria > massimo) return false to out
                    out += Voce(l, chiaro, scuro, "${f.titolo}, voto ${f.voto.voto()}, $nome alle ${orari.joinToString(", ") { it.ora }}", giorno, f)
                }
            }
            return true to out
        }

        private suspend fun locandina(c: Context, url: String): Bitmap? =
            (c.imageLoader.execute(ImageRequest.Builder(c).data(url).allowHardware(false).size(190, 285).build()).drawable as? BitmapDrawable)?.bitmap
    }
}

/** I colori dei testi: il widget segue da solo il tema chiaro o scuro del telefono. */
class Tinte(val testo: Int, val tenue: Int, val bordo: Int, val accento: Int, val vo: Int)

// Colori letti dallo screenshot del widget di Nothing.
private val SCURO = Tinte(0xFFFDFBFF.toInt(), 0xFF5E5E62.toInt(), 0xFF5E5E62.toInt(), 0xFFD81921.toInt(), 0xFFBDBDBD.toInt())
private val CHIARO = Tinte(0xFF1C1C1D.toInt(), 0xFF77777C.toInt(), 0xFF97979D.toInt(), 0xFFD81921.toInt(), 0xFF66666B.toInt())

/**
 * Una misura di testo presa dallo screenshot: [esempio] deve risultare largo [l] e alto [a].
 * Così la grandezza non dipende da quale carattere c'è sul telefono.
 */
class Stile(val esempio: String, val l: Float, val a: Float)

private val LINGUETTA = Stile("TROISI", 39f, 8.5f)
private val BOTTONE = Stile("SMART", 35f, 7.4f)
private val TITOLO = Stile("Avengers: Doomsday", 117f, 13.1f)
private val CIFRE = Stile("4.9", 16.4f, 10.5f)
private val BADGE = Stile("13", 8.9f, 7.4f)
private val ORARIO = Stile("18:40", 30f, 11.4f)
private val NOTA = Stile("XL", 9.6f, 6.1f)
private val PIEDINO = Stile("aggiornato alle 13:49", 78f, 9f)
private val GIORNO = Stile("G", 6.6f, 7.2f)
private const val TESTA = 39f
private const val PIEDE = 20f
private const val MARGINE = 6f

/** Disegna i pezzi del widget. Le misure sono in unità del modello 351 x 165: una vale u dp. */
class Pennello(c: Context, u: Float, private val nitidezza: Float, private val diLato: Boolean) {
    private val densita = c.resources.displayMetrics.densityDpi
    private val k = nitidezza * u
    private val tipi = Tipi.di(c)
    private val serif = tipi.testo

    /** Quanto è largo un disegno, in unità. */
    fun unita(b: Bitmap) = b.width / k

    /** Quanto è lungo nel senso dell'elenco di lato. */
    fun lungo(b: Bitmap) = b.height / k

    private val misure = HashMap<Stile, Pair<Float, Float>>()

    private fun testo(stile: Stile, colore: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = serif; color = colore
        val (corpo, spazio) = misure.getOrPut(stile) {
            val r = Rect()
            textSize = 200f
            getTextBounds(stile.esempio, 0, stile.esempio.length, r)
            val c = 200 * stile.a / r.height()
            val largo = r.width() * c / 200
            c to if (stile.esempio.length < 2) 0f else ((stile.l - largo) / (stile.esempio.length - 1) / c).coerceIn(-0.09f, 0.12f)
        }
        textSize = corpo; letterSpacing = spazio
    }

    /** Un'immagine grande l x a unità, che sullo schermo misura proprio così. */
    private fun tela(l: Float, a: Float, disegno: Canvas.() -> Unit): Bitmap {
        val b = Bitmap.createBitmap(ceil(l * k).toInt().coerceAtLeast(1), ceil(a * k).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        Canvas(b).apply { density = Bitmap.DENSITY_NONE; scale(k, k); disegno() }
        b.density = (160 * nitidezza).toInt() // dopo il disegno: la tela azzera la densità dell'immagine
        return b
    }

    fun scritta(s: String, stile: Stile, colore: Int): Bitmap {
        val t = testo(stile, colore)
        return tela(t.measureText(s) + 1, stile.a * 1.9f) { drawText(s, 0f, stile.a * 1.35f, t) }
    }

    fun linguetta(s: String, attiva: Boolean, tinte: Tinte, prima: Boolean): Bitmap {
        val t = testo(LINGUETTA, if (attiva) tinte.testo else tinte.tenue)
        val l = t.measureText(s)
        val margine = if (prima) 10f else 0f
        return tela(margine + l + 9.5f, TESTA) {
            translate(margine, 0f)
            drawText(s, 0f, 23f, t)
            if (attiva) drawRoundRect(0f, 27.4f, l, 29.4f, 1f, 1f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tinte.bordo })
        }
    }

    /** La freccia che gira. */
    fun giro(tinte: Tinte): Bitmap = tela(37f, TESTA) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.1f; strokeCap = Paint.Cap.ROUND; color = tinte.tenue }
        val cx = 17f
        val cy = 22.6f
        drawArc(cx - 4.6f, cy - 4.6f, cx + 4.6f, cy + 4.6f, -50f, 285f, false, p)
        drawPath(Path().apply { moveTo(cx - 5.6f, cy - 4.6f); lineTo(cx - 2.4f, cy - 4.1f); lineTo(cx - 3f, cy - 0.9f) }, p)
    }

    private fun Canvas.riquadro(r: RectF, raggio: Float, tinte: Tinte) =
        drawRoundRect(r, raggio, raggio, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = tinte.bordo })

    fun bottone(s: String, tinte: Tinte): Bitmap {
        val t = testo(BOTTONE, tinte.tenue)
        val l = t.measureText(s) + 13.6f
        return tela(l + 1, TESTA) {
            riquadro(RectF(.5f, 13.2f, l, 30.2f), 4f, tinte)
            drawText(s, 6.8f, 25.5f, t)
        }
    }

    /** "OGGI" in verticale accanto alla barretta; negli altri giorni "VEN" e sotto, dritto, "25". */
    fun giorno(sigla: Pair<String, String?>, altezza: Int, tinte: Tinte, primo: Boolean): Bitmap = ruota(tela(if (primo) 28f else 18f, altezza.toFloat()) {
        if (primo) translate(10f, 0f)
        val (nome, numero) = sigla
        val t = testo(GIORNO, tinte.testo).apply { textAlign = Paint.Align.CENTER }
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
    fun testi(f: Film, orari: List<Spettacolo>, oggi: LocalDate, altezza: Int, tinte: Tinte, largoMassimo: Float?): Bitmap {
        val a = altezza.toFloat()
        val x = 9f
        val ora = testo(ORARIO, tinte.testo)
        val nota = testo(NOTA, tinte.testo)

        // Orari su due righe, dall'alto in basso e poi verso destra; più righe se il widget è alto.
        fun colonne(righe: Int) = orari.chunked(righe).map { col ->
            col to col.maxOf { ora.measureText(it.ora) + (it.etichetta?.let { e -> nota.measureText(e) + 2.4f } ?: 0f) }
        }
        fun largo(c: List<Pair<List<Spettacolo>, Float>>) = c.sumOf { it.second.toDouble() }.toFloat() + (c.size - 1).coerceAtLeast(0) * 12
        var righe = max(2, ((a - 66) / 20).toInt())
        // In verticale la scheda non si allarga: se gli orari non ci stanno si usa una riga in più.
        if (largoMassimo != null) while (righe < 4 && largo(colonne(righe)) > largoMassimo - x - 10) righe++
        val colonne = colonne(righe)
        val largoOrari = largo(colonne)

        val titolo = testo(TITOLO, tinte.testo).apply { style = Paint.Style.FILL_AND_STROKE; strokeWidth = 0.25f }
        val largoTesto = max(largoOrari, min(titolo.measureText(f.titolo) + 1, if (largoMassimo != null) largoMassimo - x - 10 else 118f)).coerceAtLeast(76f)
        val righeTitolo = StaticLayout.Builder.obtain(f.titolo, 0, f.titolo.length, titolo, ceil(largoTesto).toInt())
            .setMaxLines(2).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setLineSpacing(16f - titolo.fontMetrics.run { descent - ascent }, 1f).build()

        return ruota(tela(x + ceil(largoTesto) + 10, a) {
            save(); translate(x, 19f - righeTitolo.getLineBaseline(0)); righeTitolo.draw(this); restore()
            val due = righeTitolo.lineCount > 1
            var y = if (due) 54f else 42.3f
            stella(x, y - 10.4f, 11.4f, tinte.testo)
            val scritto = f.voto?.let { String.format(Locale.ROOT, "%.1f", it) } ?: "n.a."
            val voto = testo(CIFRE, if (f.voto == null) tinte.tenue else tinte.testo)
            drawText(scritto, x + 14.8f, y, voto)
            val badge = f.uscita?.let { java.time.temporal.ChronoUnit.DAYS.between(it, oggi) }
                ?.let { if (it < 0) "PRESTO" else if (it == 0L) "NUOVO" else if (it <= 999) "${it}g" else null }
            if (badge != null) {
                val g = testo(BADGE, tinte.tenue)
                val sx = x + 14.8f + voto.measureText(scritto) + 5
                drawText(badge, sx + 4, y - 2.1f, g)
                riquadro(RectF(sx, y - 13.3f, sx + 8 + g.measureText(badge), y + 1.7f), 3.5f, tinte)
            }
            y += if (due) 19f else 19.6f
            val passo = if (colonne.isEmpty() || righe <= 2) 20f else min(20f, (a - 7 - y) / (colonne.first().first.size - 1).coerceAtLeast(1))
            var cx = x
            for ((col, largo) in colonne) {
                col.forEachIndexed { i, s ->
                    drawText(s.ora, cx, y + i * passo, ora)
                    s.etichetta?.let {
                        nota.color = if (it == "VO") tinte.vo else tinte.accento
                        drawText(it, cx + ora.measureText(s.ora) + 2f, y + i * passo - 5.1f, nota)
                    }
                }
                cx += largo + 12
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
    private fun ruota(b: Bitmap) = if (diLato) gira(b) else b

    fun gira(b: Bitmap): Bitmap =
        Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(90f) }, false).also { it.density = b.density }
}
