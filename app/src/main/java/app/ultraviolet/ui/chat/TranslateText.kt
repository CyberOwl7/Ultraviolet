package app.ultraviolet.ui.chat

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.widget.Toast
import app.ultraviolet.R

/**
 * Translates chat text with a translation app on the phone, which shows the translation over the app (Google
 * Translate's pop-up, DeepL and others that offer "Translate" for selected text): the text goes only to that app.
 * Google Translate first when installed, else the phone's list of apps that work on text, else its share sheet.
 */
object TranslateText {
    private const val GOOGLE_TRANSLATE = "com.google.android.apps.translate"

    fun open(context: Context, text: String) {
        if (text.isBlank()) return
        val process = Intent(Intent.ACTION_PROCESS_TEXT)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_PROCESS_TEXT, text)
            .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
        val tries = listOfNotNull(
            Intent(process).setPackage(GOOGLE_TRANSLATE),
            // Android shows an empty list rather than refusing when no app works on text (seen thanks to <queries>).
            Intent.createChooser(process, context.getString(R.string.translate_choose))
                .takeIf { process.resolveActivity(context.packageManager) != null },
            Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), context.getString(R.string.translate_choose)),
        )
        for (intent in tries) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: ActivityNotFoundException) {
                // the next way
            } catch (_: SecurityException) {
                // the next way
            }
        }
        Toast.makeText(context, R.string.translate_none, Toast.LENGTH_SHORT).show()
    }
}
