package com.bank.management.notification.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** Task 4.8: every type has a working template in both languages. No Spring, no database. */
class NotificationTemplatesTest {
    private final NotificationTemplates templates = new NotificationTemplates();

    /** A missing or broken file would otherwise only show up when that event first arrives. */
    /** BROADCAST is only the admin's own text: tested below, with that text. */
    @ParameterizedTest
    @EnumSource(value = NotificationType.class, mode = EnumSource.Mode.EXCLUDE, names = "BROADCAST")
    void everyTypeHasATitleAndAMessageInBothLanguages(NotificationType type) {
        for (NotificationLanguage language : NotificationLanguage.values()) {
            RenderedText text = templates.render(type, language, Map.of());

            assertThat(text.title()).as("%s %s title", type, language).isNotBlank().doesNotContain("\n");
            assertThat(text.message()).as("%s %s message", type, language).isNotBlank().doesNotContain("\n");
        }
    }

    /**
     * Task 4.13: the admin's words, unchanged, in both languages. Text that looks like a template
     * is printed as it is: Thymeleaf never runs the <i>values</i> it prints, so an admin can't
     * make the template engine evaluate anything.
     */
    @Test
    void broadcastIsTheAdminsOwnText() {
        for (NotificationLanguage language : NotificationLanguage.values()) {
            RenderedText text = templates.render(NotificationType.BROADCAST, language,
                    Map.of("title", "Maintenance [(${1+1})]", "message", "Closed on Sunday ${title}, 2 → 4 a.m."));

            assertThat(text.title()).isEqualTo("Maintenance [(${1+1})]");
            assertThat(text.message()).isEqualTo("Closed on Sunday ${title}, 2 → 4 a.m.");
        }
    }

    @Test
    void amountsAreWrittenForTheLanguage() {
        BigDecimal amount = new BigDecimal("1234567.5");

        assertThat(MoneyText.format(amount, "MAD", NotificationLanguage.EN)).isEqualTo("1,234,567.50 MAD");
        assertThat(MoneyText.format(amount, "MAD", NotificationLanguage.FR)).isEqualTo("1 234 567,50 MAD");
    }

    @Test
    void unknownLanguageFallsBackToFrench() {
        assertThat(NotificationLanguage.of(null)).isEqualTo(NotificationLanguage.FR);
        assertThat(NotificationLanguage.of("ES")).isEqualTo(NotificationLanguage.FR);
        assertThat(NotificationLanguage.of("EN")).isEqualTo(NotificationLanguage.EN);
    }

    @Test
    void tooLongTextIsCut() {
        Notification notification = new Notification(1, NotificationType.KYC_UPDATED,
                new RenderedText("Title", "x".repeat(1500)), "/profile", true, java.time.Instant.now());

        assertThat(notification.getMessage()).hasSize(Notification.MESSAGE_MAX).endsWith("…");
    }
}
