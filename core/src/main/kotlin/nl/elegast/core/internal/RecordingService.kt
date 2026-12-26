package nl.elegast.core.internal

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import nl.elegast.core.ModelState
import nl.elegast.core.R
import nl.elegast.core.RecordingState

/**
 * What the foreground service shows: it keeps running while any of this is going on. Queued notes count only while a
 * model is there or on its way: without one they wait in the database, and a service kept for them would run for days
 * until the system stops it, which can also block the next recording from starting.
 */
internal data class HostStatus(
    val recording: RecordingState,
    val queued: Int,
    val model: ModelState,
    /** Android ended the time for background work: queued notes and the model wait, a recording still runs. */
    val paused: Boolean = false,
    /** The speaker models of meeting mode: their download keeps the service on like the speech model's. */
    val speakers: ModelState = ModelState.Missing,
) {
    private val modelBusy get() = model.isBusy || speakers.isBusy

    private val ModelState.isBusy get() = this is ModelState.Downloading || this is ModelState.Unpacking

    val busy: Boolean
        get() = recording != RecordingState.Idle || (!paused && (modelBusy || (queued > 0 && model is ModelState.Ready)))

    /** A recording holds the microphone type whatever else runs: without it the microphone records silence once the screen is off. */
    val foregroundType: Int
        get() = if (recording != RecordingState.Idle) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
}

/**
 * Keeps the app in the foreground while it records, transcribes or fetches the model, and stops itself when that is
 * done. While recording it holds the microphone type, otherwise the data sync type.
 */
internal class RecordingService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watcher: Job? = null

    /** The type this service is in the foreground with, or 0 before it is. */
    private var foregroundType = 0

    /** The newest start. Stopping with it does nothing when a newer start, such as a new recording, came in meanwhile. */
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val engine = Engine.get(applicationContext)
        lastStartId = startId
        when (intent?.action) {
            ACTION_STOP -> engine.stop()
            ACTION_RECORD -> if (show(HostStatus(RecordingState.Starting, 0, engine.modelState.value))) engine.beginRecording()
            // Background work can start while a recording runs: the recording keeps the microphone type.
            else -> show(HostStatus(engine.recordingState.value, 1, engine.modelState.value))
        }
        if (watcher == null) {
            watcher = scope.launch { engine.hostStatus.collect(::update) }
        } else {
            // The last status may have tried to stop with an older start, and a start that finds no work brings no new
            // status: a fresh one decides, so the service never stays on with nothing to do.
            scope.launch { update(engine.hostStatus.first()) }
        }
        return START_NOT_STICKY
    }

    private fun update(status: HostStatus) {
        if (status.busy) show(status) else stopSelf(lastStartId)
    }

    /**
     * Enters the foreground only when the type changes: each call checks the type again, so a status update only redraws
     * the notification. False when Android refuses the foreground: the work that needed it is called off, and the status
     * that follows stops the service.
     */
    private fun show(status: HostStatus): Boolean {
        val type = status.foregroundType
        if (type == foregroundType) {
            getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(status))
            return true
        }
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(status), type)
        } catch (e: RuntimeException) {
            // Android 15 refuses data sync once its daily time is used up, and the microphone is refused from the background.
            Log.w(TAG, "The foreground was refused", e)
            val engine = Engine.get(applicationContext)
            if (type == ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) engine.cancelStart() else engine.pauseBackgroundWork()
            return false
        }
        foregroundType = type
        return true
    }

    /**
     * Android 15 ends data sync work after about 6 hours a day and wants the service stopped within seconds. The note
     * being read goes back to the queue, and the queue goes on when the user next records, retries or loads the model.
     * A recording holds the microphone type, which has no such limit.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        if (foregroundType == ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) return
        Engine.get(applicationContext).pauseBackgroundWork()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        foregroundType = 0
        stopSelf(lastStartId)
    }

    private fun notification(status: HostStatus): Notification {
        val recording = status.recording
        val text = when {
            recording != RecordingState.Idle -> getString(R.string.notification_recording)
            status.speakers.let { it is ModelState.Downloading || it is ModelState.Unpacking } -> getString(R.string.notification_downloading_speakers)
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
        (status.speakers as? ModelState.Downloading)?.takeIf { recording == RecordingState.Idle && it.bytesTotal > 0 }?.let {
            builder.setProgress(PROGRESS_STEPS, (PROGRESS_STEPS * it.bytesDone / it.bytesTotal).toInt(), false)
        }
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
        private const val TAG = "Elegast"
        private const val CHANNEL_ID = "recording"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_RECORD = "nl.elegast.core.RECORD"
        private const val ACTION_STOP = "nl.elegast.core.STOP"
        private const val ACTION_HOST = "nl.elegast.core.HOST"
        private const val PROGRESS_STEPS = 1000

        private fun actionIntent(context: Context, action: String) = Intent(context, RecordingService::class.java).setAction(action)

        fun recordIntent(context: Context) = actionIntent(context, ACTION_RECORD)

        /** Starts the service for background work. False when Android refuses it, as it may from the background. */
        fun ensureRunning(context: Context): Boolean = try {
            ContextCompat.startForegroundService(context, actionIntent(context, ACTION_HOST))
            true
        } catch (_: RuntimeException) {
            false
        }
    }
}
