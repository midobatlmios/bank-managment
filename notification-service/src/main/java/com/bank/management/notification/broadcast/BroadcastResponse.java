package com.bank.management.notification.broadcast;

/** How many notifications were written: the users reached, minus those who turned off both channels. */
public record BroadcastResponse(int recipients) {
}
