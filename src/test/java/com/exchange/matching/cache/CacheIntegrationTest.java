package com.exchange.matching.cache;

import com.exchange.matching.persistence.entity.SymbolEntity;
import com.exchange.matching.persistence.repository.SymbolRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Cache LOCAL (mode par defaut): demarre toute l'application et verifie
 * chaque mecanisme par une MESURE, pas seulement par la presence d'une annotation:
 *   - le cache applicatif evite vraiment les requetes SQL (statistiques Hibernate);
 *   - chaque modification vide immediatement ce qu'elle rend faux (invalidation);
 *   - les jetons et les comptes sont relus des qu'ils changent (securite);
 *   - le cache HTTP (ETag + 304, Cache-Control) et le cache L2 d'Hibernate.
 */
@SpringBootTest
@org.springframework.test.annotation.DirtiesContext // contexte et schema de test propres a cette classe: les compteurs ne dependent pas de l'ordre des classes
@AutoConfigureMockMvc
class CacheIntegrationTest {

    private static final AtomicInteger SEQ = new AtomicInteger();

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper json;
    @Autowired
    private CacheManager cacheManager;
    @Autowired
    private EntityManagerFactory entityManagerFactory;
    @Autowired
    private SymbolRepository symbolRepository;
    @Autowired
    private TransactionTemplate transactionTemplate;

    private Statistics stats;

    @BeforeEach
    void clearCaches() {
        CacheNames.ALL.forEach(name -> cacheManager.getCache(name).clear());
        stats = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
    }

    // ------------------------------------------------------------------
    // Cache applicatif (Spring Cache + Caffeine)
    // ------------------------------------------------------------------

    @Test
    void la_deuxieme_lecture_du_marche_ne_fait_aucune_requete_sql() throws Exception {
        long before = stats.getQueryExecutionCount();
        mvc.perform(get("/api/market/symbols")).andExpect(status().isOk());
        long afterFirst = stats.getQueryExecutionCount();
        mvc.perform(get("/api/market/symbols")).andExpect(status().isOk());
        mvc.perform(get("/api/market/AAPL/stats")).andExpect(status().isOk());
        long afterThird = stats.getQueryExecutionCount();
        mvc.perform(get("/api/market/AAPL/stats")).andExpect(status().isOk());
        long afterFourth = stats.getQueryExecutionCount();

        assertThat(afterFirst - before).as("1re lecture: la base est interrogee").isPositive();
        assertThat(afterFourth - afterThird).as("2e lecture des statistiques: servie par le cache").isZero();
        assertThat(cache(CacheNames.MARKET_SUMMARIES).get("all")).isNotNull();
        assertThat(cache(CacheNames.SYMBOL_STATS).get("AAPL")).isNotNull();
        assertThat(cache(CacheNames.SYMBOLS).get("all")).isNotNull();
    }

    @Test
    void une_execution_vide_les_donnees_de_marche_du_symbole() throws Exception {
        mvc.perform(get("/api/market/symbols")).andExpect(status().isOk());
        mvc.perform(get("/api/market/MSFT/stats")).andExpect(status().isOk());
        mvc.perform(get("/api/market/TSLA/stats")).andExpect(status().isOk());
        assertThat(cache(CacheNames.SYMBOL_STATS).get("MSFT")).isNotNull();

        String trader = register("cachetrade");
        mvc.perform(post("/api/orders").header("Authorization", "Bearer " + trader)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"symbol\":\"MSFT\",\"side\":\"BUY\",\"type\":\"MARKET\",\"quantity\":1}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.order.status").value("FILLED"));

        assertThat(cache(CacheNames.MARKET_SUMMARIES).get("all")).as("resumes vides apres l'ordre").isNull();
        assertThat(cache(CacheNames.SYMBOL_STATS).get("MSFT")).as("stats MSFT vides apres l'execution").isNull();
        assertThat(cache(CacheNames.SYMBOL_STATS).get("TSLA")).as("les autres symboles restent en cache").isNotNull();
    }

    @Test
    void la_suspension_d_un_symbole_est_visible_immediatement() throws Exception {
        String admin = login("admin", "admin123");
        String code = "CACHE" + (char) ('A' + SEQ.getAndIncrement() % 26);
        mvc.perform(post("/api/admin/symbols").header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"symbol\":\"" + code + "\",\"name\":\"Cache Test\",\"referencePrice\":50.00}"))
            .andExpect(status().isCreated());
        mvc.perform(get("/api/market/symbols"))
            .andExpect(jsonPath("$[?(@.symbol == '" + code + "')].status").value("ACTIVE"));

        mvc.perform(patch("/api/admin/symbols/" + code + "/status").header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"SUSPENDED\"}"))
            .andExpect(status().isOk());

        mvc.perform(get("/api/market/symbols"))
            .andExpect(jsonPath("$[?(@.symbol == '" + code + "')].status").value("SUSPENDED"));
        String trader = register("cachesusp");
        mvc.perform(post("/api/orders").header("Authorization", "Bearer " + trader)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"symbol\":\"" + code + "\",\"side\":\"BUY\",\"type\":\"LIMIT\",\"price\":49.00,\"quantity\":1}"))
            .andExpect(status().isConflict());
    }

    // ------------------------------------------------------------------
    // Securite: les caches ne doivent jamais etre en retard sur une decision
    // ------------------------------------------------------------------

    @Test
    void la_suspension_d_un_compte_vide_son_etat_en_cache_et_refuse_le_jeton() throws Exception {
        String username = "cachesec" + SEQ.getAndIncrement();
        String token = register(username);
        mvc.perform(get("/api/wallet").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        mvc.perform(get("/api/wallet").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        assertThat(cache(CacheNames.USER_SECURITY).get(username)).as("etat du compte en cache").isNotNull();

        String admin = login("admin", "admin123");
        mvc.perform(patch("/api/admin/users/" + username + "/status").header("Authorization", "Bearer " + admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"SUSPENDED\"}"))
            .andExpect(status().isOk());

        assertThat(cache(CacheNames.USER_SECURITY).get(username)).as("etat vide a la suspension").isNull();
        mvc.perform(get("/api/wallet").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
    }

    @Test
    void la_deconnexion_marque_le_jeton_revoque_dans_le_cache() throws Exception {
        String token = register("cachelogout");
        mvc.perform(get("/api/wallet").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        String jti = claim(token, "jti");
        assertThat(cache(CacheNames.REVOKED_TOKENS).get(jti).get()).isEqualTo(false);

        mvc.perform(post("/api/auth/logout").header("Authorization", "Bearer " + token)).andExpect(status().isNoContent());

        assertThat(cache(CacheNames.REVOKED_TOKENS).get(jti).get()).as("@CachePut apres le commit").isEqualTo(true);
        mvc.perform(get("/api/wallet").header("Authorization", "Bearer " + token)).andExpect(status().isUnauthorized());
    }

    @Test
    void changer_de_mot_de_passe_vide_l_etat_en_cache() throws Exception {
        String username = "cachepwd" + SEQ.getAndIncrement();
        String oldToken = register(username);
        mvc.perform(get("/api/wallet").header("Authorization", "Bearer " + oldToken)).andExpect(status().isOk());
        assertThat(cache(CacheNames.USER_SECURITY).get(username)).isNotNull();

        mvc.perform(put("/api/auth/password").header("Authorization", "Bearer " + oldToken)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"motdepasse1\",\"newPassword\":\"nouveau2026\"}"))
            .andExpect(status().isOk());

        mvc.perform(get("/api/wallet").header("Authorization", "Bearer " + oldToken)).andExpect(status().isUnauthorized());
    }

    @Test
    void le_profil_est_mis_en_cache_puis_remplace_a_la_modification() throws Exception {
        String username = "cacheprof" + SEQ.getAndIncrement();
        String token = register(username);
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
        assertThat(cache(CacheNames.USER_PROFILES).get(username)).isNotNull();

        mvc.perform(put("/api/auth/me").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"displayName\":\"Nouveau Nom\",\"email\":\"\"}"))
            .andExpect(status().isOk());

        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token))
            .andExpect(jsonPath("$.displayName").value("Nouveau Nom")); // @CachePut: plus l'ancienne valeur
    }

    // ------------------------------------------------------------------
    // Cache HTTP (navigateur)
    // ------------------------------------------------------------------

    @Test
    void les_donnees_du_marche_portent_un_etag_et_repondent_304_si_rien_n_a_change() throws Exception {
        MvcResult first = mvc.perform(get("/api/market/AAPL/orderbook"))
            .andExpect(status().isOk())
            .andExpect(header().string("ETag", notNullValue()))
            .andExpect(header().string("Cache-Control", containsString("no-cache")))
            .andReturn();
        String etag = first.getResponse().getHeader("ETag");

        MvcResult second = mvc.perform(get("/api/market/AAPL/orderbook").header("If-None-Match", etag))
            .andExpect(status().isNotModified())
            .andReturn();
        assertThat(second.getResponse().getContentAsByteArray()).as("304: aucun corps renvoye").isEmpty();

        mvc.perform(get("/api/market/AAPL/stats")).andExpect(header().string("Cache-Control", containsString("max-age=10")));
        mvc.perform(get("/api/market/AAPL/candles")).andExpect(header().string("Cache-Control", containsString("max-age=15")));
        mvc.perform(get("/api/market/status")).andExpect(header().string("Cache-Control", containsString("max-age=30")));
    }

    @Test
    void les_donnees_privees_ne_sont_jamais_gardees_par_le_navigateur() throws Exception {
        String token = register("cacheprivate");
        mvc.perform(get("/api/wallet").header("Authorization", "Bearer " + token))
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", containsString("no-store")));
    }

    // ------------------------------------------------------------------
    // Cache de second niveau d'Hibernate
    // ------------------------------------------------------------------

    @Test
    void le_cache_de_second_niveau_sert_la_deuxieme_lecture_d_une_entite() {
        entityManagerFactory.getCache().evictAll();
        long hitsBefore = stats.getSecondLevelCacheHitCount();

        transactionTemplate.executeWithoutResult(tx -> symbolRepository.findById("GOOGL").orElseThrow());
        assertThat(entityManagerFactory.getCache().contains(SymbolEntity.class, "GOOGL")).isTrue();
        transactionTemplate.executeWithoutResult(tx -> symbolRepository.findById("GOOGL").orElseThrow());

        assertThat(stats.getSecondLevelCacheHitCount() - hitsBefore).as("2e lecture servie par le cache L2").isPositive();
    }

    // ------------------------------------------------------------------
    // Supervision
    // ------------------------------------------------------------------

    @Test
    void l_administrateur_voit_les_statistiques_et_peut_vider_les_caches() throws Exception {
        String admin = login("admin", "admin123");
        mvc.perform(get("/api/market/symbols"));
        mvc.perform(get("/api/market/symbols"));

        mvc.perform(get("/api/admin/caches").header("Authorization", "Bearer " + admin))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.mode").value("LOCAL"))
            .andExpect(jsonPath("$.caches", hasSize(CacheNames.ALL.size())))
            .andExpect(jsonPath("$.caches[?(@.name == 'marketSummaries')].hits").value(org.hamcrest.Matchers.contains(
                org.hamcrest.Matchers.greaterThanOrEqualTo(1))))
            .andExpect(jsonPath("$.hibernate.secondLevelCacheEnabled").value(true));

        mvc.perform(delete("/api/admin/caches").header("Authorization", "Bearer " + admin))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.caches[?(@.name == 'marketSummaries')].size").value(org.hamcrest.Matchers.contains(0)));

        String trader = register("cachenotadmin");
        mvc.perform(get("/api/admin/caches").header("Authorization", "Bearer " + trader)).andExpect(status().isForbidden());
    }

    // --- Helpers ---

    private Cache cache(String name) {
        return cacheManager.getCache(name);
    }

    private String register(String prefix) throws Exception {
        String username = prefix.length() > 20 ? prefix : prefix + SEQ.getAndIncrement();
        if (prefix.matches(".*\\d$")) {
            username = prefix;
        }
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

    /** Lit une claim du JWT (le contenu d'un JWT est lisible: il est signe, pas chiffre). */
    private String claim(String token, String name) throws Exception {
        String payload = new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]), StandardCharsets.UTF_8);
        JsonNode node = json.readTree(payload);
        return node.get(name).asText();
    }
}
