package com.transio;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.flywaydb.core.Flyway;
import static org.junit.jupiter.api.Assertions.*;
@Testcontainers(disabledWithoutDocker=true)
class DatabaseIntegrationTest {
 @Container static PostgreSQLContainer<?> db = new PostgreSQLContainer<>("postgres:16");
 @Test
 void migratesAndValidatesSchema() {
  var flyway = Flyway.configure().dataSource(db.getJdbcUrl(), db.getUsername(), db.getPassword()).load();
  assertTrue(flyway.migrate().migrationsExecuted >= 1);
  flyway.validate();
  assertEquals(0, flyway.migrate().migrationsExecuted);
 }
}
