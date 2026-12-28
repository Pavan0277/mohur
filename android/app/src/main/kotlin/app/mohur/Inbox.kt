package app.mohur

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony.Sms
import app.mohur.core.Banks
import app.mohur.core.Channel
import app.mohur.core.Origin
import app.mohur.core.RawAlert
import app.mohur.core.Senders
import app.mohur.core.messageId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** The phone's own texts. Looking at who sent them and opening them are two separate steps. */
object Inbox {
    class Head(val row: Long, val sender: String, val date: Long)

    /** Who and when, newest first. What the texts say is not asked for. */
    fun heads(context: Context, since: Long): List<Head> = buildList {
        context.contentResolver.query(Sms.Inbox.CONTENT_URI, arrayOf(Sms._ID, Sms.ADDRESS, Sms.DATE), "${Sms.DATE} > ?", arrayOf("$since"), "${Sms.DATE} DESC")?.use { c ->
            while (c.moveToNext()) add(Head(c.getLong(0), c.getString(1) ?: continue, c.getLong(2)))
        }
    }

    fun open(context: Context, heads: List<Head>): List<RawAlert> = buildList {
        if (heads.isEmpty()) return@buildList
        context.contentResolver.query(Sms.CONTENT_URI, arrayOf(Sms.ADDRESS, Sms.DATE, Sms.BODY), "${Sms._ID} IN (${heads.joinToString(",") { "${it.row}" }})", null, null)?.use { c ->
            while (c.moveToNext()) {
                val text = c.getString(2) ?: continue; val date = c.getLong(1)
                add(RawAlert(text, c.getString(0), date, messageId(date, text), Channel.Sms, Origin.Imported))
            }
        }
    }

    /** Senders with a registered name that Mohur doesn't know, busiest first. */
    fun strangers(context: Context): List<Pair<String, Int>> =
        heads(context, 0).mapNotNull { h -> Banks.code(h.sender)?.takeIf { !Banks.isPromo(h.sender) && !Senders.knows(h.sender) } }.groupingBy { it }.eachCount().toList().sortedByDescending { it.second }
}

/** Android hands over each new text, even when Mohur is closed. */
class TextReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Sms.Intents.getMessagesFromIntent(intent)?.filterNotNull().orEmpty()
        val sender = parts.firstOrNull()?.displayOriginatingAddress ?: return
        val wait = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                Store.open()
                if (Senders.knows(sender, Store.book.value.ledger.picked)) Store.received(RawAlert(parts.joinToString("") { it.displayMessageBody.orEmpty() }, sender, System.currentTimeMillis()))
            } finally { wait.finish() }
        }
    }
}
