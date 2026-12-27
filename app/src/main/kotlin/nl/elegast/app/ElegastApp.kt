package nl.elegast.app

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import nl.elegast.core.Elegast

class ElegastApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        // The core starts and the widgets are updated off the main thread, so neither holds up the first frame. A screen
        // that needs the core before it is ready waits for it there.
        scope.launch {
            val elegast = Elegast.get(this@ElegastApp)
            elegast.recordingState.collect { HomeWidgets.update(this@ElegastApp, it) }
        }
    }
}
