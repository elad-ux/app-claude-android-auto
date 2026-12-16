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
