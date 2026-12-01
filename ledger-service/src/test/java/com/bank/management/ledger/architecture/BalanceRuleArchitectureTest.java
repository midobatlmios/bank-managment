package com.bank.management.ledger.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.bank.management.ledger.account.LedgerAccount;
import com.bank.management.ledger.journal.PostingService;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchRule;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/**
 * The project's most important rule, checked by the compiler output instead of by memory:
 * <b>only PostingService changes a customer balance</b> (DESIGN §4, CLAUDE.md).
 *
 * <p>Why it matters: PostingService is the one place that locks the accounts, checks the
 * overdraft and freezes, and writes the balanced postings in the same transaction. A balance
 * changed anywhere else would not match the journal, and the reconciliation would fail.
 *
 * <p>{@code LedgerAccount.applyPostedBalance} is the only method that writes the cached balance
 * (the constructor sets 0). ArchUnit reads the compiled classes of the main code and fails if
 * any class other than PostingService calls it. Test code is not imported: test helpers go
 * through PostingService anyway.
 */
class BalanceRuleArchitectureTest {
    private static final JavaClasses MAIN_CLASSES = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages("com.bank.management.ledger");

    /** Guards the guard: if the import found nothing, the rule below would pass for nothing. */
    @Test
    void mainClassesAreImported() {
        assertTrue(MAIN_CLASSES.contain(PostingService.class));
        assertTrue(MAIN_CLASSES.contain(LedgerAccount.class));
    }

    @Test
    void onlyPostingServiceAppliesBalances() {
        ArchRule rule = noClasses()
                .that().doNotHaveFullyQualifiedName(PostingService.class.getName())
                .should().callMethod(LedgerAccount.class, "applyPostedBalance", BigDecimal.class, Instant.class)
                .because("only PostingService may change a balance (DESIGN §4)");

        rule.check(MAIN_CLASSES);
    }
}
