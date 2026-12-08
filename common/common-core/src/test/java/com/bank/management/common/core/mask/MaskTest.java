package com.bank.management.common.core.mask;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

class MaskTest {
    @Test
    void masksEmailLocalPartAndFullyMasksMalformedAddresses() {
        assertEquals("j***@example.com", Mask.email("john@example.com"));
        assertEquals("************", Mask.email("not-an-email"));
        assertNull(Mask.email(null));
    }

    @Test
    void masksNationalIdExceptItsLastTwoCharacters() {
        assertEquals("********34", Mask.nationalId("AB12345634"));
        assertEquals("**", Mask.nationalId("34"));
        assertNull(Mask.nationalId(null));
    }

    @Test
    void masksAccountNumberExceptItsLastFourCharacters() {
        assertEquals("********3456", Mask.accountNumber("123456783456"));
        assertEquals("****", Mask.accountNumber("1234"));
        assertNull(Mask.accountNumber(null));
    }

    @Test
    void masksPersonNameToFirstNameAndInitial() {
        assertEquals("Yassine A.", Mask.personName("Yassine", "Alami"));
        assertEquals("Amina E.", Mask.personName("Amina", "el Fassi"));
    }
}
