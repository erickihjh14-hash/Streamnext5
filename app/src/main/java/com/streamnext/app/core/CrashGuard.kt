package com.streamnext.app.core

import android.content.Context
import android.content.Intent
import android.os.Process
import com.google.firebase.crashlytics.FirebaseCrashlytics
import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Guardián global de crash (aditivo, no toca ningún flujo existente):
 *
 * - Si ocurre una excepción no capturada (incluidas las de hilos de fondo, que
 *   Android trata como muerte del proceso), guarda el stack trace completo.
 * - Reinicia la app automáticamente en vez de dejarla muerta: el usuario vuelve
 *   al Inicio en ~1 s y el progreso guardado permite reanudar donde iba.
 * - Al siguiente arranque, la UI muestra el diagnóstico con botón de copiar
 *   para poder reportarlo y corregirlo en la siguiente versión.
 *
 * Protección contra bucle: si el crash se repite durante el reinicio (3 veces
 * seguidas), deja de reiniciar y delega al handler por defecto del sistema.
 */
object CrashGuard {

    private const val PREFS_NAME = "streamnext_crash_guard_v1"
    private const val KEY_REPORT = "last_crash_report"
    private const val KEY_PENDING = "pending_report"
    private const val KEY_CONSECUTIVE = "consecutive_crashes"
    private const val MAX_CONSECUTIVE_RESTARTS = 3
    const val MAX_REPORT_CHARS = 6_000

    private val installing = AtomicBoolean(false)
    private val restarting = AtomicBoolean(false)

    @Volatile
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    fun install(context: Context) {
        if (!installing.compareAndSet(false, true)) return
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        val appContext = context.applicationContext
        // Crashlytics: recopilación activa en producción. Con este handler
        // puesto, el handler por defecto de Crashlytics ya no se ejecuta, así
        // que el reporte se manda explícitamente como no-mortal más abajo.
        runCatching {
            FirebaseCrashlytics.getInstance().setCrashlyticsCollectionEnabled(true)
        }
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            handle(appContext, thread, throwable)
        }
    }

    private fun handle(context: Context, thread: Thread, throwable: Throwable) {
        if (!restarting.compareAndSet(false, true)) {
            previousHandler?.uncaughtException(thread, throwable)
            return
        }
        val report = formatCrashReport(
            threadName = thread.name,
            throwable = throwable,
            timestampMs = System.currentTimeMillis()
        )
        // Traza completa a Crashlytics (no-mortal: la app se reinicia sola,
        // pero el fallo queda registrado con el stack real).
        runCatching { FirebaseCrashlytics.getInstance().recordException(throwable) }
        val prefs = runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull()
        val consecutive = (prefs?.getInt(KEY_CONSECUTIVE, 0) ?: 0) + 1
        runCatching {
            prefs?.edit()
                ?.putString(KEY_REPORT, report.take(MAX_REPORT_CHARS))
                ?.putBoolean(KEY_PENDING, true)
                ?.putInt(KEY_CONSECUTIVE, consecutive)
                ?.commit()
        }
        if (consecutive > MAX_CONSECUTIVE_RESTARTS) {
            // Bucle de crash en arranque: no reiniciar en cadena; muerte limpia.
            previousHandler?.uncaughtException(thread, throwable)
            return
        }
        runCatching {
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                context.startActivity(launch)
            }
        }
        // Pequeña espera para que el arranque del nuevo proceso tome el foco.
        runCatching { Thread.sleep(600L) }
        Process.killProcess(Process.myPid())
    }

    /** Marca un arranque sano: si la app llega a pintar sin crash previo, la racha se corta. */
    fun markHealthyStart(context: Context) {
        runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putInt(KEY_CONSECUTIVE, 0).apply()
        }
    }

    fun hasPendingReport(context: Context): Boolean = runCatching {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_PENDING, false)
    }.getOrDefault(false)

    fun consumePendingReport(context: Context): String? {
        val prefs = runCatching {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }.getOrNull() ?: return null
        if (!prefs.getBoolean(KEY_PENDING, false)) return null
        val report = prefs.getString(KEY_REPORT, null)
        prefs.edit().putBoolean(KEY_PENDING, false).apply()
        return report
    }

    fun formatCrashReport(threadName: String, throwable: Throwable, timestampMs: Long): String {
        val sw = StringWriter()
        val pw = PrintWriter(sw)
        throwable.printStackTrace(pw)
        pw.flush()
        return buildString {
            append("StreamNext5 crash report\n")
            append("timestamp=").append(timestampMs).append('\n')
            append("thread=").append(threadName).append('\n')
            append(sw.toString())
        }
    }
}
