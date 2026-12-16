package com.plantpal.shared.config;

import io.sentry.Sentry;
import io.sentry.SentryOptions;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Keeps an unstamped build honest: {@code sentry.release} binds {@code APP_REVISION}, which is the
 * empty string when nothing was stamped, and an empty release must mean "no release" rather than an
 * event tagged with a blank one. Applied by the Sentry starter before {@code Sentry.init}; when the
 * starter is inactive the bean is simply never used.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(Sentry.class)
public class SentryReleaseConfig {

  @Bean
  public Sentry.OptionsConfiguration<SentryOptions> blankSentryReleaseConfiguration() {
    return options -> {
      var release = options.getRelease();
      if (release != null && release.isBlank()) {
        options.setRelease(null);
      }
    };
  }
}
