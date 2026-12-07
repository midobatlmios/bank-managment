package com.bank.management.auth.profile;

import com.bank.management.common.web.security.CurrentUser;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET/PUT /api/users/me}. Any of the three roles (see SecurityConfiguration); a
 * {@code pwdChange} token has none, so it gets 403 until the temporary password is changed.
 *
 * <p>{@code @AuthenticationPrincipal} hands us the {@link CurrentUser} built from the token by the
 * shared converter: the id is the token's {@code sub}, already checked.
 */
@RestController
public class ProfileController {
    private final ProfileService profileService;

    public ProfileController(ProfileService profileService) {
        this.profileService = profileService;
    }

    @GetMapping("/api/users/me")
    public ProfileResponse me(@AuthenticationPrincipal CurrentUser currentUser) {
        return profileService.get(currentUser.userId());
    }

    @PutMapping("/api/users/me")
    public ProfileResponse updateMe(
            @AuthenticationPrincipal CurrentUser currentUser,
            @Valid @RequestBody UpdateProfileRequest request) {
        return profileService.update(currentUser.userId(), request);
    }
}
