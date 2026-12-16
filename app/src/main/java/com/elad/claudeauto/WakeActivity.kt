package com.elad.claudeauto

import android.app.Activity
import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager

/** מסך שקוף שמדליק את המסך ומבקש מאנדרואיד לפתוח את הנעילה, אם מותר בלי קוד. */
class WakeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked) {
            finishWith(true)
            return
        }
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = finishWith(true)
            override fun onDismissError() = finishWith(false)
            override fun onDismissCancelled() = finishWith(false)
        })
    }

    private fun finishWith(unlocked: Boolean) {
        finish()
        VoiceTapService.instance?.onUnlockResult(unlocked)
    }
}
