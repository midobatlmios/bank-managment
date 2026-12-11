package com.bank.management.fraud.admin;

import com.bank.management.fraud.rule.RuleType;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import tools.jackson.databind.JsonNode;

/** What the rules API sends and receives (DESIGN §9, "Rules API and stats details"). */
public final class RuleViews {
    private RuleViews() {
    }

    /**
     * One rule, as an admin sees it.
     *
     * @param parameters the JSON object itself ({@code {"minAmount": "20000.00"}}), not a string
     * @param version    send it back with a change: it proves you changed the rule you read
     */
    public record RuleView(
            long id,
            String code,
            String name,
            RuleType type,
            JsonNode parameters,
            int weight,
            boolean enabled,
            long version,
            Instant createdAt,
            Instant updatedAt) {
    }

    /**
     * {@code POST /api/fraud/rules}. The parameters a type needs are checked by {@code FraudRules}, the
     * same code that loads rules for the pre-check, so the API can't accept what the engine would skip.
     *
     * @param code    upper case, digits and {@code _}, like the seeded ones ({@code HIGH_AMOUNT})
     * @param enabled {@code true} if left out
     */
    public record CreateRuleRequest(
            @NotBlank @Size(max = 50) @Pattern(regexp = "[A-Z][A-Z0-9_]*", message = "must look like HIGH_AMOUNT")
            String code,
            @NotBlank @Size(max = 100) String name,
            @NotNull RuleType type,
            @NotNull JsonNode parameters,
            @NotNull @Min(1) @Max(100) Integer weight,
            Boolean enabled) {
    }

    /**
     * {@code PUT /api/fraud/rules/{id}}. No {@code code} or {@code type}: those never change.
     *
     * @param version the version you read; if the rule changed since, the answer is 409
     */
    public record UpdateRuleRequest(
            @NotBlank @Size(max = 100) String name,
            @NotNull JsonNode parameters,
            @NotNull @Min(1) @Max(100) Integer weight,
            @NotNull @PositiveOrZero Long version) {
    }
}
