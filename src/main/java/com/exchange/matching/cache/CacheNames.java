package com.exchange.matching.cache;

import java.util.List;

/**
 * Noms des caches applicatifs (abstraction Spring Cache).
 *
 * Chaque cache contient des RECORDS immuables, jamais des entites JPA: une
 * entite en cache pourrait etre modifiee par le code appelant (le cache
 * serait alors corrompu), et elle ne se serialise pas proprement vers Redis.
 *
 * Les durees de vie (TTL) sont reglees dans application.yml (exchange.cache.ttl).
 * Le TTL n'est qu'un filet de securite: chaque cache est vide explicitement
 * des que la donnee change (voir les @CacheEvict / @CachePut et MarketDataCache).
 */
public final class CacheNames {

    /** Referentiel des symboles cotes. Change rarement (actions de l'administrateur). */
    public static final String SYMBOLS = "symbols";

    /** Resume des symboles (dernier prix, meilleurs prix). Change a chaque ordre. */
    public static final String MARKET_SUMMARIES = "marketSummaries";

    /** Statistiques 24 h par symbole (requete d'agregation SQL couteuse). */
    public static final String SYMBOL_STATS = "symbolStats";

    /** Historique de prix en chandeliers, par symbole et intervalle. */
    public static final String CANDLES = "candles";

    /** Etat de securite d'un compte (statut, role, version de jeton), lu a CHAQUE requete authentifiee. */
    public static final String USER_SECURITY = "userSecurity";

    /** Jetons JWT revoques par une deconnexion (identifiant "jti" -> revoque ou non). */
    public static final String REVOKED_TOKENS = "revokedTokens";

    /** Profils utilisateurs (GET /api/auth/me). */
    public static final String USER_PROFILES = "userProfiles";

    public static final List<String> ALL = List.of(
        SYMBOLS, MARKET_SUMMARIES, SYMBOL_STATS, CANDLES, USER_SECURITY, REVOKED_TOKENS, USER_PROFILES);

    private CacheNames() {
    }
}
