package app.ultraviolet.ui.common

import android.content.Context
import android.content.Intent

/** Android's share sheet with [text] (a link, a report), under [title] where the sheet shows one. */
fun shareText(context: Context, text: String, title: String? = null) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    runCatching { context.startActivity(Intent.createChooser(send, title)) }
}
