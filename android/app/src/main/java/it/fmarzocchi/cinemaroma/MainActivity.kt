package it.fmarzocchi.cinemaroma

import android.content.Intent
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0))
        if (savedInstanceState == null) richiesta = leggi(intent)
        setContent { App(richiesta) { richiesta = null } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        richiesta = leggi(intent)
    }

    companion object {
        fun dati(f: Film, sala: Sala, giorno: LocalDate): Intent =
            Intent().putExtra("film", f.id).putExtra("sala", sala.ordinal).putExtra("giorno", giorno.toString())

        internal fun leggi(i: Intent?): Richiesta? {
            val link = i?.data?.takeIf { it.scheme == "cinemaroma" && it.host == "film" }
            if (link != null) {
                val film = link.lastPathSegment?.takeIf { it.isNotBlank() } ?: return null
                val giorno = runCatching { LocalDate.parse(link.getQueryParameter("giorno")) }.getOrNull() ?: adessoRoma().toLocalDate()
                val sala = link.getQueryParameter("sala")
                return Richiesta(film, Sala.entries.firstOrNull { it.name.equals(sala, ignoreCase = true) } ?: Sala.PORTA, giorno)
            }
            val film = i?.getStringExtra("film") ?: return null
            val giorno = runCatching { LocalDate.parse(i.getStringExtra("giorno")) }.getOrNull() ?: return null
            return Richiesta(film, Sala.entries.getOrNull(i.getIntExtra("sala", 0)) ?: Sala.PORTA, giorno)
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun App(richiesta: Richiesta?, consumata: () -> Unit) {
    val contesto = LocalContext.current
    val ambito = rememberCoroutineScope()
    var programma by remember { mutableStateOf<Programma?>(null) }
    var errore by remember { mutableStateOf(false) }
    var carica by remember { mutableStateOf(false) }
    var adesso by remember { mutableStateOf(adessoRoma()) }

    val pagine = rememberPagerState { Sala.entries.size }
    var ordine by rememberSaveable { mutableStateOf(Ordine.SMART) }
    var giorno by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    var aperto by rememberSaveable { mutableStateOf<String?>(null) }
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
            if (programma == null) programma = Archivio.locale(contesto)
            if (programma == null || Archivio.eta(contesto) > 30 * 60 * 1000L) aggiorna()
        }
        onPauseOrDispose { }
    }
    // Gli orari passati spariscono anche se l'app resta aperta.
    LaunchedEffect(Unit) { while (true) { delay(60_000); adesso = adessoRoma() } }
    LaunchedEffect(richiesta) {
        richiesta?.let { pagine.scrollToPage(it.sala.ordinal); giorno = it.giorno; aperto = it.film; consumata() }
    }

    // La scheda aperta. Il gesto "indietro" la accompagna col dito, poi la chiude o la riporta su.
    val mostrato = aperto?.takeIf { programma?.film(it) != null }
    val passaggio = remember { SeekableTransitionState(mostrato) }
    LaunchedEffect(mostrato) { passaggio.animateTo(mostrato) }
    PredictiveBackHandler(mostrato != null) { gesto ->
        try {
            gesto.collect { passaggio.seekTo(it.progress * 0.4f, targetState = null) }
            aperto = null
        } catch (e: CancellationException) {
            ambito.launch { passaggio.animateTo(mostrato) }
            throw e
        }
    }

    SharedTransitionLayout(Modifier.fillMaxSize().background(Color.Black)) {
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
                PaginaScheda(p, film, giorno, adesso, condivisa(Sala.entries[pagine.currentPage], film.id)) { aperto = null }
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
    }
}
