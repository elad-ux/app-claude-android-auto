package com.elad.claudeauto

import android.content.Context

/** יעד שאפשר לפתוח מהרכב: אפליקציה (package) ואופציונלית קישור/Intent מדויק. */
data class Target(
    val id: String,
    val title: String,
    val packageName: String,
    /** ריק = פתיחה רגילה של האפליקציה. אפשר גם "claude://..." או "intent:#Intent;...;end". */
    val intentUri: String,
)

class Prefs(context: Context) {
    private val app = context.applicationContext
    private val sp = context.applicationContext
        .getSharedPreferences("targets", Context.MODE_PRIVATE)

    var claudePackage: String
        get() = sp.getString(KEY_CLAUDE_PKG, DEFAULT_CLAUDE_PACKAGE) ?: DEFAULT_CLAUDE_PACKAGE
        set(v) = sp.edit().putString(KEY_CLAUDE_PKG, v.trim()).apply()

    var claudeIntent: String
        get() = sp.getString(KEY_CLAUDE_INTENT, "") ?: ""
        set(v) = sp.edit().putString(KEY_CLAUDE_INTENT, v.trim()).apply()

    var duetPackage: String
        get() = sp.getString(KEY_DUET_PKG, "")?.takeIf { it.isNotBlank() } ?: DEFAULT_DUET_PACKAGE
        set(v) = sp.edit().putString(KEY_DUET_PKG, v.trim()).apply()

    var duetIntent: String
        get() = sp.getString(KEY_DUET_INTENT, "") ?: ""
        set(v) = sp.edit().putString(KEY_DUET_INTENT, v.trim()).apply()

    private fun installed(pkg: String) = pkg.isNotBlank() &&
        app.packageManager.getLaunchIntentForPackage(pkg) != null

    /** הכפתורים במסך הרכב. */
    fun targets(): List<Target> = buildList {
        add(Target(ID_VOICE_WIDGET, "Claude · שיחה קולית (ווידג'ט)", claudePackage, ""))
        add(Target(ID_VOICE, "Claude · שיחה קולית (לחיצה ארוכה)", claudePackage, ""))
        if (installed(duetPackage) || duetIntent.isNotBlank()) {
            add(Target(ID_DUET_WIDGET, "Claude Duet · שיחה קולית (ווידג'ט)", duetPackage, ""))
            add(Target(ID_DUET, "Claude Duet · שיחה קולית (פתיחה ולחיצה)", duetPackage, duetIntent))
        }
    }

    private fun allTargets(): List<Target> = targets() +
        Target(ID_CLAUDE, "Claude", claudePackage, claudeIntent) +
        Target(ID_DUET_PLAIN, "Claude Duet", duetPackage, duetIntent)

    fun target(id: String?): Target = allTargets().firstOrNull { it.id == id } ?: targets().first()

    companion object {
        /** שם החבילה של אפליקציית Claude בגוגל פליי. */
        const val DEFAULT_CLAUDE_PACKAGE = "com.anthropic.claude"
        const val ID_VOICE = "voice"
        const val ID_CLAUDE = "claude"
        const val ID_DUET = "duet"
        const val ID_VOICE_WIDGET = "voice_widget"
        const val ID_DUET_WIDGET = "duet_widget"
        const val ID_DUET_PLAIN = "duet_plain"
        /** Claude Duet */
        const val DEFAULT_DUET_PACKAGE = "com.anthropic.aibo"
        private const val KEY_CLAUDE_PKG = "claude_pkg"
        private const val KEY_CLAUDE_INTENT = "claude_intent"
        private const val KEY_DUET_PKG = "duet_pkg"
        private const val KEY_DUET_INTENT = "duet_intent"
    }
}

/** מספר הגרסה של האפליקציה, למשל "1.4". */
fun appVersion(context: android.content.Context): String = try {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
} catch (e: Exception) {
    "?"
}


/** יומן קצר של מה שקרה כשנלחץ "שיחה קולית", נשמר גם אחרי שהאפליקציה נסגרת. */
object VoiceLog {
    private const val FILE = "voice_log"
    private const val KEY = "lines"
    private const val MAX = 12

    fun add(context: Context, message: String, now: Boolean = false) {
        try {
            val sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            val time = java.text.SimpleDateFormat("dd/MM HH:mm:ss", java.util.Locale.US).format(java.util.Date())
            val lines = (listOf("$time  $message") + lines(context)).take(MAX)
            val edit = sp.edit().putString(KEY, lines.joinToString("\n"))
            if (now) edit.commit() else edit.apply()
        } catch (e: Exception) {
            android.util.Log.w("ClaudeAuto", "VoiceLog failed", e)
        }
    }

    fun lines(context: Context): List<String> {
        val sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        return sp.getString(KEY, "")!!.split("\n").filter { it.isNotBlank() }
    }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().clear().apply()
    }
}

/** האם שירות הנגישות מסומן כפעיל בהגדרות (גם אם המערכת עצרה אותו). */
fun voiceServiceEnabledInSettings(context: Context): Boolean {
    val list = android.provider.Settings.Secure.getString(
        context.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ) ?: return false
    return list.split(':').any {
        it.startsWith(context.packageName + "/") && it.contains("VoiceTapService")
    }
}


/** רושם ביומן כל קריסה של האפליקציה, כדי שנראה בדיוק מה קרס. */
object CrashLog {
    @Volatile private var installed = false

    fun install(context: Context) {
        if (installed) return
        installed = true
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            val where = e.stackTrace.firstOrNull { it.className.startsWith("com.elad") }
                ?: e.stackTrace.firstOrNull()
            VoiceLog.add(app, "קריסה: ${e.javaClass.simpleName}: ${e.message?.take(160)} @ ${where?.fileName}:${where?.lineNumber}", now = true)
            previous?.uncaughtException(thread, e)
        }
    }
}
