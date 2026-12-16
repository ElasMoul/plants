package com.plantpal.admin;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.plantpal.AbstractIntegrationTest;
import com.plantpal.shared.exception.DiagnosticTestException;
import com.plantpal.shared.util.JwtUtil;
import com.plantpal.user.entity.User;
import com.plantpal.user.entity.UserRole;
import com.plantpal.user.entity.UserStatus;
import com.plantpal.user.repository.UserRepository;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestConstructor;

@TestConstructor(autowireMode = TestConstructor.AutowireMode.ALL)
class AdminDiagnosticsIT extends AbstractIntegrationTest {
  private static final String PATH = "/api/v1/admin/diagnostics/error";
  private static final List<String> TABLES =
      List.of(
          "users",
          "plants",
          "identifications",
          "reminders",
          "care_logs",
          "treatments",
          "ai_model_settings",
          "admin_activity");

  private final TestRestTemplate http;
  private final UserRepository users;
  private final JwtUtil jwt;
  private final JdbcTemplate jdbc;
  private final ObjectMapper mapper;
  private String adminToken;
  private String memberToken;
  private ListAppender<ILoggingEvent> appender;
  private Logger root;

  AdminDiagnosticsIT(
      TestRestTemplate http,
      UserRepository users,
      JwtUtil jwt,
      JdbcTemplate jdbc,
      ObjectMapper mapper) {
    this.http = http;
    this.users = users;
    this.jwt = jwt;
    this.jdbc = jdbc;
    this.mapper = mapper;
  }

  @BeforeEach
  void setup() {
    // A fresh admin per test gives each test its own rate-limit bucket.
    User admin = createUser(UserRole.ADMIN);
    User member = createUser(UserRole.USER);
    adminToken = jwt.generateToken(admin, admin.getId());
    memberToken = jwt.generateToken(member, member.getId());
    appender = new ListAppender<>();
    appender.start();
    root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    root.addAppender(appender);
  }

  @AfterEach
  void detach() {
    root.detachAppender(appender);
  }

  @Test
  void anonymousGets401AndMemberGets403() {
    assertThat(call(null, Map.of("tag", "x")).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    assertThat(call(memberToken, Map.of("tag", "x")).getStatusCode())
        .isEqualTo(HttpStatus.FORBIDDEN);
  }

  @Test
  void adminGets500WithTagInMessageLoggedOnceAndNoStackTraceAndNoDataWritten() {
    Map<String, Long> before = rowCounts();

    ResponseEntity<String> response = callRaw(adminToken, "{\"tag\":\"smoke-1\"}");

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    Map<String, Object> body = parse(response.getBody());
    assertThat(body).containsEntry("success", false);
    assertThat((String) body.get("message"))
        .matches("Diagnostic test error smoke-1 at \\d{4}-\\d{2}-\\d{2}T[\\d:.]+Z");
    assertThat(body).containsEntry("errorCode", 500);
    String correlationId = (String) body.get("correlationId");
    assertThat(correlationId).isNotBlank();
    assertThat(response.getBody())
        .doesNotContain("stackTrace", "\"trace\"", "at com.plantpal", "DiagnosticTestException");

    List<ILoggingEvent> errors =
        appender.list.stream()
            .filter(e -> e.getLevel() == Level.ERROR)
            .filter(e -> correlationId.equals(e.getMDCPropertyMap().get("correlationId")))
            .toList();
    assertThat(errors).hasSize(1);
    assertThat(errors.get(0).getThrowableProxy().getClassName())
        .isEqualTo(DiagnosticTestException.class.getName());

    assertThat(rowCounts()).isEqualTo(before);
  }

  @Test
  void missingOrInvalidTagBecomesManual() {
    for (String payload : new String[] {null, "{}", "{\"tag\":null}", "{\"tag\":\"bad tag!\"}"}) {
      ResponseEntity<String> response = callRaw(adminToken, payload);
      assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
      assertThat((String) parse(response.getBody()).get("message"))
          .startsWith("Diagnostic test error manual at ");
    }
  }

  @Test
  void sixthCallWithinAMinuteGets429WithRetryAfter() {
    for (int i = 0; i < 5; i++) {
      assertThat(call(adminToken, Map.of("tag", "limit")).getStatusCode())
          .isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
    }

    ResponseEntity<String> limited = call(adminToken, Map.of("tag", "limit"));

    assertThat(limited.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    assertThat(limited.getHeaders().getFirst("Retry-After")).isNotBlank();
  }

  private Map<String, Long> rowCounts() {
    Map<String, Long> counts = new LinkedHashMap<>();
    for (String table : TABLES) {
      counts.put(table, jdbc.queryForObject("SELECT count(*) FROM " + table, Long.class));
    }
    return counts;
  }

  private ResponseEntity<String> call(String token, Object body) {
    HttpHeaders headers = new HttpHeaders();
    if (token != null) headers.setBearerAuth(token);
    return http.exchange(PATH, HttpMethod.POST, new HttpEntity<>(body, headers), String.class);
  }

  private ResponseEntity<String> callRaw(String token, String json) {
    HttpHeaders headers = new HttpHeaders();
    headers.setBearerAuth(token);
    if (json != null) headers.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
    return http.exchange(PATH, HttpMethod.POST, new HttpEntity<>(json, headers), String.class);
  }

  @SuppressWarnings("unchecked")
  private Map<String, Object> parse(String json) {
    try {
      return mapper.readValue(json, Map.class);
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
  }

  private User createUser(UserRole role) {
    return users.saveAndFlush(
        User.builder()
            .firstName("DiagTest")
            .lastName("Admin")
            .email(UUID.randomUUID() + "@admin-test.local")
            .passwordHash("unused-test-password")
            .status(UserStatus.ACTIVE)
            .role(role)
            .build());
  }
}
