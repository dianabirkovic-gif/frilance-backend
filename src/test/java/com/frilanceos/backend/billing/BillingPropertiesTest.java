package com.frilanceos.backend.billing;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class BillingPropertiesTest {

    @Test
    void theFreeListIgnoresCaseSpacesAndBlanks() {
        BillingProperties p = new BillingProperties(299, 699, 14, 14, List.of(" Owner@Example.com ", ""));

        assertThat(p.isFreeAccount("owner@example.com")).isTrue();
        assertThat(p.isFreeAccount("OWNER@example.COM")).isTrue();
        assertThat(p.isFreeAccount("someone@example.com")).isFalse();
        assertThat(p.isFreeAccount(null)).isFalse();
    }

    @Test
    void withNoListNobodyIsFree() {
        assertThat(new BillingProperties(299, 699, 14, 14, null).isFreeAccount("owner@example.com")).isFalse();
    }
}
