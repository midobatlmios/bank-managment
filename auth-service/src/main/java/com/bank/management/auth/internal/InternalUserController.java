package com.bank.management.auth.internal;

import com.bank.management.auth.user.UserRepository;
import com.bank.management.common.core.error.NotFoundException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * Endpoints for other services, never for browsers: service key instead of an access token (see
 * SecurityConfiguration), and the gateway refuses {@code /internal/**} (DESIGN §6.2).
 */
@RestController
public class InternalUserController {
    private final UserRepository userRepository;

    public InternalUserController(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @GetMapping("/internal/users/{id}/summary")
    public UserSummaryResponse summary(@PathVariable long id) {
        return userRepository.findById(id)
                .map(UserSummaryResponse::from)
                .orElseThrow(() -> new NotFoundException("User not found"));
    }
}
