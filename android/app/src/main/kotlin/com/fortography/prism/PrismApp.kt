package com.fortography.prism

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import com.fortography.prism.bridge.PrismBridge
import java.io.File

class PrismApp : Application() {
    lateinit var bridge: PrismBridge
        private set

    /** The folder new downloads go to. */
    var downloadDir: File
        private set

    /** True when [downloadDir] is the public Downloads/Prism folder. */
    var usingPublicDownloads: Boolean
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
     * Public Downloads/Prism when the app may write there, otherwise the
     * app-private external files dir (needs no permission, but is deleted
     * together with the app on uninstall).
     *
     * Android 11+: only with MANAGE_EXTERNAL_STORAGE (all-files access).
     * Android 10 and below: only with WRITE_EXTERNAL_STORAGE.
     */
    @Suppress("DEPRECATION")
    private fun resolveDownloadDir(): Pair<File, Boolean> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) {
                val public = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    "Prism",
                ).apply { mkdirs() }
                return public to true
            }
        } else if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            val public = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                "Prism",
            ).apply { mkdirs() }
            return public to true
        }
        val base = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: File(filesDir, "Downloads")
        val private = File(base, "Prism").apply { mkdirs() }
        return private to false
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
