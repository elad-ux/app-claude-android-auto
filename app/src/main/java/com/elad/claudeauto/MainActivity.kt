package com.elad.claudeauto

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** מסך הגדרות בטלפון: הרשאות, איזו אפליקציה לפתוח, וכפתורי בדיקה. */
class MainActivity : AppCompatActivity() {

    private lateinit var prefs: Prefs
    private lateinit var status: TextView
    private lateinit var claudePkg: EditText
    private lateinit var claudeIntent: EditText
    private lateinit var duetPkg: EditText
    private lateinit var duetIntent: EditText
    private lateinit var found: LinearLayout
    /** מה שמוצג בטלפון לכל ווידג'ט: Claude ו-Claude Duet. */
    private class SlotUi(val status: TextView, val buttons: LinearLayout, val preview: android.widget.FrameLayout)
    private val slotUi = mutableMapOf<String, SlotUi>()
    private var pendingWidgetId = android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID
    private var pendingSlot = WidgetVoice.SLOT_CLAUDE
    private var previewHost: android.appwidget.AppWidgetHost? = null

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
            "באנדרואיד אוטו תופיע אפליקציה בשם \"Claude ברכב\". לחיצה על \"דבר עם Claude\" " +
                "פותחת את Claude בטלפון. \"שיחה קולית עם Claude\" עושה בשבילך לחיצה ארוכה על האייקון של Claude במסך הבית ובוחרת Start voice. " +
                "השאירו את האייקון של Claude בעמוד הראשון של מסך הבית או בשורה התחתונה."
        ))

        status = text("")
        root.addView(status)
        root.addView(button("אישור \"הצגה מעל אפליקציות אחרות\" (נדרש לפתיחה מהרכב)") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })

        root.addView(button("הפעלת שירות הנגישות (פעם אחת)") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(button("אם הנגישות חסומה: פרטי אפליקציה > ⋮ > אפשר הגדרות מוגבלות") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        })
        root.addView(button("רענון מצב") { refreshStatus() })
        root.addView(button("ניקוי היומן") { VoiceLog.clear(this); refreshStatus() })

        root.addView(text("Claude", 18f))
        claudePkg = field("שם חבילה", prefs.claudePackage)
        claudeIntent = field("קישור/Intent אופציונלי (ריק = פתיחה רגילה)", prefs.claudeIntent)
        root.addView(claudePkg)
        root.addView(claudeIntent)

        root.addView(text("Claude Duet (אופציונלי)", 18f))
        duetPkg = field("שם חבילה", prefs.duetPackage)
        duetIntent = field("קישור/Intent אופציונלי", prefs.duetIntent)
        root.addView(duetPkg)
        root.addView(duetIntent)

        root.addView(button("שמירה") { save(); Toast.makeText(this, "נשמר", Toast.LENGTH_SHORT).show() })
        root.addView(button("חיפוש אפליקציות Claude בטלפון") { findClaudeApps() })
        found = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(found)

        root.addView(text("הדרך המהירה: דרך ווידג'ט", 18f))
        root.addView(text(
            "האפליקציה מחזיקה בתוכה את הווידג'ט, בלי להציג אותו במסך הבית, ולוחצת עליו כשלוחצים ברכב על כפתור עם המילה \"ווידג'ט\". " +
                "חיבור חד-פעמי לכל אפליקציה: בוחרים ווידג'ט, מאשרים פעם אחת \"לאפשר יצירת ווידג'טים\", ואז בוחרים את כפתור השיחה הקולית. " +
                "עושים את זה רק כשהרכב עומד."
        ))
        addSlotSection(root, WidgetVoice.SLOT_CLAUDE, "Claude", Prefs.ID_VOICE_WIDGET)
        addSlotSection(root, WidgetVoice.SLOT_DUET, "Claude Duet", Prefs.ID_DUET_WIDGET)
        root.addView(button("ניסוי: פתיחת Claude עם בקשה לשיחה קולית") { tryDirectVoice() })

        root.addView(text("בדיקת הכפתורים שברכב (כל בדיקה מתחילה אחרי 3 שניות)", 18f))
        prefs.targets().forEach { t ->
            root.addView(button("בדיקה: ${t.title}") { save(); delayedTest(t.id) })
        }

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
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        showWidgets()
    }

    override fun onStop() {
        try { previewHost?.stopListening() } catch (_: Exception) {}
        super.onStop()
    }

    // ---------- ווידג'ט ----------

    private fun addSlotSection(root: LinearLayout, slot: String, name: String, carId: String) {
        root.addView(text("ווידג'ט של $name", 16f))
        val ui = SlotUi(
            text(""),
            LinearLayout(this).apply { orientation = LinearLayout.VERTICAL },
            android.widget.FrameLayout(this),
        )
        slotUi[slot] = ui
        root.addView(ui.status)
        root.addView(button("חיבור לווידג'ט של $name (פעם אחת)") { pickWidget(slot) })
        root.addView(ui.buttons)
        root.addView(ui.preview)
        root.addView(button("ניתוק הווידג'ט של $name") { WidgetVoice.clear(this, slot); showWidget(slot) })
    }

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

    private fun slotPackage(slot: String) =
        if (slot == WidgetVoice.SLOT_DUET) prefs.duetPackage else prefs.claudePackage

    private fun slotName(slot: String) = if (slot == WidgetVoice.SLOT_DUET) "Claude Duet" else "Claude"

    private fun pickWidget(slot: String) {
        val list = WidgetVoice.providers(this, slotPackage(slot))
        if (list.isEmpty()) {
            Toast.makeText(this, "לא נמצאו ווידג'טים של ${slotName(slot)}", Toast.LENGTH_LONG).show()
            VoiceLog.add(this, "לא נמצאו ווידג'טים של ${slotName(slot)} (${slotPackage(slot)})")
            return
        }
        val names = list.map { it.loadLabel(packageManager) + "\n" + it.provider.shortClassName }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("איזה ווידג'ט של ${slotName(slot)}?")
            .setItems(names) { _, which -> bindWidget(slot, list[which]) }
            .show()
    }

    private fun bindWidget(slot: String, info: android.appwidget.AppWidgetProviderInfo) {
        WidgetVoice.clear(this, slot)
        val id = WidgetVoice.host(this).allocateAppWidgetId()
        pendingWidgetId = id
        pendingSlot = slot
        val am = android.appwidget.AppWidgetManager.getInstance(this)
        if (am.bindAppWidgetIdIfAllowed(id, info.provider)) {
            afterBind(id, info)
        } else {
            @Suppress("DEPRECATION")
            startActivityForResult(
                Intent(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_BIND)
                    .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider),
                REQ_BIND
            )
        }
    }

    private fun afterBind(id: Int, info: android.appwidget.AppWidgetProviderInfo) {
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

    private fun finishBind(id: Int, info: android.appwidget.AppWidgetProviderInfo) {
        val slot = pendingSlot
        WidgetVoice.saveWidget(this, slot, id, info.provider)
        pendingWidgetId = android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID
        VoiceLog.add(this, "הווידג'ט של ${slotName(slot)} חובר")
        showWidget(slot)
    }

    @Deprecated("startActivityForResult")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        val id = pendingWidgetId
        if (id == android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID) return
        val info = android.appwidget.AppWidgetManager.getInstance(this).getAppWidgetInfo(id)
        if (resultCode != RESULT_OK || info == null) {
            try { WidgetVoice.host(this).deleteAppWidgetId(id) } catch (_: Exception) {}
            pendingWidgetId = android.appwidget.AppWidgetManager.INVALID_APPWIDGET_ID
            Toast.makeText(this, "החיבור לווידג'ט בוטל", Toast.LENGTH_LONG).show()
            return
        }
        when (requestCode) {
            REQ_BIND -> afterBind(id, info)
            REQ_CONFIGURE -> finishBind(id, info)
        }
    }

    private fun showWidgets() {
        showWidget(WidgetVoice.SLOT_CLAUDE)
        showWidget(WidgetVoice.SLOT_DUET)
    }

    /** מציג כאן, בתוך האפליקציה בלבד, את הכפתורים שבווידג'ט כדי לבחור את כפתור השיחה הקולית. */
    private fun showWidget(slot: String) {
        val ui = slotUi[slot] ?: return
        ui.buttons.removeAllViews()
        ui.preview.removeAllViews()
        if (!WidgetVoice.isConfigured(this, slot)) {
            ui.status.text = "✗ לא מחובר. הכפתור \"(ווידג'ט)\" ברכב לא יעבוד עד שתחברו"
            return
        }
        try {
            val id = WidgetVoice.widgetId(this, slot)
            val info = android.appwidget.AppWidgetManager.getInstance(this).getAppWidgetInfo(id)
            if (info == null) {
                ui.status.text = "✗ הווידג'ט נמחק. חברו אותו שוב"
                return
            }
            val host = WidgetVoice.host(this).also { previewHost = it }
            host.startListening()
            val v = host.createView(applicationContext, id, info)
            ui.preview.addView(v, android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                (160 * resources.displayMetrics.density).toInt()
            ))
            ui.preview.postDelayed({
                ui.buttons.removeAllViews()
                val chosen = WidgetVoice.findTarget(v, WidgetVoice.targetPath(this, slot), WidgetVoice.targetLabel(this, slot))
                val all = WidgetVoice.clickables(v)
                ui.status.text = when {
                    chosen != null -> "✓ מחובר. כפתור שנבחר: ${chosen.label}"
                    all.isEmpty() -> "מחובר, אבל לא נמצאו בו כפתורים"
                    else -> "מחובר. בחרו למטה את כפתור השיחה הקולית"
                }
                all.forEach { c ->
                    ui.buttons.addView(button("להשתמש בכפתור: ${c.label}") {
                        WidgetVoice.saveTarget(this, slot, c.path, c.label)
                        showWidget(slot)
                    })
                }
            }, 400)
        } catch (e: Exception) {
            ui.status.text = "שגיאה בהצגת הווידג'ט: ${e.javaClass.simpleName}"
        }
    }

    /** ניסוי: לפתוח את Claude עם אותם נתונים שהקיצור "Start voice" שולח. ייתכן ש-Claude יתעלם מהם. */
    private fun tryDirectVoice() {
        val launch = packageManager.getLaunchIntentForPackage(prefs.claudePackage) ?: return
        launch.putExtra("com.anthropic.claude.intent.extra.QUICK_ACTION", "START_VOICE")
            .putExtra("com.anthropic.claude.intent.extra.START_CHAT_MODE", "BELL_MODE")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            startActivity(launch)
            VoiceLog.add(this, "ניסוי: Claude נפתח עם בקשה לשיחה קולית. בדקו אם נכנס לשיחה")
        } catch (e: Exception) {
            VoiceLog.add(this, "ניסוי נכשל: ${e.javaClass.simpleName}")
        }
    }

    private fun refreshStatus() {
        val overlay = Settings.canDrawOverlays(this)
        val claudeInstalled = packageManager.getLaunchIntentForPackage(prefs.claudePackage) != null
        status.text = buildString {
            append(if (overlay) "✓ מותר לפתוח מהרכב" else "✗ חסר אישור \"הצגה מעל אפליקציות אחרות\". בלעדיו תקבלו התראה בטלפון במקום פתיחה ישירה")
            append('\n')
            append(if (claudeInstalled) "✓ Claude מותקן" else "✗ Claude לא נמצא בשם החבילה שהוגדר")
            append('\n')
            append(
                when {
                    VoiceTapService.instance != null -> "✓ שירות הנגישות פעיל: \"שיחה קולית\" ילחץ בשבילך על Start voice"
                    voiceServiceEnabledInSettings(this@MainActivity) -> "✗ שירות הנגישות מסומן כפעיל, אבל המערכת עצרה אותו. כבו והדליקו אותו שוב"
                    else -> "✗ שירות הנגישות כבוי: \"שיחה קולית\" רק יפתח את Claude"
                }
            )
            val log = VoiceLog.lines(this@MainActivity)
            if (log.isNotEmpty()) {
                append("\n\nיומן \"שיחה קולית\" (החדש למעלה):\n")
                append(log.joinToString("\n"))
            }
        }
    }

    private fun save() {
        prefs.claudePackage = claudePkg.text.toString()
        prefs.claudeIntent = claudeIntent.text.toString()
        prefs.duetPackage = duetPkg.text.toString()
        prefs.duetIntent = duetIntent.text.toString()
        refreshStatus()
    }

    private fun findClaudeApps() {
        found.removeAllViews()
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(launcherIntent, 0)
            .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            .distinctBy { it.first }
            .filter { (pkg, label) ->
                listOf("claude", "anthropic", "duet").any { k ->
                    pkg.contains(k, ignoreCase = true) || label.contains(k, ignoreCase = true)
                }
            }
        if (apps.isEmpty()) {
            found.addView(text("לא נמצאו אפליקציות של Claude"))
            return
        }
        apps.forEach { (pkg, label) ->
            found.addView(button("$label\n$pkg") {
                AlertDialog.Builder(this)
                    .setTitle(label)
                    .setItems(arrayOf("להגדיר כ-Claude", "להגדיר כ-Claude Duet")) { _, which ->
                        if (which == 0) claudePkg.setText(pkg) else duetPkg.setText(pkg)
                        save()
                    }
                    .show()
            })
        }
    }

    private fun report(result: Launcher.Result) {
        val msg = when (result) {
            Launcher.Result.OPENED -> "נפתח"
            Launcher.Result.NOTIFIED -> "נשלחה התראה (חסר אישור פתיחה מהרקע)"
            Launcher.Result.NOT_FOUND -> "האפליקציה או הקישור לא נמצאו"
            Launcher.Result.SERVICE_OFF -> "שירות הנגישות כבוי, נפתח רק Claude"
            Launcher.Result.SERVICE_STOPPED -> "המערכת עצרה את שירות הנגישות, נפתח רק Claude"
            Launcher.Result.WIDGET_MISSING -> "הווידג'ט לא מחובר"
        }
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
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

    private fun field(hint: String, value: String) = EditText(this).apply {
        this.hint = hint
        setText(value)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        textDirection = View.TEXT_DIRECTION_LTR
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }
}
