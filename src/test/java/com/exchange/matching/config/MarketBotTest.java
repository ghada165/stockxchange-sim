package com.exchange.matching.config;

import com.exchange.matching.TestInjection;
import com.exchange.matching.dto.MarketSummaryResponse;
import com.exchange.matching.dto.PlaceOrderRequest;
import com.exchange.matching.model.AccountStatus;
import com.exchange.matching.model.OrderSide;
import com.exchange.matching.model.OrderStatus;
import com.exchange.matching.model.OrderType;
import com.exchange.matching.persistence.entity.OrderEntity;
import com.exchange.matching.persistence.repository.OrderRepository;
import com.exchange.matching.persistence.repository.TradeRepository;
import com.exchange.matching.service.TradingService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MarketBotTest {

    private final TradingService trading = mock(TradingService.class);
    private final OrderRepository orders = mock(OrderRepository.class);
    private final TradeRepository trades = mock(TradeRepository.class);
    private final MarketBot bot = TestInjection.inject(new MarketBot(), trading, orders, trades);

    private static MarketSummaryResponse aapl(AccountStatus status) {
        return new MarketSummaryResponse("AAPL", "Apple", status, new BigDecimal("230"), new BigDecimal("230"),
            new BigDecimal("229.9"), new BigDecimal("230.1"));
    }

    @Test
    void botIdsCannotBeTakenByARegisteredUser() {
        assertThat(MarketBot.isBot("bot:1")).isTrue();
        // ":" est refuse par la validation de l'inscription
        assertThat(MarketBot.BOT_IDS).allSatisfy(id -> assertThat(id).doesNotMatch("^[a-zA-Z0-9._-]{3,32}$"));
        assertThat(MarketBot.isBot("bot-1")).isFalse();
        assertThat(MarketBot.isBot("alice")).isFalse();
    }

    @Test
    void tickPlacesOneOrderForABotAndCancelsItsStaleOrders() {
        when(trading.getMarketSummaries()).thenReturn(List.of(aapl(AccountStatus.ACTIVE)));
        OrderEntity stale = new OrderEntity("stale", "bot:1", "AAPL", OrderSide.BUY, OrderType.LIMIT,
            new BigDecimal("150"), new BigDecimal("150"), BigDecimal.ONE, BigDecimal.ONE, OrderStatus.OPEN,
            Instant.now(), 1);
        when(orders.findBySymbolAndUserIdAndStatusIn(eq("AAPL"), anyString(), anyList())).thenReturn(List.of(stale));

        bot.tick();

        ArgumentCaptor<String> who = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<PlaceOrderRequest> what = ArgumentCaptor.forClass(PlaceOrderRequest.class);
        verify(trading).placeOrder(who.capture(), what.capture());
        assertThat(MarketBot.BOT_IDS).contains(who.getValue());
        assertThat(what.getValue().symbol()).isEqualTo("AAPL");
        assertThat(what.getValue().type()).isIn(OrderType.LIMIT, OrderType.MARKET);
        // 150 $ est a plus de 2 % de la juste valeur (~230): annule
        verify(trading).cancelOrder(anyString(), eq("stale"));
    }

    @Test
    void tickIgnoresSuspendedSymbols() {
        when(trading.getMarketSummaries()).thenReturn(List.of(aapl(AccountStatus.SUSPENDED)));

        bot.tick();

        verify(trading, never()).placeOrder(anyString(), any());
    }

    @Test
    void purgeTargetsOnlyBotAccounts() {
        bot.purge();

        verify(orders).deleteFinished(eq(MarketBot.BOT_IDS), anyList(), any(Instant.class));
        verify(trades).deleteBetween(eq(MarketBot.BOT_IDS), any(Instant.class));
    }
}
