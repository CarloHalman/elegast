package nl.elegast.app

import android.content.Context
import nl.elegast.core.FailureReason
import nl.elegast.core.ShareProblem

/**
 * The text of a failure in the language of the phone. The core gives a code and raw English text for the log: only the
 * code is used here. A null or unknown code gives a plain "something went wrong". [args] fill the texts that name
 * something, [count] the ones that count notes.
 */
fun failureText(context: Context, reason: FailureReason?, args: List<String> = emptyList(), count: Int = 0): String {
    val r = context.resources
    return when (reason) {
        FailureReason.NO_NETWORK -> r.getString(R.string.fail_no_network)
        FailureReason.SERVER_ERROR -> r.getString(R.string.fail_server)
        FailureReason.NO_SPACE -> r.getString(R.string.fail_no_space)
        FailureReason.TOO_LARGE -> r.getString(R.string.fail_too_large)
        FailureReason.BAD_DOWNLOAD -> r.getString(R.string.fail_bad_download)
        FailureReason.CANNOT_INSTALL -> r.getString(R.string.fail_cannot_install)
        FailureReason.MODEL_MISSING -> r.getString(R.string.fail_model_missing)
        FailureReason.RECORDING_STOPPED -> r.getString(R.string.fail_recording_stopped)
        FailureReason.RECORDING_NOT_STARTED -> r.getString(R.string.fail_recording_not_started)
        FailureReason.AUDIO_MISSING -> r.getString(R.string.fail_audio_missing)
        FailureReason.NO_SPEAKER_LABELS -> r.getString(R.string.fail_no_labels)
        FailureReason.TRANSCRIPTION_CRASHED -> r.getQuantityString(R.plurals.fail_transcription_crashed, count, count)
        FailureReason.SAVE_FAILED -> r.getString(R.string.fail_save)
        FailureReason.TAG_NEEDS_LABEL -> r.getString(R.string.fail_tag_needs_label)
        FailureReason.TAG_GONE -> r.getString(R.string.fail_tag_gone)
        FailureReason.ALIAS_EMPTY -> r.getString(R.string.fail_alias_empty)
        FailureReason.ALIAS_TAKEN -> r.getString(R.string.fail_alias_taken, args.getOrElse(0) { "" }, args.getOrElse(1) { "" })
        FailureReason.MAIN_ALIAS_STAYS -> r.getString(R.string.fail_main_alias)
        FailureReason.EXPORT_NO_NOTES -> r.getString(R.string.fail_export_no_notes)
        FailureReason.EXPORT_NOTHING_CHOSEN -> r.getString(R.string.fail_export_nothing_chosen)
        FailureReason.EXPORT_NO_AUDIO -> r.getString(R.string.fail_export_no_audio)
        FailureReason.EXPORT_NOT_TRANSCRIBED -> r.getQuantityString(R.plurals.export_not_transcribed, count, count)
        FailureReason.EXPORT_AUDIO_MISSING -> r.getQuantityString(R.plurals.fail_export_audio_missing, count, count)
        FailureReason.EXPORT_AUDIO_NO_SPACE -> r.getQuantityString(R.plurals.fail_export_audio_no_space, count, count)
        FailureReason.UNKNOWN, null -> r.getString(R.string.fail_unknown)
    }
}

fun failureText(context: Context, problem: ShareProblem): String = failureText(context, problem.reason, count = problem.count)
