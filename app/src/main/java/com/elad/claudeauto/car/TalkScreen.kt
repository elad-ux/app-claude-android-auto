package com.elad.claudeauto.car

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.MessageTemplate
import androidx.car.app.model.Template
import com.elad.claudeauto.Launcher
import com.elad.claudeauto.Prefs
import com.elad.claudeauto.appVersion

class TalkScreen(carContext: CarContext) : Screen(carContext) {

    private var message = "לחצו כדי לפתוח את השיחה עם Claude בטלפון"

    override fun onGetTemplate(): Template {
        val prefs = Prefs(carContext)
        val builder = MessageTemplate.Builder(message)
            .setTitle("Claude · גרסה ${appVersion(carContext)}")
            .setHeaderAction(Action.APP_ICON)

        // MessageTemplate מקבל עד 2 כפתורים
        prefs.targets().take(2).forEach { target ->
            builder.addAction(
                Action.Builder()
                    .setTitle(target.title)
                    .setOnClickListener { open(target.id) }
                    .build()
            )
        }
        return builder.build()
    }

    private fun open(id: String) {
        val target = Prefs(carContext).target(id)
        message = when (Launcher.launch(carContext, target)) {
            Launcher.Result.OPENED -> "${target.title}: נפתח בטלפון"
            Launcher.Result.NOTIFIED -> "לחצו על ההתראה בטלפון כדי לפתוח"
            Launcher.Result.NOT_FOUND -> "האפליקציה לא נמצאה בטלפון. בדקו בהגדרות"
            Launcher.Result.SERVICE_OFF -> "שירות הנגישות כבוי בטלפון, לכן נפתח רק Claude"
            Launcher.Result.SERVICE_STOPPED -> "המערכת עצרה את שירות הנגישות, לכן נפתח רק Claude"
            Launcher.Result.WIDGET_MISSING -> "הווידג'ט לא מחובר. חברו אותו באפליקציה בטלפון"
        }
        invalidate()
    }
}
