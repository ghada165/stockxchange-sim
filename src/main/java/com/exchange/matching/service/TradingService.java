package com.exchange.matching.service;

import org.springframework.cache.annotation.Cacheable;
import com.exchange.matching.model.SymbolInfo;
import com.exchange.matching.cache.MarketDataCache;
import com.exchange.matching.cache.CacheNames;
import com.exchange.matching.config.ExchangeProperties;
import com.exchange.matching.exception.ForbiddenOperationException;
import com.exchange.matching.exception.MarketClosedException;
import com.exchange.matching.dto.*;
import com.exchange.matching.engine.MatchResult;
import com.exchange.matching.engine.MatchingEngine;
import com.exchange.matching.engine.OrderBook;
import com.exchange.matching.event.MarketBroadcaster;
import com.exchange.matching.event.MarketEvent;
import com.exchange.matching.exception.InsufficientFundsException;
import com.exchange.matching.exception.OrderNotFoundException;
import com.exchange.matching.model.*;
import java.time.Instant;
import com.exchange.matching.persistence.entity.OrderEntity;
import com.exchange.matching.persistence.entity.PositionEntity;
import com.exchange.matching.persistence.entity.TradeEntity;
import com.exchange.matching.persistence.entity.WalletEntity;
import com.exchange.matching.persistence.repository.OrderRepository;
import com.exchange.matching.persistence.repository.PositionRepository;
import com.exchange.matching.persistence.repository.TradeRepository;
import com.exchange.matching.persistence.repository.UserRepository;
import com.exchange.matching.persistence.repository.WalletRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.util.*;

/**
 * Orchestre le cycle de vie complet d'un ordre.
 *
 * PLACEMENT EN 3 ETAPES:
 *   1. Transaction courte: creation du compte si besoin, reservation des
 *      fonds (BUY) ou des actions (SELL), enregistrement de l'ordre OPEN.
 *      Une seule ligne de compte est verrouillee.
 *   2. Matching EN MEMOIRE dans le MatchingEngine (verrou par symbole,
 *      aucune I/O disque dans le chemin critique).
 *   3. Transaction de reglement: tous les comptes concernes sont verrouilles
 *      dans un ORDRE GLOBAL FIXE (wallets tries par userId, puis positions
 *      triees par userId, puis ordres tries par id). Deux reglements
 *      concurrents prennent donc toujours les verrous dans le meme ordre:
 *      aucun interblocage (deadlock) possible en base.
 *   Puis diffusion WebSocket, APRES le commit.
 *
 * LIMITE ASSUMEE: le matching (etape 2) n'est pas dans une transaction DB.
 * Si le reglement (etape 3) echouait, l'etat memoire et la base
 * divergeraient. Un systeme de production reglerait ca avec de l'event
 * sourcing ou un outbox pattern (journal immuable des evenements de
 * matching, la base relationnelle n'etant qu'une projection reconstruisable).
 */
@Service
public class TradingService {

    private static final Logger log = LoggerFactory.getLogger(TradingService.class);

    /**
     * Compte systeme du teneur de marche de demonstration. Il n'a pas de
     * compte utilisateur (on ne peut pas se connecter avec) et n'est pas
     * soumis aux heures d'ouverture, pour pouvoir amorcer le carnet.
     */
    public static final String MARKET_MAKER = "market-maker";

    @Autowired
    private MatchingEngine matchingEngine;
    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private TradeRepository tradeRepository;
    @Autowired
    private WalletRepository walletRepository;
    @Autowired
    private PositionRepository positionRepository;
    @Autowired
    private MarketBroadcaster broadcaster;
    @Autowired
    private MarketDataCache marketDataCache;
    @Autowired
    private ExchangeProperties properties;
    @Autowired
    private TransactionTemplate transactionTemplate;
    @Autowired
    private SymbolService symbolService;
    @Autowired
    private MarketHoursService marketHours;
    @Autowired
    private UserRepository userRepository;
    @Autowired
    private ActivityLogService activityLog;

    // ------------------------------------------------------------------
    // Placement d'ordre
    // ------------------------------------------------------------------

    public PlaceOrderResponse placeOrder(String userId, PlaceOrderRequest request) {
        try {
            checkAllowed(userId, request);
        } catch (MarketClosedException | ForbiddenOperationException e) {
            activityLog.record(userId, ActivityType.ORDER_REJECTED, describe(request) + ": " + e.getMessage());
            throw e;
        }

        if (request.type() == OrderType.STOP) {
            return placeStop(userId, request);
        }

        Order order = buildOrder(userId, request);
        BigDecimal reservationPrice = order.getType() == OrderType.LIMIT ? order.getPrice() : order.getPriceCap();

        // 1. Reservation + enregistrement de l'ordre (transaction courte)
        transactionTemplate.executeWithoutResult(status -> {
            ensureAccount(userId);
            reserve(userId, order.getSide(), order.getSymbol(), reservationPrice, order.getQuantity());
            orderRepository.save(toNewEntity(order, reservationPrice));
        });

        // 2. Matching en memoire
        MatchResult result = matchingEngine.submitOrder(order);

        // 3. Reglement des trades et statut final
        transactionTemplate.executeWithoutResult(status -> settle(order, result));

        // 4. Diffusion temps reel, seulement une fois tout commite
        broadcast(order.getSymbol(), result.trades());

        if (!MARKET_MAKER.equals(userId)) {
            BigDecimal executed = order.getQuantity().subtract(result.remainingQuantity());
            activityLog.record(userId, ActivityType.ORDER_PLACED, describe(request) + " -> " + result.status()
                + " (" + executed.stripTrailingZeros().toPlainString() + " executee(s), " + result.trades().size() + " trade(s))");
        }
        if (!result.trades().isEmpty()) {
            onTrade(order.getSymbol(), result.trades().get(result.trades().size() - 1).price());
        }
        return PlaceOrderResponse.of(order, result);
    }

    // ------------------------------------------------------------------
    // Ordres stop
    // ------------------------------------------------------------------

    /**
     * Enregistre un ordre stop, sans passer par le carnet. Rien n'est bloque: les fonds
     * (achat) ou les actions (vente) sont verifies au declenchement, comme pour tout
     * ordre MARKET. Le seuil doit encore etre a atteindre, sinon c'est un ordre au marche.
     */
    private PlaceOrderResponse placeStop(String userId, PlaceOrderRequest request) {
        BigDecimal last = lastPrice(request.symbol());
        boolean reached = request.side() == OrderSide.BUY
            ? last.compareTo(request.price()) >= 0
            : last.compareTo(request.price()) <= 0;
        if (reached) {
            throw new IllegalArgumentException("Seuil deja atteint (dernier cours " + last.toPlainString()
                + "): " + (request.side() == OrderSide.BUY ? "un stop d'achat doit etre au-dessus" : "un stop de vente doit etre en dessous")
                + " du cours; passez plutot un ordre au marche");
        }
        Instant now = Instant.now();
        OrderEntity stop = new OrderEntity(java.util.UUID.randomUUID().toString(), userId, request.symbol(),
            request.side(), OrderType.STOP, request.price(), null, request.quantity(), request.quantity(),
            OrderStatus.OPEN, now, 0L);
        transactionTemplate.executeWithoutResult(status -> {
            ensureAccount(userId);
            // Verrou du wallet: deux stops envoyes en meme temps par ce compte comptent l'un apres l'autre
            lockWallet(userId);
            if (orderRepository.countByUserIdAndTypeAndStatus(userId, OrderType.STOP, OrderStatus.OPEN) >= MAX_OPEN_STOPS) {
                throw new IllegalStateException("Maximum " + MAX_OPEN_STOPS + " ordres stop en attente par compte");
            }
            orderRepository.save(stop);
        });
        activityLog.record(userId, ActivityType.ORDER_PLACED, describe(request) + " -> STOP en attente");
        broadcast(request.symbol(), List.of());
        return new PlaceOrderResponse(new OrderResponse(stop.getId(), stop.getSymbol(), stop.getSide(), OrderType.STOP,
            stop.getPrice(), stop.getQuantity(), stop.getRemainingQuantity(), OrderStatus.OPEN, now), List.of());
    }

    private BigDecimal lastPrice(String symbol) {
        return tradeRepository.findTopBySymbolOrderByExecutedAtDesc(symbol)
            .map(TradeEntity::getPrice)
            .orElseGet(() -> symbolService.require(symbol).referencePrice());
    }

    /** Plafond d'ordres stop en attente par compte. */
    static final int MAX_OPEN_STOPS = 20;

    /** Cours a traiter pour les stops, par thread: une cascade de declenchements reste une boucle, jamais une recursion. */
    private final ThreadLocal<java.util.ArrayDeque<Map.Entry<String, BigDecimal>>> pendingStopChecks = new ThreadLocal<>();

    /**
     * Nouveau dernier cours: declenche les stops atteints. Les ordres MARKET qu'ils envoient
     * produisent de nouveaux cours, mis en file et traites par la boucle du premier appel.
     */
    private void onTrade(String symbol, BigDecimal last) {
        java.util.ArrayDeque<Map.Entry<String, BigDecimal>> queue = pendingStopChecks.get();
        if (queue != null) {
            queue.add(Map.entry(symbol, last)); // deja dans une cascade sur ce thread
            return;
        }
        queue = new java.util.ArrayDeque<>();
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
     * Declenche les stops dont le seuil est atteint par ce cours: chacun est d'abord marque
     * TRIGGERED (un seul thread l'obtient), puis remplace par un ordre MARKET de meme sens et quantite.
     */
    void triggerStops(String symbol, BigDecimal last) {
        for (OrderEntity stop : orderRepository.findReachedStops(symbol, last)) {
            if (orderRepository.switchStatus(stop.getId(), OrderStatus.OPEN, OrderStatus.TRIGGERED) != 1) {
                continue;
            }
            try {
                placeOrder(stop.getUserId(), new PlaceOrderRequest(symbol, stop.getSide(), OrderType.MARKET, null,
                    stop.getQuantity()));
            } catch (RuntimeException e) {
                // Fonds ou titres insuffisants, carnet vide, marche ferme...: le stop est rejete
                orderRepository.switchStatus(stop.getId(), OrderStatus.TRIGGERED, OrderStatus.REJECTED);
                activityLog.record(stop.getUserId(), ActivityType.ORDER_REJECTED,
                    "Stop " + stop.getSide() + " " + symbol + " declenche mais rejete: " + e.getMessage());
            }
        }
    }

    /**
     * Regles d'acces au marche, dans l'ordre: compte non suspendu, symbole
     * cote et non suspendu, marche ouvert, puis coherence prix / type.
     */
    private void checkAllowed(String userId, PlaceOrderRequest request) {
        if (userRepository.findByUsername(userId).map(u -> !u.isActive()).orElse(false)) {
            throw new ForbiddenOperationException("Votre compte est suspendu: aucun nouvel ordre n'est accepte");
        }
        symbolService.requireTradable(request.symbol());
        if (!MARKET_MAKER.equals(userId)) {
            marketHours.requireOpen();
        }
        validateRequest(request);
    }

    private static String describe(PlaceOrderRequest request) {
        String price = request.price() == null ? "au marche" : "a " + request.price().toPlainString();
        return request.side() + " " + request.quantity().stripTrailingZeros().toPlainString() + " "
            + request.symbol() + " " + request.type() + " " + price;
    }

    /**
     * Coherence prix / type d'ordre, ecrite avec un switch sur RECORD PATTERN:
     * la requete est deconstruite en ses composants, et la garde "when"
     * exprime la regle metier directement sur ces composants.
     */
    private void validateRequest(PlaceOrderRequest request) {
        switch (request) {
            case PlaceOrderRequest(String symbol, OrderSide side, OrderType type, BigDecimal price, BigDecimal quantity)
                when type == OrderType.LIMIT && price == null ->
                throw new IllegalArgumentException("Un ordre LIMIT doit avoir un prix");
            case PlaceOrderRequest(String symbol, OrderSide side, OrderType type, BigDecimal price, BigDecimal quantity)
                when type == OrderType.STOP && price == null ->
                throw new IllegalArgumentException("Un ordre STOP doit avoir un prix de declenchement");
            case PlaceOrderRequest(String symbol, OrderSide side, OrderType type, BigDecimal price, BigDecimal quantity)
                when type == OrderType.MARKET && price != null ->
                throw new IllegalArgumentException("Un ordre MARKET ne doit pas avoir de prix");
            default -> { /* requete coherente */ }
        }
    }

    /**
     * Un LIMIT est cree tel quel. Un MARKET recoit un prix plafond (BUY) ou
     * plancher (SELL): le pire prix qu'il faudrait atteindre dans le carnet
     * actuel pour executer toute la quantite. Les fonds sont bloques sur ce
     * prix, et le moteur refuse d'executer au-dela: un acheteur ne peut donc
     * jamais depenser plus que ce qui a ete reserve.
     */
    private Order buildOrder(String userId, PlaceOrderRequest request) {
        if (request.type() == OrderType.LIMIT) {
            return new Order(userId, request.symbol(), request.side(), OrderType.LIMIT,
                request.price(), request.quantity());
        }
        BigDecimal cap = matchingEngine.estimatePriceCap(request.symbol(), request.side(), request.quantity())
            .orElseThrow(() -> new IllegalStateException(
                "Aucune contrepartie sur " + request.symbol() + ": impossible de passer un ordre au marche"));
        return Order.marketWithCap(userId, request.symbol(), request.side(), request.quantity(), cap);
    }

    /**
     * Bloque les fonds (BUY) ou les actions (SELL) AVANT le matching: un
     * utilisateur ne peut jamais placer un ordre qu'il ne peut pas honorer.
     */
    private void reserve(String userId, OrderSide side, String symbol,
                         BigDecimal reservationPrice, BigDecimal quantity) {
        if (side == OrderSide.BUY) {
            WalletEntity wallet = lockWallet(userId);
            BigDecimal required = reservationPrice.multiply(quantity);
            if (required.compareTo(wallet.availableBalance()) > 0) {
                throw new InsufficientFundsException(
                    "Solde disponible insuffisant: requis=" + required + " $, disponible=" + wallet.availableBalance() + " $");
            }
            wallet.lock(required);
        } else {
            PositionEntity position = lockPosition(userId, symbol);
            if (quantity.compareTo(position.availableQuantity()) > 0) {
                throw new InsufficientFundsException(
                    "Actions " + symbol + " disponibles insuffisantes: requis=" + quantity
                    + ", disponible=" + position.availableQuantity());
            }
            position.lock(quantity);
        }
    }

    /**
     * Regle tous les trades d'une soumission: le cash passe de l'acheteur au
     * vendeur, les actions du vendeur a l'acheteur. Le montant debite est
     * TOUJOURS le prix d'execution reel; la reservation est liberee au prix
     * qui avait servi a la bloquer. La difference ("price improvement")
     * revient donc bien a l'acheteur.
     */
    private void settle(Order incoming, MatchResult result) {
        List<Trade> trades = result.trades();

        // Verrous dans un ordre global fixe: wallets, puis positions, puis ordres.
        SortedSet<String> userIds = new TreeSet<>();
        SortedSet<String> orderIds = new TreeSet<>();
        userIds.add(incoming.getUserId());
        orderIds.add(incoming.getId());
        for (Trade trade : trades) {
            userIds.add(trade.buyerId());
            userIds.add(trade.sellerId());
            orderIds.add(trade.buyOrderId());
            orderIds.add(trade.sellOrderId());
        }
        Map<String, WalletEntity> wallets = new HashMap<>();
        for (String userId : userIds) {
            wallets.put(userId, lockWallet(userId));
        }
        Map<String, PositionEntity> positions = new HashMap<>();
        for (String userId : userIds) {
            positions.put(userId, lockPosition(userId, incoming.getSymbol()));
        }
        Map<String, OrderEntity> orders = new HashMap<>();
        for (String orderId : orderIds) {
            orders.put(orderId, orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId)));
        }

        for (Trade trade : trades) {
            tradeRepository.save(new TradeEntity(trade.id(), trade.symbol(), trade.buyOrderId(),
                trade.sellOrderId(), trade.buyerId(), trade.sellerId(), trade.price(), trade.quantity(),
                trade.executedAt()));

            OrderEntity buyOrder = orders.get(trade.buyOrderId());
            BigDecimal cost = trade.notional();

            WalletEntity buyerWallet = wallets.get(trade.buyerId());
            buyerWallet.unlock(buyOrder.getReservationPrice().multiply(trade.quantity()));
            buyerWallet.debit(cost);
            positions.get(trade.buyerId()).credit(trade.quantity(), trade.price());

            positions.get(trade.sellerId()).settleDebit(trade.quantity());
            wallets.get(trade.sellerId()).credit(cost);
        }

        // Reliquat annule par le moteur (MARKET non entierement execute, ou
        // auto-trade evite): on libere la reservation correspondante.
        OrderEntity incomingEntity = orders.get(incoming.getId());
        incomingEntity.setSequence(incoming.getSequence());
        if (result.status() == OrderStatus.CANCELLED && result.remainingQuantity().signum() > 0) {
            releaseReservation(incomingEntity, result.remainingQuantity(),
                wallets.get(incoming.getUserId()), positions.get(incoming.getUserId()));
            incomingEntity.setStatus(OrderStatus.CANCELLED);
        }

        for (OrderEntity order : orders.values()) {
            refreshFillState(order);
        }
    }

    /**
     * Recalcule la quantite restante d'un ordre a partir de la table trades
     * (quantite initiale - somme de ses executions). Ce calcul ne depend pas
     * de l'ordre dans lequel les reglements concurrents sont commites.
     * Un ordre annule reste CANCELLED.
     */
    private void refreshFillState(OrderEntity order) {
        BigDecimal filled = tradeRepository.findByBuyOrderIdOrSellOrderId(order.getId(), order.getId()).stream()
            .map(TradeEntity::getQuantity)
            .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal remaining = order.getQuantity().subtract(filled).max(BigDecimal.ZERO);
        order.setRemainingQuantity(remaining);
        if (order.getStatus() == OrderStatus.CANCELLED) {
            return;
        }
        if (remaining.signum() == 0) {
            order.setStatus(OrderStatus.FILLED);
        } else if (filled.signum() > 0) {
            order.setStatus(OrderStatus.PARTIALLY_FILLED);
        }
    }

    private void releaseReservation(OrderEntity order, BigDecimal quantity,
                                    WalletEntity wallet, PositionEntity position) {
        if (order.getSide() == OrderSide.BUY) {
            wallet.unlock(order.getReservationPrice().multiply(quantity));
        } else {
            position.unlock(quantity);
        }
    }

    // ------------------------------------------------------------------
    // Annulation
    // ------------------------------------------------------------------

    public void cancelOrder(String userId, String orderId) {
        // Lecture simple hors transaction: userId, symbole et sens ne changent jamais.
        OrderEntity snapshot = orderRepository.findById(orderId)
            .filter(o -> o.getUserId().equals(userId)) // ne pas reveler l'existence de l'ordre d'autrui
            .orElseThrow(() -> new OrderNotFoundException(orderId));
        String symbol = snapshot.getSymbol();

        if (snapshot.getType() == OrderType.STOP) {
            // Hors du carnet et rien de bloque: il suffit de l'obtenir avant un declenchement.
            if (orderRepository.switchStatus(orderId, OrderStatus.OPEN, OrderStatus.CANCELLED) != 1) {
                throw new IllegalStateException("Cet ordre stop n'est plus en attente");
            }
            activityLog.record(userId, ActivityType.ORDER_CANCELLED, "STOP " + snapshot.getSide() + " " + symbol
                + " (ordre " + orderId.substring(0, 8) + ")");
            broadcast(symbol, List.of());
            return;
        }

        transactionTemplate.executeWithoutResult(status -> {
            // Meme ordre de verrouillage que le reglement: compte, puis ordre.
            WalletEntity wallet = snapshot.getSide() == OrderSide.BUY ? lockWallet(userId) : null;
            PositionEntity position = snapshot.getSide() == OrderSide.SELL ? lockPosition(userId, symbol) : null;
            OrderEntity order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId));

            // La quantite restante de reference est celle du moteur, lue sous son verrou.
            Order cancelled = matchingEngine.cancelOrder(symbol, orderId);

            releaseReservation(order, cancelled.getRemainingQuantity(), wallet, position);
            order.setRemainingQuantity(cancelled.getRemainingQuantity());
            order.setStatus(OrderStatus.CANCELLED);
        });

        activityLog.record(userId, ActivityType.ORDER_CANCELLED, snapshot.getSide() + " " + symbol
            + " (ordre " + orderId.substring(0, 8) + ")");
        broadcast(symbol, List.of());
    }

    // ------------------------------------------------------------------
    // Lecture
    // ------------------------------------------------------------------

    @Transactional(readOnly = true)
    public List<OrderEntity> getMyOrders(String userId) {
        return orderRepository.findByUserIdOrderByCreatedAtDesc(userId);
    }

    public OrderBookResponse getOrderBookSnapshot(String symbol) {
        requireListed(symbol);
        return matchingEngine.readBook(symbol, book -> new OrderBookResponse(
            symbol,
            summarizeLevels(book.viewBids()),
            summarizeLevels(book.viewAsks())
        ));
    }

    private List<OrderBookLevelDto> summarizeLevels(NavigableMap<BigDecimal, Deque<Order>> side) {
        List<OrderBookLevelDto> result = new ArrayList<>();
        for (Map.Entry<BigDecimal, Deque<Order>> entry : side.entrySet()) {
            BigDecimal total = entry.getValue().stream()
                .map(Order::getRemainingQuantity)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
            result.add(new OrderBookLevelDto(entry.getKey(), total, entry.getValue().size()));
        }
        return result;
    }

    @Transactional(readOnly = true)
    public List<TradeEntity> getRecentTrades(String symbol) {
        requireListed(symbol);
        return tradeRepository.findTop50BySymbolOrderByExecutedAtDesc(symbol);
    }

    /**
     * Resume de tous les symboles. Appele par chaque navigateur a chaque evenement
     * de marche: mis en cache, et vide par MarketDataCache a chaque ordre.
     */
    @Cacheable(cacheNames = CacheNames.MARKET_SUMMARIES, key = "'all'")
    @Transactional(readOnly = true)
    public List<MarketSummaryResponse> getMarketSummaries() {
        List<MarketSummaryResponse> summaries = new ArrayList<>();
        for (SymbolInfo listed : symbolService.list()) {
            String symbol = listed.symbol();
            BigDecimal lastPrice = tradeRepository.findTopBySymbolOrderByExecutedAtDesc(symbol)
                .map(TradeEntity::getPrice)
                .orElse(null);
            summaries.add(matchingEngine.readBook(symbol, (OrderBook book) -> new MarketSummaryResponse(
                symbol,
                listed.name(),
                listed.status(),
                listed.referencePrice(),
                lastPrice,
                book.bestBid().orElse(null),
                book.bestAsk().orElse(null)
            )));
        }
        return summaries;
    }

    @Transactional
    public WalletResponse getWallet(String userId) {
        ensureAccount(userId);
        WalletEntity wallet = walletRepository.findByUserId(userId).orElseThrow();
        return WalletResponse.of(wallet, positionRepository.findByUserIdOrderBySymbolAsc(userId));
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /** Ouvre le compte de trading d'un utilisateur s'il n'existe pas encore (inscription, demo). */
    @Transactional
    public void openAccount(String userId) {
        ensureAccount(userId);
    }

    /**
     * Ouvre le compte d'un nouvel utilisateur: un wallet avec le solde de
     * demo, et une position de depart sur chaque symbole cote (sinon personne
     * ne pourrait jamais vendre, et aucun trade ne serait possible).
     */
    private void ensureAccount(String userId) {
        if (walletRepository.findByUserId(userId).isPresent()) {
            return;
        }
        walletRepository.save(new WalletEntity(userId, properties.startingBalance()));
        for (com.exchange.matching.model.SymbolInfo symbol : symbolService.list()) {
            PositionEntity position = new PositionEntity(userId, symbol.symbol());
            position.credit(properties.startingShares(), symbol.referencePrice());
            positionRepository.save(position);
        }
        log.info("Nouveau compte ouvert pour {}", userId);
    }

    private WalletEntity lockWallet(String userId) {
        return walletRepository.findByUserIdForUpdate(userId)
            .orElseGet(() -> walletRepository.save(new WalletEntity(userId, properties.startingBalance())));
    }

    private PositionEntity lockPosition(String userId, String symbol) {
        return positionRepository.findByUserIdAndSymbolForUpdate(userId, symbol)
            .orElseGet(() -> positionRepository.save(new PositionEntity(userId, symbol)));
    }

    private void requireListed(String symbol) {
        symbolService.require(symbol);
    }

    private OrderEntity toNewEntity(Order order, BigDecimal reservationPrice) {
        return new OrderEntity(order.getId(), order.getUserId(), order.getSymbol(), order.getSide(),
            order.getType(), order.getPrice(), reservationPrice, order.getQuantity(),
            order.getRemainingQuantity(), order.getStatus(), order.getCreatedAt(), order.getSequence());
    }

    private void broadcast(String symbol, List<Trade> trades) {
        // D'abord invalider le cache: un client qui relit apres l'evenement doit voir le nouvel etat.
        marketDataCache.marketChanged(symbol, !trades.isEmpty());
        for (Trade trade : trades) {
            broadcaster.publish(new MarketEvent.TradeExecuted(TradeResponse.from(trade)));
        }
        broadcaster.publish(new MarketEvent.OrderBookUpdated(getOrderBookSnapshot(symbol)));
    }
}
