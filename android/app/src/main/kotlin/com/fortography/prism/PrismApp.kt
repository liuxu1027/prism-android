package com.fortography.prism

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import android.os.Environment
import com.fortography.prism.bridge.PrismBridge
import java.io.File

class PrismApp : Application() {
    lateinit var bridge: PrismBridge
        private set

    /** The folder new downloads go to. */
    lateinit var downloadDir: File
        private set

    /** True when [downloadDir] is the public Downloads/Prism folder. */
    var usingPublicDownloads: Boolean = false
        private set

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()

        val dataDir = File(filesDir, "prism-core").apply { mkdirs() }
        val (dir, isPublic) = resolveDownloadDir()
        downloadDir = dir
        usingPublicDownloads = isPublic

        bridge = PrismBridge(
            dataDir = dataDir.absolutePath,
            defaultDownloadDir = dir.absolutePath,
        )
    }

    /**
     * Re-decide the download folder after the all-files-access grant changes
     * (called from MainActivity.onResume). Updates the Rust core so new
     * downloads follow the new location; existing items keep their own paths.
     */
    fun refreshDownloadDir() {
        val (dir, isPublic) = resolveDownloadDir()
        downloadDir = dir
        usingPublicDownloads = isPublic
        bridge.setDefaultDownloadDir(dir.absolutePath)
    }

    /**
     * Always the public Downloads/Prism folder. Needs MANAGE_EXTERNAL_STORAGE
     * (Android 11+) or WRITE_EXTERNAL_STORAGE (Android 10 and below);
     * MainActivity guides the user to grant it.
     */
    @Suppress("DEPRECATION")
    private fun resolveDownloadDir(): Pair<File, Boolean> {
        val public = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "Prism",
        ).apply { mkdirs() }
        return public to true
    }

    private fun createNotificationChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val activeChannel = NotificationChannel(
                CHANNEL_ACTIVE,
                "Active Downloads",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Shows multi-connection download progress and speed"
            }
            val doneChannel = NotificationChannel(
                CHANNEL_COMPLETE,
                "Completed Downloads",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Notifies when a file finishes downloading"
            }
            nm.createNotificationChannels(listOf(activeChannel, doneChannel))
        }
    }

    companion object {
        const val CHANNEL_ACTIVE = "prism_active"
        const val CHANNEL_COMPLETE = "prism_complete"
    }
}
