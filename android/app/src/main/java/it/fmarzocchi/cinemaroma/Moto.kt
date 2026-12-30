package it.fmarzocchi.cinemaroma

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/** La molla di tutta l'app: svelta, con un rimbalzo appena percepibile. */
fun <T> molla() = spring<T>(dampingRatio = 0.82f, stiffness = 420f)

/** Tocco: l'elemento cede sotto il dito e torna su. Prende il posto dell'onda di Material. */
fun Modifier.premi(etichetta: String? = null, ruolo: Role = Role.Button, attivo: Boolean = true, tocca: () -> Unit) = composed {
    val gesto = remember { MutableInteractionSource() }
    val premuto by gesto.collectIsPressedAsState()
    val scala by animateFloatAsState(if (premuto) 0.95f else 1f, spring(0.6f, Spring.StiffnessMedium), label = "tocco")
    graphicsLayer { scaleX = scala; scaleY = scala; alpha = 1f - (1f - scala) * 3 }
        .clickable(gesto, null, attivo, etichetta, ruolo, tocca)
}

/** Entrata a cascata: [avanzamento] va da 0 a 1 per tutto il gruppo, [posto] è il turno dell'elemento. */
fun Modifier.cascata(avanzamento: () -> Float, posto: Int) = graphicsLayer {
    val t = ((avanzamento() - posto.coerceAtMost(9) * 0.055f) / 0.5f).coerceIn(0f, 1f)
    val v = LinearOutSlowInEasing.transform(t)
    alpha = v
    translationY = (1 - v) * 28.dp.toPx()
}

/** Avanzamento di una cascata che parte quando [pronta] diventa vera; se lo è già all'inizio e [salta], è già finita. */
@Composable
fun rememberCascata(pronta: Boolean, salta: Boolean): () -> Float {
    // Tornando indietro a una pagina già vista, l'entrata non si ripete.
    var vista by rememberSaveable { mutableStateOf(false) }
    val a = remember { Animatable(if (pronta && (salta || vista)) 1f else 0f) }
    LaunchedEffect(pronta) { if (pronta) vista = true; if (pronta && a.value < 1f) a.animateTo(1f, tween(750, 40, LinearEasing)) }
    return { a.value }
}

/** Respiro dei riquadri vuoti mentre arrivano i film. */
@Composable
fun respiro(): State<Float> = rememberInfiniteTransition(label = "attesa")
    .animateFloat(0.35f, 0.9f, infiniteRepeatable(tween(850, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "attesa")
