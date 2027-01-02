package it.fmarzocchi.cinemaroma

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import coil.compose.AsyncImage
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val Geist = FontFamily(
    Font(R.font.geist_regular), Font(R.font.geist_medium, FontWeight.Medium), Font(R.font.geist_semibold, FontWeight.SemiBold),
)
internal val Carta = Color(0xFF1B1B1C)
internal val Tasto = Color(0xFF262628)
internal val Tenue = Color(0xFF97979D)
internal val Chiaro = Color(0xFFD6D6DB)
internal val Punto = Color(0xFFE5202B)
internal val Rosso = Color(0xFFFF5A62)

@Composable
internal fun Titolo(testo: String, misura: TextUnit, modifier: Modifier = Modifier, colore: Color = Color.White, righe: Int = Int.MAX_VALUE) {
    val contesto = LocalContext.current
    val grande = misura.value >= 24
    val tipi = remember { Tipi.di(contesto) }
    val famiglia = remember(grande) { FontFamily(if (grande) tipi.titolo else tipi.testo) }
    val stretto = if (misura.value < 20) -0.012f else if (grande) -0.045f else -0.025f
    Text(
        testo, modifier, color = colore, maxLines = righe, overflow = TextOverflow.Ellipsis,
        style = TextStyle(fontFamily = famiglia, fontSize = misura, lineHeight = misura * 1.18f, letterSpacing = (if (tipi.originale) stretto / 2 else stretto).em),
    )
}

@Composable
internal fun Corpo(
    testo: String, misura: TextUnit = 14.sp, colore: Color = Chiaro, modifier: Modifier = Modifier,
    peso: FontWeight = FontWeight.Normal, righe: Int = Int.MAX_VALUE,
) = Text(
    testo, modifier, color = colore, maxLines = righe, overflow = TextOverflow.Ellipsis,
    style = TextStyle(fontFamily = Geist, fontSize = misura, lineHeight = misura * 1.45f, fontWeight = peso),
)

@Composable
private fun Stella(lato: Dp, colore: Color = Color.White) = Canvas(Modifier.size(lato)) {
    val s = size.width / 24
    val p = listOf(12f to 1.8f, 15f to 9f, 22.8f to 9.6f, 16.8f to 14.6f, 18.7f to 22.2f, 12f to 18f, 5.3f to 22.2f, 7.2f to 14.6f, 1.2f to 9.6f, 9f to 9f)
    drawPath(Path().apply { p.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * s, y * s) else lineTo(x * s, y * s) }; close() }, colore)
}

@Composable
private fun Voto(voto: Double?, misura: TextUnit, stella: Dp) =
    Row(Modifier.clearAndSetSemantics { contentDescription = "Voto ${voto.voto()}" }, verticalAlignment = Alignment.CenterVertically) {
        Stella(stella)
        Spacer(Modifier.width(6.dp))
        Titolo(voto.voto(), misura)
    }

/** Orario con l'etichetta in alto: rossa per le sale speciali, grigia per la versione originale. */
@Composable
private fun Orario(s: Spettacolo, misura: TextUnit) = Row {
    Titolo(s.ora, misura, righe = 1)
    s.etichetta?.let {
        Text(
            it, Modifier.padding(start = 2.dp), color = if (it == "VO") Tenue else Rosso, maxLines = 1, softWrap = false,
            style = TextStyle(fontFamily = Geist, fontSize = 9.sp, lineHeight = 11.sp, fontWeight = FontWeight.SemiBold),
        )
    }
}

/** Pillola bassa (34 dp) dentro un'area da toccare di 44 dp. */
@Composable
internal fun Pillola(testo: String, scelta: Boolean, tocca: () -> Unit) = Box(
    Modifier.height(44.dp).premi(tocca = tocca),
    contentAlignment = Alignment.Center,
) {
    Box(
        Modifier.heightIn(min = 34.dp).clip(RoundedCornerShape(17.dp)).background(if (scelta) Color.White else Tasto).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) { Corpo(testo, 14.sp, if (scelta) Color.Black else Color.White, peso = FontWeight.Medium, righe = 1) }
}

/* -------------------------------------------------------------- elenco -- */

private val TITOLI = 60.dp
private val DATE = 66.dp
private val RACCOLTA = 13.dp // quanto si accorcia l'intestazione scorrendo
private const val PICCOLO = 0.6f
private val Spento = Color(0xFF6E6E74)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaginaElenco(
    programma: Programma?, pagine: PagerState, griglie: List<LazyGridState>, ordine: Ordine, giorno: LocalDate?, adesso: LocalDateTime,
    carica: Boolean, errore: Boolean,
    scegliOrdine: () -> Unit, scegliGiorno: (LocalDate) -> Unit, aggiorna: () -> Unit,
    condivisa: @Composable (Sala, Film) -> Modifier = { _, _ -> Modifier },
    apri: (Film, Sala, LocalDate) -> Unit,
) {
    val oggi = adesso.toLocalDate()
    val giorni = programma?.giorni(adesso).orEmpty()
    val scelto = giorno?.takeIf { it in giorni } ?: giorni.firstOrNull()
    val collegamenti = collegamenti()
    val ambito = rememberCoroutineScope()
    val tatto = LocalHapticFeedback.current
    val ingresso = rememberCascata(programma != null, salta = true)

    val corsa = with(LocalDensity.current) { 90.dp.toPx() }
    val scorso by remember { derivedStateOf { griglie[pagine.currentPage].let { if (it.firstVisibleItemIndex > 0) 1f else (it.firstVisibleItemScrollOffset / corsa).coerceIn(0f, 1f) } } }
    val raccolta by animateFloatAsState(scorso, spring(stiffness = 900f), label = "intestazione")
    val alto = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 10.dp + TITOLI + DATE

    // Un colpetto al dito ogni volta che cambia cinema, anche sfogliando.
    LaunchedEffect(pagine) { snapshotFlow { pagine.currentPage }.drop(1).collect { tatto.performHapticFeedback(HapticFeedbackType.SegmentTick) } }

    Box(Modifier.fillMaxSize()) {
        val tira = rememberPullToRefreshState()
        PullToRefreshBox(
            carica && programma != null, aggiorna, Modifier.fillMaxSize(), tira,
            indicator = {
                PullToRefreshDefaults.Indicator(tira, carica && programma != null, Modifier.align(Alignment.TopCenter).padding(top = alto), containerColor = Tasto, color = Color.White)
            },
        ) {
            HorizontalPager(pagine, Modifier.fillMaxSize(), key = { it }) { n ->
                val sala = Sala.entries[n]
                val film = if (programma != null && scelto != null) programma.elenco(sala, scelto, ordine, adesso) else emptyList()
                val intera: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
                LazyVerticalGrid(
                    GridCells.Adaptive(104.dp), Modifier.fillMaxSize(), griglie[n],
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = alto + 4.dp, bottom = 24.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
                    verticalArrangement = Arrangement.spacedBy(18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (errore) item("errore", intera) {
                        Column(Modifier.animateItem().fillMaxWidth().premi(tocca = aggiorna).clip(RoundedCornerShape(14.dp)).background(Carta).padding(14.dp)) {
                            Corpo(if (programma == null) "Non riesco a scaricare i film" else "Dati non aggiornati", colore = Color.White, peso = FontWeight.Medium)
                            Corpo("Controlla la connessione, poi tocca qui per riprovare.", 13.sp, Tenue)
                        }
                    }
                    if (programma == null) {
                        if (!errore) items(9) { Riquadro() }
                        return@LazyVerticalGrid
                    }
                    if (film.isNotEmpty()) item("riepilogo", intera) {
                        Riepilogo(film, scelto!!, adesso, ordine, Modifier.animateItem().cascata(ingresso, 0)) {
                            tatto.performHapticFeedback(HapticFeedbackType.SegmentTick); scegliOrdine()
                        }
                    }
                    itemsIndexed(film, key = { _, f -> f.id }) { i, f ->
                        Locandina(f, scelto!!, adesso, Modifier.animateItem(tween(260), molla(), tween(140)).cascata(ingresso, i + 1), condivisa(sala, f)) { apri(f, sala, scelto) }
                    }
                    if (film.isEmpty()) item("vuoto", intera) {
                        val primo = programma.giorni(adesso, listOf(sala)).firstOrNull()
                        Column(Modifier.animateItem().padding(horizontal = 4.dp, vertical = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            val uci = scelto?.let { programma.sitoUci(sala, it) }
                            if (uci != null) {
                                Titolo("Gli orari di ${nomeGiorno(scelto, oggi).lowercase()} sono sul sito UCI", 22.sp)
                                Pillola("Apri gli orari", true) { collegamenti.openUri(uci) }
                                primo?.let { Pillola("Vai a ${nomeGiorno(it, oggi).lowercase()}", false) { scegliGiorno(it) } }
                                return@Column
                            }
                            Titolo(if (primo == null) "Nessuno spettacolo in programma" else "Qui non c'è niente in questo giorno", 22.sp)
                            primo?.let { Pillola("Vai a ${nomeGiorno(it, oggi).lowercase()}", true) { scegliGiorno(it) } }
                        }
                    }
                    oraAggiornamento(programma.aggiornato)?.let { item("ora", intera) { Corpo(it, 12.sp, Tenue, Modifier.animateItem()) } }
                }
            }
        }

        Column(
            Modifier.fillMaxWidth().drawBehind {
                val fine = size.height - RACCOLTA.toPx() * raccolta
                drawRect(Color.Black, size = Size(size.width, fine))
                val velo = 18.dp.toPx()
                drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), fine, fine + velo), Offset(0f, fine), Size(size.width, velo), alpha = raccolta)
            }.statusBarsPadding().padding(top = 10.dp),
        ) {
            TitoliSale(pagine, { raccolta }, Modifier.height(TITOLI)) { ambito.launch { pagine.animateScrollToPage(it, animationSpec = molla()) } }
            Box(Modifier.height(DATE).graphicsLayer { translationY = -RACCOLTA.toPx() * raccolta }) {
                val sala = Sala.entries[pagine.currentPage]
                val pieni = remember(programma, sala, adesso) { programma?.giorni(adesso, listOf(sala)).orEmpty().toSet() }
                SelettoreGiorni(giorni, scelto, oggi, pieni, 16.dp, scegliGiorno)
            }
        }
    }
}

/**
 * I cinema scritti in grande su una riga sola: la riga scorre insieme alle pagine e il colore
 * passa da un nome all'altro seguendo il dito. Quando l'elenco sale, la riga si rimpicciolisce.
 */
@Composable
private fun TitoliSale(pagine: PagerState, raccolta: () -> Float, modifier: Modifier, scegli: (Int) -> Unit) {
    val posizione = pagine.currentPage + pagine.currentPageOffsetFraction
    Layout(
        content = {
            Sala.entries.forEachIndexed { i, s ->
                val vicino = (1 - abs(posizione - i)).coerceIn(0f, 1f)
                Box(
                    Modifier.fillMaxHeight().semantics { selected = i == pagine.currentPage }.premi(ruolo = Role.Tab) { scegli(i) },
                    contentAlignment = Alignment.CenterStart,
                ) { Titolo(s.nome, 35.sp, colore = lerp(Spento, Color.White, vicino), righe = 1) }
            }
        },
        modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp).graphicsLayer {
            val scala = 1 + (PICCOLO - 1) * raccolta()
            scaleX = scala; scaleY = scala
            transformOrigin = TransformOrigin(0f, 0.36f)
        },
    ) { misurabili, limiti ->
        val nomi = misurabili.map { it.measure(Constraints(minHeight = limiti.maxHeight, maxHeight = limiti.maxHeight)) }
        val vuoto = 18.dp.roundToPx()
        val inizi = nomi.runningFold(0) { x, n -> x + n.width + vuoto }
        layout(limiti.maxWidth, limiti.maxHeight) {
            val largo = limiti.maxWidth / (1 + (PICCOLO - 1) * raccolta())
            val massimo = (inizi.last() - vuoto - largo).coerceAtLeast(0f)
            val a = posizione.toInt().coerceIn(0, nomi.lastIndex)
            val b = (a + 1).coerceAtMost(nomi.lastIndex)
            val da = minOf(inizi[a].toFloat(), massimo)
            val spostamento = da + (minOf(inizi[b].toFloat(), massimo) - da) * (posizione - a).coerceIn(0f, 1f)
            nomi.forEachIndexed { i, n -> n.place((inizi[i] - spostamento).roundToInt(), 0) }
        }
    }
}

private val CELLA = 50.dp

/** La settimana: giorno piccolo, numero grande. La tessera bianca scivola sul giorno scelto; il punto rosso è oggi. */
@Composable
private fun SelettoreGiorni(giorni: List<LocalDate>, scelto: LocalDate?, oggi: LocalDate, pieni: Set<LocalDate>, bordo: Dp, scegli: (LocalDate) -> Unit) {
    val tatto = LocalHapticFeedback.current
    val posto = giorni.indexOf(scelto)
    if (posto < 0) return
    val scorri = rememberScrollState()
    val x = animateDpAsState(CELLA * posto, molla(), label = "giorno")
    val cella = with(LocalDensity.current) { CELLA.toPx() }
    LaunchedEffect(posto) { scorri.animateScrollTo((cella * (posto - 2.5f)).toInt().coerceAtLeast(0), molla()) }
    Box(Modifier.horizontalScroll(scorri).padding(horizontal = bordo)) {
        Box(Modifier.offset { IntOffset(x.value.roundToPx(), 0) }.size(CELLA, 58.dp).padding(horizontal = 1.dp).clip(RoundedCornerShape(16.dp)).background(Color.White))
        Row {
            for (g in giorni) {
                val attivo = g == scelto
                val numero by animateColorAsState(if (attivo) Color.Black else if (g in pieni) Color.White else Spento, tween(180), label = "numero")
                val nome by animateColorAsState(if (attivo) Color(0xFF55555A) else if (g in pieni) Tenue else Spento, tween(180), label = "nome")
                Column(
                    Modifier.size(CELLA, 58.dp).clearAndSetSemantics {
                        contentDescription = nomeGiorno(g, oggi); selected = attivo; role = Role.Tab
                        onClick { scegli(g); true }
                    }.premi(ruolo = Role.Tab) { if (!attivo) tatto.performHapticFeedback(HapticFeedbackType.SegmentTick); scegli(g) },
                    Arrangement.Center, Alignment.CenterHorizontally,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (g == oggi) Box(Modifier.padding(end = 3.dp).size(4.dp).clip(CircleShape).background(Punto))
                        Corpo(if (g == oggi) "Oggi" else g.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.ITALY).replaceFirstChar { it.uppercase() }, 11.sp, nome, peso = FontWeight.Medium, righe = 1)
                    }
                    Titolo(g.dayOfMonth.toString(), 21.sp, colore = numero, righe = 1)
                }
            }
        }
    }
}

/** Quanti film ci sono e quando si comincia; a destra l'ordine, che ruota a ogni tocco. */
@Composable
private fun Riepilogo(film: List<Film>, giorno: LocalDate, adesso: LocalDateTime, ordine: Ordine, modifier: Modifier, cambia: () -> Unit) =
    Row(modifier.fillMaxWidth().height(44.dp).padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        val prima = film.minOf { it.futuri(giorno, adesso).first().ora }
        val quando = if (giorno == adesso.toLocalDate()) "il prossimo alle $prima" else "si comincia alle $prima"
        Corpo("${film.size} film, $quando", 14.sp, Tenue, Modifier.weight(1f), righe = 1)
        Row(
            Modifier.height(44.dp).semantics(mergeDescendants = true) {}.premi("Cambia ordine", tocca = cambia).padding(start = 12.dp, end = 4.dp),
            Arrangement.spacedBy(7.dp), Alignment.CenterVertically,
        ) {
            Canvas(Modifier.size(13.dp, 10.dp)) {
                listOf(1f, 0.68f, 0.36f).forEachIndexed { i, l ->
                    val y = size.height * (0.08f + i * 0.42f)
                    drawLine(Color.White, Offset(0f, y), Offset(size.width * l, y), 1.6.dp.toPx(), StrokeCap.Round)
                }
            }
            AnimatedContent(
                ordine, label = "ordine",
                transitionSpec = { (slideInVertically(molla()) { it } + fadeIn(tween(160))) togetherWith (slideOutVertically(molla()) { -it } + fadeOut(tween(110))) using SizeTransform(clip = false) },
            ) { Corpo(it.nome, colore = Color.White, peso = FontWeight.Medium, righe = 1) }
        }
    }

@Composable
private fun Riquadro() {
    val luce by respiro()
    Column(Modifier.graphicsLayer { alpha = luce }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3).clip(RoundedCornerShape(10.dp)).background(Tasto))
        Box(Modifier.fillMaxWidth(0.7f).height(12.dp).clip(RoundedCornerShape(6.dp)).background(Tasto))
    }
}

@Composable
private fun Locandina(f: Film, giorno: LocalDate, adesso: LocalDateTime, modifier: Modifier, immagine: Modifier, apri: () -> Unit) {
    val orari = f.futuri(giorno, adesso)
    Column(
        modifier.clearAndSetSemantics {
            contentDescription = "${f.titolo}, voto ${f.voto.voto()}, alle ${orari.joinToString(", ") { it.ora }}"
            role = Role.Button
            onClick { apri(); true }
        }.premi(tocca = apri),
    ) {
        AsyncImage(
            f.locandina?.replace("/w185/", "/w342/"), null,
            Modifier.fillMaxWidth().aspectRatio(2f / 3).then(immagine).clip(RoundedCornerShape(10.dp)).background(Tasto), contentScale = ContentScale.Crop,
        )
        Titolo(f.titolo, 15.sp, Modifier.padding(top = 7.dp), righe = 1)
        Row(Modifier.padding(top = 1.dp), verticalAlignment = Alignment.CenterVertically) {
            Stella(10.dp, Tenue)
            Corpo(f.voto.voto(), 12.sp, Tenue, Modifier.padding(start = 4.dp).weight(1f), righe = 1)
            orari.firstOrNull()?.let { Corpo(it.ora + if (orari.size > 1) " +${orari.size - 1}" else "", 12.sp, Tenue, righe = 1) }
        }
    }
}

/* -------------------------------------------------------------- scheda -- */

@Composable
private fun Sezione(titolo: String, modifier: Modifier, nota: String? = null, contenuto: @Composable ColumnScope.() -> Unit) = Column(modifier.fillMaxWidth().padding(top = 24.dp)) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Titolo(titolo, 19.sp, Modifier.weight(1f).semantics { heading() })
        nota?.let { Corpo(it, 13.sp, Tenue) }
    }
    contenuto()
}

@Composable
private fun Giudizio(titolo: String, testo: String, modifier: Modifier) = Column(modifier) {
    Titolo(titolo, 19.sp, Modifier.semantics { heading() })
    Corpo(testo, modifier = Modifier.padding(top = 4.dp))
}

@Composable
private fun Trailer(apri: () -> Unit) = Row(
    Modifier.height(44.dp).premi(tocca = apri).clip(RoundedCornerShape(22.dp)).background(Color.White).padding(horizontal = 16.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
) {
    Canvas(Modifier.size(9.dp, 11.dp)) { drawPath(Path().apply { lineTo(size.width, size.height / 2); lineTo(0f, size.height); close() }, Color.Black) }
    Corpo("Guarda il trailer", colore = Color.Black, peso = FontWeight.Medium)
}

private val NOMI_VOTI = listOf("letterboxd" to "Letterboxd", "imdb" to "IMDb", "metacritic" to "Metacritic", "mubi" to "MUBI", "tmdb" to "TMDB")

@OptIn(ExperimentalLayoutApi::class)
/** Senza browser openUri lancia un'eccezione: meglio un avviso che la chiusura dell'app. */
@Composable
private fun collegamenti(): UriHandler {
    val contesto = LocalContext.current
    val sistema = LocalUriHandler.current
    return remember(sistema) {
        object : UriHandler {
            override fun openUri(uri: String) {
                try {
                    sistema.openUri(uri)
                } catch (_: IllegalArgumentException) {
                    Toast.makeText(contesto, "Nessuna app per aprire il link", Toast.LENGTH_SHORT).show()
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(contesto, "Nessuna app per aprire il link", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
}

@Composable
fun PaginaScheda(programma: Programma, film: Film, giornoIniziale: LocalDate?, adesso: LocalDateTime, condivisa: Modifier = Modifier, subito: Boolean = false, volto: @Composable (String) -> Modifier = { Modifier }, apriPersona: (Persona) -> Unit = {},
    scheda: Scheda? = programma.schede[film.id], sotto: (@Composable () -> Unit)? = null, chiudi: () -> Unit,
) {
    val collegamenti = collegamenti()
    val scorri = rememberScrollState()
    val ingresso = rememberCascata(pronta = true, salta = subito)
    val oggi = adesso.toLocalDate()

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(scorri).navigationBarsPadding()) {
            val immagine = scheda?.immagine
            Box(Modifier.statusBarsPadding().padding(start = 12.dp, end = 12.dp, top = 8.dp).fillMaxWidth().height(224.dp).then(condivisa).clip(RoundedCornerShape(14.dp)).background(Carta)) {
                AsyncImage(
                    immagine ?: film.locandina?.replace("/w185/", "/w780/"), null,
                    // L'immagine scorre più piano del testo e si allontana un poco.
                    Modifier.fillMaxSize().graphicsLayer {
                        val v = scorri.value.toFloat()
                        translationY = v * 0.35f
                        val scala = 1.06f + (v / size.height).coerceIn(0f, 1f) * 0.1f
                        scaleX = scala; scaleY = scala
                    },
                    contentScale = ContentScale.Crop, alignment = if (immagine != null) Alignment.Center else Alignment.TopCenter,
                )
            }
            Column(Modifier.cascata(ingresso, 1).padding(horizontal = 20.dp)) {
                Titolo(film.titolo, 34.sp, Modifier.padding(top = 18.dp).semantics { heading() })
                val dettagli = listOfNotNull(
                    scheda?.regista,
                    scheda?.stagioni?.let { if (it == 1) "1 stagione" else "$it stagioni" },
                    scheda?.durata?.let { if (it < 60) "$it min" else "${it / 60} h" + if (it % 60 > 0) " ${it % 60} min" else "" },
                    film.uscita?.let {
                        val anno = if (it.year == oggi.year) "" else " yyyy"
                        (if (it > oggi) "esce il " else "dal ") + it.format(DateTimeFormatter.ofPattern("d MMMM$anno", Locale.ITALY))
                    },
                )
                if (dettagli.isNotEmpty()) Corpo(dettagli.joinToString(", "), colore = Tenue, modifier = Modifier.padding(top = 4.dp))
                if (sotto == null) Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Voto(film.voto, 24.sp, 18.dp)
                    Spacer(Modifier.weight(1f))
                    scheda?.trailer?.let { Trailer { collegamenti.openUri(it) } }
                }
                scheda?.trama?.let { Corpo(it, 16.sp, modifier = Modifier.padding(top = 18.dp)) }
            }

            sotto?.invoke()
            scheda?.let { Persone(it, Modifier.cascata(ingresso, 2), volto, apriPersona) }

            val giorni = programma.sale.values.flatten().filter { it.id == film.id }
                .flatMap { f -> f.spettacoli.keys.filter { f.futuri(it, adesso).isNotEmpty() } }.distinct().sorted()
            var scelto by rememberSaveable(film.id) { mutableStateOf(giornoIniziale) }
            val giorno = scelto?.takeIf { it in giorni } ?: giorni.firstOrNull()
            // Un film fuori programmazione non parla di biglietti.
            if (programma.film(film.id) != null) Sezione("Biglietti", Modifier.cascata(ingresso, 3), if (giorno == null) null else "Tocca un orario per comprare") {
                if (giorno == null) Corpo("Nessuno spettacolo in programma", colore = Tenue, modifier = Modifier.padding(20.dp, 6.dp, 20.dp))
                else {
                    Spacer(Modifier.height(10.dp))
                    SelettoreGiorni(giorni, giorno, oggi, giorni.toSet(), 16.dp) { scelto = it }
                    AnimatedContent(
                        giorno, label = "orari",
                        transitionSpec = {
                            val verso = if (targetState > initialState) 1 else -1
                            (slideInHorizontally(molla()) { it / 6 * verso } + fadeIn(tween(220, 60))) togetherWith
                                (slideOutHorizontally(molla()) { -it / 6 * verso } + fadeOut(tween(110))) using SizeTransform(clip = false) { _, _ -> molla() }
                        },
                    ) { g -> Column(Modifier.fillMaxWidth()) {
                    for (sala in Sala.entries) {
                        val spettacoli = programma.film(film.id, sala)?.futuri(g, adesso).orEmpty()
                        val uci = if (spettacoli.isEmpty() && programma.film(film.id, sala) != null) programma.sitoUci(sala, g) else null
                        if (spettacoli.isEmpty() && uci == null) continue
                        Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp)) {
                            Box(Modifier.width(100.dp).heightIn(min = 44.dp), contentAlignment = Alignment.CenterStart) { Corpo(sala.nome, colore = Tenue) }
                            FlowRow(Modifier.weight(1f), Arrangement.spacedBy(6.dp), Arrangement.spacedBy(6.dp)) {
                                uci?.let { Pillola("Vedi sul sito UCI", false) { collegamenti.openUri(it) } }
                                for (s in spettacoli) Box(
                                    Modifier.height(44.dp).premi("Compra il biglietto", attivo = s.link != null) { s.link?.let(collegamenti::openUri) }
                                        .clip(RoundedCornerShape(10.dp)).background(Tasto)
                                        .padding(horizontal = 11.dp),
                                    contentAlignment = Alignment.Center,
                                ) { Orario(s, 17.sp) }
                            }
                        }
                    }
                    } }
                }
            }

            val critica = scheda?.critica
            val pubblico = scheda?.pubblico
            if (critica != null || pubblico != null) Column(Modifier.cascata(ingresso, 5).padding(start = 20.dp, end = 20.dp, top = 24.dp).fillMaxWidth()) {
                Row(horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                    critica?.let { Giudizio("La critica", it, Modifier.weight(1f)) }
                    pubblico?.let { Giudizio("Il pubblico", it, Modifier.weight(1f)) }
                }
                if (scheda.ia) Corpo("generato dall'IA", 11.sp, Tenue, Modifier.align(Alignment.End).padding(top = 8.dp))
            } else if (film.voti.isNotEmpty()) Sezione("I voti", Modifier.cascata(ingresso, 5)) {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 8.dp)) {
                    for ((chiave, nome) in NOMI_VOTI) film.voti[chiave]?.let {
                        Column(Modifier.weight(1f)) { Titolo(it.voto(), 22.sp); Corpo(nome, 12.sp, Tenue, righe = 1) }
                    }
                }
            }

            val recensioni = scheda?.recensioni.orEmpty()
            if (recensioni.isNotEmpty()) Sezione("Recensioni senza spoiler", Modifier.cascata(ingresso, 7)) {
                Row(
                    Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()).height(IntrinsicSize.Max).padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    for (r in recensioni) Column(
                        Modifier.width(236.dp).fillMaxHeight().premi("Leggi la recensione") { collegamenti.openUri(r.link) }
                            .clip(RoundedCornerShape(14.dp)).background(Carta).padding(14.dp),
                    ) {
                        Titolo("«${r.testo.replaceFirstChar { it.uppercase() }}»", 17.sp)
                        Spacer(Modifier.weight(1f).heightIn(min = 10.dp))
                        Corpo(r.testata, 13.sp, Tenue)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
        Indietro(Modifier.cascata(ingresso, 0), chiudi)
    }
}

@Composable
internal fun Indietro(modifier: Modifier, chiudi: () -> Unit) = Box(
    Modifier.statusBarsPadding().padding(start = 20.dp, top = 16.dp).size(44.dp).then(modifier).semantics { contentDescription = "Indietro" }
        .premi(tocca = chiudi).clip(CircleShape).background(Color(0xCC1C1C1E)),
    contentAlignment = Alignment.Center,
) {
    Canvas(Modifier.size(20.dp)) {
        val w = 2.dp.toPx()
        drawLine(Color.White, Offset(size.width * .65f, size.height * .15f), Offset(size.width * .3f, size.height * .5f), w, StrokeCap.Round)
        drawLine(Color.White, Offset(size.width * .3f, size.height * .5f), Offset(size.width * .65f, size.height * .85f), w, StrokeCap.Round)
    }
}
