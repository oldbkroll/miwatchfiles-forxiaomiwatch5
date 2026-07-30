package com.example.watchfiles.transfer

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.watchfiles.MainActivity
import com.example.watchfiles.R
import com.example.watchfiles.device.formatBytes
import java.net.Inet4Address
import java.net.NetworkInterface
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.Collections
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class LanTransferService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var startJob: Job? = null
    private var server: LanTransferHttpServer? = null
    private lateinit var notificationManager: NotificationManager

    override fun onCreate() {
        super.onCreate()
        notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(
            NotificationChannel(
                NOTIFICATION_CHANNEL_ID,
                "局域网传输",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val target = intent.getStringExtra(EXTRA_TARGET_DIRECTORY)
                    ?.let { value -> runCatching { Paths.get(value) }.getOrNull() }
                    ?: return START_NOT_STICKY
                startTransfer(target)
            }

            ACTION_STOP -> stopTransfer()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopTransfer(clearState = mutableState.value !is LanTransferState.Failed)
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startTransfer(targetDirectory: Path) {
        stopTransfer(clearState = false)
        mutableState.value = LanTransferState.Starting(targetDirectory)
        startForeground(NOTIFICATION_ID, buildNotification("正在启动局域网传输"))
        startJob = serviceScope.launch {
            if (!Files.isDirectory(targetDirectory) || !Files.isWritable(targetDirectory)) {
                fail(targetDirectory, "当前文件夹不可写，无法接收文件")
                return@launch
            }
            val code = newLanTransferAccessCode()
            val created = LanTransferHttpServer(
                targetDirectory = targetDirectory,
                accessCode = code,
                onFileReceived = ::recordReceivedFile,
                onUploadFailure = ::recordUploadFailure,
                onTransferProgress = ::recordTransferProgress,
            )
            val port = runCatching { created.start() }.getOrElse {
                fail(targetDirectory, "无法启动局域网传输")
                return@launch
            }
            if (!isActive) {
                created.close()
                return@launch
            }
            val urls = localIpv4Addresses().map { address -> "http://$address:$port" }
            if (urls.isEmpty()) {
                created.close()
                fail(targetDirectory, "未检测到可用的局域网 IPv4 地址")
                return@launch
            }
            server = created
            mutableState.value = LanTransferState.Running(
                targetDirectory = targetDirectory,
                browserUrls = urls,
                accessCode = code,
            )
            notificationManager.notify(NOTIFICATION_ID, buildNotification("传输已开启：$port"))
        }
    }

    private fun stopTransfer(clearState: Boolean = true) {
        startJob?.cancel()
        startJob = null
        server?.close()
        server = null
        notificationManager.cancel(NOTIFICATION_ID)
        stopForeground(STOP_FOREGROUND_REMOVE)
        if (clearState) mutableState.value = LanTransferState.Stopped
    }

    private fun fail(targetDirectory: Path, message: String) {
        server?.close()
        server = null
        mutableState.value = LanTransferState.Failed(targetDirectory, message)
        notificationManager.cancel(NOTIFICATION_ID)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun recordReceivedFile(name: String) {
        mutableState.update { current ->
            when (current) {
                is LanTransferState.Running -> current.copy(
                    receivedFileCount = current.receivedFileCount + 1,
                    lastReceivedFileName = name,
                    lastError = null,
                )

                else -> current
            }
        }
    }

    private fun recordUploadFailure(message: String) {
        mutableState.update { current ->
            when (current) {
                is LanTransferState.Running -> current.copy(
                    transferProgress = null,
                    lastError = message,
                )
                else -> current
            }
        }
    }

    private fun recordTransferProgress(progress: LanTransferProgress) {
        mutableState.update { current ->
            when (current) {
                is LanTransferState.Running -> current.copy(
                    transferProgress = progress,
                    lastError = null,
                )

                else -> current
            }
        }
        notificationManager.notify(
            NOTIFICATION_ID,
            buildNotification(
                "${progress.direction.displayName} ${progress.fileName} · " +
                    "${formatBytes(progress.transferredBytes)}/${formatBytes(progress.totalBytes)} (${progress.percent}%)",
            ),
        )
    }

    private fun buildNotification(text: String) = NotificationCompat.Builder(this, NOTIFICATION_CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_app)
        .setContentTitle("WatchFiles 局域网传输")
        .setContentText(text)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setOngoing(true)
        .build()

    companion object {
        private const val ACTION_START = "com.example.watchfiles.transfer.action.START"
        private const val ACTION_STOP = "com.example.watchfiles.transfer.action.STOP"
        private const val EXTRA_TARGET_DIRECTORY = "extra_target_directory"
        private const val NOTIFICATION_CHANNEL_ID = "lan_transfer"
        private const val NOTIFICATION_ID = 1002
        private val mutableState = MutableStateFlow<LanTransferState>(LanTransferState.Stopped)

        private fun localIpv4Addresses(): List<String> = runCatching {
            Collections.list(NetworkInterface.getNetworkInterfaces())
                .asSequence()
                .filter { network -> network.isUp && !network.isLoopback }
                .flatMap { network -> Collections.list(network.inetAddresses).asSequence() }
                .filterIsInstance<Inet4Address>()
                .filterNot { address -> address.isLoopbackAddress || address.isLinkLocalAddress }
                .map { address -> address.hostAddress }
                .distinct()
                .toList()
        }.getOrDefault(emptyList())

        internal val state = mutableState.asStateFlow()

        fun start(context: Context, targetDirectory: Path) {
            val intent = Intent(context, LanTransferService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TARGET_DIRECTORY, targetDirectory.toString())
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, LanTransferService::class.java).apply { action = ACTION_STOP })
        }
    }
}
