package com.elad.claudeauto

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/** פותח את Claude (או Claude Duet) בטלפון. */
object Launcher {
    private const val TAG = "ClaudeAuto"
    private const val CHANNEL_ID = "open_claude"
    private const val NOTIFICATION_ID = 42

    enum class Result {
        /** נשלחה פקודת פתיחה והרשאת הפתיחה ברקע קיימת. */
        OPENED,
        /** אין הרשאה לפתוח ברקע, נשלחה התראה בטלפון. */
        NOTIFIED,
        /** האפליקציה לא מותקנת או שהקישור לא תקין. */
        NOT_FOUND,
        /** שירות הנגישות כבוי בהגדרות, לכן נפתח רק Claude. */
        SERVICE_OFF,
        /** השירות מסומן כפעיל אבל המערכת עצרה אותו, לכן נפתח רק Claude. */
        SERVICE_STOPPED,
        /** הווידג'ט עוד לא חובר באפליקציה בטלפון. */
        WIDGET_MISSING,
    }

    fun buildIntent(context: Context, target: Target): Intent? {
        val intent: Intent? = if (target.intentUri.isNotBlank()) {
            try {
                Intent.parseUri(target.intentUri, Intent.URI_INTENT_SCHEME).also {
                    if (it.`package` == null && it.component == null && target.packageName.isNotBlank()) {
                        it.setPackage(target.packageName)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Bad intent URI: ${target.intentUri}", e)
                null
            }
        } else if (target.packageName.isNotBlank()) {
            context.packageManager.getLaunchIntentForPackage(target.packageName)
        } else {
            null
        }
        return intent?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    }

    fun launch(context: Context, target: Target): Result {
        val app = context.applicationContext
        if (target.id == Prefs.ID_VOICE_WIDGET || target.id == Prefs.ID_DUET_WIDGET) {
            val slot = if (target.id == Prefs.ID_DUET_WIDGET) WidgetVoice.SLOT_DUET else WidgetVoice.SLOT_CLAUDE
            VoiceLog.add(app, "נלחץ \"${target.title}\"")
            if (!WidgetVoice.isConfigured(app, slot)) {
                VoiceLog.add(app, "הווידג'ט ($slot) לא מחובר. חברו אותו באפליקציה בטלפון")
                return Result.WIDGET_MISSING
            }
            return try {
                app.startActivity(
                    Intent(app, WidgetTapActivity::class.java)
                        .putExtra(WidgetTapActivity.EXTRA_SLOT, slot)
                        .addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or
                                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                        )
                )
                Result.OPENED
            } catch (e: Exception) {
                VoiceLog.add(app, "פתיחת הווידג'ט נכשלה: ${e.javaClass.simpleName}")
                Result.NOT_FOUND
            }
        }
        if (target.id == Prefs.ID_DUET) {
            val prefs = Prefs(app)
            val service = VoiceTapService.instance
            if (service != null) {
                // פותח את Claude Duet ולוחץ על כפתור הקול שבתוכו
                service.startVoiceInApp(prefs.duetPackage)
                return Result.OPENED
            }
            VoiceLog.add(app, "Claude Duet: שירות הנגישות לא רץ, נפתח רק Claude Duet")
            val opened = launch(app, prefs.target(Prefs.ID_DUET_PLAIN))
            return if (opened == Result.OPENED) Result.SERVICE_OFF else opened
        }
        if (target.id == Prefs.ID_VOICE) {
            val prefs = Prefs(app)
            val service = VoiceTapService.instance
            if (service != null) {
                // שירות הנגישות לוחץ בשבילך: לחיצה ארוכה על Claude > "Start voice"
                service.startVoice(prefs.claudePackage)
                return Result.OPENED
            }
            // השירות לא רץ: פותחים את Claude כרגיל ומסבירים למה
            val enabled = voiceServiceEnabledInSettings(app)
            VoiceLog.add(
                app,
                if (enabled) "נלחץ \"שיחה קולית\", אבל המערכת עצרה את שירות הנגישות. נפתח רק Claude"
                else "נלחץ \"שיחה קולית\", אבל שירות הנגישות כבוי בהגדרות. נפתח רק Claude"
            )
            val opened = launch(app, prefs.target(Prefs.ID_CLAUDE))
            if (opened != Result.OPENED) return opened
            return if (enabled) Result.SERVICE_STOPPED else Result.SERVICE_OFF
        }
        val intent = buildIntent(app, target) ?: return Result.NOT_FOUND
        return start(app, target, intent)
    }

    private fun start(app: Context, target: Target, intent: Intent): Result {
        // בלי ההרשאה, אנדרואיד חוסם בשקט פתיחת מסך מהרקע. לכן שולחים גם התראה.
        val canStartFromBackground = Settings.canDrawOverlays(app)
        try {
            app.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "No app handles this intent", e)
            return Result.NOT_FOUND
        } catch (e: Exception) {
            Log.w(TAG, "startActivity failed", e)
            notify(app, target, intent)
            return Result.NOTIFIED
        }
        if (!canStartFromBackground) {
            notify(app, target, intent)
            return Result.NOTIFIED
        }
        return Result.OPENED
    }

    private fun notify(context: Context, target: Target, intent: Intent) {
        val nm = NotificationManagerCompat.from(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "פתיחת Claude", NotificationManager.IMPORTANCE_HIGH
            )
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val pending = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(target.title)
            .setContentText("לחצו כאן כדי לפתוח")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        try {
            nm.notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "No notification permission", e)
        }
    }
}
