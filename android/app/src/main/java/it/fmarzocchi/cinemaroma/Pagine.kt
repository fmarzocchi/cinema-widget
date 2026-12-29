package it.fmarzocchi.cinemaroma

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import coil.compose.AsyncImage
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val Besley = FontFamily(Font(R.font.besley))
private val Geist = FontFamily(
    Font(R.font.geist_regular), Font(R.font.geist_medium, FontWeight.Medium), Font(R.font.geist_semibold, FontWeight.SemiBold),
)
private val Carta = Color(0xFF1C1C1E)
private val Tasto = Color(0xFF303033)
private val Tenue = Color(0xFFA0A0A6)
private val Chiaro = Color(0xFFE6E6EA)
private val Rosso = Color(0xFFFF4D55)

@Composable
private fun Titolo(testo: String, misura: TextUnit, modifier: Modifier = Modifier, colore: Color = Color.White, righe: Int = Int.MAX_VALUE) =
    Text(
        testo, modifier, color = colore, maxLines = righe, overflow = TextOverflow.Ellipsis,
        style = TextStyle(fontFamily = Besley, fontSize = misura, lineHeight = misura * 1.12f, letterSpacing = (-0.04).em),
    )

@Composable
private fun Corpo(testo: String, misura: TextUnit = 15.sp, colore: Color = Chiaro, modifier: Modifier = Modifier, peso: FontWeight = FontWeight.Normal) =
    Text(testo, modifier, color = colore, style = TextStyle(fontFamily = Geist, fontSize = misura, lineHeight = misura * 1.45f, fontWeight = peso))

@Composable
private fun Stella(lato: Dp) = Canvas(Modifier.size(lato)) {
    val s = size.width / 24
    val p = listOf(12f to 1.8f, 15f to 9f, 22.8f to 9.6f, 16.8f to 14.6f, 18.7f to 22.2f, 12f to 18f, 5.3f to 22.2f, 7.2f to 14.6f, 1.2f to 9.6f, 9f to 9f)
    drawPath(Path().apply { p.forEachIndexed { i, (x, y) -> if (i == 0) moveTo(x * s, y * s) else lineTo(x * s, y * s) }; close() }, Color.White)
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

@Composable
private fun Pillola(testo: String, scelta: Boolean, fondo: Color = Carta, tocca: () -> Unit) = Box(
    Modifier.height(44.dp).clip(RoundedCornerShape(22.dp)).background(if (scelta) Color.White else fondo)
        .clickable(role = Role.Tab, onClick = tocca).padding(horizontal = 17.dp),
    contentAlignment = Alignment.Center,
) { Corpo(testo, 15.sp, if (scelta) Color.Black else Chiaro, peso = FontWeight.Medium) }

@Composable
private fun Giorni(giorni: List<LocalDate>, scelto: LocalDate?, oggi: LocalDate, bordo: Dp, fondo: Color, scegli: (LocalDate) -> Unit) =
    LazyRow(contentPadding = PaddingValues(horizontal = bordo), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(giorni) { g -> Pillola(nomeGiorno(g, oggi), g == scelto, fondo) { scegli(g) } }
    }

/* -------------------------------------------------------------- elenco -- */

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaginaElenco(
    programma: Programma?, sala: Sala, ordine: Ordine, giorno: LocalDate?, adesso: LocalDateTime,
    carica: Boolean, errore: Boolean, stato: LazyListState,
    scegliSala: (Sala) -> Unit, scegliOrdine: () -> Unit, scegliGiorno: (LocalDate) -> Unit,
    aggiorna: () -> Unit, apri: (Film, LocalDate) -> Unit,
) {
    val oggi = adesso.toLocalDate()
    val giorni = programma?.giorni(adesso, listOf(sala)).orEmpty()
    val scelto = giorno?.takeIf { it in giorni } ?: giorni.firstOrNull()

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Titolo("Al cinema", 34.sp, Modifier.weight(1f).semantics { heading() })
            Box(
                Modifier.height(44.dp).clip(RoundedCornerShape(12.dp)).border(1.dp, Color(0xFF55555A), RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClickLabel = "Cambia ordine", onClick = scegliOrdine).padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { Corpo(ordine.nome, 14.sp, peso = FontWeight.Medium) }
        }
        Row(Modifier.padding(start = 20.dp, top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            for (s in Sala.entries) {
                Column(Modifier.width(IntrinsicSize.Max).clickable(role = Role.Tab) { scegliSala(s) }.padding(vertical = 12.dp)) {
                    Titolo(s.nome, 17.sp, colore = if (s == sala) Color.White else Color(0xFF8B8B91), righe = 1)
                    Box(Modifier.padding(top = 5.dp).fillMaxWidth().height(2.dp).background(if (s == sala) Color.White else Color.Transparent))
                }
            }
        }
        if (giorni.isNotEmpty()) Giorni(giorni, scelto, oggi, 20.dp, Carta, scegliGiorno)

        PullToRefreshBox(carica, aggiorna, Modifier.weight(1f).fillMaxWidth().padding(top = 14.dp)) {
            val film = if (programma != null && scelto != null) programma.elenco(sala, scelto, ordine, adesso) else emptyList()
            LazyColumn(
                Modifier.fillMaxSize(), stato,
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (errore) item(key = "errore") {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Carta).clickable(onClick = aggiorna).padding(18.dp)) {
                        Corpo(if (programma == null) "Non riesco a scaricare i film" else "Dati non aggiornati", peso = FontWeight.Medium)
                        Corpo("Controlla la connessione, poi tocca qui per riprovare.", 14.sp, Tenue)
                    }
                }
                items(film, key = { it.id }) { f -> CartaFilm(f, scelto!!, adesso) { apri(f, scelto) } }
                if (programma != null && film.isEmpty()) item { Corpo("Nessuno spettacolo in programma", colore = Tenue, modifier = Modifier.padding(8.dp, 20.dp)) }
                oraAggiornamento(programma?.aggiornato)?.let { item(key = "ora") { Corpo(it, 12.sp, Tenue, Modifier.padding(horizontal = 8.dp)) } }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CartaFilm(f: Film, giorno: LocalDate, adesso: LocalDateTime, apri: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Carta).clickable(onClick = apri).padding(12.dp),
) {
    AsyncImage(
        f.locandina?.replace("/w185/", "/w342/"), null,
        Modifier.size(92.dp, 136.dp).clip(RoundedCornerShape(14.dp)).background(Tasto), contentScale = ContentScale.Crop,
    )
    Column(Modifier.padding(start = 14.dp, top = 2.dp).weight(1f)) {
        Titolo(f.titolo, 19.sp, righe = 2)
        Row(Modifier.padding(top = 7.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Voto(f.voto, 17.sp, 13.dp)
            daQuando(f.uscita, adesso.toLocalDate())?.let { Corpo(it, 13.sp, Tenue, Modifier.padding(start = 12.dp)) }
        }
        for (riga in f.futuri(giorno, adesso).chunked(3)) Row(Modifier.padding(bottom = 6.dp)) {
            for (i in 0..2) Box(Modifier.weight(1f)) { riga.getOrNull(i)?.let { Orario(it, 17.sp) } }
        }
    }
}

/* -------------------------------------------------------------- scheda -- */

@Composable
private fun Carta(titolo: String, contenuto: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.padding(horizontal = 12.dp, vertical = 5.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Carta).padding(vertical = 18.dp),
) {
    Titolo(titolo, 21.sp, Modifier.padding(horizontal = 18.dp).semantics { heading() })
    contenuto()
}

private val NOMI_VOTI = listOf("letterboxd" to "Letterboxd", "imdb" to "IMDb", "metacritic" to "Metacritic", "mubi" to "MUBI")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PaginaScheda(programma: Programma, film: Film, giornoIniziale: LocalDate?, adesso: LocalDateTime, chiudi: () -> Unit) {
    val contesto = LocalContext.current
    val sistema = LocalUriHandler.current
    val collegamenti = remember(sistema) {
        object : UriHandler {
            override fun openUri(uri: String) {
                // Senza browser openUri lancia un'eccezione: meglio un avviso che la chiusura dell'app.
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
    val scheda = programma.schede[film.id]
    val oggi = adesso.toLocalDate()

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding()) {
            val immagine = scheda?.immagine
            AsyncImage(
                immagine ?: film.locandina?.replace("/w185/", "/w780/"), null,
                Modifier.fillMaxWidth().height(270.dp).clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)).background(Carta),
                contentScale = ContentScale.Crop, alignment = if (immagine != null) Alignment.Center else Alignment.TopCenter,
            )
            Column(Modifier.padding(horizontal = 20.dp)) {
                Titolo(film.titolo, 36.sp, Modifier.padding(top = 20.dp).semantics { heading() })
                val dettagli = listOfNotNull(
                    scheda?.regista,
                    scheda?.durata?.let { if (it < 60) "$it min" else "${it / 60} h" + if (it % 60 > 0) " ${it % 60} min" else "" },
                    film.uscita?.let {
                        val anno = if (it.year == oggi.year) "" else " yyyy"
                        (if (it > oggi) "esce il " else "dal ") + it.format(DateTimeFormatter.ofPattern("d MMMM$anno", Locale.ITALY))
                    },
                )
                if (dettagli.isNotEmpty()) Corpo(dettagli.joinToString(", "), 15.sp, Tenue, Modifier.padding(top = 8.dp))
                Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Voto(film.voto, 26.sp, 20.dp)
                    Spacer(Modifier.weight(1f))
                    scheda?.trailer?.let { Pillola("Guarda il trailer", true) { collegamenti.openUri(it) } }
                }
                scheda?.trama?.let { Corpo(it, 17.sp, modifier = Modifier.padding(top = 18.dp)) }
            }
            Spacer(Modifier.height(16.dp))

            if (scheda?.critica != null || scheda?.pubblico != null) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 5.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Carta).padding(18.dp)) {
                    scheda.critica?.let {
                        Titolo("La critica", 21.sp, Modifier.semantics { heading() })
                        Corpo(it, modifier = Modifier.padding(top = 6.dp, bottom = 16.dp))
                    }
                    scheda.pubblico?.let {
                        Titolo("Il pubblico", 21.sp, Modifier.semantics { heading() })
                        Corpo(it, modifier = Modifier.padding(top = 6.dp, bottom = 10.dp))
                    }
                    if (scheda.ia) Corpo("generato dall'IA", 11.sp, Tenue, Modifier.align(Alignment.End))
                }
            } else if (film.voti.isNotEmpty()) {
                Carta("I voti") {
                    for ((chiave, nome) in NOMI_VOTI) film.voti[chiave]?.let {
                        Row(Modifier.padding(start = 18.dp, end = 18.dp, top = 10.dp), verticalAlignment = Alignment.CenterVertically) { Corpo(nome, modifier = Modifier.weight(1f)); Titolo(it.voto(), 17.sp) }
                    }
                }
            }

            val giorni = programma.sale.values.flatten().filter { it.id == film.id }
                .flatMap { f -> f.spettacoli.keys.filter { f.futuri(it, adesso).isNotEmpty() } }.distinct().sorted()
            var scelto by rememberSaveable(film.id) { mutableStateOf(giornoIniziale) }
            val giorno = scelto?.takeIf { it in giorni } ?: giorni.firstOrNull()
            Carta("Biglietti") {
                if (giorno == null) Corpo("Nessuno spettacolo in programma", colore = Tenue, modifier = Modifier.padding(18.dp, 8.dp, 18.dp))
                else {
                    Corpo("Tocca un orario per comprare", 14.sp, Tenue, Modifier.padding(start = 18.dp, top = 4.dp, bottom = 14.dp))
                    Giorni(giorni, giorno, oggi, 18.dp, Tasto) { scelto = it }
                    for (sala in Sala.entries) {
                        val spettacoli = programma.film(film.id, sala)?.futuri(giorno, adesso).orEmpty()
                        if (spettacoli.isEmpty()) continue
                        Corpo(sala.nome, 14.sp, Tenue, Modifier.padding(start = 18.dp, top = 16.dp, bottom = 8.dp))
                        FlowRow(Modifier.padding(horizontal = 18.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                            for (s in spettacoli) Box(
                                Modifier.height(44.dp).clip(RoundedCornerShape(14.dp)).background(Tasto)
                                    .clickable(enabled = s.link != null, onClickLabel = "Compra il biglietto") { s.link?.let(collegamenti::openUri) }
                                    .padding(horizontal = 14.dp),
                                contentAlignment = Alignment.Center,
                            ) { Orario(s, 17.sp) }
                        }
                    }
                }
            }

            val recensioni = scheda?.recensioni.orEmpty()
            if (recensioni.isNotEmpty()) Carta("Recensioni senza spoiler") {
                for (r in recensioni) Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Leggi la recensione") { collegamenti.openUri(r.link) }.padding(horizontal = 18.dp, vertical = 10.dp)) {
                    Corpo("«${r.testo.replaceFirstChar { it.uppercase() }}»")
                    Corpo(r.testata, 13.sp, Tenue, Modifier.padding(top = 3.dp))
                }
            }
            Spacer(Modifier.height(24.dp))
        }
        Box(
            Modifier.statusBarsPadding().padding(12.dp).size(48.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xCC1C1C1E))
                .clickable(role = Role.Button, onClick = chiudi).semantics { contentDescription = "Indietro" },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(20.dp)) {
                val w = 2.dp.toPx()
                drawLine(Color.White, Offset(size.width * .65f, size.height * .15f), Offset(size.width * .3f, size.height * .5f), w, StrokeCap.Round)
                drawLine(Color.White, Offset(size.width * .3f, size.height * .5f), Offset(size.width * .65f, size.height * .85f), w, StrokeCap.Round)
            }
        }
    }
}
