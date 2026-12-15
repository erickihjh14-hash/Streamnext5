package com.streamnext.app.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Estado observable de la resolución de streams (A3 del plan).
 *
 * Problema que resuelve: el usuario ve un spinner mudo durante 15-30 s y lo
 * interpreta como "no reproduce". Con esta señal, la UI puede decirle **por qué**
 * está esperando ("Buscando servidores", "Reintentando alternativas", "Sitio con
 * protección anti-bot"), que es la diferencia entre "está roto" y "está
 * trabajando".
 *
 * Es un bus global y sin estado largo: se actualiza en cada fase de la
 * resolución y se limpia al terminar (éxito o fracaso), igual que
 * [VSyncMemcTelemetryBus].
 */
data class StreamResolutionState(
    /**
     * true solo mientras hay una resolución EN CURSO. Sin esto, el estado por
     * defecto (phase = SEARCHING) se leería como "estoy buscando" cuando en
     * realidad no hay nada resolviendo, y la UI mostraría "Buscando servidores"
     * sin parar.
     */
    val isActive: Boolean = false,
    /** Fase del presupuesto global (ver [ResolutionBudget.phase]). */
    val phase: ResolutionPhase = ResolutionPhase.SEARCHING,
    /** Servidores candidatos encontrados en la página. */
    val serversDiscovered: Int = 0,
    /** Candidatos ya resueltos a un stream real. */
    val serversResolved: Int = 0,
    /** Nota cualquiera visible: anti-bot detectado, espejo en cooldown, etc. */
    val note: String = "",
    /** Tiempo que le queda al presupuesto global. */
    val budgetRemainingMs: Long = ResolutionBudget.DEFAULT_TOTAL_MS
) {
    /** true mientras la resolución sigue en curso y aún no hay streams. */
    val isWaiting: Boolean
        get() = isActive && serversResolved == 0

    /**
     * Texto corto para la UI, o null si no hay resolución en curso (no se debe
     * mostrar nada).
     */
    fun statusLabelOrNull(): String? {
        if (!isActive) return null
        val base = phase.label
        return if (note.isBlank()) base else "$base · $note"
    }
}

object StreamResolutionBus {

    private val _state = MutableStateFlow(StreamResolutionState())

    val state: StateFlow<StreamResolutionState> = _state.asStateFlow()

    /** Marca el inicio de una resolución: fase nueva y contadores a cero. */
    fun begin(budgetRemainingMs: Long = ResolutionBudget.DEFAULT_TOTAL_MS) {
        _state.value = StreamResolutionState(
            isActive = true,
            phase = ResolutionPhase.SEARCHING,
            serversDiscovered = 0,
            serversResolved = 0,
            note = "",
            budgetRemainingMs = budgetRemainingMs
        )
    }

    /** Actualiza la fase en curso (lo llama la resolución al cambiar de etapa). */
    fun advance(
        phase: ResolutionPhase,
        budgetRemainingMs: Long,
        note: String = ""
    ) {
        val current = _state.value
        _state.value = current.copy(
            isActive = true,
            phase = phase,
            note = note,
            budgetRemainingMs = budgetRemainingMs
        )
    }

    /** Registra candidatos encontrados / resueltos. */
    fun progress(serversDiscovered: Int = -1, serversResolved: Int = -1, note: String = "") {
        val current = _state.value
        _state.value = current.copy(
            isActive = true,
            serversDiscovered = if (serversDiscovered >= 0) serversDiscovered else current.serversDiscovered,
            serversResolved = if (serversResolved >= 0) serversResolved else current.serversResolved,
            note = note
        )
    }

    /** Limpia el estado: la resolución terminó (por éxito o por abandono). */
    fun reset() {
        _state.value = StreamResolutionState()
    }
}