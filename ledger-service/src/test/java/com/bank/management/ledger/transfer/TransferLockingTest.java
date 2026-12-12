package com.bank.management.ledger.transfer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Task 6.7.2: {@code banking.transfer.locking} as people write it in YAML or an environment variable. */
class TransferLockingTest {
    @Test
    void readsTheSettingWhateverTheCase() {
        assertThat(TransferLocking.fromSetting("optimistic")).isEqualTo(TransferLocking.OPTIMISTIC);
        assertThat(TransferLocking.fromSetting(" PESSIMISTIC ")).isEqualTo(TransferLocking.PESSIMISTIC);
        assertThat(TransferLocking.OPTIMISTIC.tag()).isEqualTo("optimistic");
    }

    @Test
    void aWrongValueStopsTheStartWithAClearMessage() {
        assertThatThrownBy(() -> TransferLocking.fromSetting("optimstic"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("banking.transfer.locking must be pessimistic or optimistic");
        assertThatThrownBy(() -> TransferLocking.fromSetting(null))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
