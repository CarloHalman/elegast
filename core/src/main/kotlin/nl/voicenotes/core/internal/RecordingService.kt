package nl.voicenotes.core.internal

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import nl.voicenotes.core.R
import nl.voicenotes.core.RecordingState

/**
 * Keeps the app in the foreground while it records, transcribes or fetches the model, and stops itself when that is
 * done. While recording it holds the microphone type, otherwise the data sync type.
 */
internal class RecordingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val engine = Engine.get(applicationContext)
        when (intent?.action) {
            ACTION_STOP -> engine.stop()
            ACTION_RECORD -> {
                enterForeground(HostStatus(RecordingState.Starting, 0, engine.modelState.value))
                engine.beginRecording()
            }
            else -> enterForeground(HostStatus(RecordingState.Idle, 1, engine.modelState.value))
        }
        if (watcher == null) {
            watcher = scope.launch {
                engine.hostStatus.collect { status ->
                    if (!status.busy) {
                        stopSelf()
                    } else {
                        enterForeground(status)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun enterForeground(status: HostStatus) {
        val type = if (status.recording != RecordingState.Idle) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(status), type)
    }

    private fun notification(status: HostStatus): Notification {
        val recording = status.recording
        val text = when {
            recording != RecordingState.Idle -> getString(R.string.notification_recording)
            status.queued > 0 -> getString(R.string.notification_transcribing, status.queued)
            else -> getString(R.string.notification_downloading)
        }
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
        if (recording is RecordingState.Recording) {
            builder.setUsesChronometer(true).setWhen(recording.startedAtMillis).setShowWhen(true)
        }
        if (recording != RecordingState.Idle) {
            val stop = PendingIntent.getService(this, 1, actionIntent(this, ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(0, getString(R.string.notification_stop), stop)
        }
        return builder.build()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW))
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "recording"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_RECORD = "nl.voicenotes.core.RECORD"
        private const val ACTION_STOP = "nl.voicenotes.core.STOP"
        private const val ACTION_HOST = "nl.voicenotes.core.HOST"

        private fun actionIntent(context: Context, action: String) = Intent(context, RecordingService::class.java).setAction(action)

        fun recordIntent(context: Context) = actionIntent(context, ACTION_RECORD)

        /** Starts the service for background work. Android may refuse this from the background, and then the work still runs. */
        fun ensureRunning(context: Context) {
            try {
                ContextCompat.startForegroundService(context, actionIntent(context, ACTION_HOST))
            } catch (_: RuntimeException) {
            }
        }
    }
}
