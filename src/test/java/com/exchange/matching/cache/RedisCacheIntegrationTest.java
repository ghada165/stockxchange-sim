package com.exchange.matching.cache;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.CacheManager;
import org.springframework.cache.transaction.TransactionAwareCacheManagerProxy;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Cache DISTRIBUE (profil "redis"): les entrees sont dans Redis, lisibles par
 * toutes les instances de l'application.
 *
 * Necessite un serveur Redis (docker compose up -d redis). Desactive par
 * defaut pour que "mvn test" passe sans Redis; pour le lancer:
 *   mvn test -Dredis.tests=true -Dtest=RedisCacheIntegrationTest
 */
@SpringBootTest(properties = {
    "exchange.cache.key-prefix=stockxchange-test:"
})
@org.springframework.test.annotation.DirtiesContext // contexte et schema de test propres a cette classe: les compteurs ne dependent pas de l'ordre des classes
@AutoConfigureMockMvc
@ActiveProfiles("redis")
@EnabledIfSystemProperty(named = "redis.tests", matches = "true")
class RedisCacheIntegrationTest {

    private static final String PREFIX = "stockxchange-test:";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private CacheManager cacheManager;
    @Autowired
    private StringRedisTemplate redis;

    @BeforeEach
    void clearRedis() {
        var keys = redis.keys(PREFIX + "*");
        if (keys != null && !keys.isEmpty()) {
            redis.delete(keys);
        }
    }

    @Test
    void le_cache_manager_est_redis() {
        assertThat(cacheManager).isInstanceOf(TransactionAwareCacheManagerProxy.class);
        Object target = ReflectionTestUtils.getField(cacheManager, "targetCacheManager");
        assertThat(target).isInstanceOf(RedisCacheManager.class);
    }

    @Test
    void les_donnees_du_marche_sont_stockees_dans_redis_en_json_avec_un_ttl() throws Exception {
        mvc.perform(get("/api/market/symbols")).andExpect(status().isOk());
        mvc.perform(get("/api/market/AAPL/stats")).andExpect(status().isOk());

        String key = PREFIX + "marketSummaries::all";
        String value = redis.opsForValue().get(key);
        assertThat(value).as("entree presente dans Redis").isNotNull();
        assertThat(json.readTree(value).isArray()).isTrue();
        assertThat(value).contains("\"symbol\":\"AAPL\"").doesNotContain("@class"); // JSON type, sans type Java
        assertThat(redis.getExpire(key, TimeUnit.SECONDS)).as("TTL marketSummaries = 30 s").isBetween(1L, 30L);
        assertThat(redis.hasKey(PREFIX + "symbolStats::AAPL")).isTrue();
        assertThat(redis.getExpire(PREFIX + "symbols::all", TimeUnit.SECONDS)).as("TTL symbols = 10 min").isBetween(500L, 600L);
    }

    @Test
    void une_execution_supprime_les_cles_redis_du_symbole() throws Exception {
        mvc.perform(get("/api/market/symbols")).andExpect(status().isOk());
        mvc.perform(get("/api/market/MSFT/stats")).andExpect(status().isOk());
        assertThat(redis.hasKey(PREFIX + "symbolStats::MSFT")).isTrue();

        String trader = register("redistrader");
        mvc.perform(post("/api/orders").header("Authorization", "Bearer " + trader)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"symbol\":\"MSFT\",\"side\":\"BUY\",\"type\":\"MARKET\",\"quantity\":1}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.order.status").value("FILLED"));

        assertThat(redis.hasKey(PREFIX + "marketSummaries::all")).isFalse();
        assertThat(redis.hasKey(PREFIX + "symbolStats::MSFT")).isFalse();
    }

    @Test
    void etat_de_securite_partage_puis_supprime_a_la_suspension() throws Exception {
        String token = register("redissec");
        mvc.perform(get("/api/wallet").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        String key = PREFIX + "userSecurity::redissec";
        assertThat(redis.opsForValue().get(key)).contains("\"status\":\"ACTIVE\"");

        String admin = login("admin", "admin123");
        mvc.perform(patch("/api/admin/users/redissec/status").header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"SUSPENDED\"}"))
            .andExpect(status().isOk());

        assertThat(redis.hasKey(key)).as("supprime pour TOUTES les instances").isFalse();
        mvc.perform(get("/api/wallet").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
    }

    @Test
    void la_deconnexion_ecrit_le_jeton_revoque_dans_redis() throws Exception {
        String token = register("redislogout");
        mvc.perform(post("/api/auth/logout").header("Authorization", "Bearer " + token)).andExpect(status().isNoContent());

        var revoked = redis.keys(PREFIX + "revokedTokens::*");
        assertThat(revoked).hasSize(1);
        assertThat(redis.opsForValue().get(revoked.iterator().next())).isEqualTo("true");
    }

    @Test
    void les_statistiques_redis_sont_exposees_a_l_admin() throws Exception {
        mvc.perform(get("/api/market/symbols"));
        mvc.perform(get("/api/market/symbols"));
        String admin = login("admin", "admin123");

        mvc.perform(get("/api/admin/caches").header("Authorization", "Bearer " + admin))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.mode").value("REDIS"))
            .andExpect(jsonPath("$.hibernate.secondLevelCacheEnabled").value(false));
    }

    private String register(String username) throws Exception {
        String body = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"motdepasse1\"}"))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("token").asText();
    }

    private String login(String username, String password) throws Exception {
        String body = mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        return json.readTree(body).get("token").asText();
    }
}
