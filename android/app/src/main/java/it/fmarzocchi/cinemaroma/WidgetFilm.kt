package it.fmarzocchi.cinemaroma

import android.app.PendingIntent
import android.app.WallpaperManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.appwidget.AppWidgetProviderInfo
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
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.annotation.RequiresApi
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
import java.time.temporal.ChronoUnit
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/** Locandine: il muro del cinema. Le copertine una accanto all'altra, sotto ognuna i suoi orari. */
class WidgetPiccolo : WidgetFilm()
class WidgetAlto : WidgetFilm()
class WidgetMedio : WidgetFilm()

/** Strisce: ogni film è un fotogramma largo, senza pannello dietro. */
class WidgetStriscePiccolo : WidgetFilm()
class WidgetStrisceAlto : WidgetFilm()
class WidgetStrisceMedio : WidgetFilm()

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
        scelte(c).edit().apply { ids.forEach { remove("sala-$it"); remove("ordine-$it"); remove("film-$it"); remove("giorno-$it") } }.apply()
    }

    override fun onReceive(c: Context, i: Intent) {
        val id = i.getIntExtra("widget", 0)
        val scelte = scelte(c).edit()
        when (i.action) {
            SALA -> scelte.putInt("sala-$id", i.getIntExtra("n", 0)).remove("film-$id")
            ORDINE -> scelte.putInt("ordine-$id", ordine(c, id).dopo().ordinal).remove("film-$id")
            GIORNO -> scelte.putString("giorno-$id", "${i.getStringExtra("giorno")}|${adessoRoma().toLocalDate()}")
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
        private const val GIORNO = "it.fmarzocchi.cinemaroma.w.GIORNO"
        private const val AGGIORNA = "it.fmarzocchi.cinemaroma.w.AGGIORNA"
        private const val FILM = "it.fmarzocchi.cinemaroma.w.FILM"
        private val LOCANDINE = listOf(WidgetMedio::class.java, WidgetAlto::class.java, WidgetPiccolo::class.java)
        private val STRISCE = listOf(WidgetStrisceMedio::class.java, WidgetStrisceAlto::class.java, WidgetStriscePiccolo::class.java)
        internal val TIPI = LOCANDINE + STRISCE + listOf(WidgetLargo::class.java, WidgetGrande::class.java)
        private val turno = Mutex()

        // Ogni widget ricorda le sue scelte: se ne possono mettere due con cinema diversi.
        private fun scelte(c: Context) = c.getSharedPreferences("widget", Context.MODE_PRIVATE)
        private fun sala(c: Context, id: Int) = Sala.entries[scelte(c).getInt("sala-$id", 0).coerceIn(0, Sala.entries.lastIndex)]
        private fun ordine(c: Context, id: Int) = Ordine.entries[scelte(c).getInt("ordine-$id", 0).coerceIn(0, Sala.entries.lastIndex)]

        /** Il giorno scelto vale solo per oggi: domani il widget riparte da oggi. */
        private fun giornoScelto(c: Context, id: Int, oggi: LocalDate): LocalDate = runCatching {
            val (giorno, quando) = scelte(c).getString("giorno-$id", null)!!.split('|').map(LocalDate::parse)
            giorno.takeIf { quando == oggi && it >= oggi }
        }.getOrNull() ?: oggi

        suspend fun disegnaTutti(c: Context) {
            val m = AppWidgetManager.getInstance(c)
            for (t in TIPI) for (id in m.getAppWidgetIds(ComponentName(c, t))) disegna(c, id)
            if (Build.VERSION.SDK_INT >= 35) runCatching { anteprime(c, m) }
        }

        /** Nella lista dei widget si vedono i film veri. Android accetta poche anteprime all'ora: basta una volta al giorno. */
        @RequiresApi(35)
        private suspend fun anteprime(c: Context, m: AppWidgetManager) {
            val programma = Archivio.locale(c) ?: return
            val oggi = adessoRoma().toLocalDate().toString()
            for (t in LOCANDINE + STRISCE) {
                val chiave = "anteprima-${t.simpleName}"
                if (scelte(c).getString(chiave, null) == oggi) continue
                val v = turno.withLock { viste(c, t, 0, Bundle.EMPTY, programma) }
                if (!m.setWidgetPreview(ComponentName(c, t), AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN, v)) return
                scelte(c).edit().putString(chiave, oggi).apply()
            }
        }

        private suspend fun disegna(c: Context, id: Int, daCapo: Boolean = false) = turno.withLock {
            val m = AppWidgetManager.getInstance(c)
            val tipo = TIPI.firstOrNull { id in m.getAppWidgetIds(ComponentName(c, it)) } ?: return@withLock
            val programma = Archivio.locale(c)
            val v = viste(c, tipo, id, m.getAppWidgetOptions(id), programma)
            m.updateAppWidget(id, v)
            // Dall'inizio, con i film nuovi che entrano salendo.
            if (daCapo) m.partiallyUpdateAppWidget(id, RemoteViews(c.packageName, pannello(tipo)).apply {
                setScrollPosition(R.id.elenco, 0)
                if (tipo in LOCANDINE || tipo in STRISCE) setDisplayedChild(R.id.cambio, 0)
            })
        }

        private fun pannello(tipo: Class<*>) = when (tipo) {
            in LOCANDINE -> R.layout.widget_locandine
            in STRISCE -> R.layout.widget_strisce
            WidgetGrande::class.java -> R.layout.widget_indice
            else -> R.layout.widget_righe
        }

        internal suspend fun viste(c: Context, tipo: Class<*>, id: Int, o: Bundle, programma: Programma?, adesso: LocalDateTime = adessoRoma(), tinte: Tinta = Tinta.di(c)): RemoteViews {
            if (tipo in LOCANDINE || tipo in STRISCE) return visteNuove(c, tipo, id, o, programma, adesso)
            val larghezza = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 }?.toFloat() ?: 351f
            // Un widget ridimensionato prende la forma che sta meglio nello spazio nuovo.
            val stretto = larghezza < 240
            val modello = if (stretto) 167f else 351f
            // Tutto cresce in proporzione alla larghezza; se il widget è più alto si vedono più film.
            val u = (larghezza / modello).coerceIn(0.7f, 1.5f)
            val largo = larghezza / u
            val sala = sala(c, id)
            val ordine = ordine(c, id)
            val giorni = programma?.perGiorno(sala, ordine, adesso).orEmpty()
            val locandine = coroutineScope {
                giorni.values.flatten().mapNotNull { it.locandina }.distinct().take(40)
                    .map { url -> async { url to withTimeoutOrNull(6_000) { CinemaWidget.locandina(c, url) } } }.awaitAll().toMap()
            }
            val massimo = memoriaMassima(c)
            val schermo = c.resources.displayMetrics
            lateinit var v: RemoteViews
            for (passo in 0..5) {
                val m = Matita(c, u, min(schermo.density, 3f) * (1 - passo * 0.12f), tinte)
                v = RemoteViews(c.packageName, pannello(tipo))
                v.setColorStateList(android.R.id.background, "setBackgroundTintList", ColorStateList.valueOf(tinte.chiaro.pannello), ColorStateList.valueOf(tinte.scuro.pannello))
                v.testata(c, tipo, id, m, largo, sala, ordine, stretto)
                v.vuoto(m, programma, giorni.isEmpty())
                if (tipo == WidgetGrande::class.java) v.indice(c, id, m, largo, u, giorni, sala, locandine, adesso)
                else v.righe(c, id, m, largo, u, giorni, sala, locandine, adesso, oraAggiornamento(programma?.aggiornato))
                if (m.memoria <= massimo) break
            }
            return v
        }

        /** Android rifiuta i widget con immagini oltre 1,5 volte lo schermo: se serve si disegna meno fitto. */
        private fun memoriaMassima(c: Context) = c.resources.displayMetrics.let { (it.widthPixels.toLong() * it.heightPixels * 4 * 1.5 * 0.8).toLong().coerceIn(6_000_000, 18_000_000) }

        /** Locandine e Strisce: un cinema e un giorno alla volta. La forma dipende dallo spazio, non dal widget scelto. */
        private suspend fun visteNuove(c: Context, tipo: Class<*>, id: Int, o: Bundle, programma: Programma?, adesso: LocalDateTime): RemoteViews {
            val piccolo = tipo.simpleName.endsWith("Piccolo")
            val alto = tipo.simpleName.endsWith("Alto")
            val larghezza = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 }?.toFloat() ?: if (piccolo || alto) 167f else 351f
            val altezza = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 }?.toFloat() ?: if (alto) 347f else if (piccolo) 165f else 256f
            val stretto = larghezza < 225
            val u = (larghezza / if (stretto) 167f else if (larghezza < 310) 260f else 351f).coerceIn(0.8f, 1.5f)
            val sala = sala(c, id)
            val oggi = adesso.toLocalDate()
            val giorni = (0L..5L).map { oggi.plusDays(it) }
            val aperti = programma?.giorni(adesso, listOf(sala)).orEmpty().filter { it in giorni }
            // Se quel giorno il cinema non ha (ancora) film, si passa al primo che ne ha.
            val giorno = giornoScelto(c, id, oggi).let { if (it in aperti) it else aperti.firstOrNull() ?: oggi }
            val film = programma?.elenco(sala, giorno, ordine(c, id), adesso).orEmpty().take(40)
            val locandine = coroutineScope {
                film.mapNotNull { it.locandina }.distinct().map { url -> async { url to withTimeoutOrNull(6_000) { grande(c, url) } } }.awaitAll().toMap()
            }
            lateinit var v: RemoteViews
            for (passo in 0..6) {
                val m = Matita(c, u, min(c.resources.displayMetrics.density, 3f) * (1 - passo * 0.11f), Tinta.NEUTRA)
                v = RemoteViews(c.packageName, pannello(tipo))
                v.testa(c, tipo, id, m, larghezza / u, stretto, sala, giorno, giorni, aperti)
                v.vuoto(m, programma, film.isEmpty())
                val voci = film.map { Voce(it, it.futuri(giorno, adesso), it.locandina?.let(locandine::get), descrizione(it, it.futuri(giorno, adesso), nomeGiorno(giorno, oggi)), MainActivity.dati(it, sala, giorno)) }
                val elenco = if (tipo in LOCANDINE) locandine(c, m, larghezza, altezza, u, voci, oggi) else strisce(c, m, larghezza, altezza, u, stretto, voci, oggi)
                v.setRemoteAdapter(R.id.elenco, elenco.build())
                v.setPendingIntentTemplate(R.id.elenco, apri(c, id))
                if (m.memoria <= memoriaMassima(c)) break
            }
            return v
        }

        private class Voce(val film: Film, val orari: List<Spettacolo>, val locandina: Bitmap?, val descrizione: String, val apri: Intent)

        /** In alto: il cinema (un tocco passa al prossimo) e i giorni, tutti se c'è posto, altrimenti uno solo che cambia a ogni tocco. */
        private fun RemoteViews.testa(
            c: Context, tipo: Class<*>, id: Int, m: Matita, largo: Float, stretto: Boolean, sala: Sala, giorno: LocalDate, giorni: List<LocalDate>, aperti: List<LocalDate>,
        ) {
            val oggi = giorni.first()
            fun vaiA(g: LocalDate) = PendingIntent.getBroadcast(
                c, 0, Intent(c, tipo).setAction(GIORNO).setData(Uri.parse("cinema:$id/$g")).putExtra("widget", id).putExtra("giorno", g.toString()),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val dopo = Sala.entries[(sala.ordinal + 1) % Sala.entries.size]
            val caselle = listOf(R.id.giorno0, R.id.giorno1, R.id.giorno2, R.id.giorno3, R.id.giorno4, R.id.giorno5)
            val margine = 6 / m.unita + 2 // a destra, in layout/widget_testa.xml, più gli arrotondamenti
            val spazio: Float
            if (stretto) {
                val b = m.due { giornoSolo(siglaBreve(giorno, oggi)) }
                spazio = largo - m.larga(b.scuro) - margine
                immagine(R.id.giorno, b, "Giorno: ${nomeGiorno(giorno, oggi)}. Tocca per cambiare")
                if (aperti.isNotEmpty()) setOnClickPendingIntent(R.id.giorno, vaiA(aperti[(aperti.indexOf(giorno) + 1) % aperti.size]))
            } else {
                setViewVisibility(R.id.giorno, View.GONE)
                val passo = ((largo - margine - 128) / 6).coerceIn(25f, 34f)
                spazio = largo - margine - passo * 6
                caselle.forEachIndexed { n, vista ->
                    val g = giorni[n]
                    setViewVisibility(vista, View.VISIBLE)
                    val aperto = g in aperti
                    immagine(vista, m.due { casella(g, passo, g == giorno, aperto) }, nomeGiorno(g, oggi) + if (g == giorno) ", selezionato" else if (aperto) "" else ", nessun film")
                    if (aperto) setOnClickPendingIntent(vista, vaiA(g))
                }
            }
            immagine(R.id.cinema, m.due { cinema(sala, spazio) }, "${sala.nome}. Tocca per passare a ${dopo.nome}")
            setOnClickPendingIntent(R.id.cinema, tocco(c, tipo, id, SALA, dopo.ordinal))
        }

        private fun RemoteViews.alPosto(vista: Int, x: Float, y: Float) {
            setViewLayoutMargin(vista, RemoteViews.MARGIN_START, x, TypedValue.COMPLEX_UNIT_DIP)
            setViewLayoutMargin(vista, RemoteViews.MARGIN_TOP, y, TypedValue.COMPLEX_UNIT_DIP)
        }

        /** I testi arrivano divisi per colore: il colore lo mette Android secondo la modalità. */
        private fun RemoteViews.strati(viste: List<Int>, strati: List<Strato?>) = viste.zip(strati).forEach { (vista, strato) ->
            setViewVisibility(vista, if (strato == null) View.GONE else View.VISIBLE)
            if (strato != null) {
                setImageViewBitmap(vista, strato.disegno)
                setColorStateList(vista, "setImageTintList", ColorStateList.valueOf(strato.chiaro), ColorStateList.valueOf(strato.scuro))
            }
        }

        private class Cella(val radice: Int, val locandina: Int, val strati: List<Int>)
        private val CELLE = listOf(
            Cella(R.id.cella0, R.id.locandina0, listOf(R.id.testi0, R.id.tenui0, R.id.accento0, R.id.rosso0)),
            Cella(R.id.cella1, R.id.locandina1, listOf(R.id.testi1, R.id.tenui1, R.id.accento1, R.id.rosso1)),
            Cella(R.id.cella2, R.id.locandina2, listOf(R.id.testi2, R.id.tenui2, R.id.accento2, R.id.rosso2)),
        )

        /** Righe di copertine. Non è una GridView perché quella accavalla le celle di altezza diversa. */
        private fun locandine(c: Context, m: Matita, larghezza: Float, altezza: Float, u: Float, voci: List<Voce>, oggi: LocalDate): RemoteViews.RemoteCollectionItems.Builder {
            val elenco = RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1).setHasStableIds(true)
            if (voci.isEmpty()) return elenco
            val colonne = min(if (larghezza < 310) 2 else 3, voci.size)
            val l = (larghezza - 2 * MURO - (colonne - 1) * FUGA) / colonne / u
            val orari = voci.map { m.orariSotto(it.orari, l - 2, if (l < 90) 11f else 12f) }
            // La copertina è alta quanto si può, lasciando visibili gli orari della prima riga.
            val sotto = orari.take(colonne).maxOf { it.alto }
            val libera = (altezza - 6) / u - 42 - sotto - 10
            val a = libera.coerceIn(if (colonne == 1) 60f else if (sotto > 50) l * 0.8f else l * 0.95f, l * 1.5f)
            voci.indices.chunked(colonne).forEachIndexed { n, riga ->
                elenco.addItem(n.toLong(), RemoteViews(c.packageName, R.layout.widget_muro).apply {
                    CELLE.forEachIndexed { i, cella ->
                        val quale = riga.getOrNull(i)
                        setViewVisibility(cella.radice, if (quale != null) View.VISIBLE else if (i < colonne) View.INVISIBLE else View.GONE)
                        if (quale == null) return@forEachIndexed
                        val voce = voci[quale]
                        immagine(cella.locandina, m.copertina(voce.film, voce.locandina, l, a, oggi))
                        val s = m.soloOrari(orari[quale], voce.orari)
                        strati(cella.strati, s)
                        cella.strati.forEach { setViewLayoutMargin(it, RemoteViews.MARGIN_TOP, (a + 3) * u, TypedValue.COMPLEX_UNIT_DIP) }
                        setContentDescription(cella.radice, voce.descrizione)
                        setOnClickFillInIntent(cella.radice, voce.apri)
                    }
                })
            }
            return elenco
        }

        /** Un fotogramma per film: largo, con i testi a sinistra; stretto, con i testi sotto. */
        private fun strisce(c: Context, m: Matita, larghezza: Float, altezza: Float, u: Float, stretto: Boolean, voci: List<Voce>, oggi: LocalDate): RemoteViews.RemoteCollectionItems.Builder {
            val elenco = RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(1).setHasStableIds(true)
            val l = larghezza / u
            val spazio = altezza / u - 45 / u
            val velo = m.velo(stretto)
            voci.forEachIndexed { n, voce ->
                val foto = voce.locandina != null // senza, i testi prendono tutta la striscia
                val t = if (stretto) m.testiStriscia(voce.film, voce.orari, oggi, l - 26, 14f, 17f * 0.66f) else m.testiStriscia(voce.film, voce.orari, oggi, if (foto) l * 0.58f - 15 else l - 30, 17f, 13f)
                val figura: RectF
                val alta: Float
                val y: Float
                if (stretto) {
                    // Nel 2x2 la striscia sta tutta nel widget e lascia spuntare quella dopo.
                    val f = if (spazio < 180) (spazio - 9 - 10 - t.alto + 8).coerceIn(40f, 84f) else if (voci.size == 1) 150f else 92f
                    figura = RectF(0f, 0f, l, f)
                    y = if (foto) f - 6 else 13f
                    alta = y + t.alto + 9
                } else {
                    alta = max(101f, t.alto + 22)
                    y = (alta - t.alto) / 2
                    figura = RectF(l * 0.44f, 0f, l, alta)
                }
                elenco.addItem(n.toLong(), RemoteViews(c.packageName, R.layout.widget_striscia).apply {
                    setViewLayoutHeight(R.id.scheda, alta * u, TypedValue.COMPLEX_UNIT_DIP)
                    setViewVisibility(R.id.locandina, if (foto) View.VISIBLE else View.GONE)
                    setViewVisibility(R.id.velo, if (foto) View.VISIBLE else View.GONE)
                    if (foto) immagine(R.id.locandina, m.figura(voce.locandina, figura.width(), figura.height()))
                    alPosto(R.id.locandina, figura.left * u, 0f)
                    setImageViewBitmap(R.id.velo, velo)
                    setColorStateList(R.id.velo, "setImageTintList", ColorStateList.valueOf(Tinta.NEUTRA.chiaro.pannello), ColorStateList.valueOf(Tinta.NEUTRA.scuro.pannello))
                    setViewLayoutHeight(R.id.velo, (figura.height() + 1) * u, TypedValue.COMPLEX_UNIT_DIP)
                    val viste = listOf(R.id.testi, R.id.tenui, R.id.accento, R.id.rosso)
                    strati(viste, t.strati)
                    viste.forEach { alPosto(it, (if (stretto) 13f else 15f) * u, y * u) }
                    setContentDescription(R.id.scheda, voce.descrizione)
                    setOnClickFillInIntent(R.id.scheda, voce.apri)
                })
            }
            return elenco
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

        private fun RemoteViews.testata(c: Context, tipo: Class<*>, id: Int, m: Matita, largo: Float, sala: Sala, ordine: Ordine, piccolo: Boolean) {
            val misura = if (piccolo) 13f to 20f else m.misuraLinguette(largo - 12 - 2 - m.larga(m.due { ordine(ordine) }.scuro) - 28)
            listOf(R.id.tasto0, R.id.tasto1, R.id.tasto2, R.id.tasto3).forEachIndexed { n, vista ->
                val s = Sala.entries[n]
                immagine(vista, m.due { linguetta(s, s == sala, piccolo, misura) }, if (s == sala) "${s.nome}, selezionato" else s.nome)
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
        private const val MURO = 9 // in layout/widget_muro.xml
        private const val FUGA = 8
    }
}

/** I colori di un widget. [scritta] è l'accento quando deve leggersi sul pannello. */
internal class Colori(
    val pannello: Int, val accento: Int, val suAccento: Int, val scritta: Int, val testo: Int, val tenue: Int, val rosso: Int, val velo: Int, val bordo: Int,
)

/** I colori per la modalità chiara e per quella scura, ricavati dallo sfondo del telefono. */
internal class Tinta(val chiaro: Colori, val scuro: Colori) {
    companion object {
        /** Per Locandine e Strisce: bianco, nero e un rosso, uguali con qualunque sfondo. */
        val NEUTRA = Tinta(
            Colori(0xFFF7F7F5.toInt(), 0, 0, 0xFF5D5D5A.toInt(), 0xFF141414.toInt(), 0xFF5D5D5A.toInt(), 0xFFC8161E.toInt(), 0, 0),
            Colori(0xFF101010.toInt(), 0, 0, 0xFFB9B9B6.toInt(), 0xFFFFFFFF.toInt(), 0xFFB9B9B6.toInt(), 0xFFFF5B50.toInt(), 0, 0),
        )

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

/** Una parte di un disegno, di un colore solo: basta la forma, e il colore lo mette Android secondo la modalità. */
internal class Strato(val disegno: Bitmap, val chiaro: Int, val scuro: Int)

/** I testi di una striscia, divisi per colore, e quanto sono alti. */
internal class Testi(val alto: Float, val strati: List<Strato?>)

/** Lo stesso disegno per la modalità chiara e per quella scura. */
internal class Doppio(val chiaro: Bitmap, val scuro: Bitmap)

/** Disegna i pezzi dei widget: Android non ammette caratteri propri nei widget. Una unità vale [unita] dp. */
internal class Matita(c: Context, val unita: Float, fitto: Float, private val tinta: Tinta) {
    private val punti = (160 * fitto).toInt() // Android vuole densità intere: arrotondata prima, le misure tornano
    private val nitidezza = punti / 160f
    private var tinte = tinta.scuro
    private val k = nitidezza * unita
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
    fun larga(b: Bitmap) = b.width / k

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

    private fun breve(s: Sala) = if (s == Sala.PORTA) "Porta" else s.nome

    /** Il corpo e il margine più grandi con cui i nomi di tutti i cinema stanno su una riga. */
    fun misuraLinguette(largo: Float): Pair<Float, Float> {
        val prove = listOf(13.5f to 23f, 13f to 19f, 13f to 16f, 12.5f to 14f, 12f to 12f, 11.5f to 11f, 11f to 9f)
        return prove.firstOrNull { (corpo, margine) -> Sala.entries.sumOf { (penna(corpo, 0).measureText(breve(it)) + margine + 4.5f).toDouble() } <= largo } ?: prove.last()
    }

    /** Nel 2x2 il cinema scelto ha il nome, gli altri l'iniziale: si passa a quello che si vuole con un tocco. */
    fun linguetta(s: Sala, scelta: Boolean, piccolo: Boolean, misura: Pair<Float, Float>): Bitmap {
        val nome = if (piccolo && !scelta) s.nome.take(1) else breve(s)
        val t = penna(misura.first, if (scelta) tinte.suAccento else tinte.testo)
        val alto = if (piccolo) 26f else 29f
        val l = if (nome.length == 1) alto else t.measureText(nome) + misura.second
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

    /**
     * Gli orari, misurati prima di disegnarli: [largo] e [alto] sono lo spazio che occupano davvero.
     * Di solito stanno in colonna; con [aCapo] si seguono come parole, e in poco spazio ne entrano di più.
     */
    internal inner class Orari(private val voci: List<Spettacolo>, val alte: Float, colonne: Int, fitti: Boolean = false, aCapo: Float? = null) {
        private val ora = cifre(alte, tinte.testo)
        private val nota = penna(max(if (fitti) 7.6f else 8.2f, alte * 0.72f), tinte.testo)
        val passo = alte * 1.58f
        private val posti: List<Pair<Float, Int>> // la x e la riga di ogni orario
        val righe: Int
        val largo: Float

        init {
            val spazio = alte * if (fitti) 0.75f else 0.85f
            val misure = voci.map { s -> ora.measureText(s.ora) + (s.etichetta?.let { nota.measureText(it) + 2 } ?: 0f) }
            if (aCapo == null) {
                val larghi = (0 until colonne).map { c -> misure.filterIndexed { i, _ -> i % colonne == c }.maxOrNull() ?: 0f }
                posti = voci.indices.map { (larghi.take(it % colonne).sum() + spazio * (it % colonne)) to it / colonne }
                largo = larghi.sum() + spazio * (colonne - 1)
            } else {
                var x = 0f
                var y = 0
                posti = misure.map { m ->
                    if (x > 0 && x + m > aCapo) { x = 0f; y++ }
                    (x to y).also { x += m + spazio }
                }
                largo = posti.zip(misure) { (x, _), m -> x + m }.maxOrNull() ?: 0f
            }
            righe = (posti.lastOrNull()?.second ?: -1) + 1
        }

        val alto = righe * passo

        fun disegna(t: Canvas, x: Float, y: Float) = voci.forEachIndexed { i, s ->
            ora.color = tinte.testo // gli stessi orari si ridisegnano una volta per colore
            val cx = x + posti[i].first
            val cy = y + posti[i].second * passo + alte * 1.27f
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
    fun figura(b: Bitmap?, l: Float, a: Float) = tela(l, a, Bitmap.Config.RGB_565) { immagine(b, RectF(0f, 0f, l + 1, a + 1), 0f) } // un punto in più: niente filo nero sul bordo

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

    /* --------------------------------------------------------------- Locandine e Strisce -- */

    /** Il corpo più grande, tra [corpo] e [minimo], con cui la scritta sta nello spazio dato. */
    private fun entra(s: String, corpo: Float, minimo: Float, largo: Float, colore: Int): TextPaint {
        var q = corpo
        while (q > minimo && penna(q, colore).measureText(s) > largo) q -= 0.5f
        return penna(q, colore)
    }

    /** Il nome del cinema: intero se ci sta, altrimenti corto; le due freccette dicono che si può cambiare. */
    fun cinema(s: Sala, largo: Float): Bitmap {
        val spazio = largo - 14 - 14 - 4
        val nome = if (entra(s.nome, 16f, 14f, spazio, 0).measureText(s.nome) <= spazio) s.nome else s.nome.substringBefore(' ')
        val t = entra(nome, 16f, 11f, spazio, tinte.testo)
        val testo = TextUtils.ellipsize(nome, t, spazio, TextUtils.TruncateAt.END).toString()
        val fine = 14 + t.measureText(testo)
        return tela(min(largo, fine + 18), 42f) {
            drawText(testo, 14f, 26.6f, t)
            val p = linea(tinte.tenue, 1.3f)
            for ((y, verso) in listOf(19.3f to -1, 22.9f to 1))
                drawPath(Path().apply { moveTo(fine + 6, y); lineTo(fine + 8.8f, y + 2.8f * verso); lineTo(fine + 11.6f, y) }, p)
        }
    }

    fun giornoSolo(s: String): Bitmap {
        val t = penna(14.5f, tinte.rosso)
        return tela(t.measureText(s) + 20, 42f) { drawText(s, 7f, 26.4f, t) }
    }

    /** Un giorno della fila: l'iniziale e il numero. Quello scelto è pieno, quelli senza film quasi spariscono. */
    fun casella(g: LocalDate, largo: Float, scelto: Boolean, aperto: Boolean): Bitmap = tela(largo, 42f) {
        val colore = if (scelto) tinte.testo else tinte.tenue
        val forza = if (aperto) 255 else 90
        val lettera = penna(9f, if (scelto) tinte.rosso else colore).apply { textAlign = Paint.Align.CENTER; alpha = forza }
        val numero = cifre(12.5f, colore).apply { textAlign = Paint.Align.CENTER; alpha = forza }
        drawText("LMMGVSD"[g.dayOfWeek.value - 1].toString(), largo / 2, 14.6f, lettera)
        drawText(g.dayOfMonth.toString(), largo / 2, 31f, numero)
    }

    private fun eta(f: Film, oggi: LocalDate): String? = f.uscita?.let {
        val g = ChronoUnit.DAYS.between(it, oggi)
        if (g < 0) "Anteprima" else if (g == 0L) "Esce oggi" else if (g == 1L) "1 giorno" else if (g <= 99) "$g giorni" else it.year.toString()
    }

    /**
     * Gli orari nei widget nuovi. Fino a tre righe si stringono un po' per occuparne meno; se sono di più restano piccoli
     * e fitti, e quando le colonne sprecano spazio vanno a capo come parole. Mai sotto il leggibile: è l'elenco a scorrere.
     */
    fun orariSotto(voci: List<Spettacolo>, largo: Float, alte: Float): Orari {
        fun colonne(a: Float) = (min(6, voci.size) downTo 1).map { Orari(voci, a, it, true) }.firstOrNull { it.largo <= largo }
        val prove = generateSequence(alte) { it - 0.5f }.takeWhile { it >= 9f }.mapNotNull(::colonne).toList()
        val poche = prove.firstOrNull { it.righe == 1 && it.alte >= alte - 1 } ?: prove.firstOrNull { it.righe <= 2 && it.alte >= alte - 1.5f } ?: prove.firstOrNull { it.righe <= 3 }
        val o = poche ?: run {
            val fitte = listOf(10f, 9.5f, 9f)
            val incolonnati = fitte.mapNotNull(::colonne).minByOrNull { it.righe }
            val seguiti = fitte.map { Orari(voci, it, 1, true, largo) }.minBy { it.righe }
            if (incolonnati == null || seguiti.righe <= incolonnati.righe * 0.8f) return seguiti
            incolonnati
        }
        // A parità di righe le colonne si pareggiano: 3 e 2, non 4 e 1.
        return (1..voci.size).map { Orari(voci, o.alte, it, true) }.firstOrNull { it.righe == o.righe && it.largo <= largo } ?: o
    }

    fun soloOrari(o: Orari, voci: List<Spettacolo>) = strati(o.largo + 1.5f, o.alto + 2, voci) { o.disegna(this, 1f, 0f) }

    /** La copertina con il voto, in alto perché in basso di solito c'è il titolo. Senza immagine ci sta scritto il titolo: è l'unico modo per riconoscere il film. */
    fun copertina(f: Film, b: Bitmap?, l: Float, a: Float, oggi: LocalDate) = tela(l, a, Bitmap.Config.RGB_565) {
        val prima = tinte
        tinte = Tinta.NEUTRA.scuro // sulla copertina i colori sono gli stessi in chiaro e in scuro
        if (b != null) immagine(b, RectF(0f, 0f, l + 1, a + 1), 0f) else {
            drawColor(0xFF2B2B2B.toInt())
            val t = titolo(f.titolo, if (l < 90) 14f else 16f, 8.5f, l - 14, ((a - 32) / 11).toInt().coerceIn(1, 5), a - 32)
            save(); translate(8f, 28f); t.draw(this); restore()
        }
        val t = penna(11.5f, Color.WHITE)
        val voto = f.voto.voto()
        val quanto = quando(f, oggi, corto = l < 90)
        val g = penna(10.5f, 0xFFD5D5D2.toInt(), normale)
        val base = 5 + 10.5f + t.measureText(voto) + 6
        val conEta = quanto != null && 10 + base + 5 + g.measureText(quanto) <= l
        val largo = base + if (conEta) 5 + g.measureText(quanto) else 0f
        drawRoundRect(5f, 5f, 5 + largo, 22.5f, 8.75f, 8.75f, pieno(0xC2000000.toInt()))
        stella(10f, 8.9f, 9.6f)
        drawText(voto, 21f, 17.7f, t)
        if (conEta) drawText(quanto!!, base + 4, 17.6f, g)
        tinte = prima
    }

    /** Un titolo lungo prima va a capo, poi si stringe, e solo alla fine si taglia. */
    private fun titolo(s: String, corpo: Float, minimo: Float, largo: Float, righe: Int, alto: Float = Float.MAX_VALUE): StaticLayout {
        var q = corpo
        while (true) {
            val t = impagina(s, q, largo, righe)
            // Una parola più larga dello spazio verrebbe spezzata: anche allora si stringe.
            val intera = s.split(' ').all { penna(q, 0).measureText(it) <= largo }
            if (q <= minimo || intera && t.getEllipsisCount(t.lineCount - 1) == 0 && t.height <= alto) return t
            q -= 0.5f
        }
    }

    fun testiStriscia(f: Film, voci: List<Spettacolo>, oggi: LocalDate, largo: Float, corpo: Float, alte: Float): Testi {
        val righe = if (corpo > 15) 3 else 2
        val alto = titolo(f.titolo, corpo, corpo * 0.8f, largo, righe).height.toFloat()
        val o = orariSotto(voci, largo, alte)
        val totale = alto + 22 + o.alto
        val corpoVoto = if (corpo > 15) 13f else 12.5f
        return Testi(totale, strati(largo + 2, totale + 2, voci) {
            titolo(f.titolo, corpo, corpo * 0.8f, largo, righe).draw(this)
            val y = alto + 14.5f
            val t = penna(corpoVoto, tinte.testo)
            stella(0f, y - corpoVoto * 0.8f, corpoVoto * 0.9f)
            drawText(f.voto.voto(), corpoVoto * 1.1f, y, t)
            eta(f, oggi)?.let { drawText(it, corpoVoto * 1.1f + t.measureText(f.voto.voto()) + 9, y, penna(corpoVoto, tinte.tenue, normale)) }
            o.disegna(this, 0f, alto + 21)
        })
    }

    /** La sfumatura che porta la locandina nel colore della striscia: solo la forma, il colore lo mette Android. */
    fun velo(inGiu: Boolean): Bitmap = Bitmap.createBitmap(if (inGiu) 1 else 128, if (inGiu) 128 else 1, Bitmap.Config.ARGB_8888).apply {
        for (i in 0 until 128) {
            val x = (i + 0.5f) / 128
            val q = ((if (inGiu) x - 0.42f else 0.86f - x) / if (inGiu) 0.5f else 0.36f).coerceIn(0f, 1f)
            setPixel(if (inGiu) 0 else i, if (inGiu) i else 0, Color.argb((255 * q * q * (3 - 2 * q)).toInt(), 255, 255, 255))
        }
        memoria += byteCount
    }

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
