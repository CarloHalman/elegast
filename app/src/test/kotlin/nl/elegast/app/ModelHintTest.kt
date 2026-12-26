package nl.elegast.app

import nl.elegast.core.ModelState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelHintTest {
    @Test
    fun aReadyModelNeedsNoHint() {
        assertNull(modelHint(ModelState.Ready(1)))
    }

    @Test
    fun aRunningDownloadOrImportSaysItIsDownloading() {
        val downloading = modelHint(ModelState.Downloading(10, 100))
        assertEquals(R.string.hint_model_downloading, downloading)
        assertEquals(downloading, modelHint(ModelState.Unpacking(10, 100)))
    }

    @Test
    fun aMissingOrFailedModelPointsToSettings() {
        val missing = modelHint(ModelState.Missing)
        assertEquals(R.string.hint_model_missing, missing)
        assertEquals(missing, modelHint(ModelState.Failed("no network")))
        assertNotEquals(missing, modelHint(ModelState.Downloading(0, 0)))
    }
}
