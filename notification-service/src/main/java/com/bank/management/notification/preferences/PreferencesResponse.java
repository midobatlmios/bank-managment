package com.bank.management.notification.preferences;

import java.util.List;

/** Same shape as the PUT body, so a screen can send back what it received. */
public record PreferencesResponse(List<PreferenceView> preferences) {
}
