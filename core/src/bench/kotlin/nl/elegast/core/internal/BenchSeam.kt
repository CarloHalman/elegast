package nl.elegast.core.internal

import android.content.Context
import nl.elegast.core.bench.BenchProbe

/** The bench build records every reading and applies the tuning the owner chose. */
internal fun createSpeechProbe(context: Context): SpeechProbe = BenchProbe.install(context)
