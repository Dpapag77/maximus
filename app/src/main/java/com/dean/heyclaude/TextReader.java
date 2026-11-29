package com.dean.heyclaude;

import android.app.Notification;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import java.util.HashMap;
import java.util.Map;

/**
 * Notices new texts so Hey Claude can read them out loud while it's listening (for example
 * in car mode). It only looks at messaging notifications and keeps nothing.
 */
public class TextReader extends NotificationListenerService {
    private final Map<String, String> lastRead = new HashMap<>();

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            Notification n = sbn.getNotification();
            if (n == null || !Notification.CATEGORY_MESSAGE.equals(n.category)) return;
            if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;
            if (!Prefs.readTexts(this) || !WakeService.canRead()) return;
            String sender = null, text = null;
            // Messaging-style notifications: take the newest message.
            android.os.Parcelable[] msgs = n.extras.getParcelableArray(Notification.EXTRA_MESSAGES);
            if (msgs != null && msgs.length > 0 && msgs[msgs.length - 1] instanceof android.os.Bundle) {
                android.os.Bundle m = (android.os.Bundle) msgs[msgs.length - 1];
                CharSequence who = m.getCharSequence("sender");
                android.app.Person person = m.getParcelable("sender_person");
                if (who == null && person != null) who = person.getName();
                if (who == null) return;   // a message you sent
                sender = who.toString();
                CharSequence body = m.getCharSequence("text");
                text = body == null ? null : body.toString();
                CharSequence convo = n.extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE);
                if (n.extras.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION) && convo != null)
                    sender = sender + " in " + convo;
            }
            if (text == null) {
                CharSequence t = n.extras.getCharSequence(Notification.EXTRA_TITLE);
                CharSequence b = n.extras.getCharSequence(Notification.EXTRA_TEXT);
                if (t == null || b == null) return;
                sender = t.toString();
                text = b.toString();
            }
            // Don't read the same message twice (notifications get re-posted).
            String key = sbn.getPackageName() + "|" + sender;
            if (text.equals(lastRead.get(key))) return;
            lastRead.put(key, text);
            Notification.Action reply = null;
            if (n.actions != null)
                for (Notification.Action a : n.actions)
                    if (a.getRemoteInputs() != null && a.getRemoteInputs().length > 0) { reply = a; break; }
            WakeService.readText(sender, text, reply);
        } catch (Exception ignored) { }
    }
}
