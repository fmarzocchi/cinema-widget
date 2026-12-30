package it.fmarzocchi.cinemaroma

import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import kotlinx.coroutines.CancellationException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Period
import java.time.format.DateTimeFormatter
import java.util.Locale

/** La foto di una persona; senza foto, le iniziali. */
@Composable
private fun Ritratto(nome: String, foto: String?, modifier: Modifier) = Box(modifier.background(Tasto), contentAlignment = Alignment.Center) {
    Titolo(nome.split(' ').filter { it.isNotEmpty() }.let { listOfNotNull(it.firstOrNull(), it.drop(1).lastOrNull()) }.joinToString("") { it.take(1) }, 26.sp, colore = Tenue)
    if (foto != null) AsyncImage(foto, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
}

/** Chi ha fatto il film: regia e attori in vista con la foto, gli altri dietro un tocco. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Persone(scheda: Scheda, modifier: Modifier, condivisa: @Composable (String) -> Modifier, apri: (Persona) -> Unit) {
    val regia = scheda.troupe.firstOrNull { it.nome == REGIA }?.persone.orEmpty()
    val altri = scheda.troupe.filter { it.nome != REGIA }
    if (regia.isEmpty() && scheda.attori.isEmpty() && altri.isEmpty()) return
    Column(modifier.fillMaxWidth().padding(top = 24.dp)) {
        if (regia.isNotEmpty() || scheda.attori.isNotEmpty()) {
            Titolo(listOfNotNull("Regia".takeIf { regia.isNotEmpty() }, "attori".takeIf { scheda.attori.isNotEmpty() }).joinToString(" e ").replaceFirstChar { it.uppercase() }, 19.sp, Modifier.padding(horizontal = 20.dp).semantics { heading() })
            Row(Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(10.dp)) {
                for (p in regia) Volto(p, "Regia", true, condivisa(p.id)) { apri(p) }
                // Una riga sottile separa chi dirige da chi recita.
                if (regia.isNotEmpty() && scheda.attori.isNotEmpty()) Box(Modifier.padding(horizontal = 4.dp).size(1.dp, ALTO).background(Tasto))
                for (p in scheda.attori) Volto(p, p.ruolo, false, if (regia.any { it.id == p.id }) Modifier else condivisa(p.id)) { apri(p) }
            }
        }
        if (altri.isEmpty()) return@Column
        var aperta by rememberSaveable { mutableStateOf(false) }
        val giro by animateFloatAsState(if (aperta) 180f else 0f, molla(), label = "freccia")
        Row(
            Modifier.padding(start = 20.dp, top = 10.dp).height(44.dp).premi { aperta = !aperta },
            Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
        ) {
            Corpo(if (aperta) "Nascondi la troupe" else "Mostra tutta la troupe", colore = Color.White, peso = FontWeight.Medium)
            Canvas(Modifier.size(10.dp, 6.dp).graphicsLayer { rotationZ = giro }) {
                val w = 1.6.dp.toPx()
                drawLine(Color.White, Offset(0f, 0f), Offset(size.width / 2, size.height), w, StrokeCap.Round)
                drawLine(Color.White, Offset(size.width / 2, size.height), Offset(size.width, 0f), w, StrokeCap.Round)
            }
        }
        AnimatedVisibility(aperta, enter = expandVertically(molla()) + fadeIn(tween(220, 60)), exit = shrinkVertically(molla()) + fadeOut(tween(110))) {
            Column(Modifier.fillMaxWidth()) {
                for (r in altri) Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp)) {
                    Box(Modifier.width(112.dp).heightIn(min = 44.dp), contentAlignment = Alignment.CenterStart) { Corpo(r.nome, colore = Tenue) }
                    FlowRow(Modifier.weight(1f), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
                        for (p in r.persone) Box(
                            Modifier.heightIn(min = 44.dp).premi("Vedi le altre opere") { apri(p) }.clip(RoundedCornerShape(10.dp)).background(Tasto).padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) { Corpo(p.nome, 15.sp, Color.White) }
                    }
                }
            }
        }
    }
}

private val LARGO = 100.dp
private val ALTO = 132.dp

@Composable
private fun Volto(p: Persona, sotto: String?, regia: Boolean, condivisa: Modifier, tocca: () -> Unit) =
    Column(Modifier.width(LARGO).semantics(mergeDescendants = true) {}.premi("Vedi le altre opere", tocca = tocca)) {
        Ritratto(p.nome, p.foto, Modifier.size(LARGO, ALTO).then(condivisa).clip(RoundedCornerShape(12.dp)))
        Corpo(p.nome, 14.sp, Color.White, Modifier.padding(top = 8.dp), peso = FontWeight.Medium, righe = 2)
        sotto?.let { Corpo(it, 12.sp, if (regia) Rosso else Tenue, righe = 2) }
    }

/* ------------------------------------------------------------- persona -- */

/** "Nel ruolo di Paul Atreides, produzione": tutto quello che ha fatto in quell'opera. */
internal fun Opera.descrizione(): String = ruoli.joinToString(", ") {
    if (it != RECITAZIONE) it.lowercase(Locale.ITALY) else if (personaggio != null) "nel ruolo di $personaggio" else "recitazione"
}.replaceFirstChar { it.uppercase() }

/** La filmografia di una persona. Ogni opera si tocca e apre la sua scheda; quelle ora in sala hanno anche i biglietti. */
@Composable
internal fun PaginaPersona(id: String, nome: String, foto: String?, programma: Programma, oggi: LocalDate, condivisa: Modifier, copertina: @Composable (String) -> Modifier, apriOpera: (Opera, String) -> Unit, chiudi: () -> Unit) {
    val contesto = LocalContext.current
    var carriera by remember { mutableStateOf(Archivio.personaInMemoria(id)) }
    var errore by remember { mutableStateOf<Exception?>(null) }
    var tentativo by remember { mutableIntStateOf(0) }
    LaunchedEffect(tentativo) {
        errore = null
        if (carriera == null) try {
            carriera = Archivio.persona(contesto, id, id in programma.persone)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errore = e
        }
    }
    val c = carriera
    var ruolo by rememberSaveable { mutableStateOf<String?>(null) }
    val ruoli = remember(c) { c?.opere.orEmpty().flatMap { it.ruoli }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value } }
    val note = remember(c) { c?.opere.orEmpty().filter { it.locandina != null && it.votanti > 0 }.sortedByDescending { it.votanti }.take(8) }
    val opere = remember(c, ruolo) { c?.opere.orEmpty().filter { ruolo == null || ruolo in it.ruoli }.sortedWith(compareByDescending<Opera> { it.data ?: LocalDate.MAX }.thenBy { it.titolo }) }
    val inSala = remember(programma) { programma.sale.values.flatten().associateBy { it.id } }
    val ingresso = rememberCascata(c != null, salta = true)

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), rememberLazyListState(), contentPadding = WindowInsets.navigationBars.asPaddingValues()) {
            item(key = "testa") {
                Row(Modifier.statusBarsPadding().padding(start = 20.dp, end = 20.dp, top = 76.dp), Arrangement.spacedBy(18.dp), Alignment.Bottom) {
                    // Per un attimo si vede la foto piccola già scaricata, poi arriva quella nitida.
                    Box(Modifier.size(126.dp, 168.dp).then(condivisa).clip(RoundedCornerShape(14.dp))) {
                        Ritratto(nome, foto, Modifier.fillMaxSize())
                        c?.foto?.let { AsyncImage(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter) }
                    }
                    Column(Modifier.weight(1f)) {
                        Titolo(nome, 30.sp, Modifier.semantics { heading() })
                        c?.let { Corpo(it.vita(oggi), 13.sp, Tenue, Modifier.padding(top = 6.dp)) }
                    }
                }
            }
            if (c == null) item(key = "attesa") { Attesa(errore) { tentativo++ } }
            if (c != null && c.opere.isEmpty()) item(key = "nulla") { Corpo("Nessun'altra opera trovata.", 15.sp, Tenue, Modifier.padding(20.dp, 28.dp)) }
            if (note.size >= 4) item(key = "note") {
                Column(Modifier.cascata(ingresso, 1).padding(top = 26.dp)) {
                    Titolo("Le più note", 19.sp, Modifier.padding(horizontal = 20.dp).semantics { heading() })
                    Row(Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
                        for (o in note) Column(Modifier.width(100.dp).premi("Apri la scheda") { apriOpera(o, "note") }) {
                            AsyncImage(o.locandina, null, Modifier.size(100.dp, 150.dp).then(copertina("note/${o.id}")).clip(RoundedCornerShape(10.dp)).background(Tasto), contentScale = ContentScale.Crop)
                            Corpo(o.titolo, 13.sp, Color.White, Modifier.padding(top = 6.dp), righe = 1)
                            Corpo(o.descrizione(), 12.sp, Tenue, righe = 2)
                        }
                    }
                }
            }
            if (opere.isNotEmpty()) item(key = "titolo") {
                Column(Modifier.cascata(ingresso, 3).padding(top = 26.dp)) {
                    Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                        Titolo("Tutte le opere", 19.sp, Modifier.weight(1f).semantics { heading() })
                        Corpo("${opere.size}", 13.sp, Tenue)
                    }
                    if (ruoli.size > 1) Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp), Arrangement.spacedBy(6.dp)) {
                        Pillola("Tutte", ruolo == null) { ruolo = null }
                        for ((r, _) in ruoli) Pillola(r, ruolo == r) { ruolo = if (ruolo == r) null else r }
                    }
                }
            }
            items(opere, key = { it.id }) { o ->
                val film = inSala[o.id]
                Row(
                    Modifier.animateItem().cascata(ingresso, 4).fillMaxWidth().semantics(mergeDescendants = true) {}
                        .premi("Apri la scheda") { apriOpera(o, "opere") }
                        .padding(horizontal = 20.dp, vertical = 7.dp),
                    Arrangement.spacedBy(14.dp), Alignment.CenterVertically,
                ) {
                    AsyncImage(o.locandina, null, Modifier.size(48.dp, 72.dp).then(copertina("opere/${o.id}")).clip(RoundedCornerShape(7.dp)).background(Tasto), contentScale = ContentScale.Crop)
                    Column(Modifier.weight(1f)) {
                        Titolo(o.titolo, 17.sp, righe = 2)
                        Corpo(o.descrizione(), 13.sp, Tenue, righe = 2)
                        if (film != null) Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.padding(end = 6.dp).size(5.dp).clip(CircleShape).background(Punto))
                            Corpo("Ora in sala", 13.sp, Color.White, peso = FontWeight.Medium)
                        }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Titolo(o.data?.year?.toString() ?: "In arrivo", if (o.data != null) 17.sp else 14.sp, colore = Chiaro)
                        if (o.serie) Corpo("serie", 12.sp, Tenue)
                    }
                }
            }
            item(key = "fine") { Corpo("Dati di TMDB", 12.sp, Tenue, Modifier.padding(20.dp, 24.dp)) }
        }
        Indietro(Modifier, chiudi)
    }
}

/** Un film o una serie fuori programmazione: subito titolo e locandina, il resto appena arriva da TMDB. */
@Composable
internal fun PaginaOpera(id: String, titolo: String, locandina: String?, programma: Programma, adesso: LocalDateTime, condivisa: Modifier, volto: @Composable (String) -> Modifier, apriPersona: (Persona) -> Unit, chiudi: () -> Unit) {
    val contesto = LocalContext.current
    var opera by remember { mutableStateOf(Archivio.operaInMemoria(id)) }
    var errore by remember { mutableStateOf<Exception?>(null) }
    var tentativo by remember { mutableIntStateOf(0) }
    LaunchedEffect(tentativo) {
        errore = null
        if (opera == null) try {
            opera = Archivio.opera(contesto, id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errore = e
        }
    }
    val o = opera
    PaginaScheda(
        programma, o?.first ?: Film(id, titolo, locandina, null, emptyMap(), null, emptyMap(), emptyMap(), Int.MAX_VALUE, Int.MAX_VALUE), null, adesso, condivisa,
        volto = volto, apriPersona = apriPersona, scheda = o?.second, sotto = if (o != null) null else ({ Attesa(errore) { tentativo++ } }), chiudi = chiudi,
    )
}

/** Il posto di quel che sta arrivando; se non arriva dice perché, e se manca la chiave di TMDB la chiede. */
@Composable
private fun Attesa(errore: Exception?, riprova: () -> Unit) = when (errore) {
    null -> {
        val luce by respiro()
        Column(Modifier.padding(20.dp, 28.dp).graphicsLayer { alpha = luce }, Arrangement.spacedBy(12.dp)) {
            repeat(4) { Box(Modifier.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(12.dp)).background(Tasto)) }
        }
    }
    is SenzaChiave -> ChiediChiave(errore.rifiutata, riprova)
    else -> Column(Modifier.padding(20.dp, 28.dp)) {
        Corpo(if (errore is Archivio.Rifiuto && errore.codice == 404) "TMDB non ha questa scheda." else "Non riesco a scaricare i dati. Controlla la connessione.", 15.sp)
        Pillola("Riprova", true, riprova)
    }
}

@Composable
private fun ChiediChiave(rifiutata: Boolean, fatto: () -> Unit) {
    val contesto = LocalContext.current
    val sistema = LocalUriHandler.current
    var avviso by remember { mutableStateOf(if (rifiutata) "TMDB non accetta la chiave salvata. Copiala di nuovo." else null) }
    Column(Modifier.padding(horizontal = 20.dp, vertical = 24.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Carta).padding(16.dp)) {
        Titolo("Collega TMDB", 22.sp, Modifier.semantics { heading() })
        Corpo("Serve una volta sola, per aprire film e persone fuori dalle tre sale.", 15.sp, modifier = Modifier.padding(top = 6.dp))
        Corpo("1. Apri TMDB e copia la chiave API.\n2. Torna qui e tocca Incolla.", 15.sp, Color.White, Modifier.padding(top = 10.dp))
        Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp)) {
            Pillola("Apri TMDB", false) {
                runCatching { sistema.openUri("https://www.themoviedb.org/settings/api") }.onFailure { avviso = "Nessuna app per aprire il link." }
            }
            Pillola("Incolla", true) {
                val appunti = contesto.getSystemService(ClipboardManager::class.java)
                val chiave = Tmdb.valida(appunti?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(contesto)?.toString().orEmpty())
                if (chiave == null) avviso = "Quello che hai copiato non sembra una chiave TMDB."
                else { Tmdb.salva(contesto, chiave); fatto() }
            }
        }
        avviso?.let { Corpo(it, 14.sp, Rosso, Modifier.padding(top = 6.dp)) }
        Corpo("La chiave resta solo su questo telefono.", 12.sp, Tenue, Modifier.padding(top = 8.dp))
    }
}

private val GIORNO = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ITALY)

private fun Carriera.vita(oggi: LocalDate): String = listOfNotNull(
    nascita?.let { n ->
        if (morte != null) "${n.format(GIORNO)} – ${morte.format(GIORNO)}" else "${n.format(GIORNO)}, ${Period.between(n, oggi).years} anni"
    },
    luogo,
).joinToString("\n")
