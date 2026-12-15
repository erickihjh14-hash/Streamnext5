package com.streamnext.app.data.extractor

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.streamnext.app.data.extractor.StreamWarmupPlanner.WarmupContext

/**
 * Ajustes de pre-resolución a nivel de proceso (el eslabón que faltaba).
 *
 * Problema: [VideoStreamExtractor] decidía si precalentar con un contexto por
 * instancia que arrancaba DESACTIVADO, y nadie lo activaba nunca. Resultado:
 * el prewarm estaba cableado pero apagado, así que el usuario no veía ninguna
 * mejora en la velocidad.
 *
 * Ahora es un ajuste de proceso: se fija UNA vez al arrancar la app leyendo la
 * conectividad real (WiFi vs datos móviles + ahorro de datos), y todas las
 * instancias del extractor lo respetan.
 */
object StreamWarmupSettings {

    @Volatile
    private var context: WarmupContext = WarmupContext(warmupEnabled = false)

    @Volatile
    private var prefs: SharedPreferences? = null

    /**
     * Lee la preferencia persistida del usuario (permitir prewarm en datos
     * móviles). Llamar una vez al arrancar, antes de [refreshFromConnectivity].
     */
    fun init(appContext: Context) {
        if (prefs != null) return
        prefs = appContext.applicationContext.getSharedPreferences(
            "stream_warmup_settings", Context.MODE_PRIVATE
        )
        if (prefs?.getBoolean("mobile_allowed", false) == true) {
            context = context.copy(warmupEnabled = true)
        }
    }

    /** ¿El usuario autorizó explícitamente precalentar en datos móviles? */
    fun mobileAllowed(): Boolean = prefs?.getBoolean("mobile_allowed", false) ?: false

    /** Persiste la autorización y reevalúa la conectividad real al momento. */
    fun setMobileAllowed(appContext: Context, allowed: Boolean) {
        if (prefs == null) init(appContext)
        prefs?.edit()?.putBoolean("mobile_allowed", allowed)?.apply()
        refreshFromConnectivity(appContext)
    }

    /** Contexto actual (seguro de leer desde cualquier hilo). */
    fun current(): WarmupContext = context

    /** Fija el contexto a mano (tests, o una preferencia del usuario). */
    fun update(ctx: WarmupContext) {
        context = ctx
    }

    /**
     * Lee la conectividad REAL del dispositivo y decide si se puede precalentar.
     *
     * Regla: en WiFi sí; en datos móviles NO (solo si el usuario lo fuerza a
     * mano con [update], p. ej. un ajuste explícito). Si algo falla al leer, se
     * queda desactivado (nunca se queman datos por error). Antes esto ponía
     * warmupEnabled=true siempre: en móvil sin ahorro el prewarm quedaba
     * encendido contra su propia documentación y competía con la reproducción.
     */
    fun refreshFromConnectivity(appContext: Context) {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            context = context.copy(warmupEnabled = false)
            return
        }
        val isWifi = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val network = cm.activeNetwork ?: return@runCatching false
                val caps = cm.getNetworkCapabilities(network) ?: return@runCatching false
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
            } else {
                @Suppress("DEPRECATION")
                cm.activeNetworkInfo?.type == ConnectivityManager.TYPE_WIFI
            }
        }.getOrDefault(false)

        val isDataSaver = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                cm.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
            } else {
                false
            }
        }.getOrDefault(false)

        context = WarmupContext(
            isLowEnd = context.isLowEnd,
            isWifi = isWifi,
            isDataSaver = isDataSaver,
            warmupEnabled = isWifi || mobileAllowed()
        )
    }

    /** Parte pura: decide el contexto final desde las señales medidas. */
    fun contextFromSignals(
        isWifi: Boolean,
        isDataSaver: Boolean,
        isLowEnd: Boolean = false,
        warmupEnabled: Boolean = true
    ): WarmupContext = WarmupContext(isLowEnd, isWifi, isDataSaver, warmupEnabled)
}