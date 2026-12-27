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

    @Test fun theIconsAreTheHerbWithAThemedLayer() {
        assertEquals(nl.elegast.app.R.mipmap.ic_launcher, app.applicationInfo.icon)
        val icon = app.getDrawable(nl.elegast.app.R.mipmap.ic_launcher_round) as android.graphics.drawable.AdaptiveIconDrawable
        // The themed icon of Android 13 and later needs the one colour layer.
        assertEquals(true, icon.monochrome != null)
        val tile = app.packageManager.getServiceInfo(android.content.ComponentName(app, nl.elegast.app.QuickNoteTileService::class.java), 0)
        assertEquals(nl.elegast.app.R.drawable.ic_tile_herb, tile.icon)
    }

    @Test fun theTileIsNotAnActiveTileSoThePanelAlwaysAsksItForItsState() {
        // An active tile is bound only when the app asks, and kept its idle text while a note recorded. A plain tile is bound each time the panel shows it.
        val tile = app.packageManager.getServiceInfo(
            android.content.ComponentName(app, nl.elegast.app.QuickNoteTileService::class.java),
            PackageManager.GET_META_DATA,
        )
        assertEquals(false, tile.metaData?.containsKey("android.service.quicksettings.ACTIVE_TILE") ?: false)
    }

    @Test fun onlyTheLauncherScreenIsOpenToOtherApps() {
        val activities = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_ACTIVITIES).activities.orEmpty()
        // Every activity counts, also one a library adds, such as the empty test activity of the Compose test library.
        val exported = activities.filter { it.exported }.map { it.name }
        assertEquals(listOf("nl.elegast.app.MainActivity"), exported)
    }
}
