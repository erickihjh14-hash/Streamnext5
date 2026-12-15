package com.streamnext.app.data.downloads

import android.app.Notification
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import com.streamnext.app.R

@OptIn(UnstableApi::class)
class CineHubDownloadService : DownloadService(
    FOREGROUND_NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    DOWNLOAD_CHANNEL_ID,
    R.string.download_channel_name,
    R.string.download_channel_description
) {

    private var notificationHelper: DownloadNotificationHelper? = null

    override fun getDownloadManager(): DownloadManager {
        return DownloadCacheHolder.getDownloadManager(this)
    }

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(
        downloads: MutableList<Download>,
        notMetRequirements: Int
    ): Notification {
        val helper = notificationHelper ?: DownloadNotificationHelper(
            this,
            DOWNLOAD_CHANNEL_ID
        ).also { notificationHelper = it }

        val activeTitle = downloads
            .firstOrNull { it.state == Download.STATE_DOWNLOADING || it.state == Download.STATE_QUEUED }
            ?.request
            ?.data
            ?.let { bytes ->
                runCatching { bytes.toString(Charsets.UTF_8) }.getOrNull()
            }
            ?.takeIf { it.isNotBlank() }
            ?: "Descargando contenido offline"

        return helper.buildProgressNotification(
            this,
            android.R.drawable.stat_sys_download,
            null,
            activeTitle,
            downloads,
            notMetRequirements
        )
    }

    companion object {
        const val DOWNLOAD_CHANNEL_ID = "streamnext_downloads"
        const val FOREGROUND_NOTIFICATION_ID = 7401
    }
}
