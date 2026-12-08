package com.exchange.matching.persistence.entity;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

class PositionEntityTest {

    @Test
    void averageCostIsWeightedByBuysAndUnchangedBySells() {
        PositionEntity p = new PositionEntity("alice", "AAPL");
        p.credit(new BigDecimal("100"), new BigDecimal("200")); // dotation au prix de reference
        p.credit(new BigDecimal("100"), new BigDecimal("100"));
        assertThat(p.getAverageCost()).isEqualByComparingTo("150");

        p.lock(new BigDecimal("50"));
        p.settleDebit(new BigDecimal("50"));
        assertThat(p.getAverageCost()).isEqualByComparingTo("150");

        p.lock(new BigDecimal("150"));
        p.settleDebit(new BigDecimal("150")); // position soldee: le prochain achat repart de son prix
        p.credit(new BigDecimal("10"), new BigDecimal("90"));
        assertThat(p.getAverageCost()).isEqualByComparingTo("90");
    }
}
