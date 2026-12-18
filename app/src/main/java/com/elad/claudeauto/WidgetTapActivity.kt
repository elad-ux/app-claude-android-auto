package com.elad.claudeauto

import android.app.Activity
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout

/**
 * מסך שקוף ובלתי נראה: מארח את הווידג'ט של Claude בלי להציג אותו,
 * לוחץ על הכפתור שנבחר ונסגר. שום דבר לא מופיע במסך הבית.
 */
class WidgetTapActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private var host: AppWidgetHost? = null
    private var hostView: AppWidgetHostView? = null
    private var finished = false
    private var slot = WidgetVoice.SLOT_CLAUDE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        slot = intent.getStringExtra(EXTRA_SLOT) ?: WidgetVoice.SLOT_CLAUDE
        // מוצגים גם מעל מסך הנעילה, ומדליקים את המסך
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        val km = getSystemService(KeyguardManager::class.java)
        if (km != null && km.isKeyguardLocked) {
            // הטלפון נעול: מבקשים מהמערכת לבטל את הנעילה. עם Smart Lock פעיל זה עובר בלי החלקה וקוד.
            VoiceLog.add(this, "הטלפון נעול: מבקש לבטל את הנעילה")
            handler.postDelayed({
                if (!started) fail("הנעילה לא בוטלה תוך 20 שניות. צריך Smart Lock פעיל, או לפתוח את הטלפון")
            }, 20_000)
            km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
                override fun onDismissSucceeded() {
                    VoiceLog.add(this@WidgetTapActivity, "✓ הנעילה בוטלה")
                    startTap()
                }
                override fun onDismissCancelled() = fail("ביטול הנעילה בוטל")
                override fun onDismissError() = fail("המערכת לא הסכימה לבטל את הנעילה")
            })
        } else {
            startTap()
        }
    }

    private var started = false

    private fun startTap() {
        if (started || finished) return
        started = true
        try {
            val id = WidgetVoice.widgetId(this, slot)
            val info = AppWidgetManager.getInstance(this).getAppWidgetInfo(id)
            if (info == null) {
                fail("הווידג'ט לא מחובר. חברו אותו באפליקציה בטלפון")
                return
            }
            val h = WidgetVoice.host(this).also { host = it }
            h.startListening()
            val v = h.createView(applicationContext, id, info)
            v.alpha = 0f
            hostView = v
            setContentView(FrameLayout(this).apply {
                addView(v, FrameLayout.LayoutParams(800, 400))
            })
            tryTap(0)
        } catch (e: Exception) {
            fail("שגיאה בווידג'ט: ${e.javaClass.simpleName}: ${e.message?.take(120)}")
        }
    }

    private fun tryTap(attempt: Int) {
        if (finished) return
        val v = hostView ?: return fail("אין תצוגת ווידג'ט")
        val target = WidgetVoice.findTarget(v, WidgetVoice.targetPath(this, slot), WidgetVoice.targetLabel(this, slot))
        if (target == null) {
            if (attempt < 10) {
                handler.postDelayed({ tryTap(attempt + 1) }, 150)
            } else {
                fail("לא מצאתי את הכפתור בווידג'ט")
            }
            return
        }
        try {
            target.view.performClick()
            VoiceLog.add(this, "✓ נלחץ \"${target.label}\" בווידג'ט ($slot)")
        } catch (e: Exception) {
            return fail("הלחיצה על הווידג'ט נכשלה: ${e.javaClass.simpleName}")
        }
        finishSoon()
    }

    private fun fail(message: String) {
        if (finished) return
        VoiceLog.add(this, message)
        // גיבוי: פותחים את האפליקציה כרגיל, בלי שיחה קולית
        try {
            val prefs = Prefs(this)
            val id = if (slot == WidgetVoice.SLOT_DUET) Prefs.ID_DUET_PLAIN else Prefs.ID_CLAUDE
            Launcher.launch(this, prefs.target(id))
            VoiceLog.add(this, "נפתחה האפליקציה בלי שיחה קולית")
        } catch (e: Exception) {
            VoiceLog.add(this, "גם הפתיחה הרגילה נכשלה: ${e.javaClass.simpleName}")
        }
        finishSoon()
    }

    private fun finishSoon() {
        if (finished) return
        finished = true
        handler.postDelayed({ finish() }, 300)
    }

    companion object {
        const val EXTRA_SLOT = "slot"
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try { host?.stopListening() } catch (_: Exception) {}
        super.onDestroy()
    }
}
