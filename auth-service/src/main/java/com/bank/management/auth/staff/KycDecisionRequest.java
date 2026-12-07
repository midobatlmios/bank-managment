package com.bank.management.auth.staff;

import com.bank.management.auth.user.KycStatus;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Body of {@code PUT /api/users/{id}/kyc} (DESIGN §7): VERIFIED or REJECTED, and a note that is
 * required on a rejection, so the customer is told what to fix.
 *
 * <p>The "note required on reject" rule involves two fields, so it's a class-level check. It reports
 * the error on {@code note}, like any field rule, so the client can show it next to the note box.
 */
@KycDecisionRequest.NoteRequiredOnReject
public record KycDecisionRequest(
        @NotNull
        @Pattern(regexp = "VERIFIED|REJECTED", message = "must be VERIFIED or REJECTED")
        @Schema(example = "REJECTED")
        String decision,
        @Size(max = 500) @Schema(example = "The ID photo is blurry, please upload it again") String note) {

    public KycStatus status() {
        return KycStatus.valueOf(decision);
    }

    /** The note, trimmed, or null when there is nothing in it. */
    public String cleanNote() {
        return note == null || note.isBlank() ? null : note.trim();
    }

    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    @Constraint(validatedBy = NoteRequiredOnReject.Validator.class)
    public @interface NoteRequiredOnReject {
        String message() default "is required when the decision is REJECTED";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};

        class Validator implements ConstraintValidator<NoteRequiredOnReject, KycDecisionRequest> {
            @Override
            public boolean isValid(KycDecisionRequest request, ConstraintValidatorContext context) {
                if (request == null || !"REJECTED".equals(request.decision()) || request.cleanNote() != null) {
                    return true;
                }
                // Attach the error to the "note" field instead of the whole object.
                context.disableDefaultConstraintViolation();
                context.buildConstraintViolationWithTemplate(context.getDefaultConstraintMessageTemplate())
                        .addPropertyNode("note")
                        .addConstraintViolation();
                return false;
            }
        }
    }
}
