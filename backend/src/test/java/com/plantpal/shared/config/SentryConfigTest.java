package com.plantpal.shared.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assumptions.assumeThat;

import ch.qos.logback.classic.Logger;
import io.sentry.Sentry;
import io.sentry.spring.boot.jakarta.SentryAutoConfiguration;
import io.sentry.spring.boot.jakarta.SentryLogbackAppenderAutoConfiguration;
import io.sentry.spring.boot.jakarta.SentryLogbackInitializer;
import io.sentry.spring.boot.jakarta.SentryProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/**
 * Binds the real {@code application.yml} {@code sentry:} block (PLA-152) without booting the
 * application: release and environment come from the deployment stamp, PII stays off, and Sentry
 * stays disabled when no DSN is set.
 */
@DisplayName("Sentry configuration — application.yml binding")
class SentryConfigTest {

  private static final String SHA = "0123456789abcdef0123456789abcdef01234567";

  @Configuration(proxyBeanMethods = false)
  @EnableConfigurationProperties(SentryProperties.class)
  static class PropertiesOnly {}

  private final ApplicationContextRunner runner =
      new ApplicationContextRunner()
          .withInitializer(new ConfigDataApplicationContextInitializer())
          .withUserConfiguration(PropertiesOnly.class, SentryReleaseConfig.class);

  @AfterEach
  void detachSentryAppender() {
    var root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    root.detachAppender("SENTRY_APPENDER");
  }

  @Nested
  @DisplayName("release and environment")
  class ReleaseAndEnvironment {

    @Test
    @DisplayName("should bind APP_REVISION and APP_ENVIRONMENT")
    void bindsStampedValues() {
      runner
          .withPropertyValues(
              "APP_REVISION=" + SHA, "APP_ENVIRONMENT=production", "SPRING_PROFILES_ACTIVE=prod")
          .run(
              context -> {
                var sentry = context.getBean(SentryProperties.class);
                assertThat(sentry.getRelease()).isEqualTo(SHA);
                assertThat(sentry.getEnvironment()).isEqualTo("production");
              });
    }

    @Test
    @DisplayName("should fall back to SPRING_PROFILES_ACTIVE when APP_ENVIRONMENT is unset")
    void fallsBackToProfile() {
      assumeThat(System.getenv("APP_ENVIRONMENT")).isNull();

      runner
          .withPropertyValues("SPRING_PROFILES_ACTIVE=staging")
          .run(
              context ->
                  assertThat(context.getBean(SentryProperties.class).getEnvironment())
                      .isEqualTo("staging"));
    }

    @Test
    @DisplayName("should fall back to dev when neither variable is set")
    void fallsBackToDev() {
      assumeThat(System.getenv("APP_ENVIRONMENT")).isNull();
      assumeThat(System.getenv("SPRING_PROFILES_ACTIVE")).isNull();

      runner.run(
          context ->
              assertThat(context.getBean(SentryProperties.class).getEnvironment())
                  .isEqualTo("dev"));
    }

    @Test
    @DisplayName("should leave the release null, never a made-up value, when APP_REVISION is empty")
    void emptyRevisionMeansNoRelease() {
      assumeThat(System.getenv("APP_REVISION")).isNull();

      runner
          .withPropertyValues("sentry.dsn=https://key@example.invalid/1")
          .withConfiguration(AutoConfigurations.of(SentryAutoConfiguration.class))
          .run(
              context -> {
                // The raw binding is the empty string...
                assertThat(context.getEnvironment().getProperty("sentry.release")).isEmpty();
                // ...and SentryReleaseConfig turns it into "no release" before Sentry.init.
                assertThat(context.getBean(SentryProperties.class).getRelease()).isNull();
              });
      Sentry.close();
    }
  }

  @Nested
  @DisplayName("privacy and logging")
  class PrivacyAndLogging {

    @Test
    @DisplayName("should keep send-default-pii explicitly false")
    void piiIsOff() {
      runner.run(
          context -> {
            assertThat(context.getEnvironment().getProperty("sentry.send-default-pii"))
                .isEqualTo("false");
            assertThat(context.getBean(SentryProperties.class).isSendDefaultPii()).isFalse();
          });
    }

    @Test
    @DisplayName(
        "should send ERROR log lines: logback integration present, minimum event level ERROR")
    void errorLogLinesReachSentry() {
      assertThat(isPresent("io.sentry.logback.SentryAppender")).isTrue();

      runner
          .withConfiguration(AutoConfigurations.of(SentryLogbackAppenderAutoConfiguration.class))
          .run(
              context -> {
                assertThat(context).hasSingleBean(SentryLogbackInitializer.class);
                assertThat(
                        context.getBean(SentryProperties.class).getLogging().getMinimumEventLevel())
                    .isEqualTo(Level.ERROR);
              });
    }
  }

  @Nested
  @DisplayName("without a DSN")
  class WithoutDsn {

    @Test
    @DisplayName("should leave Sentry disabled with an empty DSN")
    void staysDisabled() {
      assumeThat(System.getenv("SENTRY_DSN")).isNull();

      runner
          .withConfiguration(AutoConfigurations.of(SentryAutoConfiguration.class))
          .run(
              context -> {
                assertThat(context.getBean(SentryProperties.class).getDsn()).isEmpty();
                assertThat(Sentry.isEnabled()).isFalse();
              });
    }
  }

  private static boolean isPresent(String className) {
    try {
      Class.forName(className);
      return true;
    } catch (ClassNotFoundException e) {
      return false;
    }
  }
}
