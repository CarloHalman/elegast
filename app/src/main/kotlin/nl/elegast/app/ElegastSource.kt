package nl.elegast.app

import android.content.Context
import android.os.SystemClock
import nl.elegast.core.Elegast

/** Where the activities get the core from. A test sets [override] to a fake, so no native code is loaded. */
internal object ElegastSource {
    @Volatile
    var override: Elegast? = null

    fun get(context: Context): Elegast = override ?: Elegast.get(context)
}

/** The time the timers on the record screen and the tag step read. A test sets [source] to its own clock. */
internal object AppClock {
    @Volatile
    var source: () -> Long = System::currentTimeMillis

    fun now(): Long = source()

    /**
     * Time since the phone started, which no clock change moves. It spans the end of the app's process but not a reboot.
     * Ages that must not depend on the wall clock read this, such as the tile request.
     */
    @Volatile
    var elapsedSource: () -> Long = SystemClock::elapsedRealtime

    fun elapsed(): Long = elapsedSource()
}
