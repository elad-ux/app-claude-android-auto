package com.elad.claudeauto

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.ComponentName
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

    /** חבילת העוזר הדיגיטלי שנבחר בטלפון, אם אנדרואיד מאפשר לקרוא אותה. */
    fun defaultAssistantPackage(context: Context): String? = try {
        Settings.Secure.getString(context.contentResolver, "assistant")
            ?.takeIf { it.isNotBlank() }
            ?.let { ComponentName.unflattenFromString(it)?.packageName }
    } catch (e: Exception) {
        null
    }

    /**
     * ניסיונות לפתוח ישר מצב קולי, לפי הסדר:
     * 1. ASSIST של אפליקציית Claude (כמו לחיצה ארוכה כשהיא העוזר הדיגיטלי)
     * 2. VOICE_COMMAND של אפליקציית Claude
     * 3. ASSIST / VOICE_COMMAND של העוזר הדיגיטלי שנבחר בטלפון, אם הוא Claude או Duet
     * לא שולחים ASSIST כללי, כי הוא עלול לפתוח את Google Assistant במקום Claude.
     */
    fun voiceIntents(context: Context, prefs: Prefs): List<Intent> {
        val allowed = listOf(prefs.claudePackage, prefs.duetPackage).filter { it.isNotBlank() }
        val packages = buildList {
            addAll(allowed)
            defaultAssistantPackage(context)?.let { if (it in allowed && it !in this) add(it) }
        }.distinct()
        return packages.flatMap { pkg ->
            listOf(
                Intent(Intent.ACTION_ASSIST).setPackage(pkg),
                Intent(Intent.ACTION_VOICE_COMMAND).setPackage(pkg),
            )
        }.map { it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    }

    /** מה מהניסיונות למעלה קיים בטלפון הזה (למסך הבדיקה). */
    fun voiceDiagnostics(context: Context, prefs: Prefs): String = buildString {
        val pm = context.packageManager
        append("עוזר דיגיטלי בטלפון: ").append(defaultAssistantPackage(context) ?: "לא ידוע").append('\n')
        voiceIntents(context, prefs).forEach { i ->
            val action = i.action?.substringAfterLast('.')
            val ok = i.resolveActivity(pm) != null
            append(if (ok) "✓ " else "✗ ").append(i.`package`).append(" ").append(action).append('\n')
        }
    }

    fun launch(context: Context, target: Target): Result {
        val app = context.applicationContext
        if (target.id == Prefs.ID_VOICE) {
            val prefs = Prefs(app)
            val voice = voiceIntents(app, prefs).firstOrNull { it.resolveActivity(app.packageManager) != null }
            if (voice != null) {
                Log.i(TAG, "Voice launch via ${voice.`package`} ${voice.action}")
                val r = start(app, target, voice)
                if (r != Result.NOT_FOUND) return r
            }
            // אין דרך קולית: פותחים את Claude כרגיל
            return launch(app, prefs.target(Prefs.ID_CLAUDE))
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
