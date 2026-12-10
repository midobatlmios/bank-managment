package com.bank.management.notification.broadcast;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Body of {@code POST /api/notifications/broadcast} (DESIGN §10, task 4.13).
 *
 * <p>The limits are the columns' sizes: a message that doesn't fit is refused here, with a clear
 * 400, instead of being cut without the admin knowing. The title is one line (the template's
 * first line is the title). Line breaks in the message become spaces, like in every notification.
 *
 * @param role no role = everyone
 * @param link where a click leads in the frontend: a path of our own site, never another site
 */
public record BroadcastRequest(
        @Schema(example = "CUSTOMER") BroadcastRole role,
        @NotBlank @Size(max = 200) @Pattern(regexp = "[^\\r\\n]*", message = "must be one line")
        @Schema(example = "Maintenance on Sunday") String title,
        @NotBlank @Size(max = 1000)
        @Schema(example = "The app will be closed on Sunday from 2 to 4 a.m.") String message,
        @Size(max = 255) @Pattern(regexp = "/[^/\\\\].*|/", message = "must be a path starting with /")
        @Schema(example = "/profile") String link) {
}
