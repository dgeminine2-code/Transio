package com.transio;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import static org.junit.jupiter.api.Assertions.*;
@Testcontainers(disabledWithoutDocker=true)
class DatabaseIntegrationTest {
 @Container static PostgreSQLContainer<?> db = new PostgreSQLContainer<>("postgres:16");
 @Test
 void migratesEmptyDatabase() throws SQLException {
  verify(emptyDatabase("empty_review"), null, 0);
 }

 @Test
 void migratesFromPhaseOne() throws SQLException {
  verify(emptyDatabase("phase_one_review"), "1", 1);
 }

 @Test
 void migratesFromQuotaSchema() throws SQLException {
  verify(emptyDatabase("phase_quota_review"), "3", 3);
 }

 private static String emptyDatabase(String name) throws SQLException {
  try (var connection = DriverManager.getConnection(db.getJdbcUrl(), db.getUsername(), db.getPassword());
       var statement = connection.createStatement()) {
   statement.execute("CREATE DATABASE " + name);
  }
  return db.getJdbcUrl().replace("/" + db.getDatabaseName(), "/" + name);
 }

 private static FluentConfiguration configuration(String jdbcUrl) {
  return Flyway.configure().dataSource(jdbcUrl, db.getUsername(), db.getPassword());
 }

 private static void verify(String jdbcUrl, String baseline, int installed) throws SQLException {
  if (baseline != null) {
   assertEquals(installed, configuration(jdbcUrl).target(baseline).load().migrate().migrationsExecuted);
  }
  var flyway = configuration(jdbcUrl).load();
  assertEquals(4 - installed, flyway.migrate().migrationsExecuted);
  flyway.validate();
  assertEquals(0, flyway.migrate().migrationsExecuted);
  assertEquals(4, flyway.info().applied().length);
  try (var connection = DriverManager.getConnection(jdbcUrl, db.getUsername(), db.getPassword());
       var statement = connection.createStatement();
       var result = statement.executeQuery("""
           select id, to_regclass('usr.accounts'), to_regclass('auth.refresh_tokens'), to_regclass('audit.events'),
               to_regclass('quota.usage_logs'), to_regclass('storage.objects'),
               to_regclass('auth.refresh_tokens_session_unused'), to_regclass('storage.storage_expiry'),
               pg_typeof(created_at)::text
           from public.transio_foundation
           """)) {
   assertTrue(result.next());
   assertEquals(1, result.getInt(1));
   assertEquals("usr.accounts", result.getString(2));
   assertEquals("auth.refresh_tokens", result.getString(3));
   assertEquals("audit.events", result.getString(4));
   assertEquals("quota.usage_logs", result.getString(5));
   assertEquals("storage.objects", result.getString(6));
   assertEquals("auth.refresh_tokens_session_unused", result.getString(7));
   assertEquals("storage.storage_expiry", result.getString(8));
   assertEquals("timestamp with time zone", result.getString(9));
  }
 }
}
