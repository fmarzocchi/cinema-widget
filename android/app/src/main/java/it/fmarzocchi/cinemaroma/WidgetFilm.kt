package it.fmarzocchi.cinemaroma

import android.app.PendingIntent
import android.app.WallpaperManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** 2x2: i film di un cinema in una pila di schede. */
class WidgetPiccolo : WidgetFilm()

/** 2x4, stretto e lungo: la stessa pila, con la locandina grande in alto. */
class WidgetAlto : WidgetFilm()

/** 4x3: la stessa pila, con la locandina a sinistra. */
class WidgetMedio : WidgetFilm()

/** 4x2: i film uno sotto l'altro, con gli orari accanto alle locandine. */
class WidgetLargo : WidgetFilm()

/** 4x4: tutte le locandine del cinema; quella toccata si apre in alto con i suoi orari. */
class WidgetGrande : WidgetFilm()

/**
 * I widget in stile Nothing OS 5: pannello trasparente e un colore d'accento, presi dallo sfondo del telefono.
 * Si scorre in verticale con gli elenchi di Android: la schermata Home cambia pagina solo con i gesti di lato.
 */
abstract class WidgetFilm : AppWidgetProvider() {
    override fun onEnabled(c: Context) = Aggiornatore.programma(c)
    override fun onDisabled(c: Context) = Aggiornatore.fermaSeInutile(c)

    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) {
        Aggiornatore.programma(c)
        Aggiornatore.ora(c, subito = false)
        inSecondoPiano { ids.forEach { disegna(c, it) } }
    }

    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, o: Bundle) = inSecondoPiano { disegna(c, id) }

    override fun onDeleted(c: Context, ids: IntArray) {
        scelte(c).edit().apply { ids.forEach { remove("sala-$it"); remove("ordine-$it"); remove("film-$it") } }.apply()
    }

    override fun onReceive(c: Context, i: Intent) {
        val id = i.getIntExtra("widget", 0)
        val scelte = scelte(c).edit()
        when (i.action) {
            SALA -> scelte.putInt("sala-$id", i.getIntExtra("n", 0)).remove("film-$id")
            ORDINE -> scelte.putInt("ordine-$id", ordine(c, id).dopo().ordinal).remove("film-$id")
            FILM -> scelte.putString("film-$id", i.getStringExtra("film"))
            AGGIORNA -> return Aggiornatore.ora(c, subito = true)
            else -> return super.onReceive(c, i)
        }
        scelte.commit()
        inSecondoPiano { disegna(c, id, daCapo = i.action != FILM) }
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
        private const val SALA = "it.fmarzocchi.cinemaroma.w.SALA"
        private const val ORDINE = "it.fmarzocchi.cinemaroma.w.ORDINE"
        private const val AGGIORNA = "it.fmarzocchi.cinemaroma.w.AGGIORNA"
        private const val FILM = "it.fmarzocchi.cinemaroma.w.FILM"
        internal val TIPI = listOf(WidgetPiccolo::class.java, WidgetAlto::class.java, WidgetMedio::class.java, WidgetLargo::class.java, WidgetGrande::class.java)
        private val turno = Mutex()

        // Ogni widget ricorda le sue scelte: se ne possono mettere due con cinema diversi.
        private fun scelte(c: Context) = c.getSharedPreferences("widget", Context.MODE_PRIVATE)
        private fun sala(c: Context, id: Int) = Sala.entries[scelte(c).getInt("sala-$id", 0).coerceIn(0, 2)]
        private fun ordine(c: Context, id: Int) = Ordine.entries[scelte(c).getInt("ordine-$id", 0).coerceIn(0, 2)]

        suspend fun disegnaTutti(c: Context) {
            val m = AppWidgetManager.getInstance(c)
            for (t in TIPI) for (id in m.getAppWidgetIds(ComponentName(c, t))) disegna(c, id)
        }

        private suspend fun disegna(c: Context, id: Int, daCapo: Boolean = false) = turno.withLock {
            val m = AppWidgetManager.getInstance(c)
            val tipo = TIPI.firstOrNull { id in m.getAppWidgetIds(ComponentName(c, it)) } ?: return@withLock
            val programma = Archivio.locale(c)
            val v = viste(c, tipo, id, m.getAppWidgetOptions(id), programma)
            if (!daCapo) return@withLock m.updateAppWidget(id, v)
            val poi = RemoteViews(c.packageName, pannello(tipo))
            if (tipo in PILE) {
                // La prima scheda sale dal basso e copre le altre, come quando si passa al film dopo.
                // Le due mosse vanno separate: insieme, StackView salta l'animazione.
                m.updateAppWidget(id, v.apply { setDisplayedChild(R.id.elenco, 1) })
                delay(80)
                poi.showPrevious(R.id.elenco)
            } else {
                m.updateAppWidget(id, v)
                poi.setScrollPosition(R.id.elenco, 0)
            }
            m.partiallyUpdateAppWidget(id, poi)
        }

        private val PILE = listOf(WidgetPiccolo::class.java, WidgetAlto::class.java, WidgetMedio::class.java)
        private fun pannello(tipo: Class<*>) = when (tipo) {
            in PILE -> R.layout.widget_pila
            WidgetGrande::class.java -> R.layout.widget_indice
            else -> R.layout.widget_righe
        }

        internal suspend fun viste(c: Context, tipo: Class<*>, id: Int, o: Bundle, programma: Programma?, adesso: LocalDateTime = adessoRoma(), tinte: Tinta = Tinta.di(c)): RemoteViews {
            val pila = tipo in PILE
            val previsto = if (tipo == WidgetPiccolo::class.java || tipo == WidgetAlto::class.java) 167f else 351f
            val larghezza = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 }?.toFloat() ?: previsto
            // Un widget ridimensionato prende la forma che sta meglio nello spazio nuovo.
            val stretto = larghezza < 240
            val modello = if (stretto) 167f else 351f
            // Tutto cresce in proporzione alla larghezza; se il widget è più alto si vedono più film.
            val u = (larghezza / modello).coerceIn(0.7f, 1.5f)
            val largo = larghezza / u
            val altezza = (o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 }?.toFloat()
                ?: when (tipo) { WidgetAlto::class.java, WidgetGrande::class.java -> 347f; WidgetMedio::class.java -> 256f; else -> 165f }) / u
            val sala = sala(c, id)
            val ordine = ordine(c, id)
            val giorni = programma?.perGiorno(sala, ordine, adesso).orEmpty()
            val locandine = coroutineScope {
                giorni.values.flatten().mapNotNull { it.locandina }.distinct().take(40)
                    .map { url -> async { url to withTimeoutOrNull(6_000) { if (pila && altezza > 200) grande(c, url) else CinemaWidget.locandina(c, url) } } }.awaitAll().toMap()
            }
            // Android rifiuta i widget con immagini oltre 1,5 volte lo schermo: se serve si disegna meno fitto.
            val schermo = c.resources.displayMetrics
            val massimo = (schermo.widthPixels.toLong() * schermo.heightPixels * 4 * 1.5 * 0.8).toLong().coerceIn(6_000_000, 18_000_000)
            lateinit var v: RemoteViews
            for (passo in 0..5) {
                val m = Matita(c, u, min(schermo.density, 3f) * (1 - passo * 0.12f), tinte)
                v = RemoteViews(c.packageName, pannello(tipo))
                v.setColorStateList(android.R.id.background, "setBackgroundTintList", ColorStateList.valueOf(tinte.chiaro.pannello), ColorStateList.valueOf(tinte.scuro.pannello))
                v.testata(c, tipo, id, m, sala, ordine, stretto)
                v.vuoto(m, programma, giorni.isEmpty())
                if (pila) v.pila(c, id, m, largo, altezza, u, stretto, giorni, sala, locandine, adesso)
                else if (tipo == WidgetGrande::class.java) v.indice(c, id, m, largo, u, giorni, sala, locandine, adesso)
                else v.righe(c, id, m, largo, u, giorni, sala, locandine, adesso, oraAggiornamento(programma?.aggiornato))
                if (m.memoria <= massimo) break
            }
            return v
        }

        private fun RemoteViews.immagine(vista: Int, b: Bitmap, descrizione: String? = null) {
            setImageViewBitmap(vista, b)
            setContentDescription(vista, descrizione ?: "")
        }

        /** Android sceglie da solo tra i due disegni quando il telefono passa da chiaro a scuro. */
        private fun RemoteViews.immagine(vista: Int, d: Doppio, descrizione: String? = null) {
            setIcon(vista, "setImageIcon", Icon.createWithBitmap(d.chiaro), Icon.createWithBitmap(d.scuro))
            setContentDescription(vista, descrizione ?: "")
        }

        private fun tocco(c: Context, tipo: Class<*>, id: Int, azione: String, n: Int = 0) = PendingIntent.getBroadcast(
            c, 0, Intent(c, tipo).setAction(azione).setData(Uri.parse("cinema:$id/$n")).putExtra("widget", id).putExtra("n", n),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        private fun RemoteViews.testata(c: Context, tipo: Class<*>, id: Int, m: Matita, sala: Sala, ordine: Ordine, piccolo: Boolean) {
            listOf(R.id.tasto0, R.id.tasto1, R.id.tasto2).forEachIndexed { n, vista ->
                val s = Sala.entries[n]
                immagine(vista, m.due { linguetta(s, s == sala, piccolo) }, if (s == sala) "${s.nome}, selezionato" else s.nome)
                setOnClickPendingIntent(vista, tocco(c, tipo, id, SALA, n))
            }
            if (piccolo) {
                setViewVisibility(R.id.ordine, View.GONE)
                setViewVisibility(R.id.aggiorna, View.GONE)
            } else {
                immagine(R.id.ordine, m.due { ordine(ordine) }, "Ordina: ${ordine.nome}")
                setOnClickPendingIntent(R.id.ordine, tocco(c, tipo, id, ORDINE))
                immagine(R.id.aggiorna, m.due { giro() }, "Aggiorna")
                setOnClickPendingIntent(R.id.aggiorna, tocco(c, tipo, id, AGGIORNA))
            }
        }

        private fun RemoteViews.vuoto(m: Matita, programma: Programma?, vuoto: Boolean) {
            setViewVisibility(R.id.vuoto, if (vuoto) View.VISIBLE else View.GONE)
            val testo = if (programma == null) "Sto scaricando i film" else "Nessun film in programma"
            if (vuoto) immagine(R.id.vuoto, m.due { nota(testo) }, testo)
        }

        private fun apri(c: Context, id: Int) = PendingIntent.getActivity(
            c, 2, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).setIdentifier("w$id"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )

        private fun descrizione(f: Film, orari: List<Spettacolo>, giorno: String) =
            "${f.titolo}, voto ${f.voto.voto()}, $giorno alle ${orari.joinToString(", ") { it.ora + (it.etichetta?.let { e -> " $e" } ?: "") }}"

        /** I film uno sotto l'altro. Quelli che si vedono solo nei prossimi giorni stanno sotto il nome del giorno. */
        private fun RemoteViews.righe(
            c: Context, id: Int, m: Matita, largo: Float, u: Float, giorni: Map<LocalDate, List<Film>>, sala: Sala,
            locandine: Map<String, Bitmap?>, adesso: LocalDateTime, piede: String?,
        ) {
            val elenco = RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1).setHasStableIds(true)
            var n = 0L
            fun voce(fai: RemoteViews.() -> Unit) = elenco.addItem(n++, RemoteViews(c.packageName, R.layout.widget_film).apply(fai))
            fun scritta(b: Doppio, testo: String) = voce {
                setInt(R.id.scheda, "setBackgroundResource", 0)
                setViewVisibility(R.id.locandina, View.GONE)
                setViewVisibility(R.id.orari, View.GONE)
                immagine(R.id.testi, b, testo)
            }
            for ((giorno, film) in giorni) {
                val nome = nomeGiorno(giorno, adesso.toLocalDate())
                if (giorno != adesso.toLocalDate()) scritta(m.due { giorno(nome) }, nome)
                for (f in film) {
                    val orari = f.futuri(giorno, adesso)
                    // Il bordo dell'elenco e quello della scheda, a sinistra e a destra.
                    val interno = largo - (2 * BORDO + 2 * DENTRO) / u
                    voce {
                        val locandina = f.locandina?.let(locandine::get)
                        immagine(R.id.locandina, m.locandina(locandina, 39f, 54f))
                        immagine(R.id.testi, m.due { testiConOrari(f, orari, adesso.toLocalDate(), interno - 39) })
                        setViewVisibility(R.id.orari, View.GONE)
                        setContentDescription(R.id.scheda, descrizione(f, orari, nome))
                        setOnClickFillInIntent(R.id.scheda, MainActivity.dati(f, sala, giorno))
                    }
                }
            }
            if (n > 0 && piede != null) scritta(m.due { nota(piede) }, piede)
            setRemoteAdapter(R.id.elenco, elenco.build())
            setPendingIntentTemplate(R.id.elenco, apri(c, id))
        }

        /** La stessa locandina, più definita: nelle schede grandi quella piccola sarebbe sfocata. */
        private suspend fun grande(c: Context, url: String): Bitmap? =
            (c.imageLoader.execute(ImageRequest.Builder(c).data(url.replace("/w185/", "/w342/")).allowHardware(false).size(342, 513).build()).drawable as? BitmapDrawable)?.bitmap
                ?: CinemaWidget.locandina(c, url)

        /**
         * Una scheda per film, una sull'altra. È lo StackView di Android: la scheda segue il dito.
         * StackView va avanti scorrendo in giù; con i film al contrario si va avanti scorrendo in su, come in ogni elenco.
         */
        private fun RemoteViews.pila(
            c: Context, id: Int, m: Matita, largo: Float, altezza: Float, u: Float, stretto: Boolean, giorni: Map<LocalDate, List<Film>>, sala: Sala,
            locandine: Map<String, Bitmap?>, adesso: LocalDateTime,
        ) {
            val oggi = adesso.toLocalDate()
            val tutti = giorni.flatMap { (g, l) -> l.map { g to it } }
            // StackView lascia alle schede dietro un decimo dello spazio, in alto e a destra, e 4 dp intorno a ogni scheda.
            val l = (largo - 2 * LATO / u) * 0.9f - 8 / u
            val a = (altezza - (if (stretto) 38 else 42) - LATO / u) * 0.9f - 8 / u
            val elenco = RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1).setHasStableIds(true)
            for (n in tutti.indices.map { (tutti.size - it) % tutti.size }) {
                val (giorno, f) = tutti[n]
                val orari = f.futuri(giorno, adesso)
                val locandina = f.locandina?.let(locandine::get)
                val s = m.scheda(f, orari, oggi, l, a, stretto, "${n + 1}/${tutti.size}")
                elenco.addItem((f.id + giorno).hashCode().toLong(), RemoteViews(c.packageName, R.layout.widget_carta).apply {
                    val (chiara, scura) = tinteDi(locandina)
                    setColorStateList(R.id.scheda, "setBackgroundTintList", ColorStateList.valueOf(chiara), ColorStateList.valueOf(scura))
                    fun posto(vista: Int, x: Float, y: Float) {
                        setViewLayoutMargin(vista, RemoteViews.MARGIN_START, x * u, TypedValue.COMPLEX_UNIT_DIP)
                        setViewLayoutMargin(vista, RemoteViews.MARGIN_TOP, y * u, TypedValue.COMPLEX_UNIT_DIP)
                    }
                    immagine(R.id.locandina, m.figura(locandina, s.locandina.width(), s.locandina.height()))
                    posto(R.id.locandina, s.locandina.left, s.locandina.top)
                    for ((vista, strato) in listOf(R.id.testi, R.id.tenui, R.id.accento, R.id.rosso) zip s.strati) {
                        setViewVisibility(vista, if (strato == null) View.GONE else View.VISIBLE)
                        if (strato == null) continue
                        setImageViewBitmap(vista, strato.disegno)
                        setColorStateList(vista, "setImageTintList", ColorStateList.valueOf(strato.chiaro), ColorStateList.valueOf(strato.scuro))
                        posto(vista, s.testi.x, s.testi.y)
                    }
                    setViewVisibility(R.id.giorno, if (giorno == oggi) View.GONE else View.VISIBLE)
                    if (giorno != oggi) immagine(R.id.giorno, m.due { etichetta(siglaBreve(giorno, oggi)) })
                    setContentDescription(R.id.scheda, descrizione(f, orari, nomeGiorno(giorno, oggi)))
                    setOnClickFillInIntent(R.id.scheda, MainActivity.dati(f, sala, giorno))
                })
            }
            setRemoteAdapter(R.id.elenco, elenco.build())
            setPendingIntentTemplate(R.id.elenco, apri(c, id))
        }

        private fun RemoteViews.indice(
            c: Context, id: Int, m: Matita, largo: Float, u: Float, giorni: Map<LocalDate, List<Film>>, sala: Sala,
            locandine: Map<String, Bitmap?>, adesso: LocalDateTime,
        ) {
            val tutti = giorni.flatMap { (g, l) -> l.map { g to it } }
            val chiesto = scelte(c).getString("film-$id", null)
            val (giorno, film) = tutti.firstOrNull { it.second.id == chiesto } ?: tutti.firstOrNull() ?: run {
                setViewVisibility(R.id.dettaglio, View.GONE)
                setRemoteAdapter(R.id.elenco, RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1).build())
                return
            }
            val oggi = adesso.toLocalDate()
            val orari = film.futuri(giorno, adesso)
            setViewVisibility(R.id.dettaglio, View.VISIBLE)
            immagine(
                R.id.dettaglio, m.due { dettaglio(film, orari, giorno, oggi, film.locandina?.let(locandine::get), largo - 24 / u) },
                descrizione(film, orari, nomeGiorno(giorno, oggi)),
            )
            setOnClickPendingIntent(
                R.id.dettaglio,
                PendingIntent.getActivity(
                    c, 3, MainActivity.dati(film, sala, giorno).setClass(c, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).setIdentifier("w$id"),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            val elenco = RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1).setHasStableIds(true)
            tutti.forEachIndexed { n, (g, f) ->
                elenco.addItem(n.toLong(), RemoteViews(c.packageName, R.layout.widget_locandina).apply {
                    val quando = if (g == oggi) null else nomeGiorno(g, oggi)
                    immagine(
                        R.id.locandina, m.due(uguali = g == oggi && f !== film) { tessera(f, f.locandina?.let(locandine::get), (largo - 18 / u) / 5, if (g == oggi) null else siglaBreve(g, oggi), f === film) },
                        listOfNotNull(f.titolo, quando, if (f === film) "selezionato" else null).joinToString(", "),
                    )
                    setOnClickFillInIntent(R.id.locandina, Intent().putExtra("film", f.id))
                })
            }
            setRemoteAdapter(R.id.elenco, elenco.build())
            setPendingIntentTemplate(
                R.id.elenco,
                PendingIntent.getBroadcast(
                    c, 0, Intent(c, WidgetGrande::class.java).setAction(FILM).setIdentifier("w$id").putExtra("widget", id),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                ),
            )
        }

        private fun siglaBreve(g: LocalDate, oggi: LocalDate) = siglaGiorno(g, oggi).let { (nome, numero) ->
            (nome.lowercase().replaceFirstChar { it.uppercase() } + (numero?.let { " $it" } ?: ""))
        }

        // In dp, come in layout/widget_righe.xml e widget_film.xml.
        private const val BORDO = 8
        private const val DENTRO = 6
        private const val LATO = 3 // in layout/widget_pila.xml
    }
}

/** I colori di un widget. [scritta] è l'accento quando deve leggersi sul pannello. */
internal class Colori(
    val pannello: Int, val accento: Int, val suAccento: Int, val scritta: Int, val testo: Int, val tenue: Int, val rosso: Int, val velo: Int, val bordo: Int,
)

/** I colori per la modalità chiara e per quella scura, ricavati dallo sfondo del telefono. */
internal class Tinta(val chiaro: Colori, val scuro: Colori) {
    companion object {
        fun di(c: Context): Tinta {
            val sfondo = runCatching { WallpaperManager.getInstance(c).getWallpaperColors(WallpaperManager.FLAG_SYSTEM) }.getOrNull()
            return da(listOfNotNull(sfondo?.primaryColor, sfondo?.secondaryColor, sfondo?.tertiaryColor).map { it.toArgb() })
        }

        private fun chiaro(pannello: Int, accento: Int, suAccento: Int, scritta: Int) =
            Colori(pannello, accento, suAccento, scritta, 0xFF16140E.toInt(), 0xFF5C584E.toInt(), 0xFFC4231A.toInt(), 0x17000000, 0x66000000)

        private fun scuro(pannello: Int, accento: Int, suAccento: Int) =
            Colori(pannello, accento, suAccento, accento, 0xFFFFFFFF.toInt(), 0xFFCDC9BE.toInt(), 0xFFFF6A5F.toInt(), 0x24FFFFFF, 0x6BFFFFFF)

        /** Il colore più vivo tra quelli dello sfondo; se lo sfondo è grigio l'accento è bianco o nero. */
        fun da(sfondo: List<Int>): Tinta {
            val vivo = sfondo.map { FloatArray(3).also { v -> Color.colorToHSV(it, v) } }.filter { it[1] >= 0.25f && it[2] >= 0.25f }.maxByOrNull { it[1] * it[2] }
                ?: return Tinta(
                    chiaro(0xE0F7F7F7.toInt(), 0xFF141414.toInt(), 0xFFF7F7F7.toInt(), 0xFF141414.toInt()),
                    scuro(0xC2141414.toInt(), 0xFFF2F2F2.toInt(), 0xFF141414.toInt()),
                )
            // Le scritte sull'accento sono scure: blu e viola vanno schiariti finché si leggono.
            var s = vivo[1].coerceAtMost(0.88f)
            var accento = Color.HSVToColor(floatArrayOf(vivo[0], s, 1f))
            while (Color.luminance(accento) < 0.35f && s > 0.1f) { s -= 0.05f; accento = Color.HSVToColor(floatArrayOf(vivo[0], s, 1f)) }
            val suAccento = Color.HSVToColor(floatArrayOf(vivo[0], 0.5f, 0.09f))
            // Sul pannello chiaro l'accento si scurisce finché una scritta piccola si legge.
            val carta = floatArrayOf(vivo[0], 0.05f, 0.98f)
            val luce = Color.luminance(Color.HSVToColor(carta))
            var v = 1f
            var scritta = accento
            while ((luce + 0.05f) / (Color.luminance(scritta) + 0.05f) < 5.5f && v > 0.1f) { v -= 0.03f; scritta = Color.HSVToColor(floatArrayOf(vivo[0], 0.95f, v)) }
            return Tinta(
                chiaro(Color.HSVToColor(0xE0, carta), accento, suAccento, scritta),
                scuro(Color.HSVToColor(0xC2, floatArrayOf(vivo[0], 0.7f, 0.09f)), accento, suAccento),
            )
        }
    }
}

/** Il colore della scheda in chiaro e in scuro: la tinta che si vede di più nella locandina, molto smorzata. */
internal fun tinteDi(locandina: Bitmap?): Pair<Int, Int> {
    val spicchi = FloatArray(24)
    val v = FloatArray(3)
    if (locandina != null) for (y in 0 until 20) for (x in 0 until 14) {
        Color.colorToHSV(locandina.getPixel(x * locandina.width / 14, y * locandina.height / 20), v)
        spicchi[(v[0] / 15).toInt().coerceIn(0, 23)] += v[1] * v[2]
    }
    val forte = spicchi.indices.maxBy { spicchi[it] }
    val s = (spicchi[forte] / 28).coerceAtMost(1f) // una locandina quasi grigia dà una scheda quasi grigia
    val tinta = forte * 15 + 7.5f
    return Color.HSVToColor(floatArrayOf(tinta, 0.13f * s, 0.97f)) to Color.HSVToColor(floatArrayOf(tinta, 0.6f * s, 0.22f))
}

/** Una parte di un disegno, di un colore solo: basta la forma, e il colore lo mette Android secondo la modalità. */
internal class Strato(val disegno: Bitmap, val chiaro: Int, val scuro: Int)

/** Dove vanno la locandina e i testi in una scheda della pila, e i testi divisi per colore. */
internal class Disposizione(val locandina: RectF, val testi: PointF, val strati: List<Strato?>)

/** Lo stesso disegno per la modalità chiara e per quella scura. */
internal class Doppio(val chiaro: Bitmap, val scuro: Bitmap)

/** Disegna i pezzi dei widget: Android non ammette caratteri propri nei widget. Una unità vale [u] dp. */
internal class Matita(c: Context, u: Float, fitto: Float, private val tinta: Tinta) {
    private val punti = (160 * fitto).toInt() // Android vuole densità intere: arrotondata prima, le misure tornano
    private val nitidezza = punti / 160f
    private var tinte = tinta.scuro
    private val k = nitidezza * u
    private val serif = Tipi.di(c).testo
    private val medio: Typeface = c.resources.getFont(R.font.geist_medium)
    private val normale: Typeface = c.resources.getFont(R.font.geist_regular)

    /** Quanto occupano le immagini disegnate finora. */
    var memoria = 0L
        private set

    private fun tela(l: Float, a: Float, tipo: Bitmap.Config = Bitmap.Config.ARGB_8888, disegno: Canvas.() -> Unit): Bitmap {
        val b = Bitmap.createBitmap(ceil(l * k).toInt().coerceAtLeast(1), ceil(a * k).toInt().coerceAtLeast(1), tipo)
        Canvas(b).apply { density = Bitmap.DENSITY_NONE; scale(k, k); disegno() }
        b.density = punti // dopo il disegno: la tela azzera la densità dell'immagine
        memoria += b.byteCount
        return b
    }

    /** [uguali]: nel disegno non c'è niente che cambi tra chiaro e scuro, ne basta uno. */
    fun due(uguali: Boolean = false, disegno: Matita.() -> Bitmap): Doppio {
        val scuro = disegno()
        if (uguali) return Doppio(scuro, scuro)
        tinte = tinta.chiaro
        return try { Doppio(disegno(), scuro) } finally { tinte = tinta.scuro }
    }

    /** L'altezza di un disegno, in unità. */
    fun alta(b: Bitmap) = b.height / k

    private fun pieno(colore: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = colore }
    private fun linea(colore: Int, spessore: Float) = pieno(colore).apply {
        style = Paint.Style.STROKE; strokeWidth = spessore; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }

    private fun penna(corpo: Float, colore: Int, tipo: Typeface = medio) =
        TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = tipo; textSize = corpo; color = colore }

    /** I numeri con le grazie: [alte] è l'altezza delle cifre, uguale qualunque carattere abbia il telefono. */
    private fun cifre(alte: Float, colore: Int): TextPaint = penna(200f, colore, serif).apply {
        val r = Rect()
        getTextBounds("18:40", 0, 5, r)
        val largo = r.width() / r.height().toFloat()
        textSize = 200f * alte / r.height()
        letterSpacing = ((2.68f - largo) * alte / 4 / textSize).coerceIn(-0.08f, 0.04f)
    }

    /* --------------------------------------------------------------- testata -- */

    /** Nel 2x2 il cinema scelto ha il nome, gli altri due l'iniziale: si passa a quello che si vuole con un tocco. */
    fun linguetta(s: Sala, scelta: Boolean, piccolo: Boolean): Bitmap {
        val nome = if (piccolo && !scelta) s.nome.take(1) else if (s == Sala.PORTA) "Porta" else s.nome
        val t = penna(if (piccolo) 13f else 13.5f, if (scelta) tinte.suAccento else tinte.testo)
        val alto = if (piccolo) 26f else 29f
        val l = if (nome.length == 1) alto else t.measureText(nome) + if (piccolo) 20 else 23
        return tela(l + 4, alto + 12) {
            translate(0f, 7.5f)
            drawRoundRect(0f, 0f, l, alto, alto / 2, alto / 2, pieno(if (scelta) tinte.accento else tinte.velo))
            t.textAlign = Paint.Align.CENTER
            drawText(nome, l / 2, alto / 2 + t.textSize * 0.355f, t)
        }
    }

    fun ordine(o: Ordine): Bitmap {
        val t = penna(13.5f, tinte.tenue, normale)
        return tela(t.measureText(o.nome) + 16, 42f) { drawText(o.nome, 8f, 27.3f, t) }
    }

    fun giro(): Bitmap = tela(28f, 42f) {
        val p = linea(tinte.tenue, 1.4f)
        drawArc(RectF(5.6f, 17f, 16.6f, 28f), -35f, 295f, false, p)
        drawPath(Path().apply { moveTo(16.8f, 15.8f); lineTo(16.8f, 19.6f); lineTo(13f, 19.6f) }, p)
    }

    fun nota(s: String): Bitmap {
        val t = penna(12f, tinte.tenue, normale)
        return tela(t.measureText(s) + 6, 26f) { drawText(s, 3f, 17f, t) }
    }

    fun giorno(s: String): Bitmap {
        val t = penna(14f, tinte.scritta)
        return tela(t.measureText(s) + 6, 26f) { drawText(s, 1f, 19f, t) }
    }

    /* --------------------------------------------------------------- pezzi -- */

    private fun Canvas.immagine(b: Bitmap?, r: RectF, raggio: Float) {
        save()
        clipPath(Path().apply { addRoundRect(r, raggio, raggio, Path.Direction.CW) })
        if (b == null) drawRect(r, pieno(0xFF5D5A50.toInt())) else {
            val scala = max(r.width() / b.width, r.height() / b.height)
            val l = min(b.width.toFloat(), r.width() / scala)
            val h = min(b.height.toFloat(), r.height() / scala)
            val x = (b.width - l) / 2
            val y = (b.height - h) / 4 // il soggetto di una locandina di solito è in alto
            drawBitmap(b, Rect(x.toInt(), y.toInt(), (x + l).toInt(), (y + h).toInt()), r, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        }
        restore()
    }

    fun locandina(b: Bitmap?, l: Float, a: Float) = tela(l, a) { immagine(b, RectF(0f, 0f, l, a), 10f) }

    private fun Canvas.stella(x: Float, y: Float, lato: Float) {
        val s = lato / 24
        val p = floatArrayOf(12f, 1.8f, 15f, 9f, 22.8f, 9.6f, 16.8f, 14.6f, 18.7f, 22.2f, 12f, 18f, 5.3f, 22.2f, 7.2f, 14.6f, 1.2f, 9.6f, 9f, 9f)
        drawPath(Path().apply {
            moveTo(x + p[0] * s, y + p[1] * s)
            for (i in 2 until p.size step 2) lineTo(x + p[i] * s, y + p[i + 1] * s)
            close()
        }, pieno(tinte.testo))
    }

    private fun quando(f: Film, oggi: LocalDate, corto: Boolean = false): String? = f.uscita?.let {
        val g = ChronoUnit.DAYS.between(it, oggi)
        if (g < 0) (if (corto) "ante" else "anteprima") else if (g == 0L) "nuovo" else if (g <= 99) "${g}g" else it.year.toString()
    }

    /** Stella, voto e da quanti giorni è in sala, su una riga con la base in [y]. Restituisce dove finisce. */
    private fun Canvas.voto(f: Film, oggi: LocalDate, x: Float, y: Float, corpo: Float, corto: Boolean = false): Float {
        val t = penna(corpo, if (f.voto == null) tinte.tenue else tinte.testo)
        stella(x, y - corpo * 0.8f, corpo * 0.9f)
        val s = f.voto.voto()
        drawText(s, x + corpo * 1.1f, y, t)
        var fine = x + corpo * 1.1f + t.measureText(s)
        quando(f, oggi, corto)?.let {
            val g = penna(corpo - 2, tinte.tenue, normale)
            val l = g.measureText(it) + 8
            drawRoundRect(fine + 6.5f, y - corpo * 0.95f, fine + 6.5f + l, y + corpo * 0.3f, 4.5f, 4.5f, linea(tinte.bordo, 0.9f))
            drawText(it, fine + 10.5f, y - 0.5f, g)
            fine += 6.5f + l
        }
        return fine
    }

    private fun largoVoto(f: Film, oggi: LocalDate, corpo: Float) = corpo * 1.1f + penna(corpo, 0).measureText(f.voto.voto()) +
        (quando(f, oggi)?.let { penna(corpo - 2, 0, normale).measureText(it) + 15 } ?: 0f)

    private fun impagina(s: String, corpo: Float, largo: Float, righe: Int): StaticLayout {
        val t = penna(corpo, tinte.testo)
        return StaticLayout.Builder.obtain(s, 0, s.length, t, max(1, largo.toInt())).setMaxLines(righe).setEllipsize(TextUtils.TruncateAt.END)
            .setIncludePad(false).setLineSpacing(corpo * 1.17f - t.fontMetrics.run { descent - ascent }, 1f).build()
    }

    /* --------------------------------------------------------------- orari -- */

    /** Gli orari incolonnati, misurati prima di disegnarli: [largo] e [alto] sono lo spazio che occupano davvero. */
    internal inner class Orari(private val voci: List<Spettacolo>, val alte: Float, private val colonne: Int) {
        private val ora = cifre(alte, tinte.testo)
        private val nota = penna(max(8.2f, alte * 0.72f), tinte.testo)
        private fun misura(s: Spettacolo) = ora.measureText(s.ora) + (s.etichetta?.let { nota.measureText(it) + 2 } ?: 0f)
        private val larghi = (0 until colonne).map { c -> voci.filterIndexed { i, _ -> i % colonne == c }.maxOfOrNull(::misura) ?: 0f }
        val righe = (voci.size + colonne - 1) / colonne
        val passo = alte * 1.58f
        private val spazio = alte * 0.85f
        val largo = larghi.sum() + spazio * (colonne - 1)
        val alto = righe * passo

        fun disegna(t: Canvas, x: Float, y: Float) = voci.forEachIndexed { i, s ->
            ora.color = tinte.testo // la pila ridisegna gli stessi orari con altri colori
            val cx = x + larghi.take(i % colonne).sum() + spazio * (i % colonne)
            val cy = y + (i / colonne) * passo + alte * 1.27f
            t.drawText(s.ora, cx, cy, ora)
            s.etichetta?.let {
                nota.color = if (it == "VO") tinte.scritta else tinte.rosso
                t.drawText(it, cx + ora.measureText(s.ora) + 2, cy - alte + nota.textSize * 0.71f, nota)
            }
        }
    }

    /** Le cifre più grandi con cui tutti gli orari stanno nello spazio dato: non ne resta mai fuori uno. */
    internal fun orari(voci: List<Spettacolo>, largo: Float, alto: Float, alte: Float): Orari {
        var a = alte
        while (true) {
            val tante = (min(6, voci.size) downTo 1).map { Orari(voci, a, it) }.firstOrNull { it.largo <= largo }
            if (tante != null && tante.alto <= alto || a <= 5f) {
                val scelto = tante ?: Orari(voci, a, 1)
                // A parità di righe le colonne si pareggiano: 3 e 2, non 4 e 1.
                return (1..max(1, voci.size)).map { Orari(voci, a, it) }.firstOrNull { it.righe == scelto.righe && it.largo <= largo } ?: scelto
            }
            a -= 0.5f
        }
    }

    /* --------------------------------------------------------------- film -- */

    /** Una locandina senza angoli tondi, che li mette la vista: così pesa la metà. */
    fun figura(b: Bitmap?, l: Float, a: Float) = tela(l, a, Bitmap.Config.RGB_565) { immagine(b, RectF(0f, 0f, l, a), 0f) }

    fun etichetta(s: String): Bitmap {
        val t = penna(10.5f, tinte.suAccento)
        return tela(t.measureText(s) + 10, 16f) {
            drawRoundRect(0f, 0f, t.measureText(s) + 10, 16f, 8f, 8f, pieno(tinte.accento))
            drawText(s, 5f, 11.7f, t)
        }
    }

    /** Lo stesso disegno una volta per colore, tenendo ogni volta solo le parti di quel colore. */
    private fun strati(l: Float, a: Float, voci: List<Spettacolo>, disegno: Canvas.() -> Unit): List<Strato?> {
        fun solo(testo: Int = 0, tenue: Int = 0, scritta: Int = 0, rosso: Int = 0) =
            Colori(0, 0, 0, scritta, testo, tenue, rosso, 0, if (tenue == 0) 0 else 0x80FFFFFF.toInt())
        fun strato(c: Colori, colore: (Colori) -> Int): Strato {
            tinte = c
            return try { Strato(tela(l, a, Bitmap.Config.ALPHA_8, disegno), colore(tinta.chiaro), colore(tinta.scuro)) } finally { tinte = tinta.scuro }
        }
        val pieno = Color.WHITE
        return listOf(
            strato(solo(testo = pieno)) { it.testo },
            strato(solo(tenue = pieno)) { it.tenue },
            if (voci.any { it.etichetta == "VO" }) strato(solo(scritta = pieno)) { it.scritta } else null,
            if (voci.any { it.etichetta != null && it.etichetta != "VO" }) strato(solo(rosso = pieno)) { it.rosso } else null,
        )
    }

    /**
     * Una scheda della pila, grande [l] x [a]. Lo spazio si divide partendo dagli orari: la locandina prende quello che resta,
     * così anche con tredici spettacoli si leggono tutti.
     */
    fun scheda(f: Film, voci: List<Spettacolo>, oggi: LocalDate, l: Float, a: Float, stretta: Boolean, conto: String): Disposizione {
        val d = if (stretta) 7f else 8f
        if (!stretta) {
            val figura = RectF(d, d, d + min((a - 2 * d) * 0.68f, l * 0.42f), a - d)
            val x = figura.right + 11
            val largo = l - x - 13 // il bordo destro si vede anche quando la scheda è dietro: resta senza scritte
            val t = impagina(f.titolo, 17f, largo, 2)
            val sopra = t.height + 32f
            val o = orari(voci, largo, a - d - 4 - sopra, 16f)
            // Il conto dei film sta in basso a destra, se gli orari lo lasciano libero.
            val c = penna(12f, 0)
            val libero = sopra + o.alto + 15 < a - 2 * d
            return Disposizione(figura, PointF(x, d + 2), strati(largo, if (libero) a - 2 * d - 2 else sopra + o.alto + 2, voci) {
                t(f, largo, 17f, 2).draw(this)
                voto(f, oggi, 0f, t.height + 18f, 14f)
                o.disegna(this, 0f, sopra - 4)
                if (libero) drawText(conto, largo - c.measureText(conto) - 2, a - 2 * d - 6, penna(12f, tinte.tenue))
            })
        }
        val largo = l - 2 * d
        if (a > l * 1.35f) {
            val t = impagina(f.titolo, 15f, largo, 2)
            val sopra = t.height + 26f
            val o = orari(voci, largo, a * 0.42f - 26, 14f)
            // La locandina arriva ai bordi: dietro si vedono spuntare le altre.
            val figura = RectF(0f, 0f, l, (a - d - 6 - sopra - o.alto).coerceAtMost(l * 1.5f))
            return Disposizione(figura, PointF(d, figura.bottom + 8), strati(largo, sopra + o.alto + 2, voci) {
                t(f, largo, 15f, 2).draw(this)
                voto(f, oggi, 0f, t.height + 16f, 13f)
                o.disegna(this, 0f, sopra - 3)
            })
        }
        // 2x2: più orari ci sono, più la locandina si stringe.
        val basso = d - 1
        var alta = 62f
        var o = orari(voci, largo, a - 2 * basso - alta - 2, 12f)
        while (o.alte < 9.4f && alta > 36) { alta -= 4; o = orari(voci, largo, a - 2 * basso - alta - 2, 12f) }
        val figura = RectF(d, d, d + alta * 0.69f, d + alta)
        val x = figura.width() + 8
        val righe = if (alta >= 52) 2 else 1
        val t = impagina(f.titolo, 13f, largo - x, righe)
        val y = max(0f, (alta - t.height - 18) / 2)
        return Disposizione(figura, PointF(d, d), strati(largo, alta + 2 + o.alto, voci) {
            save(); translate(x, y); t(f, largo - x, 13f, righe).draw(this); restore()
            voto(f, oggi, x, y + t.height + 15, 12f, corto = true)
            o.disegna(this, 0f, alta + 2)
        })
    }

    private fun t(f: Film, largo: Float, corpo: Float, righe: Int) = impagina(f.titolo, corpo, largo, righe)

    /** 4x2: titolo e voto sulla prima riga, sotto tutti gli orari. */
    fun testiConOrari(f: Film, l: List<Spettacolo>, oggi: LocalDate, largo: Float): Bitmap {
        val x = 11f
        val v = largoVoto(f, oggi, 13f)
        val t = impagina(f.titolo, 15f, largo - x - v - 10, 1)
        val o = orari(l, largo - x - 2, Float.MAX_VALUE, 13f)
        val alto = max(54f, 20 + o.alto)
        // Largo solo quanto serve: la parte vuota occuperebbe memoria.
        val fine = max(t.getLineWidth(0) + 9 + v, o.largo)
        return tela(min(largo, x + fine + 3), alto) {
            val y = max(0f, (alto - 20 - o.alto) / 2 - 1)
            save(); translate(x, y + 1); t.draw(this); restore()
            voto(f, oggi, x + t.getLineWidth(0) + 9, y + 1 + t.getLineBaseline(0), 13f)
            o.disegna(this, x, y + 19)
        }
    }

    /** 4x4, in alto: il film scelto. Gli orari si adattano allo spazio accanto alla locandina e non lo superano mai. */
    fun dettaglio(f: Film, l: List<Spettacolo>, giorno: LocalDate, oggi: LocalDate, locandina: Bitmap?, largo: Float): Bitmap = tela(largo, DETTAGLIO) {
        immagine(locandina, RectF(0f, 0f, 92f, DETTAGLIO), 14f)
        val x = 105f
        val spazio = largo - x
        val corto = impagina(f.titolo, 17f, spazio, 1)
        // Il titolo va a capo solo se agli orari resta posto per essere grandi.
        val lungo = impagina(f.titolo, 17f, spazio, 2)
        val t = if (lungo.lineCount > 1 && orari(l, spazio, DETTAGLIO - lungo.height - 34, 15f).passo >= 15f * 1.58f) lungo else corto
        save(); translate(x, 1f); t.draw(this); restore()
        val y = t.height + 18f
        val fine = voto(f, oggi, x, y, 14f)
        if (giorno != oggi) drawText(nomeGiorno(giorno, oggi), fine + 9, y, penna(14f, tinte.scritta))
        val alto = DETTAGLIO - y - 9
        val o = orari(l, spazio, alto, 16.5f)
        o.disegna(this, x, y + 9)
    }

    /** 4x4, in basso: una locandina con il voto e, se non è di oggi, il giorno. Quella scelta ha il bordo colorato. */
    fun tessera(f: Film, locandina: Bitmap?, largo: Float, giorno: String?, scelta: Boolean): Bitmap = tela(largo, 78f) {
        val r = RectF(3.5f, 3.5f, largo - 3.5f, 74.5f)
        immagine(locandina, r, 11f)
        val velo = pieno(Color.BLACK)
        velo.shader = LinearGradient(0f, 40f, 0f, 74f, 0, 0xD9080602.toInt(), Shader.TileMode.CLAMP)
        drawRoundRect(r, 11f, 11f, velo)
        drawText(f.voto.voto(), 10f, 68.5f, cifre(10.5f, Color.WHITE))
        if (giorno != null) {
            val t = penna(10.5f, tinte.suAccento)
            drawRoundRect(7f, 7f, 15f + t.measureText(giorno), 22f, 7.5f, 7.5f, pieno(tinte.accento))
            drawText(giorno, 11f, 18.2f, t)
        }
        if (scelta) drawRoundRect(1.2f, 1.2f, largo - 1.2f, 76.8f, 13.2f, 13.2f, linea(tinte.scritta, 2f))
    }

    private companion object {
        const val DETTAGLIO = 131f
    }
}
