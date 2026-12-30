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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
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

/**
 * Una pagina sopra l'elenco: un film, una serie o una persona, con [nome] e [foto] già noti. [livello] è quante
 * ce ne sono sotto; [origine] è l'immagine toccata, che si trasforma in quella in testa alla pagina.
 */
private data class Pagina(val livello: Int, val id: String, val nome: String?, val foto: String?, val origine: String?) {
    val chiave get() = "$livello/$id"
}

// Nella pila salvata ogni pagina è un testo su quattro righe; per i film toccati nell'elenco basta la prima.
private const val PERSONA = "persona:"
private fun riga(id: String, nome: String, foto: String?, origine: String) = listOf(id, nome.replace('\n', ' '), foto.orEmpty(), origine).joinToString("\n")
private fun pagina(livello: Int, testo: String): Pagina =
    testo.split('\n').let { r -> Pagina(livello, r[0], r.getOrNull(1), r.getOrNull(2)?.ifEmpty { null }, r.getOrNull(3)) }

/** Le pagine che non dipendono dalla programmazione: le persone, e i film e le serie che hanno un numero su TMDB. */
private val LIBERE = Regex("(persona:|tmdb-|tv-)\\d+")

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
    // Le pagine aperte una sopra l'altra: da un film a una persona, a un altro suo film, e così via.
    var pila by rememberSaveable(volta) { mutableStateOf(ArrayList(listOfNotNull(richiesta?.film))) }
    val aperto = pila.lastOrNull()
    fun apri(testo: String) { pila = ArrayList(pila + testo) }
    fun indietro() { pila = ArrayList(pila.dropLast(1)) }
    val ricordi = rememberSaveableStateHolder()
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
            if (programma == null || aperto?.let { !it.startsWith(PERSONA) && programma?.film(it.substringBefore('\n')) == null } == true) Archivio.locale(contesto)?.let { programma = it }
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
    fun pagina(livello: Int) = pila.getOrNull(livello)?.let { pagina(livello, it) }?.takeIf { programma?.film(it.id) != null || programma != null && LIBERE.matches(it.id) }
    val mostrato = pagina(pila.lastIndex)
    val sotto = pagina(pila.lastIndex - 1)
    // Il film toccato nel widget compare senza passaggi: aspetta i dati e prende il posto di quel che c'era.
    val attesa = aperto != null && programma == null && !letto
    val passaggio = remember(volta, attesa) { SeekableTransitionState(mostrato) }
    val iniziale = remember(passaggio) { mostrato }
    LaunchedEffect(passaggio, mostrato) { passaggio.animateTo(mostrato) }
    PredictiveBackHandler(mostrato != null) { gesto ->
        try {
            gesto.collect { passaggio.seekTo(it.progress * 0.4f, targetState = sotto) }
            indietro()
        } catch (e: CancellationException) {
            ambito.launch { passaggio.animateTo(mostrato) }
            throw e
        }
    }

    key(volta, attesa) { SharedTransitionLayout(Modifier.fillMaxSize().background(Color.Black)) {
        if (attesa) return@SharedTransitionLayout
        rememberTransition(passaggio, "pagina").AnimatedContent(
            transitionSpec = { fadeIn(tween(260, 60)) togetherWith fadeOut(tween(200)) },
        ) { aperta ->
            val p = programma
            val film = aperta?.let { p?.film(it.id) }
            // La locandina toccata diventa l'immagine in testa alla scheda, e viceversa.
            val condivisa: @Composable (String) -> Modifier = { chiave ->
                Modifier.sharedBounds(
                    rememberSharedContentState(chiave), this@AnimatedContent,
                    enter = fadeIn(tween(240)), exit = fadeOut(tween(240)),
                    boundsTransform = { _, _ -> spring(0.86f, 340f) },
                    resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
                    clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(12.dp)),
                )
            }
            if (p != null && aperta != null) ricordi.SaveableStateProvider(aperta.chiave) {
                // Chiusa la pagina, si dimentica dov'era arrivato lo scorrimento.
                DisposableEffect(Unit) { onDispose { if (pila.size <= aperta.livello) ricordi.removeState(aperta.chiave) } }
                val volto: @Composable (String) -> Modifier = { condivisa("${aperta.livello}/$it") }
                val apriPersona = { x: Persona -> apri(riga(PERSONA + x.id, x.nome, x.foto, "${aperta.livello}/${x.id}")) }
                val testa = condivisa(aperta.origine ?: "${Sala.entries[pagine.currentPage].name}/${aperta.id}")
                when {
                    film != null -> PaginaScheda(p, film, giorno, adesso, testa, aperta == iniziale, volto, apriPersona, chiudi = ::indietro)
                    aperta.id.startsWith(PERSONA) -> PaginaPersona(
                        aperta.id.removePrefix(PERSONA), aperta.nome.orEmpty(), aperta.foto, p, adesso.toLocalDate(), testa, copertina = volto,
                        apriOpera = { o, dove -> apri(riga(o.id, o.titolo, o.locandina, "${aperta.livello}/$dove/${o.id}")) }, chiudi = ::indietro,
                    )
                    else -> PaginaOpera(aperta.id, aperta.nome.orEmpty(), aperta.foto, p, adesso, testa, volto, apriPersona, ::indietro)
                }
            }
            else {
                fun daCapo() { ambito.launch { griglie[pagine.currentPage].animateScrollToItem(0) } }
                PaginaElenco(
                    p, pagine, griglie, ordine, giorno, adesso, carica, errore,
                    scegliOrdine = { ordine = ordine.dopo(); daCapo() },
                    scegliGiorno = { giorno = it; daCapo() },
                    aggiorna = ::aggiorna,
                    condivisa = { sala, f -> condivisa("${sala.name}/${f.id}") },
                    apri = { f, _, g -> giorno = g; apri(f.id) },
                )
            }
        }
    } }
}
