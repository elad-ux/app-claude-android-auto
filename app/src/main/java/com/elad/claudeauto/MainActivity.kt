package com.elad.claudeauto

import android.Manifest
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * מסך אחד פשוט בטלפון: מצב, חיבור אוטומטי של הווידג'טים, ובדיקה.
 * החיבור בוחר לבד את הווידג'ט ואת כפתור הקול. נשאר רק האישור של אנדרואיד.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var status: TextView
    private lateinit var picker: LinearLayout
    private lateinit var hidden: FrameLayout
    private var previewHost: AppWidgetHost? = null

    /** הווידג'טים שעוד צריך לחבר, לפי הסדר. */
    private val queue = ArrayDeque<String>()
    private var pendingWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var pendingSlot = WidgetVoice.SLOT_CLAUDE

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        prefs = Prefs(this)

        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(pad, pad, pad, pad)
        }

        val version = appVersion(this)
        title = "Claude ברכב · גרסה $version"
        root.addView(text("Claude ברכב · גרסה $version", 22f))
        root.addView(text(
            "ברכב יש כפתור לשיחה קולית עם Claude, וכפתור ל-Claude Duet אם הוא מותקן. " +
                "כל כפתור לוחץ בשקט על הווידג'ט של האפליקציה, בלי שהווידג'ט יופיע במסך הבית."
        ))

        status = text("")
        root.addView(status)
        root.addView(button("חיבור הווידג'טים") { connectMissing() })
        root.addView(button("אישור \"הצגה מעל אפליקציות אחרות\"") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })

        // אם לא נמצא כפתור קול אוטומטית, כאן יופיעו הכפתורים שבווידג'ט לבחירה
        picker = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(picker)

        root.addView(text("בדיקה (מתחילה אחרי 3 שניות)", 18f))
        prefs.targets().forEach { t -> root.addView(button(t.title) { delayedTest(t.id) }) }

        root.addView(text("תקלות", 18f))
        root.addView(button("חיבור מחדש מאפס") {
            WidgetVoice.clear(this, WidgetVoice.SLOT_CLAUDE)
            WidgetVoice.clear(this, WidgetVoice.SLOT_DUET)
            connectMissing()
        })
        root.addView(button("ניקוי היומן") { VoiceLog.clear(this); refreshStatus() })

        // מקום מוסתר שבו הווידג'ט נטען כדי למצוא את כפתור הקול. לא נראה על המסך.
        hidden = FrameLayout(this).apply { alpha = 0f }
        root.addView(hidden, LinearLayout.LayoutParams(1, 1))

        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
        // אנדרואיד 15 מציג את האפליקציה עד הקצוות. שומרים מרווח לשורת הסטטוס ולפס הניווט.
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        } else if (savedInstanceState == null) {
            // פתיחה ראשונה: מתחילים ישר לחבר את מה שחסר
            connectMissing()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1) connectMissing()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    override fun onStop() {
        try { previewHost?.stopListening() } catch (_: Exception) {}
        super.onStop()
    }

    // ---------- חיבור אוטומטי ----------

    private fun slotPackage(slot: String) =
        if (slot == WidgetVoice.SLOT_DUET) prefs.duetPackage else prefs.claudePackage

    private fun slotName(slot: String) = if (slot == WidgetVoice.SLOT_DUET) "Claude Duet" else "Claude"

    private fun installed(pkg: String) = packageManager.getLaunchIntentForPackage(pkg) != null

    /** מחבר כל ווידג'ט שעוד לא מחובר, אחד אחרי השני. */
    private fun connectMissing() {
        queue.clear()
        picker.removeAllViews()
        for (slot in listOf(WidgetVoice.SLOT_CLAUDE, WidgetVoice.SLOT_DUET)) {
            if (installed(slotPackage(slot)) && !isReady(slot)) queue.addLast(slot)
        }
        if (queue.isEmpty()) {
            refreshStatus()
            return
        }
        connectNext()
    }

    private fun isReady(slot: String) =
        WidgetVoice.isConfigured(this, slot) &&
            (WidgetVoice.targetLabel(this, slot).isNotBlank() || WidgetVoice.targetPath(this, slot).isNotBlank())

    private fun connectNext() {
        val slot = queue.removeFirstOrNull() ?: return refreshStatus()
        if (WidgetVoice.isConfigured(this, slot)) {
            // הווידג'ט כבר מחובר, רק צריך למצוא בו את כפתור הקול
            autoPickTarget(slot)
            return
        }
        val info = chooseProvider(slot)
        if (info == null) {
            VoiceLog.add(this, "לא נמצא ווידג'ט של ${slotName(slot)}")
            connectNext()
            return
        }
        bindWidget(slot, info)
    }

    /** בוחר לבד את הווידג'ט: עדיפות לווידג'ט שהשם שלו מדבר על קול, אחרת הראשון. */
    private fun chooseProvider(slot: String): AppWidgetProviderInfo? {
        val list = WidgetVoice.providers(this, slotPackage(slot))
        if (list.isEmpty()) return null
        return list.firstOrNull {
            WidgetVoice.isVoiceLabel(it.loadLabel(packageManager).toString()) ||
                WidgetVoice.isVoiceLabel(it.provider.className)
        } ?: list.first()
    }

    private fun bindWidget(slot: String, info: AppWidgetProviderInfo) {
        WidgetVoice.clear(this, slot)
        val id = WidgetVoice.host(this).allocateAppWidgetId()
        pendingWidgetId = id
        pendingSlot = slot
        if (AppWidgetManager.getInstance(this).bindAppWidgetIdIfAllowed(id, info.provider)) {
            afterBind(id, info)
        } else {
            // אנדרואיד מבקש אישור חד-פעמי לאפליקציה ליצור ווידג'טים
            @Suppress("DEPRECATION")
            startActivityForResult(
                Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider),
                REQ_BIND
            )
        }
    }

    private fun afterBind(id: Int, info: AppWidgetProviderInfo) {
        if (info.configure != null) {
            try {
                WidgetVoice.host(this).startAppWidgetConfigureActivityForResult(this, id, 0, REQ_CONFIGURE, null)
                return
            } catch (e: Exception) {
                VoiceLog.add(this, "מסך ההגדרה של הווידג'ט לא נפתח: ${e.javaClass.simpleName}")
            }
        }
        finishBind(id, info)
    }

    private fun finishBind(id: Int, info: AppWidgetProviderInfo) {
        val slot = pendingSlot
        WidgetVoice.saveWidget(this, slot, id, info.provider)
        pendingWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
        VoiceLog.add(this, "הווידג'ט של ${slotName(slot)} חובר")
        autoPickTarget(slot)
    }

    @Deprecated("startActivityForResult")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val id = pendingWidgetId
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return
        val info = AppWidgetManager.getInstance(this).getAppWidgetInfo(id)
        if (resultCode != RESULT_OK || info == null) {
            try { WidgetVoice.host(this).deleteAppWidgetId(id) } catch (_: Exception) {}
            pendingWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
            queue.clear()
            Toast.makeText(this, "החיבור בוטל", Toast.LENGTH_LONG).show()
            refreshStatus()
            return
        }
        when (requestCode) {
            REQ_BIND -> afterBind(id, info)
            REQ_CONFIGURE -> finishBind(id, info)
        }
    }

    /** טוען את הווידג'ט במקום מוסתר ומוצא בו לבד את כפתור הקול. */
    private fun autoPickTarget(slot: String) {
        try {
            val id = WidgetVoice.widgetId(this, slot)
            val info = AppWidgetManager.getInstance(this).getAppWidgetInfo(id) ?: return connectNext()
            val host = WidgetVoice.host(this).also { previewHost = it }
            host.startListening()
            val v = host.createView(applicationContext, id, info)
            hidden.removeAllViews()
            hidden.addView(v, FrameLayout.LayoutParams(800, 400))
            hidden.postDelayed({
                val all = WidgetVoice.clickables(v)
                val voice = all.firstOrNull { WidgetVoice.isVoiceLabel(it.label) }
                    ?: all.singleOrNull()
                if (voice != null) {
                    WidgetVoice.saveTarget(this, slot, voice.path, voice.label)
                    VoiceLog.add(this, "${slotName(slot)}: נבחר לבד הכפתור \"${voice.label}\"")
                    connectNext()
                } else {
                    showPicker(slot, all)
                }
            }, 600)
        } catch (e: Exception) {
            VoiceLog.add(this, "שגיאה בטעינת הווידג'ט: ${e.javaClass.simpleName}")
            connectNext()
        }
    }

    /** גיבוי בלבד: אם לא ברור איזה כפתור הוא הקול, מבקשים לבחור פעם אחת. */
    private fun showPicker(slot: String, all: List<WidgetVoice.Clickable>) {
        picker.removeAllViews()
        if (all.isEmpty()) {
            VoiceLog.add(this, "${slotName(slot)}: לא נמצאו כפתורים בווידג'ט")
            connectNext()
            return
        }
        picker.addView(text("איזה כפתור בווידג'ט של ${slotName(slot)} פותח שיחה קולית?", 16f))
        all.forEach { c ->
            picker.addView(button(c.label) {
                WidgetVoice.saveTarget(this, slot, c.path, c.label)
                picker.removeAllViews()
                connectNext()
            })
        }
        refreshStatus()
    }

    // ---------- מצב ובדיקה ----------

    private fun delayedTest(id: String) {
        Toast.makeText(this, "מחכה 3 שניות", Toast.LENGTH_SHORT).show()
        status.postDelayed({
            try {
                report(Launcher.launch(this, prefs.target(id)))
            } catch (e: Exception) {
                VoiceLog.add(this, "שגיאה בבדיקה: ${e.javaClass.simpleName}: ${e.message?.take(120)}")
            }
        }, 3000)
    }

    private fun refreshStatus() {
        status.text = buildString {
            append(
                if (Settings.canDrawOverlays(this@MainActivity)) "✓ מותר לפתוח מהרכב"
                else "✗ חסר אישור \"הצגה מעל אפליקציות אחרות\". בלעדיו תקבלו התראה בטלפון במקום פתיחה ישירה"
            )
            for (slot in listOf(WidgetVoice.SLOT_CLAUDE, WidgetVoice.SLOT_DUET)) {
                append('\n')
                append(
                    when {
                        !installed(slotPackage(slot)) -> "– ${slotName(slot)} לא מותקן"
                        isReady(slot) -> "✓ ${slotName(slot)}: מחובר (${WidgetVoice.targetLabel(this@MainActivity, slot)})"
                        else -> "✗ ${slotName(slot)}: לא מחובר. לחצו \"חיבור הווידג'טים\""
                    }
                )
            }
            val log = VoiceLog.lines(this@MainActivity)
            if (log.isNotEmpty()) {
                append("\n\nיומן (החדש למעלה):\n")
                append(log.joinToString("\n"))
            }
        }
    }

    private fun report(result: Launcher.Result) {
        val msg = when (result) {
            Launcher.Result.OPENED -> "נפתח"
            Launcher.Result.NOTIFIED -> "נשלחה התראה (חסר אישור פתיחה מהרקע)"
            Launcher.Result.NOT_FOUND -> "האפליקציה לא נמצאה"
            Launcher.Result.WIDGET_MISSING -> "הווידג'ט לא מחובר"
        }
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        refreshStatus()
    }

    companion object {
        private const val REQ_BIND = 501
        private const val REQ_CONFIGURE = 502
    }

    private fun text(s: String, size: Float = 15f) = TextView(this).apply {
        text = s
        textSize = size
        textDirection = View.TEXT_DIRECTION_RTL
        setPadding(0, 12, 0, 12)
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }
}
