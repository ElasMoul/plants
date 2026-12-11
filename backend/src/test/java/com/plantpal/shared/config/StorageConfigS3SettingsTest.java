package com.plantpal.shared.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

@DisplayName("StorageConfig — S3 settings validation")
class StorageConfigS3SettingsTest {

  static Stream<Arguments> blankOne() {
    return Stream.of(
        Arguments.of("", "r", "b", "a", "s", "S3_ENDPOINT"),
        Arguments.of("e", " ", "b", "a", "s", "S3_REGION"),
        Arguments.of("e", "r", "", "a", "s", "S3_BUCKET"),
        Arguments.of("e", "r", "b", null, "s", "S3_ACCESS_KEY"),
        Arguments.of("e", "r", "b", "a", "", "S3_SECRET_KEY"));
  }

  @ParameterizedTest
  @MethodSource("blankOne")
  @DisplayName("a blank setting fails boot naming the missing variable")
  void blankSettingFails(String e, String r, String b, String a, String s, String name) {
    assertThatThrownBy(() -> StorageConfig.requireS3Settings(e, r, b, a, s))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining(name);
  }

  @Test
  @DisplayName("all missing are listed together")
  void allMissing() {
    assertThatThrownBy(() -> StorageConfig.requireS3Settings("", "", "", "", ""))
        .hasMessageContaining("S3_ENDPOINT")
        .hasMessageContaining("S3_SECRET_KEY");
  }

  @Test
  @DisplayName("complete settings pass")
  void complete() {
    assertThatCode(() -> StorageConfig.requireS3Settings("e", "r", "b", "a", "s"))
        .doesNotThrowAnyException();
    assertThat(true).isTrue();
  }
}
