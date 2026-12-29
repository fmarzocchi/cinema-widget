package it.fmarzocchi.cinemaroma

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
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

        private fun leggi(i: Intent?): Richiesta? {
            val film = i?.getStringExtra("film") ?: return null
            val giorno = runCatching { LocalDate.parse(i.getStringExtra("giorno")) }.getOrNull() ?: return null
            return Richiesta(film, Sala.entries.getOrNull(i.getIntExtra("sala", 0)) ?: Sala.PORTA, giorno)
        }
    }
}

@Composable
private fun App(richiesta: Richiesta?, consumata: () -> Unit) {
    val contesto = LocalContext.current
    val ambito = rememberCoroutineScope()
    var programma by remember { mutableStateOf<Programma?>(null) }
    var errore by remember { mutableStateOf(false) }
    var carica by remember { mutableStateOf(false) }
    var adesso by remember { mutableStateOf(adessoRoma()) }

    var sala by rememberSaveable { mutableStateOf(Sala.PORTA) }
    var ordine by rememberSaveable { mutableStateOf(Ordine.SMART) }
    var giorno by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    var aperto by rememberSaveable { mutableStateOf<String?>(null) }
    val elenco: LazyGridState = rememberLazyGridState()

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
        richiesta?.let { sala = it.sala; giorno = it.giorno; aperto = it.film; consumata() }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val p = programma
        val film = aperto?.let { id -> p?.film(id) }
        if (p != null && film != null) {
            BackHandler { aperto = null }
            PaginaScheda(p, film, giorno, adesso) { aperto = null }
        } else {
            PaginaElenco(
                p, sala, ordine, giorno, adesso, carica, errore, elenco,
                scegliSala = { sala = it; ambito.launch { elenco.scrollToItem(0) } },
                scegliOrdine = { ordine = ordine.dopo(); ambito.launch { elenco.scrollToItem(0) } },
                scegliGiorno = { giorno = it; ambito.launch { elenco.scrollToItem(0) } },
                aggiorna = ::aggiorna,
                apri = { f, g -> giorno = g; aperto = f.id },
            )
        }
    }
}
