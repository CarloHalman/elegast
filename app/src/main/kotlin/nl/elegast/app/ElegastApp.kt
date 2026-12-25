package nl.elegast.app

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import nl.elegast.core.Elegast

class ElegastApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        val elegast = Elegast.get(this)
        scope.launch {
            elegast.recordingState.collect { QuickNoteWidget.update(this@ElegastApp, it) }
        }
    }
}
