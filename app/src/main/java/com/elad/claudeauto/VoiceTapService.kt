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
    /** true: לא דרך מסך הבית, אלא פותחים את האפליקציה ולוחצים על כפתור הקול שבתוכה (Claude Duet). */
    private var inAppOnly = false

    /** כל שלב רץ בתוך safe: שגיאה נרשמת ביומן ולא מקריסה את האפליקציה. */
    private fun safe(step: String, block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            Log.e(TAG, "step $step failed", e)
            val where = e.stackTrace.firstOrNull { it.className.startsWith("com.elad") }
            done("שגיאה בשלב $step: ${e.javaClass.simpleName}: ${e.message?.take(120)} @ ${where?.lineNumber}")
        }
    }

    private fun later(step: String, delayMs: Long, block: () -> Unit) {
        handler.postDelayed({ safe(step, block) }, delayMs)
    }

    override fun onServiceConnected() {
        CrashLog.install(this)
        instance = this
        log("שירות הנגישות התחיל לרוץ")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        VoiceLog.add(this, "שירות הנגישות נעצר")
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    /** נקרא מהרכב. רץ על ה-main thread. */
    fun startVoice(pkg: String) = begin(pkg, inApp = false)

    /** פותח את האפליקציה ולוחץ על כפתור הקול שבתוכה. */
    fun startVoiceInApp(pkg: String) = begin(pkg, inApp = true)

    private fun begin(pkg: String, inApp: Boolean) {
        handler.post { safe("התחלה") {
            if (running) return@safe
            running = true
            claudePackage = pkg
            inAppOnly = inApp
            handler.postDelayed({ if (running) done("נעצר אחרי 20 שניות בלי להגיע לשיחה") }, 20_000)
            val km = getSystemService(KeyguardManager::class.java)
            val pm = getSystemService(PowerManager::class.java)
            log("נלחץ \"שיחה קולית\" (מסך ${if (pm.isInteractive) "דולק" else "כבוי"}, ${if (km.isKeyguardLocked) "נעול" else "לא נעול"})")
            if (km.isKeyguardLocked || !pm.isInteractive) {
                // מדליקים מסך ומבקשים לפתוח נעילה. עובד רק בלי נעילה מאובטחת או עם Smart Lock לרכב.
                startActivity(
                    Intent(this, WakeActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                )
            } else {
                goHome()
            }
        } }
    }

    /** WakeActivity קוראת לזה אחרי שהנעילה נפתחה (או נכשלה). */
    fun onUnlockResult(unlocked: Boolean) {
        handler.post { safe("פתיחת נעילה") {
            if (!running) return@safe
            if (unlocked) {
                log("הנעילה נפתחה")
                goHome()
            } else {
                done("הטלפון נעול ולא הצלחתי לפתוח אותו. צריך Smart Lock לרכב")
            }
        } }
    }

    private fun goHome() {
        if (inAppOnly) {
            openClaudeAndTapVoice()
            return
        }
        performGlobalAction(GLOBAL_ACTION_HOME)
        later("מסך הבית", 900) { findIcon(0) }
    }

    /** חבילת מסך הבית (One UI Home בסמסונג). מחפשים את האייקון ואת התפריט רק בה. */
    private fun launcherPackage(): String? = try {
        packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0
        )?.activityInfo?.packageName
    } catch (e: Exception) {
        null
    }

    private fun findIcon(attempt: Int) {
        if (!running) return
        val home = launcherPackage()
        val icon = findNode(home, ::looksLikeIcon) { isClaudeIconLabel(it) }
        if (icon == null) {
            if (attempt < 5) {
                later("חיפוש האייקון", 400) { findIcon(attempt + 1) }
            } else {
                log("האייקון של Claude לא נמצא במסך הבית")
                openClaudeAndTapVoice()
            }
            return
        }
        log("נמצא האייקון, לחיצה ארוכה")
        longPress(icon)
        later("תפריט האייקון", 900) { findShortcut(0) }
    }

    private fun findShortcut(attempt: Int) {
        if (!running) return
        // רק הפריט "Start voice" בתפריט של מסך הבית. אף פעם לא לוחצים על משהו אחר.
        val item = findNode(launcherPackage(), ::looksLikeMenuRow) { isStartVoiceStrict(it) }
        if (item == null) {
            if (attempt < 6) {
                later("תפריט האייקון", 400) { findShortcut(attempt + 1) }
            } else {
                log("\"Start voice\" לא הופיע בתפריט, לא לחצתי על כלום. ראיתי: " + visibleLabels().joinToString(" | ").take(300))
                // יציאה ממצב עריכה של מסך הבית, אם נכנסנו אליו בטעות
                performGlobalAction(GLOBAL_ACTION_BACK)
                later("יציאה ממצב עריכה", 400) {
                    performGlobalAction(GLOBAL_ACTION_BACK)
                    later("יציאה ממצב עריכה", 400) {
                        performGlobalAction(GLOBAL_ACTION_HOME)
                        later("פתיחת Claude", 600) { openClaudeAndTapVoice() }
                    }
                }
            }
            return
        }
        click(item)
        done("✓ נלחץ \"${label(item)}\" בתפריט של Claude", success = true)
    }

    private fun openClaudeAndTapVoice() {
        val intent = packageManager.getLaunchIntentForPackage(claudePackage)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent == null) {
            done("$claudePackage לא מותקן")
            return
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            done("לא הצלחתי לפתוח את $claudePackage")
            return
        }
        later("כפתור הקול", 1800) { findVoiceButton(0) }
    }

    private fun findVoiceButton(attempt: Int) {
        if (!running) return
        val button = findNode(claudePackage) { label ->
            val l = label.lowercase()
            l.length <= 40 && (
                ("voice" in l && "dictat" !in l && "record" !in l) ||
                    ("קול" in l && "הקלט" !in l && "הכתב" !in l) ||
                    (l == "call" || l == "start call" || l == "talk" || l == "live")
                )
        }
        if (button == null) {
            if (attempt < 5) later("כפתור הקול", 500) { findVoiceButton(attempt + 1) }
            else done("$claudePackage נפתח, אבל לא מצאתי בו כפתור קול. ראיתי: " + visibleLabels(claudePackage).joinToString(" | ").take(300))
            return
        }
        click(button)
        done("✓ נלחץ \"${label(button)}\" בתוך $claudePackage", success = true)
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
        if (l.length > 40) return false
        return l == "start voice" || l.startsWith("start voice") || l == "voice mode" ||
            (l.contains("התחל") && l.contains("קול")) || l == "שיחה קולית" || l == "מצב קולי"
    }

    private fun screen(): Pair<Int, Int> =
        resources.displayMetrics.let { it.widthPixels to it.heightPixels }

    /** אייקון: קטן ובתוך המסך. מונע לחיצה ארוכה על כל מסך הבית. */
    private fun looksLikeIcon(n: AccessibilityNodeInfo): Boolean {
        val r = Rect().also { n.getBoundsInScreen(it) }
        val (w, h) = screen()
        return n.isVisibleToUser && r.width() in 1..(w * 45 / 100) && r.height() in 1..(h * 25 / 100) &&
            r.left >= 0 && r.top >= 0 && r.right <= w && r.bottom <= h
    }

    /** שורה בתפריט: לא רחבה מהמסך ולא גבוהה מרבע ממנו. */
    private fun looksLikeMenuRow(n: AccessibilityNodeInfo): Boolean {
        val r = Rect().also { n.getBoundsInScreen(it) }
        val (w, h) = screen()
        return n.isVisibleToUser && r.width() in 1..w && r.height() in 1..(h / 4) &&
            r.left >= 0 && r.top >= 0
    }

    private fun roots(): List<AccessibilityNodeInfo> = buildList {
        rootInActiveWindow?.let { add(it) }
        try {
            windows.forEach { w -> w.root?.let { add(it) } }
        } catch (e: Exception) {
            Log.w(TAG, "windows failed", e)
        }
    }

    private fun findNode(
        pkg: String? = null,
        accept: (AccessibilityNodeInfo) -> Boolean = { true },
        match: (String) -> Boolean,
    ): AccessibilityNodeInfo? {
        for (root in roots()) {
            if (pkg != null && root.packageName?.toString() != pkg) continue
            search(root, { n, l -> match(l) && accept(n) }, 0)?.let { return it }
        }
        return null
    }

    private fun search(
        node: AccessibilityNodeInfo,
        match: (AccessibilityNodeInfo, String) -> Boolean,
        depth: Int,
    ): AccessibilityNodeInfo? {
        if (depth > 40) return null
        val text = node.text?.toString()
        val desc = node.contentDescription?.toString()
        if ((text != null && match(node, text)) || (desc != null && match(node, desc))) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            search(child, match, depth + 1)?.let { return it }
        }
        return null
    }

    private fun ancestorWith(
        node: AccessibilityNodeInfo,
        action: Int,
        sizeOk: (AccessibilityNodeInfo) -> Boolean,
    ): AccessibilityNodeInfo? {
        var n: AccessibilityNodeInfo? = node
        var steps = 0
        while (n != null && steps < 3) {
            if (!sizeOk(n)) return null
            if (n.actionList.any { it.id == action }) return n
            n = n.parent
            steps++
        }
        return null
    }

    /** לחיצה ארוכה רק על האייקון עצמו או על מסגרת בגודל אייקון, לעולם לא על כל מסך הבית. */
    private fun longPress(node: AccessibilityNodeInfo) {
        val target = ancestorWith(node, AccessibilityNodeInfo.ACTION_LONG_CLICK, ::looksLikeIcon)
        if (target?.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) == true) return
        gestureAt(node, 650)
    }

    private fun click(node: AccessibilityNodeInfo) {
        val target = ancestorWith(node, AccessibilityNodeInfo.ACTION_CLICK, ::looksLikeMenuRow)
        if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
        gestureAt(node, 60)
    }

    private fun gestureAt(node: AccessibilityNodeInfo, durationMs: Long) {
        val r = Rect()
        node.getBoundsInScreen(r)
        val dm = resources.displayMetrics
        val x = r.exactCenterX().coerceIn(1f, dm.widthPixels - 2f)
        val y = r.exactCenterY().coerceIn(1f, dm.heightPixels - 2f)
        // קו של פיקסל אחד: נתיב עם נקודה בלבד נדחה בחלק מהמכשירים
        val path = Path().apply { moveTo(x, y); lineTo(x + 1f, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun done(message: String, success: Boolean = false) {
        running = false
        handler.removeCallbacksAndMessages(null)
        log(message)
        try { resultListener?.invoke(message, success) } catch (e: Exception) { Log.w(TAG, "listener", e) }
    }

    private fun log(message: String) {
        Log.i(TAG, message)
        lastResult = message
        VoiceLog.add(this, message)
    }

    private fun label(node: AccessibilityNodeInfo): String =
        (node.text ?: node.contentDescription)?.toString()?.trim()?.take(40) ?: "?"

    /** התוויות שעל המסך, כדי לדעת מה ראיתי כשמשהו לא נמצא. */
    private fun visibleLabels(pkg: String? = null): List<String> {
        val out = LinkedHashSet<String>()
        fun walk(n: AccessibilityNodeInfo, depth: Int) {
            if (depth > 40 || out.size >= 25) return
            listOf(n.text, n.contentDescription).forEach { t ->
                val v = t?.toString()?.trim()
                if (!v.isNullOrEmpty() && v.length <= 40) out += v
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { walk(it, depth + 1) }
        }
        roots().filter { pkg == null || it.packageName?.toString() == pkg }.forEach { walk(it, 0) }
        return out.toList()
    }

    companion object {
        private const val TAG = "ClaudeAutoVoice"

        @Volatile
        var instance: VoiceTapService? = null
            private set

        @Volatile
        var lastResult: String = ""
            private set

        /** מסך הרכב נרשם כאן כדי להציג את התוצאה הסופית. */
        @Volatile
        var resultListener: ((String, Boolean) -> Unit)? = null
    }
}
