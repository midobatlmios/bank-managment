package com.bank.management.notification.preferences;

import com.bank.management.common.core.error.InvalidFieldException;
import com.bank.management.notification.inbox.NotificationType;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads and changes a user's preferences (DESIGN §10).
 *
 * <p><b>The security rule</b> is checked here, before anything is saved, so the user gets a clear
 * 400 naming the line. The {@code CHECK} constraint in the table says the same thing: if a future
 * bug skipped this method, the database would still refuse.
 *
 * <p>All or nothing: one bad line rejects the whole request, so a screen never ends up half saved.
 *
 * <p><b>Staff-only types</b> (task 4.13) exist only for staff: a customer doesn't see them and
 * can't set them. {@code staff} comes from the caller's token, never from the request.
 */
@Service
public class PreferenceService {
    private final NotificationPreferences preferences;

    public PreferenceService(NotificationPreferences preferences) {
        this.preferences = preferences;
    }

    @Transactional(readOnly = true)
    public PreferencesResponse get(long userId, boolean staff) {
        List<PreferenceView> views = preferences.allFor(userId).entrySet().stream()
                .filter(entry -> staff || !entry.getKey().isStaffOnly())
                .map(entry -> new PreferenceView(
                        entry.getKey(), entry.getValue().inApp(), entry.getValue().email(),
                        entry.getKey().isSecurity()))
                .toList();
        return new PreferencesResponse(views);
    }

    @Transactional
    public PreferencesResponse update(long userId, boolean staff, UpdatePreferencesRequest request) {
        List<PreferenceItem> items = request.preferences();
        Set<NotificationType> seen = EnumSet.noneOf(NotificationType.class);
        for (int i = 0; i < items.size(); i++) {
            PreferenceItem item = items.get(i);
            String field = "preferences[" + i + "]";
            if (item.type().isStaffOnly() && !staff) {
                throw new InvalidFieldException(field + ".type", "is for staff only");
            }
            if (!seen.add(item.type())) {
                throw new InvalidFieldException(field + ".type", "is listed twice");
            }
            if (item.type().isSecurity() && !item.inApp() && !item.email()) {
                throw new InvalidFieldException(field,
                        "security notifications need at least one channel (in-app or email)");
            }
        }
        for (PreferenceItem item : items) {
            preferences.set(userId, item.type(), new Channels(item.inApp(), item.email()));
        }
        return get(userId, staff);
    }
}
