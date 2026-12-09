package com.bank.management.notification.preferences;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import java.util.List;

/** Only the types listed are changed; the others keep what they had. */
public record UpdatePreferencesRequest(@NotEmpty List<@NotNull @Valid PreferenceItem> preferences) {
}
