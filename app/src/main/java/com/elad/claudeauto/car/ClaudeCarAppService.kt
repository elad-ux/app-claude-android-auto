package com.elad.claudeauto.car

import android.content.Intent
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator

/** גרסת Car App Library: מסך עם כפתור גדול. לשימוש אישי בלבד, לכן מקבלים כל Host. */
class ClaudeCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = object : Session() {
        override fun onCreateScreen(intent: Intent): Screen = TalkScreen(carContext)
    }
}
