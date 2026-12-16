package com.plantpal.admin.controller;

import com.plantpal.admin.dto.AdminDtos.DiagnosticErrorRequest;
import com.plantpal.shared.exception.DiagnosticTestException;
import com.plantpal.shared.exception.RateLimitException;
import com.plantpal.shared.ratelimit.BoundedBucketStore;
import com.plantpal.user.entity.User;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import java.time.Duration;
import java.time.Instant;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin-only diagnostics. Secured by the {@code /api/v1/admin/**} rule in SecurityConfig. Writes no
 * data and has no repository or service dependency.
 */
@RestController
@RequestMapping("/api/v1/admin/diagnostics")
public class AdminDiagnosticsController {

  static final String DEFAULT_TAG = "manual";
  public static final int CALLS_PER_MINUTE = 5;
  private static final Pattern VALID_TAG = Pattern.compile("[A-Za-z0-9-]{1,64}");

  private final BoundedBucketStore buckets;

  public AdminDiagnosticsController(
      @Qualifier("diagnosticsBucketStore") BoundedBucketStore buckets) {
    this.buckets = buckets;
  }

  /**
   * Always answers with an error: a {@link DiagnosticTestException} (500) or a rate limit (429).
   */
  @PostMapping("/error")
  public void raiseTestError(
      @RequestBody(required = false) DiagnosticErrorRequest request,
      @AuthenticationPrincipal User actor) {
    consumeRateLimit(actor.getId());
    throw new DiagnosticTestException(
        sanitizeTag(request == null ? null : request.tag()), Instant.now());
  }

  static String sanitizeTag(String raw) {
    if (raw == null) return DEFAULT_TAG;
    String tag = raw.strip();
    return VALID_TAG.matcher(tag).matches() ? tag : DEFAULT_TAG;
  }

  private void consumeRateLimit(Long adminId) {
    Bucket bucket =
        buckets.resolveBucket(
            String.valueOf(adminId),
            () ->
                Bucket.builder()
                    .addLimit(
                        Bandwidth.builder()
                            .capacity(CALLS_PER_MINUTE)
                            .refillIntervally(CALLS_PER_MINUTE, Duration.ofMinutes(1))
                            .build())
                    .build());
    ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
    if (!probe.isConsumed()) {
      long wait = Math.max(1, Duration.ofNanos(probe.getNanosToWaitForRefill()).toSeconds());
      throw new RateLimitException("Too many diagnostic test errors — try again later", wait);
    }
  }
}
