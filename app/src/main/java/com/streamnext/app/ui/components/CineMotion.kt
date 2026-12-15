package com.streamnext.app.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/**
 * v1.3.0 — Kit de movimiento de la interfaz.
 *
 * Antes la app no tenía ninguna animación: los pósters aparecían de golpe y
 * el cambio de pestaña era un corte seco. [cineItemEnter] da a cada elemento
 * visible una entrada escalonada (fade + desplazamiento corto + escala
 * suave) la primera vez que se compone; en listas perezosas eso ocurre al
 * entrar en pantalla, así que el scroll se siente "dirigido".
 *
 * Se respeta el modo de rendimiento reducido ([LocalUiPerformanceState]):
 * si la GPU va justa o el usuario activó la UI rápida, no anima nada.
 */
@Composable
fun Modifier.cineItemEnter(index: Int = 0): Modifier {
    val perf = com.streamnext.app.core.LocalUiPerformanceState.current
    if (perf?.reducedGraphics == true || perf?.fastUiMode == true) return this
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        val delay = (index.mod(8)) * 45
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 420, delayMillis = delay, easing = FastOutSlowInEasing)
        )
    }
    val p = progress.value
    return graphicsLayer {
        alpha = p
        translationY = (1f - p) * 26f
        val s = 0.96f + 0.04f * p
        scaleX = s
        scaleY = s
    }
}
