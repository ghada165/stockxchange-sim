package com.exchange.matching.config;

import com.exchange.matching.cache.CacheNames;
import com.exchange.matching.model.SymbolInfo;
import com.exchange.matching.persistence.entity.TradeEntity;
import com.exchange.matching.persistence.repository.TradeRepository;
import com.exchange.matching.service.SymbolService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

/**
 * Historique de demonstration, genere au demarrage pour que les graphiques soient
 * pleins des le premier affichage, quel que soit l'intervalle:
 * <ul>
 *   <li>un symbole qui a moins de 7 jours de transactions recoit un passe synthetique
 *       qui se raccorde a sa plus ancienne transaction reelle;</li>
 *   <li>si le serveur est reste eteint, le trou entre la derniere transaction et
 *       maintenant est comble (8 heures au plus: assez pour l'intervalle 1 min).</li>
 * </ul>
 * Prix: marche aleatoire rappelee vers le prix de reference. Les transactions sont
 * attribuees aux robots (bot:1 / bot:2): aucun compte utilisateur n'est touche.
 * Desactivable avec exchange.seed-history=false.
 */
@Component
@Order(3)
@ConditionalOnProperty(name = "exchange.seed-history", havingValue = "true", matchIfMissing = true)
public class HistorySeeder implements CommandLineRunner {

    private static final Logger log = LoggerFactory.getLogger(HistorySeeder.class);

    private static final Duration DEPTH = Duration.ofDays(7);
    static final Duration DENSE = Duration.ofHours(8);
    private static final Duration GAP = Duration.ofMinutes(2);       // en deca, rien a combler
    private static final long DENSE_STEP_S = 30;
    private static final long SPARSE_STEP_S = 300;
    private static final double VOLATILITY_PER_30S = 0.0012;           // meme pas que MarketBot
    private static final double MEAN_REVERSION = 0.004;

    @Autowired
    private SymbolService symbolService;
    @Autowired
    private TradeRepository tradeRepository;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private CacheManager cacheManager;

    @Override
    public void run(String... args) {
        Instant now = Instant.now();
        boolean seeded = false;
        for (SymbolInfo symbol : symbolService.list()) {
            try {
                seeded |= backfill(symbol, now) | topUp(symbol, now);
            } catch (RuntimeException e) {
                // Confort de demo: ne doit jamais empecher le demarrage.
                log.warn("Historique {} non genere: {}", symbol.symbol(), e.getMessage());
            }
        }
        if (seeded) {
            for (String name : List.of(CacheNames.CANDLES, CacheNames.SYMBOL_STATS, CacheNames.MARKET_SUMMARIES)) {
                Cache cache = cacheManager.getCache(name);
                if (cache != null) {
                    cache.clear();
                }
            }
        }
    }

    /** Passe lointain: de la plus ancienne transaction (ou maintenant) en remontant jusqu'a 7 jours. */
    private boolean backfill(SymbolInfo symbol, Instant now) {
        TradeEntity earliest = tradeRepository.findFirstBySymbolOrderByExecutedAtAsc(symbol.symbol());
        Instant end = earliest != null ? earliest.getExecutedAt() : now;
        if (end.isBefore(now.minus(DEPTH).plus(Duration.ofDays(1)))) {
            return false; // deja assez d'historique
        }
        double reference = symbol.referencePrice().doubleValue();
        double price = earliest != null ? earliest.getPrice().doubleValue() : reference;
        return insert(symbol.symbol(), walk(symbol.symbol(), reference, price, end, now.minus(DEPTH), true,
            now.minus(DENSE), new Random(symbol.symbol().hashCode())));
    }

    /** Trou recent laisse par un arret du serveur: de la derniere transaction jusqu'a maintenant. */
    private boolean topUp(SymbolInfo symbol, Instant now) {
        TradeEntity latest = tradeRepository.findFirstBySymbolOrderByExecutedAtDesc(symbol.symbol());
        if (latest == null || latest.getExecutedAt().isAfter(now.minus(GAP))) {
            return false;
        }
        Instant from = latest.getExecutedAt().isBefore(now.minus(DENSE)) ? now.minus(DENSE) : latest.getExecutedAt();
        return insert(symbol.symbol(), walk(symbol.symbol(), symbol.referencePrice().doubleValue(),
            latest.getPrice().doubleValue(), from, now, false, from, new Random()));
    }

    /**
     * Marche aleatoire depuis `anchor` (exclu) jusqu'a `limit` (exclu), en remontant le temps
     * si `backward`. Une transaction toutes les ~30 s apres `denseFrom`, toutes les ~5 min avant.
     */
    static List<Object[]> walk(String symbol, double reference, double startPrice, Instant anchor, Instant limit,
                               boolean backward, Instant denseFrom, Random random) {
        List<Object[]> rows = new ArrayList<>();
        double price = startPrice;
        Instant t = anchor;
        while (true) {
            long step = t.isAfter(denseFrom) ? DENSE_STEP_S : SPARSE_STEP_S;
            long jump = step / 2 + random.nextLong(step);
            t = backward ? t.minusSeconds(jump) : t.plusSeconds(jump);
            if (backward ? !t.isAfter(limit) : !t.isBefore(limit)) {
                break;
            }
            double vol = VOLATILITY_PER_30S * Math.sqrt(step / (double) DENSE_STEP_S);
            price *= Math.exp(random.nextGaussian() * vol);
            price += MEAN_REVERSION * (reference - price);
            boolean buyerFirst = random.nextBoolean();
            rows.add(new Object[] {
                UUID.randomUUID().toString(), symbol,
                UUID.randomUUID().toString(), UUID.randomUUID().toString(),
                buyerFirst ? "bot:1" : "bot:2", buyerFirst ? "bot:2" : "bot:1",
                BigDecimal.valueOf(price).setScale(2, RoundingMode.HALF_UP),
                // Volume proportionnel au pas: une transaction espacee en represente ~10
                BigDecimal.valueOf((1 + random.nextInt(12)) * (step / DENSE_STEP_S)),
                Timestamp.from(t)
            });
        }
        return rows;
    }

    private boolean insert(String symbol, List<Object[]> rows) {
        if (rows.isEmpty()) {
            return false;
        }
        jdbc.batchUpdate("INSERT INTO trades (id, symbol, buy_order_id, sell_order_id, buyer_id, seller_id, "
            + "price, quantity, executed_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", rows);
        log.info("Historique {}: {} transactions generees", symbol, rows.size());
        return true;
    }
}
