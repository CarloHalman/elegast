package nl.elegast.app

import androidx.compose.runtime.saveable.listSaver
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import nl.elegast.core.NoteFilter
import nl.elegast.core.NoteMode
import nl.elegast.core.NoteStatus
import android.content.Context

/** What the filter menu of the library holds. Every part is optional. */
data class LibraryFilter(
    val tagIds: Set<String> = emptySet(),
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    /** The library picks one mode, the export screen several. Empty means every mode. */
    val modes: Set<NoteMode> = emptySet(),
    /** Language codes such as `en`, one from the library and several from the export screen. Empty means every language. */
    val languages: Set<String> = emptySet(),
) {
    /** How many parts are set. A date range counts as one. */
    val activeCount: Int
        get() = listOf(tagIds.isNotEmpty(), from != null || to != null, modes.isNotEmpty(), languages.isNotEmpty()).count { it }

    /** The filter as plain values that survive a rotation and the app being stopped in the background. */
    fun toSaved(): List<Any> = listOf(ArrayList(tagIds), from?.toString().orEmpty(), to?.toString().orEmpty(), modes.map { it.name }, ArrayList(languages))

    fun toCore(): NoteFilter = NoteFilter(
        fromDate = from,
        toDate = to,
        modes = modes,
        tagIds = tagIds,
        languages = languages,
    )

    companion object {
        /** Gives back a filter from [toSaved]. */
        fun fromSaved(saved: List<Any?>): LibraryFilter = LibraryFilter(
            tagIds = (saved[0] as List<*>).filterIsInstance<String>().toSet(),
            from = (saved[1] as String).ifEmpty { null }?.let { LocalDate.parse(it) },
            to = (saved[2] as String).ifEmpty { null }?.let { LocalDate.parse(it) },
            modes = (saved[3] as List<*>).filterIsInstance<String>().map { NoteMode.valueOf(it) }.toSet(),
            languages = (saved[4] as List<*>).filterIsInstance<String>().toSet(),
        )

        val Saver = listSaver<LibraryFilter, Any>(save = { it.toSaved() }, restore = { fromSaved(it) })
    }
}

/**
 * The name of a language code in the language of the screen, capitalised for it: `nl` is Dutch on an English screen,
 * Nederlands on a Dutch one and Neerlandés on a Spanish one. Every screen names languages this one way.
 */
fun languageName(context: Context, code: String): String = languageName(code, screenLocale(context))

fun languageName(code: String, screen: Locale): String {
    val name = Locale.forLanguageTag(code).getDisplayName(screen)
    return if (name.isBlank() || name.equals(code, ignoreCase = true)) code.uppercase(Locale.ROOT) else name.replaceFirstChar { it.titlecase(screen) }
}

/** The language the screens are written in: the phone language when the app has its texts, else English. */
fun screenLocale(context: Context): Locale = Locale.forLanguageTag(context.getString(R.string.screen_language))

private fun weekdayDay() = DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault())
private fun dayOnly() = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault())

/** Today, Yesterday, a weekday with date, or a full date for another year. Uses the zone the note was made in. */
fun dayLabel(context: Context, createdAtMillis: Long, utcOffsetSeconds: Int, now: Long, zone: ZoneId): String {
    val made = Instant.ofEpochMilli(createdAtMillis).atOffset(ZoneOffset.ofTotalSeconds(utcOffsetSeconds)).toLocalDate()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when {
        made == today -> context.getString(R.string.day_today)
        made == today.minusDays(1) -> context.getString(R.string.day_yesterday)
        made.year == today.year -> made.format(weekdayDay())
        else -> made.format(dayOnly())
    }
}

private val hourMinute = DateTimeFormatter.ofPattern("HH:mm")

/** For example `1 note` or `3 notes`. */
fun noteCount(context: Context, count: Int): String = context.resources.getQuantityString(R.plurals.note_count, count, count)

/** The title of a note in the list, or what the note waits for while it has none. */
fun listTitle(context: Context, title: String, status: NoteStatus): String = title.ifEmpty {
    when (status) {
        NoteStatus.RECORDING -> context.getString(R.string.title_recording)
        NoteStatus.DONE -> context.getString(R.string.title_no_speech)
        else -> context.getString(R.string.title_pending)
    }
}

fun timeLabel(createdAtMillis: Long, utcOffsetSeconds: Int): String =
    Instant.ofEpochMilli(createdAtMillis).atOffset(ZoneOffset.ofTotalSeconds(utcOffsetSeconds)).format(hourMinute)

/** The day and the time of a note, for example `Today 14:07`, in the zone the note was made in. */
fun dayTimeLabel(context: Context, createdAtMillis: Long, utcOffsetSeconds: Int, now: Long): String =
    dayLabel(context, createdAtMillis, utcOffsetSeconds, now, ZoneId.systemDefault()) + " " + timeLabel(createdAtMillis, utcOffsetSeconds)

/** A date shown for a filter field, for example `14 Dec 2026`. */
fun filterDate(context: Context, date: LocalDate?): String = date?.format(dayOnly()) ?: context.getString(R.string.filter_any)

/** The date picker works in UTC midnight. */
fun LocalDate.toPickerMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

fun pickerMillisToDate(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

/** A range with its dates in order: when the end is before the start the two swap. */
fun orderedRange(from: LocalDate?, to: LocalDate?): Pair<LocalDate?, LocalDate?> =
    if (from != null && to != null && to < from) to to from else from to to
