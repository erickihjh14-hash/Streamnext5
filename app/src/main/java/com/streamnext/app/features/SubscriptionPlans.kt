package com.streamnext.app.features

/**
 * Catálogo de planes de suscripción (prueba de monetización).
 *
 * IMPORTANTE: esta prueba NO bloquea ninguna función. Todos los planes dan
 * acceso a lo mismo; el objetivo es medir si el sistema de cobro funciona y
 * si la gente está dispuesta a pagar, no restringir contenido.
 *
 * Lógica pura (sin Android ni red) para poder testsarla igual que el resto
 * del proyecto.
 */
enum class SubscriptionPlan(
    val id: String,
    val title: String,
    /** Precio en pesos mexicanos, mensual. */
    val priceMxn: Int,
    val tagline: String,
    val perks: List<String>
) {
    FREE(
        id = "free",
        title = "Gratis",
        priceMxn = 0,
        tagline = "Todo el catálogo, siempre gratis.",
        perks = listOf(
            "Catálogo completo",
            "Todos los servidores",
            "Interpolación de frames MEMC"
        )
    ),
    LITE(
        id = "lite",
        title = "Lite",
        priceMxn = 5,
        tagline = "Para quien quiere apoyar la app.",
        perks = listOf(
            "Todo lo del plan Gratis",
            "Sin esperas entre servidores",
            "Soporte prioritario"
        )
    ),
    PRO(
        id = "pro",
        title = "Pro",
        priceMxn = 20,
        tagline = "El equilibrio para ver a diario.",
        perks = listOf(
            "Todo lo del plan Lite",
            "Descargas ilimitadas",
            "Subtítulos automáticos"
        )
    ),
    ULTRA(
        id = "ultra",
        title = "Ultra",
        priceMxn = 50,
        tagline = "Máxima calidad y soporte directo.",
        perks = listOf(
            "Todo lo del plan Pro",
            "Calidad máxima forzada",
            "Soporte directo con el desarrollador"
        )
    );

    /** "$5 MXN/mes" / "Gratis". Formato listo para la UI. */
    val priceLabel: String
        get() = if (priceMxn <= 0) "Gratis" else "$$priceMxn MXN/mes"

    val isPaid: Boolean get() = priceMxn > 0

    companion object {

        val PAID: List<SubscriptionPlan> = entries.filter { it.isPaid }

        fun fromId(raw: String?): SubscriptionPlan =
            entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: FREE

        /** ¿Cambiar de [from] a [to] es subir de nivel (o cambiar de plan)? */
        fun isUpgrade(from: SubscriptionPlan, to: SubscriptionPlan): Boolean =
            to.ordinal > from.ordinal

        /**
         * Precio neto al subir de plan (nunca negativo). Prueba simple: se
         * cobra la diferencia, no el total, como hacen las tiendas.
         */
        fun upgradePrice(from: SubscriptionPlan, to: SubscriptionPlan): Int =
            (to.priceMxn - from.priceMxn).coerceAtLeast(0)
    }
}

/**
 * Estado de la suscripción del usuario. Persistido localmente y reflejado en
 * Firestore (best-effort) para que el día que haya cobro real el derecho a
 * acceso sea verificable en servidor.
 */
data class SubscriptionState(
    val plan: SubscriptionPlan = SubscriptionPlan.FREE,
    val isActive: Boolean = false,
    val sinceMs: Long = 0L,
    /** Caducidad del plan activo (epoch ms); 0 = sin caducidad registrada. */
    val expiresAtMs: Long = 0L,
    /** Identificador del recibo (simulado en esta prueba). */
    val receiptId: String = "",
    /** true mientras el gateway es el de prueba. */
    val isTestPurchase: Boolean = true
) {
    val isPaid: Boolean get() = plan.isPaid && isActive && !isExpired
    val isExpired: Boolean
        get() = expiresAtMs > 0L && System.currentTimeMillis() > expiresAtMs

    companion object {
        val NONE = SubscriptionState()
    }
}