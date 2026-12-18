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

        root.addView(text("בדיקה", 18f))
        root.addView(button("בדיקה: שיחה קולית עם Claude (מתחיל אחרי 3 שניות)") {
            save()
            Toast.makeText(this, "מחכה 3 שניות. עברו למסך הבית", Toast.LENGTH_SHORT).show()
            status.postDelayed({
                try {
                    report(Launcher.launch(this, prefs.target(Prefs.ID_VOICE)))
                } catch (e: Exception) {
                    VoiceLog.add(this, "שגיאה בבדיקה: ${e.javaClass.simpleName}: ${e.message?.take(120)}")
                }
            }, 3000)
        })
        root.addView(button("בדיקה: פתח את Claude") { save(); report(Launcher.launch(this, prefs.target(Prefs.ID_CLAUDE))) })
        root.addView(button("בדיקה: פתח את Claude Duet") { save(); report(Launcher.launch(this, prefs.target(Prefs.ID_DUET))) })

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
        }
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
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
