package com.abrah.nightmare.api

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import com.abrah.nightmare.R
import com.abrah.nightmare.agent.AgentTools
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger

/**
 * ⭐⭐ A question of the Local API's for the PERSON, as a notification with buttons: the chat's own question
 * (`AgentSession.ask`) for a caller that has no chat.
 *
 * ⚠⚠ Why not a `confirm` field: the caller is a program, and what it was told to delete, replace or download can come from
 * text it read online. A program that says yes to its own question is no question. Only a tap on the phone counts, as in the chat.
 *
 * ⚠ No answer is a no ([WAIT_MS]), and so is a swipe. ⚠ With notifications off nobody can be asked: refused, saying so.
 * ⚠ The receiver lives only while a question waits, so a tap on an old notification does nothing.
 */
class PhoneAsk(private val ctx: Context, private val waitMs: Long = WAIT_MS) {

    /** Blocks until a button is tapped. Returns one of [options]; throws a 403 when nobody answered. Never on the main thread. */
    fun ask(question: String, options: List<String>): String {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, ctx.getString(R.string.api_ask_channel), NotificationManager.IMPORTANCE_HIGH),
        )
        if (!nm.areNotificationsEnabled() || nm.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) {
            throw ApiError(403, "the person has to allow this on the phone, and Dayhare's notifications are off there. Turn them on in Android's settings, or do it in the app: $question")
        }
        val id = next.incrementAndGet()
        val said = CompletableFuture<String>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.getIntExtra(ID, -1) == id) said.complete(i.getStringExtra(OPTION).orEmpty())
            }
        }
        ContextCompat.registerReceiver(ctx, receiver, IntentFilter(ACTION), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            nm.notify(TAG, id, notification(id, question, options))
            return said.get(waitMs, TimeUnit.MILLISECONDS).takeIf { it in options } ?: AgentTools.CANCEL
        } catch (e: TimeoutException) {
            throw ApiError(403, "nobody answered on the phone within ${waitMs / 1000} s, so nothing was done. The question was: $question")
        } finally {
            nm.cancel(TAG, id)
            runCatching { ctx.unregisterReceiver(receiver) }
        }
    }

    private fun notification(id: Int, question: String, options: List<String>): Notification {
        // ⚠ A request code per button: extras do not tell two PendingIntents apart, and Delete would have carried Cancel's.
        fun says(option: String, k: Int) = PendingIntent.getBroadcast(
            ctx, id * BUTTONS + k, Intent(ACTION).setPackage(ctx.packageName).putExtra(ID, id).putExtra(OPTION, option),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setContentTitle(ctx.getString(R.string.api_ask_title))
            .setContentText(question)
            .setStyle(Notification.BigTextStyle().bigText(question))
            .setTimeoutAfter(waitMs)
            .setDeleteIntent(says(AgentTools.CANCEL, BUTTONS - 1))
            .apply { options.forEachIndexed { k, o -> addAction(Notification.Action.Builder(null, AgentTools.label(ctx, o), says(o, k)).build()) } }
            .build()
    }

    companion object {
        internal const val CHANNEL = "api_ask"
        internal const val TAG = "api_ask"
        private const val ACTION = "com.abrah.nightmare.api.ANSWER"
        private const val ID = "id"
        private const val OPTION = "option"
        /** ⚠ More than any question's options: the last is the swipe. */
        private const val BUTTONS = 8
        /** ⭐ Long enough to reach for the phone, short of what an HTTP client waits. */
        const val WAIT_MS = 120_000L
        private val next = AtomicInteger()
    }
}
