package com.exchange.matching.config;

import com.exchange.matching.dto.MarketSummaryResponse;
import com.exchange.matching.dto.PlaceOrderRequest;
import com.exchange.matching.model.OrderSide;
import com.exchange.matching.model.OrderStatus;
import com.exchange.matching.model.OrderType;
import com.exchange.matching.persistence.entity.OrderEntity;
import com.exchange.matching.persistence.repository.OrderRepository;
import com.exchange.matching.service.TradingService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Robots de marche de demonstration: quelques comptes systeme ("bot:1"...)
 * passent des ordres a cours limite autour d'une "juste valeur" qui suit une
 * marche aleatoire rappelee vers le prix de reference, et des ordres au marche
 * qui provoquent des transactions. Le carnet se remplit et les cours bougent.
 *
 * Les ordres passent par TradingService comme ceux d'un utilisateur (reservation
 * des fonds, heures d'ouverture): un robot a court de fonds ou de titres est
 * simplement ignore pour ce tour. Desactivable avec exchange.market-bot.enabled=false.
 */
@Component
@ConditionalOnProperty(name = "exchange.market-bot.enabled", havingValue = "true", matchIfMissing = true)
public class MarketBot {

    private static final Logger log = LoggerFactory.getLogger(MarketBot.class);

    // ":" est refuse dans un nom d'utilisateur: aucun compte reel ne peut porter ces identifiants
    static final String PREFIX = "bot:";
    private static final int BOTS = 6;
    private static final int MAX_OPEN_PER_BOT = 6;     // par symbole: au-dela, on annule le plus ancien
    private static final double VOLATILITY = 0.0012;   // ecart type du pas de la marche aleatoire
    private static final double MEAN_REVERSION = 0.01; // rappel vers le prix de reference a chaque pas
    private static final double MAX_DRIFT = 0.02;      // un ordre limite a plus de 2 % de la juste valeur est annule

    private static final List<OrderStatus> ACTIVE = List.of(OrderStatus.OPEN, OrderStatus.PARTIALLY_FILLED);

    @Autowired
    private TradingService tradingService;
    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private com.exchange.matching.persistence.repository.TradeRepository tradeRepository;

    private final Map<String, Double> fairValues = new ConcurrentHashMap<>();

    /** Comptes des robots: liste fermee (pas un simple prefixe, qu'un utilisateur pourrait imiter). */
    public static final Set<String> BOT_IDS = IntStream.rangeClosed(1, BOTS)
        .mapToObj(i -> PREFIX + i)
        .collect(Collectors.toUnmodifiableSet());

    /** Vrai pour les comptes des robots (exclus du journal d'activite). */
    public static boolean isBot(String userId) {
        return BOT_IDS.contains(userId);
    }

    @Scheduled(initialDelayString = "PT5S", fixedDelayString = "${exchange.market-bot.interval:PT1.2S}")
    public void tick() {
        List<MarketSummaryResponse> symbols = tradingService.getMarketSummaries().stream()
            .filter(s -> "ACTIVE".equals(String.valueOf(s.status())))
            .toList();
        if (symbols.isEmpty()) {
            return;
        }
        ThreadLocalRandom random = ThreadLocalRandom.current();
        MarketSummaryResponse s = symbols.get(random.nextInt(symbols.size()));
        String bot = PREFIX + (1 + random.nextInt(BOTS));
        double reference = s.referencePrice().doubleValue();
        double last = s.lastPrice() != null ? s.lastPrice().doubleValue() : reference;

        double fair = fairValues.getOrDefault(s.symbol(), last);
        fair *= Math.exp(random.nextGaussian() * VOLATILITY);
        fair += MEAN_REVERSION * (reference - fair);
        fairValues.put(s.symbol(), fair);

        try {
            cleanUp(bot, s.symbol(), fair);
            if (random.nextDouble() < 0.6) {
                // Ordre a cours limite de part et d'autre de la juste valeur: remplit le carnet
                OrderSide side = random.nextBoolean() ? OrderSide.BUY : OrderSide.SELL;
                double offset = 0.0005 + random.nextDouble() * 0.006;
                double price = side == OrderSide.BUY ? fair * (1 - offset) : fair * (1 + offset);
                place(bot, s.symbol(), side, OrderType.LIMIT, BigDecimal.valueOf(price).setScale(2, RoundingMode.HALF_UP),
                    1 + random.nextInt(12));
            } else {
                // Ordre au marche, plutot dans le sens de la juste valeur: provoque des transactions
                boolean towardFair = random.nextDouble() < 0.7;
                OrderSide side = (fair > last) == towardFair ? OrderSide.BUY : OrderSide.SELL;
                place(bot, s.symbol(), side, OrderType.MARKET, null, 1 + random.nextInt(5));
            }
        } catch (RuntimeException e) {
            // Fonds insuffisants, marche ferme, carnet vide...: le robot passe son tour
            log.debug("Robot {} sur {}: {}", bot, s.symbol(), e.getMessage());
        }
    }

    /**
     * Les robots creent des dizaines de milliers d'ordres par jour: on purge leurs ordres
     * termines apres une heure, et leurs transactions entre eux au-dela de l'historique
     * affiche (7 jours). Les transactions avec un utilisateur sont gardees.
     */
    @Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT10M")
    public void purge() {
        Instant now = Instant.now();
        int orders = orderRepository.deleteFinished(BOT_IDS, ACTIVE, now.minus(Duration.ofHours(1)));
        int trades = tradeRepository.deleteBetween(BOT_IDS, now.minus(Duration.ofDays(8)));
        log.debug("Purge robots: {} ordres, {} transactions", orders, trades);
    }

    private void place(String bot, String symbol, OrderSide side, OrderType type, BigDecimal price, int quantity) {
        tradingService.placeOrder(bot, new PlaceOrderRequest(symbol, side, type, price, BigDecimal.valueOf(quantity)));
    }

    /** Annule les ordres du robot trop loin du marche, et les plus anciens au-dela du plafond. */
    private void cleanUp(String bot, String symbol, double fair) {
        List<OrderEntity> open = orderRepository.findBySymbolAndUserIdAndStatusIn(symbol, bot, ACTIVE).stream()
            .filter(o -> o.getType() == OrderType.LIMIT)
            .sorted(Comparator.comparing(OrderEntity::getCreatedAt))
            .toList();
        int excess = open.size() - MAX_OPEN_PER_BOT;
        for (int i = 0; i < open.size(); i++) {
            OrderEntity o = open.get(i);
            boolean stale = Math.abs(o.getPrice().doubleValue() / fair - 1) > MAX_DRIFT;
            if (i < excess || stale) {
                try {
                    tradingService.cancelOrder(bot, o.getId());
                } catch (RuntimeException e) {
                    log.debug("Annulation {} impossible: {}", o.getId(), e.getMessage());
                }
            }
        }
    }
}
