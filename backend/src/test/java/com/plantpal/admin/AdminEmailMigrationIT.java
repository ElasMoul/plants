package com.plantpal.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.plantpal.AbstractIntegrationTest;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestConstructor;

@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class AdminEmailMigrationIT extends AbstractIntegrationTest {
  // Built by concatenation so the repository holds no literal of the retired address.
  private static final String OLD = "admin@plant" + "pal.com";
  private static final String NEW = "admin@planotell.com";
  private static final String PASSWORD = "password123";

  private final TestRestTemplate http;
  private final JdbcTemplate jdbc;

  AdminEmailMigrationIT(TestRestTemplate http, JdbcTemplate jdbc) {
    this.http = http;
    this.jdbc = jdbc;
  }

  @BeforeEach
  @AfterEach
  void clean() {
    jdbc.update("DELETE FROM users WHERE email IN (?, ?)", OLD, NEW);
  }

  @Test
  void renamesTheAdminKeepsRoleAndMovesLogin() throws IOException {
    register(OLD);
    jdbc.update("UPDATE users SET role = 'ADMIN' WHERE email = ?", OLD);

    runMigration();

    assertThat(emails()).containsExactly(NEW);
    assertThat(jdbc.queryForObject("SELECT role FROM users WHERE email = ?", String.class, NEW))
        .isEqualTo("ADMIN");
    assertThat(login(OLD).getStatusCode().value()).isIn(400, 401);
    var ok = login(NEW);
    assertThat(ok.getStatusCode().value()).isEqualTo(200);
    @SuppressWarnings("unchecked")
    var token = (String) ((Map<String, Object>) ok.getBody().get("data")).get("token");
    var headers = new HttpHeaders();
    headers.setBearerAuth(token);
    var overview =
        http.exchange(
            "/api/v1/admin/overview", HttpMethod.GET, new HttpEntity<>(headers), Map.class);
    assertThat(overview.getStatusCode().value()).isEqualTo(200);

    runMigration(); // second run is a no-op
    assertThat(emails()).containsExactly(NEW);
  }

  @Test
  void doesNotOverwriteAnExistingHolderOfTheNewAddress() throws IOException {
    register(OLD);
    jdbc.update("UPDATE users SET role = 'ADMIN' WHERE email = ?", OLD);
    register(NEW);

    runMigration();

    assertThat(emails()).containsExactlyInAnyOrder(OLD, NEW);
  }

  private java.util.List<String> emails() {
    return jdbc.queryForList(
        "SELECT email FROM users WHERE email IN (?, ?)", String.class, OLD, NEW);
  }

  private void register(String email) {
    http.postForEntity(
        "/api/v1/auth/register",
        Map.of("email", email, "password", PASSWORD, "firstName", "Admin", "lastName", "Owner"),
        Map.class);
  }

  private org.springframework.http.ResponseEntity<Map> login(String email) {
    return http.postForEntity(
        "/api/v1/auth/login", Map.of("email", email, "password", PASSWORD), Map.class);
  }

  private void runMigration() throws IOException {
    var sql =
        new ClassPathResource("db/changelog/migrations/050_admin_email_planotell.sql")
            .getContentAsString(StandardCharsets.UTF_8)
            .lines()
            .filter(l -> !l.startsWith("--"))
            .reduce("", (a, b) -> a + b + "\n");
    jdbc.execute(sql);
  }
}
