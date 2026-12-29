package it.fmarzocchi.cinemaroma

import android.app.ActivityOptions
import android.content.Intent
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Il film toccato nel widget: identificativo, sala e giorno. */
data class Richiesta(val film: String, val sala: Sala, val giorno: LocalDate)

class MainActivity : ComponentActivity() {
    private var richiesta by mutableStateOf<Richiesta?>(null)

    /** Vera finché l'app è legata al widget che l'ha aperta. */
    private var daSciogliere = false

    /** Quale tocco dal widget si sta mostrando: a ogni tocco la scheda riparte da capo, senza tracce di quella di prima. */
    private var volta by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        if (savedInstanceState == null) richiesta = leggi(intent)
        daSciogliere = richiesta != null
        setContent { App(richiesta, volta) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        richiesta = leggi(intent) ?: return
        setIntent(intent)
        volta++
        Snapshot.sendApplyNotifications() // il cambio entra già nel primo fotogramma che si vede
        daSciogliere = true
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && daSciogliere) {
            daSciogliere = false
            sciogli()
        }
    }

    /**
     * Un'app aperta da un widget porta un segno con cui la Home, alla chiusura, la fa rientrare in quel widget;
     * con quelli di Essential Apps poi il multitasking resta bloccato per un paio di secondi. Riaprendo se stessa
     * con un segno nuovo, la scheda si chiude come un'app qualunque. Se la chiave non esiste più non succede niente.
     */
    private fun sciogli() {
        val opzioni = ActivityOptions.makeBasic().toBundle() ?: return
        opzioni.putBinder("android.activity.launchCookie", segno)
        val stessa = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        runCatching { startActivity(stessa, opzioni) }
    }

    companion object {
        private val segno = Binder()

        fun dati(f: Film, sala: Sala, giorno: LocalDate): Intent =
            // I film si distinguono dall'indirizzo: con gli extra Android li crede uguali e apre l'app sull'ultima immagine vista.
            Intent().setData(
                Uri.Builder().scheme("cinemaroma").authority("film").appendPath(f.id)
                    .appendQueryParameter("sala", sala.chiave).appendQueryParameter("giorno", giorno.toString()).build(),
            )

        internal fun leggi(i: Intent?): Richiesta? {
            val link = i?.data?.takeIf { it.scheme == "cinemaroma" && it.host == "film" } ?: return null
            val film = link.lastPathSegment?.takeIf { it.isNotBlank() } ?: return null
            val giorno = runCatching { LocalDate.parse(link.getQueryParameter("giorno")) }.getOrNull() ?: adessoRoma().toLocalDate()
            val sala = link.getQueryParameter("sala")
            return Richiesta(film, Sala.entries.firstOrNull { it.chiave.equals(sala, ignoreCase = true) } ?: Sala.PORTA, giorno)
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun App(richiesta: Richiesta?, volta: Int) {
    val contesto = LocalContext.current
    val ambito = rememberCoroutineScope()
    var programma by remember { mutableStateOf<Programma?>(null) }
    var errore by remember { mutableStateOf(false) }
    var carica by remember { mutableStateOf(false) }
    var letto by remember { mutableStateOf(false) }
    var adesso by remember { mutableStateOf(adessoRoma()) }

    val pagine = rememberPagerState(richiesta?.sala?.ordinal ?: 0) { Sala.entries.size }
    var ordine by rememberSaveable { mutableStateOf(Ordine.SMART) }
    // Cambiano nello stesso istante del tocco: il primo fotogramma mostra già il film giusto.
    var giorno by rememberSaveable(volta) { mutableStateOf(richiesta?.giorno) }
    var aperto by rememberSaveable(volta) { mutableStateOf(richiesta?.film) }
    val griglie: List<LazyGridState> = Sala.entries.map { rememberLazyGridState() }

    fun aggiorna() {
        if (carica) return
        carica = true
        ambito.launch {
            try {
                programma = Archivio.aggiorna(contesto)
                errore = false
                CinemaWidget.disegna(contesto)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                errore = true
            } finally {
                carica = false
            }
        }
    }

    LifecycleResumeEffect(Unit) {
        adesso = adessoRoma()
        ambito.launch {
            // Il widget può aver scaricato film che qui non ci sono ancora.
            if (programma == null || aperto?.let { programma?.film(it) == null } == true) Archivio.locale(contesto)?.let { programma = it }
            letto = true
            if (programma == null || Archivio.eta(contesto) > 30 * 60 * 1000L) aggiorna()
        }
        onPauseOrDispose { }
    }
    // Gli orari passati spariscono anche se l'app resta aperta.
    LaunchedEffect(Unit) { while (true) { delay(60_000); adesso = adessoRoma() } }
    LaunchedEffect(volta) {
        if (volta > 0) richiesta?.let { pagine.scrollToPage(it.sala.ordinal) }
    }

    // La scheda aperta. Il gesto "indietro" la accompagna col dito, poi la chiude o la riporta su.
    val mostrato = aperto?.takeIf { programma?.film(it) != null }
    // Il film toccato nel widget compare senza passaggi: aspetta i dati e prende il posto di quel che c'era.
    val attesa = aperto != null && programma == null && !letto
    val passaggio = remember(volta, attesa) { SeekableTransitionState(mostrato) }
    val iniziale = remember(passaggio) { mostrato }
    LaunchedEffect(passaggio, mostrato) { passaggio.animateTo(mostrato) }
    PredictiveBackHandler(mostrato != null) { gesto ->
        try {
            gesto.collect { passaggio.seekTo(it.progress * 0.4f, targetState = null) }
            aperto = null
        } catch (e: CancellationException) {
            ambito.launch { passaggio.animateTo(mostrato) }
            throw e
        }
    }

    key(passaggio) { SharedTransitionLayout(Modifier.fillMaxSize().background(Color.Black)) {
        if (attesa) return@SharedTransitionLayout
        rememberTransition(passaggio, "pagina").AnimatedContent(
            transitionSpec = { fadeIn(tween(260, 60)) togetherWith fadeOut(tween(200)) },
        ) { id ->
            val p = programma
            val film = id?.let { p?.film(it) }
            // La locandina toccata diventa l'immagine in testa alla scheda, e viceversa.
            val condivisa: @Composable (Sala, String) -> Modifier = { sala, chiave ->
                Modifier.sharedBounds(
                    rememberSharedContentState("${sala.name}/$chiave"), this@AnimatedContent,
                    enter = fadeIn(tween(240)), exit = fadeOut(tween(240)),
                    boundsTransform = { _, _ -> spring(0.86f, 340f) },
                    resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
                    clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(12.dp)),
                )
            }
            if (p != null && film != null) {
                PaginaScheda(p, film, giorno, adesso, condivisa(Sala.entries[pagine.currentPage], film.id), subito = id == iniziale) { aperto = null }
            } else {
                fun daCapo() { ambito.launch { griglie[pagine.currentPage].animateScrollToItem(0) } }
                PaginaElenco(
                    p, pagine, griglie, ordine, giorno, adesso, carica, errore,
                    scegliOrdine = { ordine = ordine.dopo(); daCapo() },
                    scegliGiorno = { giorno = it; daCapo() },
                    aggiorna = ::aggiorna,
                    condivisa = { sala, f -> condivisa(sala, f.id) },
                    apri = { f, _, g -> giorno = g; aperto = f.id },
                )
            }
        }
    } }
}
