package com.plantpal.admin.config;

import com.plantpal.shared.ratelimit.BoundedBucketStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wiring for the admin diagnostics route's per-admin rate limit buckets. */
@Configuration
public class AdminDiagnosticsConfig {

  /** Upper bound on the admins tracked at once; least recently used entries are evicted. */
  static final int MAX_TRACKED_ADMINS = 1000;

  @Bean
  public BoundedBucketStore diagnosticsBucketStore() {
    return new BoundedBucketStore(MAX_TRACKED_ADMINS);
  }
}
