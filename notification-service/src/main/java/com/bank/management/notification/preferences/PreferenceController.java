package com.bank.management.notification.preferences;

import com.bank.management.common.web.security.CurrentUser;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET/PUT /api/notifications/preferences}: any logged-in user, always <b>their own</b>
 * preferences. The user id comes from the token, never from the request, so nobody can read or
 * change someone else's.
 */
@RestController
@RequestMapping("/api/notifications/preferences")
public class PreferenceController {
    private final PreferenceService preferenceService;

    public PreferenceController(PreferenceService preferenceService) {
        this.preferenceService = preferenceService;
    }

    @GetMapping
    public PreferencesResponse get(@AuthenticationPrincipal CurrentUser currentUser) {
        return preferenceService.get(currentUser.userId(), isStaff(currentUser));
    }

    @PutMapping
    public PreferencesResponse update(
            @AuthenticationPrincipal CurrentUser currentUser,
            @Valid @RequestBody UpdatePreferencesRequest request) {
        return preferenceService.update(currentUser.userId(), isStaff(currentUser), request);
    }

    private static boolean isStaff(CurrentUser currentUser) {
        return currentUser.hasRole("EMPLOYEE") || currentUser.hasRole("ADMIN");
    }
}
