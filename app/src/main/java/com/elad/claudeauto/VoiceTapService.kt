package com.elad.claudeauto

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * שירות נגישות שעושה בשבילך את מה שעובד ידנית:
 * מסך הבית > לחיצה ארוכה על האייקון של Claude > "Start voice".
 * הוא פועל רק כשלוחצים על "שיחה קולית עם Claude" ברכב או על כפתור הבדיקה, ולא קורא שום דבר אחר.
 */
class VoiceTapService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    @Volatile private var running = false
    private var claudePackage = Prefs.DEFAULT_CLAUDE_PACKAGE

    override fun onServiceConnected() {
        instance = this
        log("השירות פעיל")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    /** נקרא מהרכב. רץ על ה-main thread. */
    fun startVoice(pkg: String) {
        handler.post {
            if (running) return@post
            running = true
            claudePackage = pkg
            handler.postDelayed({ if (running) done("נעצר אחרי 15 שניות") }, 15_000)
            val km = getSystemService(KeyguardManager::class.java)
            val pm = getSystemService(PowerManager::class.java)
            if (km.isKeyguardLocked || !pm.isInteractive) {
                // מדליקים מסך ומבקשים לפתוח נעילה. עובד רק בלי נעילה מאובטחת או עם Smart Lock לרכב.
                startActivity(
                    Intent(this, WakeActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                )
            } else {
                goHome()
            }
        }
    }

    /** WakeActivity קוראת לזה אחרי שהנעילה נפתחה (או נכשלה). */
    fun onUnlockResult(unlocked: Boolean) {
        handler.post {
            if (!running) return@post
            if (unlocked) goHome() else done("הטלפון נעול. פתחו אותו או הגדירו Smart Lock לרכב")
        }
    }

    private fun goHome() {
        performGlobalAction(GLOBAL_ACTION_HOME)
        handler.postDelayed({ findIcon(0) }, 900)
    }

    private fun findIcon(attempt: Int) {
        if (!running) return
        val icon = findNode { isClaudeIconLabel(it) }
        if (icon == null) {
            if (attempt < 5) {
                handler.postDelayed({ findIcon(attempt + 1) }, 400)
            } else {
                log("האייקון של Claude לא נמצא במסך הבית")
                openClaudeAndTapVoice()
            }
            return
        }
        log("נמצא האייקון, לחיצה ארוכה")
        longPress(icon)
        handler.postDelayed({ findShortcut(0) }, 1000)
    }

    private fun findShortcut(attempt: Int) {
        if (!running) return
        val item = findNode { isStartVoiceStrict(it) } ?: findNode { isStartVoiceLoose(it) }
        if (item == null) {
            if (attempt < 6) {
                handler.postDelayed({ findShortcut(attempt + 1) }, 400)
            } else {
                log("\"Start voice\" לא הופיע בתפריט")
                performGlobalAction(GLOBAL_ACTION_BACK)
                openClaudeAndTapVoice()
            }
            return
        }
        click(item)
        done("✓ נלחץ Start voice")
    }

    private fun openClaudeAndTapVoice() {
        val intent = packageManager.getLaunchIntentForPackage(claudePackage)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent == null) {
            done("Claude לא מותקן")
            return
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            done("לא הצלחתי לפתוח את Claude")
            return
        }
        handler.postDelayed({ findVoiceButton(0) }, 1800)
    }

    private fun findVoiceButton(attempt: Int) {
        if (!running) return
        val button = findNode(claudePackage) { label ->
            val l = label.lowercase()
            "voice" in l && "dictat" !in l
        }
        if (button == null) {
            if (attempt < 5) handler.postDelayed({ findVoiceButton(attempt + 1) }, 500)
            else done("Claude נפתח, אבל לא מצאתי בו כפתור קול")
            return
        }
        click(button)
        done("✓ נלחץ כפתור הקול בתוך Claude")
    }

    // ---------- עזרים ----------

    private fun isClaudeIconLabel(label: String): Boolean {
        val l = label.trim()
        if (l.equals("Claude", ignoreCase = true)) return true
        // למשל "Claude, 2 התראות"
        return l.length > 6 && l.startsWith("Claude", ignoreCase = true) &&
            !l[6].isLetterOrDigit() &&
            !l.contains("duet", ignoreCase = true) && !l.contains("ברכב")
    }

    private fun isStartVoiceStrict(label: String): Boolean {
        val l = label.trim().lowercase()
        return l == "start voice" || l.startsWith("start voice") ||
            (l.contains("התחל") && l.contains("קול"))
    }

    private fun isStartVoiceLoose(label: String): Boolean {
        val l = label.trim().lowercase()
        if (l.contains("record") || l.contains("הקלט")) return false
        return (l.contains("voice") && l.length <= 30) || l.contains("קולי")
    }

    private fun roots(): List<AccessibilityNodeInfo> = buildList {
        rootInActiveWindow?.let { add(it) }
        try {
            windows.forEach { w -> w.root?.let { add(it) } }
        } catch (e: Exception) {
            Log.w(TAG, "windows failed", e)
        }
    }

    private fun findNode(pkg: String? = null, match: (String) -> Boolean): AccessibilityNodeInfo? {
        for (root in roots()) {
            if (pkg != null && root.packageName?.toString() != pkg) continue
            search(root, match, 0)?.let { return it }
        }
        return null
    }

    private fun search(
        node: AccessibilityNodeInfo,
        match: (String) -> Boolean,
        depth: Int,
    ): AccessibilityNodeInfo? {
        if (depth > 40) return null
        val text = node.text?.toString()
        val desc = node.contentDescription?.toString()
        if ((text != null && match(text)) || (desc != null && match(desc))) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            search(child, match, depth + 1)?.let { return it }
        }
        return null
    }

    private fun ancestorWith(node: AccessibilityNodeInfo, action: Int): AccessibilityNodeInfo? {
        var n: AccessibilityNodeInfo? = node
        var steps = 0
        while (n != null && steps < 6) {
            if (n.actionList.any { it.id == action }) return n
            n = n.parent
            steps++
        }
        return null
    }

    private fun longPress(node: AccessibilityNodeInfo) {
        val target = ancestorWith(node, AccessibilityNodeInfo.ACTION_LONG_CLICK)
        if (target?.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) == true) return
        gestureAt(node, 1200)
    }

    private fun click(node: AccessibilityNodeInfo) {
        val target = ancestorWith(node, AccessibilityNodeInfo.ACTION_CLICK)
        if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
        gestureAt(node, 60)
    }

    private fun gestureAt(node: AccessibilityNodeInfo, durationMs: Long) {
        val r = Rect()
        node.getBoundsInScreen(r)
        val path = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun done(message: String) {
        running = false
        handler.removeCallbacksAndMessages(null)
        log(message)
    }

    private fun log(message: String) {
        Log.i(TAG, message)
        lastResult = message
    }

    companion object {
        private const val TAG = "ClaudeAutoVoice"

        @Volatile
        var instance: VoiceTapService? = null
            private set

        @Volatile
        var lastResult: String = ""
            private set
    }
}
