package nl.elegast.core.internal

import android.content.Context

/** The normal build measures nothing. The bench build has its own copy of this file with a recording probe. */
internal fun createSpeechProbe(context: Context): SpeechProbe = SpeechProbe.None
