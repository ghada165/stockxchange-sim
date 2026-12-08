package com.exchange.matching;

import org.springframework.boot.autoconfigure.flyway.FlywayMigrationStrategy;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Base des tests d'integration: le schema "exchange_test" du PostgreSQL du
 * docker-compose (voir src/test/resources/config/application.yml).
 *
 * Chaque contexte Spring de test repart d'un schema vide: Flyway le vide
 * (clean) puis rejoue toutes les migrations. Un test ne depend donc ni des
 * donnees laissees par une autre classe, ni d'un lancement precedent.
 */
@Configuration
public class TestDatabaseConfig {

    @Bean
    public FlywayMigrationStrategy cleanThenMigrate() {
        return flyway -> {
            flyway.clean();
            flyway.migrate();
        };
    }
}
