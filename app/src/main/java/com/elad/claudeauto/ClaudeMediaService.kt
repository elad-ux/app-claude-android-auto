package com.elad.claudeauto

import android.graphics.Bitmap
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.media.MediaBrowserServiceCompat

/**
 * מופיע באנדרואיד אוטו כ"אפליקציית מדיה" עם פריט אחד או שניים:
 * "דבר עם Claude" (ו-"דבר עם Claude Duet" אם הוגדר).
 * לחיצה על פריט פותחת את האפליקציה בטלפון.
 * גם "Hey Google, play Claude on Claude ברכב" אמור להגיע ל-onPlayFromSearch (לא נבדק).
 */
class ClaudeMediaService : MediaBrowserServiceCompat() {

    private lateinit var session: MediaSessionCompat

    private val callback = object : MediaSessionCompat.Callback() {
        override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) = open(mediaId)
        override fun onPlay() = open(Prefs.ID_VOICE)
        override fun onPlayFromSearch(query: String?, extras: Bundle?) {
            val wantsDuet = query?.contains("duet", ignoreCase = true) == true ||
                query?.contains("דואט") == true
            open(if (wantsDuet) Prefs.ID_DUET else Prefs.ID_VOICE)
        }
        override fun onStop() = setState(PlaybackStateCompat.STATE_STOPPED, null)
        override fun onPause() = setState(PlaybackStateCompat.STATE_PAUSED, null)
    }

    override fun onCreate() {
        super.onCreate()
        session = MediaSessionCompat(this, "ClaudeAuto").apply {
            setCallback(callback)
            isActive = true
        }
        sessionToken = session.sessionToken
        setState(PlaybackStateCompat.STATE_NONE, null)
        VoiceTapService.resultListener = { message, success ->
            handler.post {
                if (success) setState(PlaybackStateCompat.STATE_PAUSED, null)
                else setState(PlaybackStateCompat.STATE_ERROR, message)
            }
        }
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onDestroy() {
        VoiceTapService.resultListener = null
        session.release()
        super.onDestroy()
    }

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?): BrowserRoot =
        BrowserRoot(ROOT_ID, null)

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowserCompat.MediaItem>>,
    ) {
        val items = mutableListOf<MediaBrowserCompat.MediaItem>()
        when (parentId) {
            // שורש: תיקייה אחת. אנדרואיד אוטו מציג את תוכן השורש כלשוניות.
            ROOT_ID -> items += MediaBrowserCompat.MediaItem(
                MediaDescriptionCompat.Builder()
                    .setMediaId(FOLDER_ID)
                    .setTitle("Claude")
                    .setIconBitmap(icon())
                    .build(),
                MediaBrowserCompat.MediaItem.FLAG_BROWSABLE,
            )
            FOLDER_ID -> Prefs(this).targets().forEach { t ->
                items += MediaBrowserCompat.MediaItem(
                    MediaDescriptionCompat.Builder()
                        .setMediaId(t.id)
                        .setTitle(t.title)
                        .setSubtitle(subtitle(t.id))
                        .setIconBitmap(icon())
                        .build(),
                    MediaBrowserCompat.MediaItem.FLAG_PLAYABLE,
                )
            }
        }
        result.sendResult(items)
    }

    private fun open(targetId: String?) {
        val target = Prefs(this).target(targetId)
        session.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_MEDIA_ID, target.id)
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, target.title)
                .putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, icon())
                .build()
        )
        when (Launcher.launch(this, target)) {
            Launcher.Result.OPENED ->
                setState(PlaybackStateCompat.STATE_PAUSED, null)
            Launcher.Result.NOTIFIED ->
                setState(PlaybackStateCompat.STATE_ERROR, "לחצו על ההתראה בטלפון כדי לפתוח")
            Launcher.Result.NOT_FOUND ->
                setState(PlaybackStateCompat.STATE_ERROR, "האפליקציה לא נמצאה בטלפון. בדקו בהגדרות")
            Launcher.Result.SERVICE_OFF ->
                setState(PlaybackStateCompat.STATE_ERROR, "שירות הנגישות כבוי בטלפון, לכן נפתח רק Claude")
            Launcher.Result.SERVICE_STOPPED ->
                setState(PlaybackStateCompat.STATE_ERROR, "המערכת עצרה את שירות הנגישות, לכן נפתח רק Claude")
            Launcher.Result.WIDGET_MISSING ->
                setState(PlaybackStateCompat.STATE_ERROR, "הווידג'ט לא מחובר. חברו אותו באפליקציה בטלפון כשהרכב עומד")
        }
    }

    private fun subtitle(id: String): String {
        val v = "גרסה ${appVersion(this)}"
        if (id == Prefs.ID_VOICE_WIDGET || id == Prefs.ID_DUET_WIDGET) {
            val slot = if (id == Prefs.ID_DUET_WIDGET) WidgetVoice.SLOT_DUET else WidgetVoice.SLOT_CLAUDE
            val w = if (WidgetVoice.isConfigured(this, slot)) "ווידג'ט: מחובר" else "ווידג'ט: לא מחובר"
            return "$w · $v"
        }
        val state = when {
            VoiceTapService.instance != null -> "שירות קול: פעיל"
            voiceServiceEnabledInSettings(this) -> "שירות קול: נעצר"
            else -> "שירות קול: כבוי"
        }
        return "$state · $v"
    }

    private fun setState(state: Int, error: String?) {
        val builder = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID or
                    PlaybackStateCompat.ACTION_PLAY_FROM_SEARCH or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_STOP
            )
            .setState(state, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 0f)
        if (error != null) {
            builder.setErrorMessage(PlaybackStateCompat.ERROR_CODE_APP_ERROR, error)
        }
        session.setPlaybackState(builder.build())
    }

    private var cachedIcon: Bitmap? = null
    private fun icon(): Bitmap? {
        if (cachedIcon == null) {
            cachedIcon = ContextCompat.getDrawable(this, R.drawable.ic_launcher)?.toBitmap(256, 256)
        }
        return cachedIcon
    }

    companion object {
        private const val ROOT_ID = "root"
        private const val FOLDER_ID = "claude_folder"
    }
}
