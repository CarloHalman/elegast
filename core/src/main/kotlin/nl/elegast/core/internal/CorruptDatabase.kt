package nl.elegast.core.internal

import android.util.Log
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import java.io.File

/**
 * What happens to a database file that SQLite finds damaged. The default of Android deletes it, and with it every
 * text and edit. Here the file is moved aside under a new name and a new empty database is made in its place, so
 * the damaged one can still be read out later. The audio files stay, and the recovery at start makes notes of them.
 * A copy set aside goes once it is older than the age limit of the audio, see [NotePipeline.cleanupAudio].
 */
internal object CorruptDatabase {
    private const val MARK = ".corrupt-"
    private val SIDE_FILES = listOf("", "-wal", "-shm", "-journal")

    /** The damaged databases kept aside at most: older ones go, so repeated damage cannot fill the storage. */
    const val KEPT = 3

    /** Moves the database at [path] and its side files to names with [now] in them, and drops the oldest sets beyond [KEPT]. */
    fun setAside(path: String, now: Long) {
        for (side in SIDE_FILES) {
            val file = File(path + side)
            if (file.exists() && !file.renameTo(File("$path$MARK$now$side"))) {
                // A file that cannot be moved must not stay, or the new database would open on its damage.
                Log.w(LOG_TAG, "The damaged database could not be moved aside and is deleted")
                file.delete()
            }
        }
        val sets = setsAside(path)
        sets.keys.sortedDescending().drop(KEPT).forEach { stamp -> sets.getValue(stamp).forEach { it.delete() } }
    }

    /** Deletes the sets of the database at [path] that were moved aside before [cutoff]. */
    fun deleteSetAsideBefore(path: String, cutoff: Long) {
        setsAside(path).filterKeys { it < cutoff }.values.flatten().forEach { it.delete() }
    }

    /** The files moved aside from the database at [path], by the time in their names. */
    private fun setsAside(path: String): Map<Long, List<File>> {
        val folder = File(path).parentFile ?: return emptyMap()
        val prefix = File(path).name + MARK
        return folder.listFiles().orEmpty().filter { it.name.startsWith(prefix) }
            .groupBy { it.name.removePrefix(prefix).substringBefore('-').toLongOrNull() ?: 0L }
    }
}

/**
 * The open helper callback of Room with one change: damage reported by SQLite moves the file aside, see
 * [CorruptDatabase]. Everything else goes to [inner], which is Room's own callback.
 */
internal class SetAsideOnCorruption(
    private val inner: SupportSQLiteOpenHelper.Callback,
    private val now: () -> Long = System::currentTimeMillis,
) : SupportSQLiteOpenHelper.Callback(inner.version) {
    override fun onConfigure(db: SupportSQLiteDatabase) = inner.onConfigure(db)

    override fun onCreate(db: SupportSQLiteDatabase) = inner.onCreate(db)

    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = inner.onUpgrade(db, oldVersion, newVersion)

    override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = inner.onDowngrade(db, oldVersion, newVersion)

    override fun onOpen(db: SupportSQLiteDatabase) = inner.onOpen(db)

    override fun onCorruption(db: SupportSQLiteDatabase) {
        Log.e(LOG_TAG, "The database is damaged: it is moved aside and a new one is made")
        val path = db.path ?: return
        try {
            db.close()
        } catch (e: Exception) {
            Log.d(LOG_TAG, "A damaged database that does not close is moved aside all the same.", e)
        }
        CorruptDatabase.setAside(path, now())
    }
}

/** The open helper of Android with [SetAsideOnCorruption] in front of Room's callback. */
internal object SetAsideOpenHelperFactory : SupportSQLiteOpenHelper.Factory {
    override fun create(configuration: SupportSQLiteOpenHelper.Configuration): SupportSQLiteOpenHelper =
        FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(configuration.context)
                .name(configuration.name)
                .callback(SetAsideOnCorruption(configuration.callback))
                .noBackupDirectory(configuration.useNoBackupDirectory)
                .allowDataLossOnRecovery(configuration.allowDataLossOnRecovery)
                .build(),
        )
}
