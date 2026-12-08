package com.exchange.matching.config;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

class HistorySeederTest {

    private static final Instant NOW = Instant.parse("2026-12-08T12:00:00Z");

    @Test
    void backwardWalkStaysInWindowAndGoesBackInTime() {
        Instant limit = NOW.minus(Duration.ofDays(7));
        List<Object[]> rows = HistorySeeder.walk("AAPL", 200, 200, NOW, limit, true,
            NOW.minus(HistorySeeder.DENSE), new Random(1));

        assertThat(rows).hasSizeBetween(2000, 4000); // ~960 denses + ~1900 espacees
        Instant previous = NOW;
        for (Object[] row : rows) {
            Instant t = ((Timestamp) row[8]).toInstant();
            assertThat(t).isBefore(previous).isAfter(limit);
            previous = t;
            assertThat(((BigDecimal) row[6]).doubleValue()).isBetween(140.0, 260.0); // rappel vers la reference
            assertThat(row[4]).isNotEqualTo(row[5]);
        }
    }

    @Test
    void forwardWalkFillsGapUpToNow() {
        Instant from = NOW.minus(Duration.ofHours(1));
        List<Object[]> rows = HistorySeeder.walk("AAPL", 200, 210, from, NOW, false, from, new Random(2));

        assertThat(rows).hasSizeBetween(80, 160); // une transaction toutes les ~30 s
        assertThat(((Timestamp) rows.get(0)[8]).toInstant()).isAfter(from);
        assertThat(((Timestamp) rows.get(rows.size() - 1)[8]).toInstant()).isBefore(NOW);
    }
}
