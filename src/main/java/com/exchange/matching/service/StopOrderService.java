package com.exchange.matching.service;

import com.exchange.matching.dto.OrderResponse;
import com.exchange.matching.dto.PlaceOrderRequest;
import com.exchange.matching.model.ActivityType;
import com.exchange.matching.model.OrderSide;
import com.exchange.matching.model.OrderStatus;
import com.exchange.matching.model.OrderType;
import com.exchange.matching.persistence.entity.OrderEntity;
import com.exchange.matching.persistence.entity.TradeEntity;
import com.exchange.matching.persistence.repository.OrderRepository;
import com.exchange.matching.persistence.repository.TradeRepository;
import com.exchange.matching.persistence.repository.WalletRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.UUID;

/**
 * Ordres stop: ils attendent HORS du carnet, sans rien bloquer, jusqu'a ce que
 * le dernier cours atteigne leur seuil; ils sont alors remplaces par un ordre
 * MARKET de meme sens et de meme quantite.
 *
 * Cycle de vie: OPEN (en attente) -> TRIGGERED (remplace par un ordre MARKET),
 * REJECTED (seuil atteint mais ordre MARKET impossible) ou CANCELLED.
 *
 * TradingService appelle ce service a chaque nouveau cours, et ce service lui
 * renvoie les ordres MARKET a passer: la dependance est circulaire, d'ou le
 * {@code @Lazy} sur TradingService (Spring injecte un proxy resolu au premier appel).
 */
@Service
public class StopOrderService {

    private static final Logger log = LoggerFactory.getLogger(StopOrderService.class);

    /** Plafond d'ordres stop en attente par compte. */
    public static final int MAX_OPEN_STOPS = 20;

    /** Le stop n'est plus OPEN: deja pris par un autre thread, ou annule entre-temps. */
    public static final class StopNoLongerWaitingException extends RuntimeException {
        public StopNoLongerWaitingException(String stopId) {
            super("Le stop " + stopId + " n'est plus en attente");
        }
    }

    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private TradeRepository tradeRepository;
    @Autowired
    private WalletRepository walletRepository;
    @Autowired
    private SymbolService symbolService;
    @Autowired
    private ActivityLogService activityLog;
    @Autowired
    private TransactionTemplate transactionTemplate;
    @Lazy
    @Autowired
    private TradingService tradingService;

    /** Cours a traiter, par thread: une cascade de declenchements reste une boucle, jamais une recursion. */
    private final ThreadLocal<ArrayDeque<Map.Entry<String, BigDecimal>>> pendingStopChecks = new ThreadLocal<>();

    // ------------------------------------------------------------------
    // Placement et annulation
    // ------------------------------------------------------------------

    /**
     * Enregistre un ordre stop, sans passer par le carnet. Rien n'est bloque: les fonds
     * (achat) ou les actions (vente) sont verifies au declenchement, comme pour tout
     * ordre MARKET. Le seuil doit encore etre a atteindre, sinon c'est un ordre au marche.
     */
    public OrderResponse place(String userId, PlaceOrderRequest request) {
        BigDecimal last = lastPrice(request.symbol());
        if (reached(request.side(), request.price(), last)) {
            throw new IllegalArgumentException("Seuil deja atteint (dernier cours " + last.toPlainString()
                + "): " + (request.side() == OrderSide.BUY ? "un stop d'achat doit etre au-dessus" : "un stop de vente doit etre en dessous")
                + " du cours; passez plutot un ordre au marche");
        }
        Instant now = Instant.now();
        OrderEntity stop = new OrderEntity(UUID.randomUUID().toString(), userId, request.symbol(),
            request.side(), OrderType.STOP, request.price(), null, request.quantity(), request.quantity(),
            OrderStatus.OPEN, now, 0L);
        transactionTemplate.executeWithoutResult(status -> {
            tradingService.openAccount(userId);
            // Verrou du wallet: deux stops envoyes en meme temps par ce compte comptent l'un apres l'autre
            walletRepository.findByUserIdForUpdate(userId);
            if (orderRepository.countByUserIdAndTypeAndStatus(userId, OrderType.STOP, OrderStatus.OPEN) >= MAX_OPEN_STOPS) {
                throw new IllegalStateException("Maximum " + MAX_OPEN_STOPS + " ordres stop en attente par compte");
            }
            orderRepository.save(stop);
        });

        // Un trade a pu passer entre la lecture du cours et l'enregistrement: son declenchement
        // n'a pas vu ce stop. On relit le cours une fois le stop visible, pour ne pas attendre
        // le trade suivant.
        OrderStatus status = OrderStatus.OPEN;
        BigDecimal current = lastPrice(request.symbol());
        if (reached(request.side(), request.price(), current)) {
            onLastPrice(request.symbol(), current);
            status = orderRepository.findById(stop.getId()).map(OrderEntity::getStatus).orElse(OrderStatus.OPEN);
        }
        return new OrderResponse(stop.getId(), stop.getSymbol(), stop.getSide(), OrderType.STOP,
            stop.getPrice(), stop.getQuantity(), stop.getRemainingQuantity(), status, now);
    }

    /** Annule un stop en attente: hors du carnet et rien de bloque, il suffit de l'obtenir avant un declenchement. */
    public void cancel(String stopId) {
        if (orderRepository.switchStatus(stopId, OrderStatus.OPEN, OrderStatus.CANCELLED) != 1) {
            throw new IllegalStateException("Cet ordre stop n'est plus en attente");
        }
    }

    // ------------------------------------------------------------------
    // Declenchement
    // ------------------------------------------------------------------

    /**
     * Nouveau dernier cours: declenche les stops atteints. Les ordres MARKET qu'ils envoient
     * produisent de nouveaux cours, mis en file et traites par la boucle du premier appel.
     */
    public void onLastPrice(String symbol, BigDecimal last) {
        ArrayDeque<Map.Entry<String, BigDecimal>> queue = pendingStopChecks.get();
        if (queue != null) {
            queue.add(Map.entry(symbol, last)); // deja dans une cascade sur ce thread
            return;
        }
        queue = new ArrayDeque<>();
        queue.add(Map.entry(symbol, last));
        pendingStopChecks.set(queue);
        try {
            while (!queue.isEmpty()) {
                Map.Entry<String, BigDecimal> next = queue.poll();
                triggerStops(next.getKey(), next.getValue());
            }
        } finally {
            pendingStopChecks.remove();
        }
    }

    /**
     * Declenche les stops dont le seuil est atteint par ce cours. Chaque stop passe a TRIGGERED
     * dans la transaction qui enregistre son ordre MARKET (voir TradingService.placeTriggeredStop):
     * un seul thread l'obtient, et un echec de cette transaction le laisse OPEN.
     */
    void triggerStops(String symbol, BigDecimal last) {
        for (OrderEntity stop : orderRepository.findReachedStops(symbol, last)) {
            try {
                tradingService.placeTriggeredStop(stop.getId(), stop.getUserId(),
                    new PlaceOrderRequest(symbol, stop.getSide(), OrderType.MARKET, null, stop.getQuantity()));
            } catch (StopNoLongerWaitingException e) {
                // Pris par un autre thread ou annule entre-temps: rien a faire
            } catch (RuntimeException e) {
                // Fonds ou titres insuffisants, carnet vide, marche ferme...: l'ordre MARKET n'a pas
                // ete enregistre et le stop est encore OPEN; il est rejete.
                if (orderRepository.switchStatus(stop.getId(), OrderStatus.OPEN, OrderStatus.REJECTED) == 1) {
                    activityLog.record(stop.getUserId(), ActivityType.ORDER_REJECTED,
                        "Stop " + stop.getSide() + " " + symbol + " declenche mais rejete: " + e.getMessage());
                } else {
                    // L'ordre MARKET est enregistre (stop TRIGGERED) mais son execution a echoue ensuite
                    log.error("Stop {} declenche, mais son ordre au marche a echoue apres enregistrement", stop.getId(), e);
                }
            }
        }
    }

    private static boolean reached(OrderSide side, BigDecimal threshold, BigDecimal last) {
        return side == OrderSide.BUY ? last.compareTo(threshold) >= 0 : last.compareTo(threshold) <= 0;
    }

    private BigDecimal lastPrice(String symbol) {
        return tradeRepository.findTopBySymbolOrderByExecutedAtDesc(symbol)
            .map(TradeEntity::getPrice)
            .orElseGet(() -> symbolService.require(symbol).referencePrice());
    }
}
