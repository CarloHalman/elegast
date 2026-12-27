package nl.elegast.app.screens

import android.app.Application
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** What the merged manifest of the app asks for: the permissions of the app and of every library in it. */
@RunWith(AndroidJUnit4::class)
class ManifestTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test fun theAppAsksForNothingBeyondWhatItUses() {
        val asked = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().toSet()
        val expected = setOf(
            "android.permission.RECORD_AUDIO",
            "android.permission.FOREGROUND_SERVICE",
            "android.permission.FOREGROUND_SERVICE_MICROPHONE",
            "android.permission.FOREGROUND_SERVICE_DATA_SYNC",
            "android.permission.INTERNET",
            // Added by androidx.core for the receivers it registers itself.
            app.packageName + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
        )
        assertEquals(expected.sorted(), asked.sorted())
    }

    @Test fun noLibraryRunsBackgroundJobsOfItsOwn() {
        val flags = PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS
        val info = app.packageManager.getPackageInfo(app.packageName, flags)
        val parts = info.services.orEmpty().map { it.name } + info.receivers.orEmpty().map { it.name } + info.providers.orEmpty().map { it.name }
        assertEquals(emptyList<String>(), parts.filter { it.startsWith("androidx.work.") })
    }

    @Test fun noEmojiFontIsSetUpAtStart() {
        val startup = android.content.ComponentName(app, "androidx.startup.InitializationProvider")
        val initializers = app.packageManager.getProviderInfo(startup, PackageManager.GET_META_DATA).metaData.keySet()
        assertEquals(false, "androidx.emoji2.text.EmojiCompatInitializer" in initializers)
        // Installs the start profiles that Compose and the other libraries ship, which a build that is not debuggable uses.
        assertEquals(true, "androidx.profileinstaller.ProfileInstallerInitializer" in initializers)
    }

    @Test fun onlyTheLauncherScreenIsOpenToOtherApps() {
        val activities = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_ACTIVITIES).activities.orEmpty()
        // Every activity counts, also one a library adds, such as the empty test activity of the Compose test library.
        val exported = activities.filter { it.exported }.map { it.name }
        assertEquals(listOf("nl.elegast.app.MainActivity"), exported)
    }
}
