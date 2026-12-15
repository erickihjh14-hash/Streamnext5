package com.streamnext.app.features

import android.content.Context
import android.content.SharedPreferences
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Suscripción de prueba (monetización).
 *
 * El cobro pasa por un [SubscriptionBillingGateway]. Hoy se entrega
 * [SimulatedBillingGateway]: simula la compra con un retardo corto y emite un
 * recibo local, para probar TODO el flujo (elegir plan → cobrar → activar →
 * restaurar → cancelar) sin depender de Google Play.
 *
 * Cuando se publique en Play, se añade la dependencia de Billing y se
 * implementa esta misma interfaz contra `BillingClient`; el resto de la app
 * no cambia porque solo conoce el gateway.
 *
 * NO hay funciones bloqueadas por plan: es una prueba de cobro, no de gating.
 */
class SubscriptionManager private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _state = MutableStateFlow(readPersisted())
    val state: StateFlow<SubscriptionState> = _state.asStateFlow()

    @Volatile
    var gateway: SubscriptionBillingGateway = SimulatedBillingGateway()

    /** Compra (o cambio de plan) y refleja el resultado en el estado. */
    suspend fun purchase(plan: SubscriptionPlan): Result<SubscriptionState> {
        val from = _state.value.plan
        val amount = SubscriptionPlan.upgradePrice(from, plan)
        val result = runCatching {
            val receipt = gateway.purchase(plan, amount)
            val nowMs = System.currentTimeMillis()
            val next = SubscriptionState(
                plan = plan,
                isActive = receipt.ok,
                sinceMs = nowMs,
                // Planes mensuales: caducidad a 30 días, persistida en local
                // para que el VIP siga vigente sin conexión (plan final).
                expiresAtMs = if (receipt.ok && plan.isPaid) nowMs + PLAN_DURATION_MS else 0L,
                receiptId = receipt.receiptId,
                isTestPurchase = receipt.isTest
            )
            persist(next)
            next
        }
        result.onSuccess { syncToCloud(it) }
        return result
    }

    /** Vuelve al plan gratuito (cancelación inmediata en la prueba). */
    suspend fun cancel() {
        val next = SubscriptionState.NONE
        persist(next)
        syncToCloud(next)
    }

    /** Reconstruye el estado desde lo guardado (arranque de app). */
    fun restore() {
        _state.value = readPersisted()
    }

    private fun readPersisted(): SubscriptionState {
        val plan = SubscriptionPlan.fromId(prefs.getString(KEY_PLAN, null))
        if (!plan.isPaid) return SubscriptionState.NONE
        val receipt = prefs.getString(KEY_RECEIPT, "").orEmpty()
        if (receipt.isBlank()) return SubscriptionState.NONE
        val expiresAtMs = prefs.getLong(KEY_EXPIRES, 0L)
        val expired = expiresAtMs > 0L && System.currentTimeMillis() > expiresAtMs
        return SubscriptionState(
            plan = plan,
            isActive = prefs.getBoolean(KEY_ACTIVE, false) && !expired,
            sinceMs = prefs.getLong(KEY_SINCE, 0L),
            expiresAtMs = expiresAtMs,
            receiptId = receipt,
            isTestPurchase = prefs.getBoolean(KEY_TEST, true)
        )
    }

    private fun persist(state: SubscriptionState) {
        prefs.edit()
            .putString(KEY_PLAN, state.plan.id)
            .putBoolean(KEY_ACTIVE, state.isActive)
            .putLong(KEY_SINCE, state.sinceMs)
            .putLong(KEY_EXPIRES, state.expiresAtMs)
            .putString(KEY_RECEIPT, state.receiptId)
            .putBoolean(KEY_TEST, state.isTestPurchase)
            .apply()
        _state.value = state
    }

    /**
     * Reflejo best-effort en Firestore: con cuenta Google se guarda el plan
     * activo para poder verificarlo en servidor más adelante. Sin cuenta o si
     * falla, la suscripción sigue funcionando en local.
     */
    private fun syncToCloud(state: SubscriptionState) {
        runCatching {
            val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
            val payload = mapOf(
                "plan" to state.plan.id,
                "active" to state.isActive,
                "sinceMs" to state.sinceMs,
                "expiresMs" to state.expiresAtMs,
                "receiptId" to state.receiptId,
                "testPurchase" to state.isTestPurchase,
                "updatedAtMs" to System.currentTimeMillis()
            )
            FirebaseFirestore.getInstance()
                .collection("users").document(uid)
                .collection("billing").document("subscription")
                .set(payload)
        }
    }

    companion object {
        private const val PREFS_NAME = "streamnext_subscriptions_v1"
        private const val KEY_PLAN = "plan_id"
        private const val KEY_ACTIVE = "active"
        private const val KEY_SINCE = "since_ms"
        private const val KEY_EXPIRES = "expires_ms"
        /** Duración de un periodo de plan (mensual): 30 días. */
        private const val PLAN_DURATION_MS = 30L * 24 * 60 * 60 * 1000
        private const val KEY_RECEIPT = "receipt_id"
        private const val KEY_TEST = "test_purchase"

        @Volatile
        private var instance: SubscriptionManager? = null

        fun get(context: Context): SubscriptionManager =
            instance ?: synchronized(this) {
                instance ?: SubscriptionManager(context).also { instance = it }
            }
    }
}

/** Recibo devuelto por el gateway de cobro. */
data class SubscriptionReceipt(
    val receiptId: String,
    val ok: Boolean,
    val isTest: Boolean
)

/**
 * Contrato de cobro. Intercambiable: hoy [SimulatedBillingGateway], mañana un
 * adapter de Google Play Billing con la misma firma.
 */
interface SubscriptionBillingGateway {
    val isAvailable: Boolean
    suspend fun purchase(plan: SubscriptionPlan, amountMxn: Int): SubscriptionReceipt
}

/**
 * Gateway de prueba: no cobra nada de verdad. Devuelve un recibo simulado con
 * el mismo forma que usaría la tienda, para validar el flujo completo.
 */
class SimulatedBillingGateway(
    private val purchaseDelayMs: Long = 1_200L
) : SubscriptionBillingGateway {

    override val isAvailable: Boolean = true

    override suspend fun purchase(
        plan: SubscriptionPlan,
        amountMxn: Int
    ): SubscriptionReceipt {
        kotlinx.coroutines.delay(purchaseDelayMs)
        val receipt = buildString {
            append("TEST-")
            append(plan.id.uppercase())
            append("-")
            append(System.currentTimeMillis().toString(36))
        }
        return SubscriptionReceipt(
            receiptId = receipt,
            ok = plan.isPaid,
            isTest = true
        )
    }
}