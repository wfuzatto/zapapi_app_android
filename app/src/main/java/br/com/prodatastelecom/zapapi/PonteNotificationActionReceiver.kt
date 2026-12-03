package br.com.prodatastelecom.zapapi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Handles quick reply and mark-as-read actions from a messaging-style notification. */
class PonteNotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val conversationId = intent.getStringExtra(EXTRA_CONVERSATION_ID)
            ?.takeIf { it.isNotBlank() } ?: return
        val action = intent.action ?: return
        val reply = if (action == ACTION_REPLY) {
            RemoteInput.getResultsFromIntent(intent)
                ?.getCharSequence(KEY_REPLY_TEXT)?.toString()?.trim()
                ?.takeIf { it.isNotBlank() } ?: return
        } else null

        if (action != ACTION_REPLY && action != ACTION_MARK_READ) return
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val api = PonteApi(SecureSession(appContext), ServerConfigStore(appContext))
                if (reply != null) api.send(conversationId, reply)
                val readThrough = api.markConversationRead(conversationId)
                PonteMessagingService.applyReadThrough(appContext, conversationId, readThrough)
            } catch (_: Exception) {
                // Keep the notification when the backend cannot confirm the action.
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_REPLY = "br.com.prodatastelecom.zapapi.NOTIFICATION_REPLY"
        const val ACTION_MARK_READ = "br.com.prodatastelecom.zapapi.NOTIFICATION_MARK_READ"
        const val EXTRA_CONVERSATION_ID = "notification_conversation_id"
        const val KEY_REPLY_TEXT = "notification_reply_text"
    }
}
