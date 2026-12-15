package com.streamnext.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.streamnext.app.features.SubscriptionManager
import com.streamnext.app.features.SubscriptionPlan
import com.streamnext.app.features.SubscriptionState
import kotlinx.coroutines.launch

/**
 * Hoja de planes (prueba de monetización).
 *
 * Muestra Free / Lite ($5) / Pro ($20) / Ultra ($50) MXN al mes, permite
 * "suscribirse" para validar el flujo completo y volver al plan gratuito.
 * Sin bloqueo de funciones: es una prueba de cobro, no de gating.
 */
@Composable
fun SubscriptionSheet(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val manager = remember { SubscriptionManager.get(context) }
    val subscription by manager.state.collectAsStateWithLifecycle()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var selectedPlan by remember(subscription.plan) {
        mutableStateOf(
            SubscriptionPlan.PAID.firstOrNull { it != subscription.plan }
                ?: SubscriptionPlan.LITE
        )
    }
    var isProcessing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Star,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Planes y suscripción",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (subscription.isPaid) {
                            "Plan activo: ${subscription.plan.title} · ${subscription.plan.priceLabel}"
                        } else {
                            "Plan activo: Gratis"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "PRUEBA DE MONETIZACIÓN: el cobro está simulado, no se " +
                        "realiza ningún cargo real y ninguna función depende del plan. " +
                        "Sirve para validar el sistema antes de publicarlo.",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp)
                )
            }

            Text(
                text = "Elige un plan",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            SubscriptionPlan.entries.forEach { plan ->
                PlanCard(
                    plan = plan,
                    isActive = plan == subscription.plan && subscription.isActive,
                    isSelected = plan == selectedPlan,
                    onSelect = { selectedPlan = plan }
                )
            }

            val amount = SubscriptionPlan.upgradePrice(subscription.plan, selectedPlan)
            Button(
                onClick = {
                    if (isProcessing) return@Button
                    isProcessing = true
                    message = null
                    scope.launch {
                        val result = manager.purchase(selectedPlan)
                        isProcessing = false
                        message = if (result.isSuccess) {
                            "Suscripción de prueba activa: ${selectedPlan.title} " +
                                "(${selectedPlan.priceLabel})."
                        } else {
                            "No se pudo completar la suscripción de prueba."
                        }
                    }
                },
                enabled = !isProcessing && selectedPlan != subscription.plan,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("subscription_confirm_button")
            ) {
                if (isProcessing) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.size(8.dp))
                    Text("Procesando…")
                } else {
                    val label = if (selectedPlan == subscription.plan && subscription.isPaid) {
                        "Plan actual"
                    } else if (amount > 0) {
                        "Suscribirme por $${amount} MXN/mes"
                    } else {
                        "Suscribirme"
                    }
                    Text(label)
                }
            }

            if (subscription.isPaid) {
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            manager.cancel()
                            message = "Suscripción cancelada. Volviste al plan Gratis."
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("subscription_cancel_button")
                ) {
                    Text("Cancelar suscripción")
                }
            }

            message?.let { text ->
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("subscription_message")
                )
            }

            Text(
                text = "Pagos seguros cuando se publique: Google Play Billing " +
                    "(MXN, mensual, cancelable en cualquier momento).",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }
    }
}

@Composable
private fun PlanCard(
    plan: SubscriptionPlan,
    isActive: Boolean,
    isSelected: Boolean,
    onSelect: () -> Unit
) {
    val border = when {
        isActive -> MaterialTheme.colorScheme.primary
        isSelected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
        else -> MaterialTheme.colorScheme.outline
    }
    Surface(
        color = if (isSelected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        },
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(if (isSelected) 2.dp else 1.dp, border),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable { onSelect() }
            .testTag("subscription_plan_${plan.id}")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = plan.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (isActive) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "Plan activo",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Text(
                text = plan.priceLabel,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = plan.tagline,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            plan.perks.forEach { perk ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(modifier = Modifier.size(4.dp))
                    Text(
                        text = "· $perk",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/** Resumen compacto del plan para la cabecera de Inicio. */
@Composable
fun SubscriptionBadge(
    subscription: SubscriptionState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
        shape = RoundedCornerShape(999.dp),
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable { onClick() }
            .testTag("subscription_badge")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Star,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = if (subscription.isPaid) {
                    subscription.plan.title
                } else {
                    "Planes"
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}