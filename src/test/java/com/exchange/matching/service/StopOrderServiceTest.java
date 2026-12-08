package com.exchange.matching.service;

import com.exchange.matching.TestInjection;
import com.exchange.matching.dto.OrderResponse;
import com.exchange.matching.dto.PlaceOrderRequest;
import com.exchange.matching.exception.InsufficientFundsException;
import com.exchange.matching.model.AccountStatus;
import com.exchange.matching.model.ActivityType;
import com.exchange.matching.model.OrderSide;
import com.exchange.matching.model.OrderStatus;
import com.exchange.matching.model.OrderType;
import com.exchange.matching.model.SymbolInfo;
import com.exchange.matching.persistence.entity.OrderEntity;
import com.exchange.matching.persistence.entity.TradeEntity;
import com.exchange.matching.persistence.repository.OrderRepository;
import com.exchange.matching.persistence.repository.TradeRepository;
import com.exchange.matching.persistence.repository.WalletRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests unitaires de StopOrderService, TradingService etant un mock: on verifie
 * ce que le service decide (accepter, plafonner, declencher, rejeter), pas
 * l'execution des ordres MARKET (voir TradingServiceTest pour le bout en bout).
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class StopOrderServiceTest {

    private static final String AAPL = "AAPL";

    @Mock private OrderRepository orderRepository;
    @Mock private TradeRepository tradeRepository;
    @Mock private WalletRepository walletRepository;
    @Mock private SymbolService symbolService;
    @Mock private ActivityLogService activityLog;
    @Mock private TradingService tradingService;

    private StopOrderService service;

    @BeforeEach
    void setUp() {
        service = TestInjection.inject(new StopOrderService(), orderRepository, tradeRepository, walletRepository,
            symbolService, activityLog, new TransactionTemplate(mock(PlatformTransactionManager.class)), tradingService);
        // Aucun trade: le dernier cours est le prix de reference, 230
        when(symbolService.require(AAPL))
            .thenReturn(new SymbolInfo(AAPL, "Apple Inc.", new BigDecimal("230.00"), AccountStatus.ACTIVE));
        when(tradeRepository.findTopBySymbolOrderByExecutedAtDesc(AAPL)).thenReturn(Optional.empty());
    }

    private static PlaceOrderRequest stop(OrderSide side, String price, String quantity) {
        return new PlaceOrderRequest(AAPL, side, OrderType.STOP, new BigDecimal(price), new BigDecimal(quantity));
    }

    private static OrderEntity waiting(String id, String user, OrderSide side, String price, String quantity) {
        return new OrderEntity(id, user, AAPL, side, OrderType.STOP, new BigDecimal(price), null,
            new BigDecimal(quantity), new BigDecimal(quantity), OrderStatus.OPEN, Instant.now(), 0L);
    }

    private static TradeEntity tradeAt(String price) {
        TradeEntity trade = mock(TradeEntity.class);
        when(trade.getPrice()).thenReturn(new BigDecimal(price));
        return trade;
    }

    // ------------------------------------------------------------------
    // Placement et annulation
    // ------------------------------------------------------------------

    @Test
    void place_savesAWaitingStop_underTheWalletLock_withoutSendingAnyOrder() {
        OrderResponse response = service.place("alice", stop(OrderSide.SELL, "225", "5"));

        assertThat(response.status()).isEqualTo(OrderStatus.OPEN);
        assertThat(response.type()).isEqualTo(OrderType.STOP);
        ArgumentCaptor<OrderEntity> saved = ArgumentCaptor.forClass(OrderEntity.class);
        InOrder order = inOrder(tradingService, walletRepository, orderRepository);
        order.verify(tradingService).openAccount("alice");
        order.verify(walletRepository).findByUserIdForUpdate("alice");
        order.verify(orderRepository).countByUserIdAndTypeAndStatus("alice", OrderType.STOP, OrderStatus.OPEN);
        order.verify(orderRepository).save(saved.capture());
        assertThat(saved.getValue().getPrice()).isEqualByComparingTo("225");
        assertThat(saved.getValue().getStatus()).isEqualTo(OrderStatus.OPEN);
        verify(tradingService, never()).placeTriggeredStop(anyString(), anyString(), any());
    }

    @Test
    void place_whenThresholdIsAlreadyReached_isRefused() {
        assertThatThrownBy(() -> service.place("alice", stop(OrderSide.SELL, "235", "5")))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("un stop de vente doit etre en dessous");
        assertThatThrownBy(() -> service.place("alice", stop(OrderSide.BUY, "230", "5")))
            .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("un stop d'achat doit etre au-dessus");
        verify(orderRepository, never()).save(any());
    }

    @Test
    void place_beyondTheCapPerAccount_isRefused() {
        when(orderRepository.countByUserIdAndTypeAndStatus("alice", OrderType.STOP, OrderStatus.OPEN))
            .thenReturn((long) StopOrderService.MAX_OPEN_STOPS);

        assertThatThrownBy(() -> service.place("alice", stop(OrderSide.SELL, "200", "1")))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("Maximum");
        verify(orderRepository, never()).save(any());
    }

    @Test
    void place_whenATradeReachedTheThresholdMeanwhile_triggersTheStopAtOnce() {
        // 1re lecture (controle du seuil): 230. 2e lecture, une fois le stop enregistre: 224.
        TradeEntity passed = tradeAt("224");
        when(tradeRepository.findTopBySymbolOrderByExecutedAtDesc(AAPL))
            .thenReturn(Optional.empty(), Optional.of(passed));
        when(orderRepository.findReachedStops(eq(AAPL), any()))
            .thenReturn(List.of(waiting("s1", "alice", OrderSide.SELL, "225", "5")));
        OrderEntity triggered = waiting("s1", "alice", OrderSide.SELL, "225", "5");
        triggered.setStatus(OrderStatus.TRIGGERED);
        when(orderRepository.findById(anyString())).thenReturn(Optional.of(triggered));

        OrderResponse response = service.place("alice", stop(OrderSide.SELL, "225", "5"));

        verify(orderRepository).findReachedStops(AAPL, new BigDecimal("224"));
        verify(tradingService).placeTriggeredStop(eq("s1"), eq("alice"), any());
        assertThat(response.status()).isEqualTo(OrderStatus.TRIGGERED);
    }

    @Test
    void cancel_onlyWorksWhileTheStopIsWaiting() {
        when(orderRepository.switchStatus("s1", OrderStatus.OPEN, OrderStatus.CANCELLED)).thenReturn(1, 0);

        service.cancel("s1");

        assertThatThrownBy(() -> service.cancel("s1")).isInstanceOf(IllegalStateException.class);
    }

    // ------------------------------------------------------------------
    // Declenchement
    // ------------------------------------------------------------------

    @Test
    void onLastPrice_replacesEachReachedStopByAMarketOrderOfSameSideAndQuantity() {
        when(orderRepository.findReachedStops(AAPL, new BigDecimal("224")))
            .thenReturn(List.of(waiting("s1", "alice", OrderSide.SELL, "225", "5")));

        service.onLastPrice(AAPL, new BigDecimal("224"));

        ArgumentCaptor<PlaceOrderRequest> sent = ArgumentCaptor.forClass(PlaceOrderRequest.class);
        verify(tradingService).placeTriggeredStop(eq("s1"), eq("alice"), sent.capture());
        assertThat(sent.getValue().type()).isEqualTo(OrderType.MARKET);
        assertThat(sent.getValue().side()).isEqualTo(OrderSide.SELL);
        assertThat(sent.getValue().price()).isNull();
        assertThat(sent.getValue().quantity()).isEqualByComparingTo("5");
        // Le passage a TRIGGERED appartient a la transaction de TradingService, pas a ce service
        verify(orderRepository, never()).switchStatus(anyString(), any(), any());
    }

    @Test
    void onLastPrice_whenTheMarketOrderIsRefused_rejectsTheStopStillWaiting() {
        when(orderRepository.findReachedStops(eq(AAPL), any()))
            .thenReturn(List.of(waiting("s1", "alice", OrderSide.BUY, "235", "5")));
        when(tradingService.placeTriggeredStop(eq("s1"), eq("alice"), any()))
            .thenThrow(new InsufficientFundsException("Solde disponible insuffisant"));
        when(orderRepository.switchStatus("s1", OrderStatus.OPEN, OrderStatus.REJECTED)).thenReturn(1);

        service.onLastPrice(AAPL, new BigDecimal("236"));

        verify(orderRepository).switchStatus("s1", OrderStatus.OPEN, OrderStatus.REJECTED);
        verify(activityLog).record(eq("alice"), eq(ActivityType.ORDER_REJECTED), contains("Solde disponible insuffisant"));
    }

    @Test
    void onLastPrice_whenAnotherThreadTookTheStop_leavesItAlone_andGoesOn() {
        when(orderRepository.findReachedStops(eq(AAPL), any())).thenReturn(List.of(
            waiting("s1", "alice", OrderSide.SELL, "225", "5"), waiting("s2", "bob", OrderSide.SELL, "226", "2")));
        when(tradingService.placeTriggeredStop(eq("s1"), eq("alice"), any()))
            .thenThrow(new StopOrderService.StopNoLongerWaitingException("s1"));

        service.onLastPrice(AAPL, new BigDecimal("224"));

        verify(orderRepository, never()).switchStatus(anyString(), any(), any());
        verify(activityLog, never()).record(anyString(), any(), anyString());
        verify(tradingService).placeTriggeredStop(eq("s2"), eq("bob"), any());
    }

    @Test
    void onLastPrice_calledAgainByATriggeredOrder_isQueuedAndHandledByTheSameLoop() {
        when(orderRepository.findReachedStops(AAPL, new BigDecimal("224")))
            .thenReturn(List.of(waiting("s1", "alice", OrderSide.SELL, "225", "6")));
        when(orderRepository.findReachedStops(AAPL, new BigDecimal("220")))
            .thenReturn(List.of(waiting("s2", "bob", OrderSide.SELL, "221", "3")));
        // L'ordre MARKET d'alice fait descendre le cours a 220: TradingService rappelle onLastPrice
        when(tradingService.placeTriggeredStop(eq("s1"), eq("alice"), any())).thenAnswer(call -> {
            service.onLastPrice(AAPL, new BigDecimal("220"));
            // En file, pas encore traite: pas de recursion
            verify(orderRepository, never()).findReachedStops(AAPL, new BigDecimal("220"));
            return null;
        });

        service.onLastPrice(AAPL, new BigDecimal("224"));

        verify(orderRepository, times(1)).findReachedStops(AAPL, new BigDecimal("220"));
        verify(tradingService).placeTriggeredStop(eq("s2"), eq("bob"), any());
    }
}
