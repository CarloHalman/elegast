package nl.elegast.app

import androidx.compose.runtime.Composable

/** The normal build has no bench screen. The bench build has its own copy of this file. */
internal object BenchSeam {
    const val ENABLED = false

    @Composable
    @Suppress("UNUSED_PARAMETER")
    fun Screen(onBack: () -> Unit) = Unit
}
