package com.elad.claudeauto

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Process
import android.view.View
import android.view.ViewGroup

/**
 * מארח בשקט את הווידג'ט של Claude בתוך האפליקציה שלנו (לא במסך הבית),
 * ולוחץ על הכפתור שלו מבפנים. כך הלחיצה ברכב עושה מה שהווידג'ט עושה.
 */
object WidgetVoice {
    const val HOST_ID = 4711
    private const val FILE = "widget_voice"
    private const val KEY_ID = "widget_id"
    private const val KEY_PROVIDER = "provider"
    private const val KEY_PATH = "target_path"
    private const val KEY_LABEL = "target_label"

    data class Clickable(val path: String, val label: String, val view: View)

    const val SLOT_CLAUDE = "claude"
    const val SLOT_DUET = "duet"

    private fun sp(c: Context, slot: String) =
        c.applicationContext.getSharedPreferences("${FILE}_$slot", Context.MODE_PRIVATE)

    fun host(c: Context) = AppWidgetHost(c.applicationContext, HOST_ID)

    fun widgetId(c: Context, slot: String): Int = sp(c, slot).getInt(KEY_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
    fun targetPath(c: Context, slot: String): String = sp(c, slot).getString(KEY_PATH, "") ?: ""
    fun targetLabel(c: Context, slot: String): String = sp(c, slot).getString(KEY_LABEL, "") ?: ""

    fun isConfigured(c: Context, slot: String): Boolean {
        val id = widgetId(c, slot)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) return false
        return AppWidgetManager.getInstance(c).getAppWidgetInfo(id) != null
    }

    fun saveWidget(c: Context, slot: String, id: Int, provider: ComponentName) {
        sp(c, slot).edit().putInt(KEY_ID, id).putString(KEY_PROVIDER, provider.flattenToString())
            .remove(KEY_PATH).remove(KEY_LABEL).apply()
    }

    fun saveTarget(c: Context, slot: String, path: String, label: String) {
        sp(c, slot).edit().putString(KEY_PATH, path).putString(KEY_LABEL, label).apply()
    }

    /** מוחק את החיבור לווידג'ט. */
    fun clear(c: Context, slot: String) {
        val id = widgetId(c, slot)
        if (id != AppWidgetManager.INVALID_APPWIDGET_ID) {
            try { host(c).deleteAppWidgetId(id) } catch (_: Exception) {}
        }
        sp(c, slot).edit().clear().apply()
    }

    fun providers(c: Context, pkg: String): List<AppWidgetProviderInfo> {
        val am = AppWidgetManager.getInstance(c)
        return if (Build.VERSION.SDK_INT >= 26) {
            am.getInstalledProvidersForPackage(pkg, Process.myUserHandle())
        } else {
            am.installedProviders.filter { it.provider.packageName == pkg }
        }
    }

    /** כל הכפתורים שאפשר ללחוץ עליהם בתוך הווידג'ט, עם המסלול שלהם בעץ. */
    fun clickables(root: View): List<Clickable> {
        val out = mutableListOf<Clickable>()
        fun walk(v: View, path: String) {
            if (v.isClickable || v.hasOnClickListeners()) {
                out += Clickable(path, describe(v), v)
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i), if (path.isEmpty()) "$i" else "$path/$i")
            }
        }
        walk(root, "")
        return out
    }

    fun describe(v: View): String {
        v.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        fun firstText(x: View): String? {
            if (x is android.widget.TextView) x.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
            x.contentDescription?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
            if (x is ViewGroup) for (i in 0 until x.childCount) firstText(x.getChildAt(i))?.let { return it }
            return null
        }
        return firstText(v) ?: "(כפתור בלי שם)"
    }

    /** הכפתור שנבחר: לפי השם שנשמר, אחר כך לפי המסלול, ואחר כך כפתור שהשם שלו מדבר על קול. */
    fun findTarget(root: View, path: String, label: String): Clickable? {
        val all = clickables(root)
        if (label.isNotBlank()) all.firstOrNull { it.label == label }?.let { return it }
        if (path.isNotBlank()) all.firstOrNull { it.path == path }?.let { return it }
        return all.firstOrNull { isVoiceLabel(it.label) }
    }

    fun isVoiceLabel(label: String): Boolean {
        val l = label.lowercase()
        if ("record" in l || "הקלט" in l || "dictat" in l || "הכתב" in l) return false
        return "voice" in l || "קול" in l || "talk" in l || "live" in l || "שיחה" in l
    }
}
