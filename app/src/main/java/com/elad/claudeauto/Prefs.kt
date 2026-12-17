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
    private val sp = context.applicationContext
        .getSharedPreferences("targets", Context.MODE_PRIVATE)

    var claudePackage: String
        get() = sp.getString(KEY_CLAUDE_PKG, DEFAULT_CLAUDE_PACKAGE) ?: DEFAULT_CLAUDE_PACKAGE
        set(v) = sp.edit().putString(KEY_CLAUDE_PKG, v.trim()).apply()

    var claudeIntent: String
        get() = sp.getString(KEY_CLAUDE_INTENT, "") ?: ""
        set(v) = sp.edit().putString(KEY_CLAUDE_INTENT, v.trim()).apply()

    var duetPackage: String
        get() = sp.getString(KEY_DUET_PKG, "") ?: ""
        set(v) = sp.edit().putString(KEY_DUET_PKG, v.trim()).apply()

    var duetIntent: String
        get() = sp.getString(KEY_DUET_INTENT, "") ?: ""
        set(v) = sp.edit().putString(KEY_DUET_INTENT, v.trim()).apply()

    fun targets(): List<Target> = buildList {
        add(Target(ID_VOICE, "שיחה קולית עם Claude", claudePackage, ""))
        add(Target(ID_CLAUDE, "פתח את Claude", claudePackage, claudeIntent))
        if (duetPackage.isNotBlank() || duetIntent.isNotBlank()) {
            add(Target(ID_DUET, "דבר עם Claude Duet", duetPackage, duetIntent))
        }
    }

    fun target(id: String?): Target = targets().firstOrNull { it.id == id } ?: targets().first()

    companion object {
        /** שם החבילה של אפליקציית Claude בגוגל פליי. */
        const val DEFAULT_CLAUDE_PACKAGE = "com.anthropic.claude"
        const val ID_VOICE = "voice"
        const val ID_CLAUDE = "claude"
        const val ID_DUET = "duet"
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

    fun add(context: Context, message: String) {
        val sp = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val time = java.text.SimpleDateFormat("dd/MM HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        val lines = (listOf("$time  $message") + lines(context)).take(MAX)
        sp.edit().putString(KEY, lines.joinToString("\n")).apply()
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
