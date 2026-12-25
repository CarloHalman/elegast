package nl.voicenotes.core.internal

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Runs the audio retention once a day. */
internal class AudioCleanupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        Engine.get(applicationContext).cleanupAudio()
        return Result.success()
    }

    companion object {
        private const val NAME = "audio-cleanup"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<AudioCleanupWorker>(1, TimeUnit.DAYS).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
