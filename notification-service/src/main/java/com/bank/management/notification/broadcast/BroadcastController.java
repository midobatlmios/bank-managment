package com.bank.management.notification.broadcast;

import com.bank.management.common.web.security.CurrentUser;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /api/notifications/broadcast}: ADMIN only. The role check is in SecurityConfiguration,
 * with the other access rules, so a request without it never reaches this class.
 */
@RestController
@RequestMapping("/api/notifications/broadcast")
public class BroadcastController {
    private final BroadcastService broadcastService;

    public BroadcastController(BroadcastService broadcastService) {
        this.broadcastService = broadcastService;
    }

    @PostMapping
    public BroadcastResponse broadcast(
            @AuthenticationPrincipal CurrentUser currentUser,
            @Valid @RequestBody BroadcastRequest request) {
        return broadcastService.broadcast(currentUser.userId(), request);
    }
}
