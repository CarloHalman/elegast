package nl.elegast.app

import androidx.compose.runtime.Composable

/** The bench build shows the bench screen, reached from Settings. */
internal object BenchSeam {
    const val ENABLED = true

    @Composable
    fun Screen(onBack: () -> Unit) = BenchScreen(onBack)
}
