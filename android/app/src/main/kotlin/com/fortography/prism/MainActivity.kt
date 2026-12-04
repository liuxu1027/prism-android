package com.fortography.prism

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.fortography.prism.service.PrismDownloadService
import com.fortography.prism.ui.PrismRootScreen
import com.fortography.prism.ui.PrismViewModel
import com.fortography.prism.ui.theme.PrismTheme
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val viewModel by viewModels<PrismViewModel> {
        PrismViewModel.Factory((application as PrismApp).bridge)
    }

    private var sharedIncomingUrl by mutableStateOf<String?>(null)

    // All-files-access prompt: shown at most once per app run.
    private var storagePromptShown = false
    private var lastUsingPublic: Boolean? = null

    private val requestNotificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestPostNotificationsIfNeeded()
        handleIncomingIntent(intent)

        // Start ForegroundService whenever any task is actively downloading
        lifecycleScope.launch {
            (application as PrismApp).bridge.snapshot.collectLatest { snap ->
                if (snap.tasks.any { it.status == "downloading" }) {
                    PrismDownloadService.ensureRunning(this@MainActivity)
                }
            }
        }

        setContent {
            val darkTheme by viewModel.darkTheme.collectAsState()
            val accent by viewModel.accent.collectAsState()
            PrismTheme(darkTheme = darkTheme, accent = accent) {
                PrismRootScreen(
                    viewModel = viewModel,
                    initialSharedUrl = sharedIncomingUrl,
                    onClearSharedUrl = { sharedIncomingUrl = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        // The user may have granted/revoked all-files access in system
        // settings while away: re-resolve the download folder.
        applyStorageAccessState()
    }

    /**
     * Re-resolves the download folder (public Downloads/Prism when all-files
     * access is held, app-private dir otherwise) and tells the user when it
     * changed. On Android 11+ without the grant, offers a one-time prompt to
     * open the system settings page.
     */
    private fun applyStorageAccessState() {
        val app = application as PrismApp
        val wasPublic = lastUsingPublic
        app.refreshDownloadDir()
        val isPublic = app.usingPublicDownloads
        lastUsingPublic = isPublic
        if (wasPublic != null && wasPublic != isPublic) {
            Toast.makeText(
                this,
                if (isPublic) "已获得全部文件访问权限，下载保存到 Download/Prism" else "全部文件访问权限已撤销，下载保存到应用私有目录",
                Toast.LENGTH_LONG,
            ).show()
        }
        if (!isPublic && !storagePromptShown && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            storagePromptShown = true
            showStorageAccessDialog()
        }
    }

    private fun showStorageAccessDialog() {
        AlertDialog.Builder(this)
            .setTitle("需要全部文件访问权限")
            .setMessage(
                "要把下载保存到公共的 Download/Prism 文件夹，需要在系统设置里授予“全部文件访问权限”。" +
                    "不授权也可以用，下载会保存到应用私有目录（卸载应用时会一起删除）",
            )
            .setPositiveButton("去授权") { _, _ -> openAllFilesAccessSettings() }
            .setNegativeButton("暂不") { _, _ ->
                Toast.makeText(this, "下载将保存到应用私有目录", Toast.LENGTH_LONG).show()
            }
            .show()
    }

    private fun openAllFilesAccessSettings() {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName"),
            )
        } else {
            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
        }
        runCatching { startActivity(intent) }.onFailure {
            runCatching {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        when (intent?.action) {
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim()
                if (!text.isNullOrBlank()) {
                    if (text.startsWith("magnet:?")) {
                        viewModel.addMagnet(text)
                    } else {
                        sharedIncomingUrl = text
                    }
                }
            }
            Intent.ACTION_VIEW -> {
                val data = intent.dataString?.trim()
                if (!data.isNullOrBlank()) {
                    if (data.startsWith("magnet:?")) {
                        viewModel.addMagnet(data)
                    } else {
                        sharedIncomingUrl = data
                    }
                }
            }
        }
    }

    private fun requestPostNotificationsIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                requestNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}
