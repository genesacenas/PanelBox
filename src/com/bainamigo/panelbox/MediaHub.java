package com.bainamigo.panelbox;

import android.content.ComponentName;
import android.content.Context;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.service.notification.NotificationListenerService;

import java.util.List;

/**
 * Phone-side media door: reads the phone's own active media session
 * (SoundBoard, MusicPlayer, any player) the same way Perch does.
 * The listener service itself is empty; holding notification access is
 * what lets MediaSessionManager hand us the active controllers.
 */
public class MediaHub extends NotificationListenerService {

    /** Best active controller on this phone, or null. Playing wins. */
    static MediaController active(Context c) {
        try {
            MediaSessionManager msm =
                    (MediaSessionManager) c.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (msm == null) return null;
            List<MediaController> list =
                    msm.getActiveSessions(new ComponentName(c, MediaHub.class));
            MediaController best = null;
            for (MediaController mc : list) {
                if (mc.getPackageName().equals(c.getPackageName())) continue;
                PlaybackState ps = mc.getPlaybackState();
                if (ps != null && ps.getState() == PlaybackState.STATE_PLAYING) return mc;
                if (best == null && mc.getMetadata() != null) best = mc;
            }
            return best;
        } catch (SecurityException e) {
            return null; // notification access not granted yet
        } catch (Exception e) {
            return null;
        }
    }

    static boolean accessGranted(Context c) {
        try {
            String enabled = android.provider.Settings.Secure.getString(
                    c.getContentResolver(), "enabled_notification_listeners");
            return enabled != null && enabled.contains(c.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    static String title(MediaController mc) {
        MediaMetadata md = mc.getMetadata();
        if (md == null) return "";
        String t = md.getString(MediaMetadata.METADATA_KEY_TITLE);
        if (t == null || t.isEmpty()) t = md.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE);
        return t == null ? "" : t;
    }

    static String artist(MediaController mc) {
        MediaMetadata md = mc.getMetadata();
        if (md == null) return "";
        String a = md.getString(MediaMetadata.METADATA_KEY_ARTIST);
        if (a == null || a.isEmpty()) a = md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
        return a == null ? "" : a;
    }

    static boolean playing(MediaController mc) {
        PlaybackState ps = mc.getPlaybackState();
        return ps != null && ps.getState() == PlaybackState.STATE_PLAYING;
    }
}
