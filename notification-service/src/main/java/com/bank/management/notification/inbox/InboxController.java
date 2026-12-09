package com.bank.management.notification.inbox;

import com.bank.management.common.web.page.PageResponse;
import com.bank.management.common.web.security.CurrentUser;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * The in-app inbox (DESIGN §10): any logged-in user, always their own notifications. The user id
 * comes from the token ({@link CurrentUser}), never from the URL or the body.
 */
@RestController
@RequestMapping("/api/notifications")
public class InboxController {
    private final InboxService inboxService;

    public InboxController(InboxService inboxService) {
        this.inboxService = inboxService;
    }

    @GetMapping("/my")
    public PageResponse<NotificationView> mine(
            @AuthenticationPrincipal CurrentUser currentUser,
            @RequestParam(defaultValue = "false") boolean unreadOnly,
            @RequestParam(required = false) NotificationType type,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return inboxService.mine(currentUser.userId(), unreadOnly, type, page, size);
    }

    @GetMapping("/my/unread-count")
    public UnreadCountResponse unreadCount(@AuthenticationPrincipal CurrentUser currentUser) {
        return inboxService.unreadCount(currentUser.userId());
    }

    /** Spring prefers the literal {@code read-all} over {@code {id}/read}; they can't clash anyway. */
    @PutMapping("/{id}/read")
    public NotificationView markRead(@AuthenticationPrincipal CurrentUser currentUser, @PathVariable long id) {
        return inboxService.markRead(currentUser.userId(), id);
    }

    @PutMapping("/read-all")
    public ReadAllResponse markAllRead(@AuthenticationPrincipal CurrentUser currentUser) {
        return inboxService.markAllRead(currentUser.userId());
    }
}
