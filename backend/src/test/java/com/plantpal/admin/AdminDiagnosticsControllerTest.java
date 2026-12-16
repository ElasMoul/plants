package com.plantpal.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.plantpal.admin.controller.AdminDiagnosticsController;
import com.plantpal.admin.dto.AdminDtos.DiagnosticErrorRequest;
import com.plantpal.shared.exception.DiagnosticTestException;
import com.plantpal.shared.exception.RateLimitException;
import com.plantpal.shared.ratelimit.BoundedBucketStore;
import com.plantpal.user.entity.User;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@DisplayName("AdminDiagnosticsController")
class AdminDiagnosticsControllerTest {

  private static final String MESSAGE_PATTERN =
      "Diagnostic test error %s at \\d{4}-\\d{2}-\\d{2}T[\\d:.]+Z";

  private final AdminDiagnosticsController controller =
      new AdminDiagnosticsController(new BoundedBucketStore(10));

  static Stream<Arguments> tags() {
    return Stream.of(
        Arguments.of(null, "manual"),
        Arguments.of(new DiagnosticErrorRequest(null), "manual"),
        Arguments.of(new DiagnosticErrorRequest(""), "manual"),
        Arguments.of(new DiagnosticErrorRequest("   "), "manual"),
        Arguments.of(new DiagnosticErrorRequest("bad tag!"), "manual"),
        Arguments.of(new DiagnosticErrorRequest("a_b"), "manual"),
        Arguments.of(new DiagnosticErrorRequest("é-1"), "manual"),
        Arguments.of(new DiagnosticErrorRequest("a".repeat(65)), "manual"),
        Arguments.of(new DiagnosticErrorRequest("a".repeat(64)), "a".repeat(64)),
        Arguments.of(new DiagnosticErrorRequest(" ok-1 "), "ok-1"),
        Arguments.of(new DiagnosticErrorRequest("smoke-1"), "smoke-1"));
  }

  @ParameterizedTest
  @MethodSource("tags")
  @DisplayName("raises a DiagnosticTestException carrying the sanitised tag")
  void raisesTaggedException(DiagnosticErrorRequest request, String expectedTag) {
    User actor = admin(1L);

    assertThatThrownBy(() -> controller.raiseTestError(request, actor))
        .isInstanceOf(DiagnosticTestException.class)
        .hasMessageMatching(MESSAGE_PATTERN.formatted(expectedTag))
        .extracting(e -> ((DiagnosticTestException) e).getErrorCode())
        .isEqualTo(500);
  }

  @Test
  @DisplayName("refuses the sixth call within a minute for one admin, not for another")
  void rateLimitsPerAdmin() {
    User first = admin(1L);
    User second = admin(2L);
    for (int i = 0; i < AdminDiagnosticsController.CALLS_PER_MINUTE; i++) {
      assertThatThrownBy(() -> controller.raiseTestError(null, first))
          .isInstanceOf(DiagnosticTestException.class);
    }

    assertThatThrownBy(() -> controller.raiseTestError(null, first))
        .isInstanceOfSatisfying(
            RateLimitException.class, e -> assertThat(e.getRetryAfterSeconds()).isBetween(1L, 60L));
    assertThatThrownBy(() -> controller.raiseTestError(null, second))
        .isInstanceOf(DiagnosticTestException.class);
  }

  private static User admin(Long id) {
    return User.builder().id(id).build();
  }
}
