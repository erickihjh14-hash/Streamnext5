package com.streamnext.app.features

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import org.json.JSONObject

/**
 * Avisos de episodios nuevos (función 2): guarda el conteo conocido por serie
 * y notifica SOLO cuando crece (detectado en [EpisodeUpdateDetector]).
 * Se evalúa al abrir el detalle de una serie — sin WorkManager ni polling:
 * cero gasto en segundo plano, estándar simple del proyecto.
 */
object NewEpisodeNotifier {

    private const val CHANNEL_ID = "nuevos_episodios"
    private const val PREFS_NAME = "streamnext_episode_counts"
    private const val KEY_COUNTS_JSON = "counts_json"

    fun init(context: Context) {
        prefs(context) // inicializa el archivo en primer plano
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            if (nm?.getNotificationChannel(CHANNEL_ID) == null) {
                nm?.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "Episodios nuevos",
                        NotificationManager.IMPORTANCE_DEFAULT
                    ).apply { description = "Avisos cuando una serie que sigues estrena episodios" }
                )
            }
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun knownCounts(context: Context): Map<String, Int> {
        val raw = prefs(context).getString(KEY_COUNTS_JSON, null) ?: return emptyMap()
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
        return buildMap {
            for (key in obj.keys()) put(key, obj.optInt(key, 0))
        }
    }

    /** Guarda conteos actuales fusionados con los conocidos (nunca decrece). */
    fun recordCounts(context: Context, current: Map<String, Int>) {
        val merged = knownCounts(context).toMutableMap()
        current.forEach { (key, count) ->
            val prev = merged[key] ?: 0
            if (count > prev) merged[key] = count
        }
        prefs(context).edit().putString(KEY_COUNTS_JSON, JSONObject(merged).toString()).apply()
    }

    fun notifyNewEpisodes(context: Context, updates: List<EpisodeUpdateDetector.Update>) {
        if (updates.isEmpty()) return
        val iconRes = context.applicationInfo.icon.takeIf { it != 0 }
            ?: android.R.drawable.ic_dialog_info
        updates.take(3).forEachIndexed { index, update ->
            val body = if (update.newEpisodes == 1) {
                "Hay 1 episodio nuevo (${update.currentCount} en total)."
            } else {
                "Hay ${update.newEpisodes} episodios nuevos (${update.currentCount} en total)."
            }
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(iconRes)
                .setContentTitle("Episodio nuevo: ${update.title}")
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            runCatching {
                NotificationManagerCompat.from(context)
                    .notify(10_000 + index, notification)
            }
        }
    }
}
