package com.exchange.matching.service;

import com.exchange.matching.exception.MarketClosedException;
import com.exchange.matching.model.AccountStatus;
import com.exchange.matching.cache.SymbolCatalog;
import com.exchange.matching.model.SymbolInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SymbolServiceTest {

    /** Le referentiel mis en cache: SymbolService ne lit plus jamais la base lui-meme. */
    @Mock
    private SymbolCatalog catalog;

    @InjectMocks
    private SymbolService service;

    private final SymbolInfo apple = new SymbolInfo("AAPL", "Apple Inc.", new BigDecimal("230"), AccountStatus.ACTIVE);

    @Test
    void list_shouldReturnSymbolsInListingOrder() {
        SymbolInfo tesla = new SymbolInfo("TSLA", "Tesla", new BigDecimal("250"), AccountStatus.ACTIVE);
        when(catalog.all()).thenReturn(List.of(apple, tesla));

        assertThat(service.list()).containsExactly(apple, tesla);
        assertThat(service.codes()).containsExactly("AAPL", "TSLA");
    }

    @Test
    void list_whenNoSymbol_shouldReturnEmpty() {
        when(catalog.all()).thenReturn(List.of());

        assertThat(service.codes()).isEmpty();
    }

    @Test
    void require_whenExists_shouldReturnSymbol() {
        when(catalog.all()).thenReturn(List.of(apple));

        assertThat(service.require("AAPL")).isEqualTo(apple);
    }

    @Test
    void require_whenUnknown_shouldThrow() {
        when(catalog.all()).thenReturn(List.of(apple));

        assertThatThrownBy(() -> service.require("XXX"))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("Symbole inconnu: XXX");
    }

    @Test
    void requireTradable_whenActive_shouldReturnSymbol() {
        when(catalog.all()).thenReturn(List.of(apple));

        assertThat(service.requireTradable("AAPL")).isEqualTo(apple);
    }

    @Test
    void requireTradable_whenSuspended_shouldThrowMarketClosed() {
        when(catalog.all()).thenReturn(List.of(new SymbolInfo("AAPL", "Apple Inc.", new BigDecimal("230"), AccountStatus.SUSPENDED)));

        assertThatThrownBy(() -> service.requireTradable("AAPL"))
            .isInstanceOf(MarketClosedException.class)
            .hasMessage("La cotation de AAPL est suspendue");
    }
}
