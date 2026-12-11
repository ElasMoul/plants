package com.plantpal.user;

import static org.assertj.core.api.Assertions.assertThat;

import com.plantpal.user.dto.UserPreferencesRequest;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LanguageValidationTest {

  private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

  @ParameterizedTest
  @ValueSource(strings = {"en", "fr"})
  void supportedLanguagesAreAccepted(String code) {
    UserPreferencesRequest request = new UserPreferencesRequest();
    request.setLanguage(code);
    assertThat(validator.validate(request)).isEmpty();
  }

  @Test
  void arabicIsRefusedAndMessageNamesAllowedValues() {
    UserPreferencesRequest request = new UserPreferencesRequest();
    request.setLanguage("ar");
    var violations = validator.validate(request);
    assertThat(violations).hasSize(1);
    assertThat(violations.iterator().next().getMessage()).contains("en").contains("fr");
  }
}
