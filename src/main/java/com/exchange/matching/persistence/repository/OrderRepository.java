package com.exchange.matching.persistence.repository;

import com.exchange.matching.model.OrderStatus;
import com.exchange.matching.persistence.entity.OrderEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface OrderRepository extends JpaRepository<OrderEntity, String> {

    List<OrderEntity> findByUserIdOrderByCreatedAtDesc(String userId);

    long countByUserIdAndStatusIn(String userId, List<OrderStatus> statuses);

    long countByStatusIn(List<OrderStatus> statuses);

    /** Vrai si un autre utilisateur que {@code userId} a deja passe un ordre sur ce symbole. */
    boolean existsBySymbolAndUserIdNot(String symbol, String userId);

    List<OrderEntity> findBySymbolAndUserIdAndStatusIn(String symbol, String userId, List<OrderStatus> statuses);

    @Modifying
    @Query("delete from OrderEntity o where o.symbol = :symbol")
    int deleteAllBySymbol(String symbol);

    List<OrderEntity> findBySymbolAndTypeAndStatus(String symbol, com.exchange.matching.model.OrderType type, OrderStatus status);

    /** Stops en attente dont le seuil est atteint par ce cours (achat: seuil <= cours, vente: seuil >= cours). */
    @Query("""
        select o from OrderEntity o
        where o.symbol = :symbol and o.type = com.exchange.matching.model.OrderType.STOP
          and o.status = com.exchange.matching.model.OrderStatus.OPEN
          and ((o.side = com.exchange.matching.model.OrderSide.BUY and o.price <= :last)
            or (o.side = com.exchange.matching.model.OrderSide.SELL and o.price >= :last))
        order by o.createdAt
        """)
    List<OrderEntity> findReachedStops(String symbol, java.math.BigDecimal last);

    long countByUserIdAndTypeAndStatus(String userId, com.exchange.matching.model.OrderType type, OrderStatus status);

    /** Passe un ordre de `from` a `to` seulement s'il y est encore: 1 si ce thread l'a obtenu, 0 sinon. */
    @Modifying
    @org.springframework.transaction.annotation.Transactional
    @Query("update OrderEntity o set o.status = :to where o.id = :id and o.status = :from")
    int switchStatus(String id, OrderStatus from, OrderStatus to);

    /** Purge des ordres termines (executes, annules) de ces comptes, passes avant `before`. */
    @Modifying
    @org.springframework.transaction.annotation.Transactional
    @Query("delete from OrderEntity o where o.userId in :users and o.status not in :active and o.createdAt < :before")
    int deleteFinished(java.util.Collection<String> users, List<OrderStatus> active, java.time.Instant before);

    /** Utilise au demarrage pour recharger tous les ordres actifs dans le MatchingEngine en memoire. */
    List<OrderEntity> findByStatusInOrderBySequenceAsc(List<OrderStatus> statuses);

    /**
     * Verrou pessimiste sur la ligne de l'ordre: serialise l'annulation et le
     * reglement d'un trade sur le meme ordre, pour qu'un statut CANCELLED ne
     * soit jamais ecrase par un PARTIALLY_FILLED concurrent (ou l'inverse).
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from OrderEntity o where o.id = :id")
    Optional<OrderEntity> findByIdForUpdate(String id);
}
