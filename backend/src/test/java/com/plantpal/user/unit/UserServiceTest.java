package com.plantpal.user.unit;

import static com.plantpal.testdata.UserTestDataBuilder.aLoginRequest;
import static com.plantpal.testdata.UserTestDataBuilder.aRegisterRequest;
import static com.plantpal.testdata.UserTestDataBuilder.aUser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.plantpal.admin.service.ModelCatalogService;
import com.plantpal.identification.client.AnthropicClient;
import com.plantpal.identification.client.DeepSeekDirectClient;
import com.plantpal.session.config.SessionProperties;
import com.plantpal.session.entity.RevokedReason;
import com.plantpal.session.service.SessionRegistryService;
import com.plantpal.shared.exception.UnauthorizedException;
import com.plantpal.shared.exception.ValidationException;
import com.plantpal.shared.util.JwtUtil;
import com.plantpal.user.dto.AuthResponse;
import com.plantpal.user.dto.ChangeEmailRequest;
import com.plantpal.user.dto.ChangePasswordRequest;
import com.plantpal.user.dto.UserPreferencesRequest;
import com.plantpal.user.dto.UserPreferencesResponse;
import com.plantpal.user.entity.User;
import com.plantpal.user.entity.UserStatus;
import com.plantpal.user.repository.UserRepository;
import com.plantpal.user.service.EmailVerificationService;
import com.plantpal.user.service.impl.UserServiceImpl;
import java.time.Clock;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
@DisplayName("UserService — Unit Tests")
class UserServiceTest {

  @Mock private DeepSeekDirectClient deepSeekDirect;
  @Mock private UserRepository userRepository;
  @Mock private PasswordEncoder passwordEncoder;
  @Mock private JwtUtil jwtUtil;
  @Mock private AnthropicClient anthropicClient;
  @Mock private SessionRegistryService sessionRegistryService;
  @Mock private SessionProperties sessionProperties;
  @Mock private Clock clock;
  @Mock private ModelCatalogService modelCatalog;
  @Mock private EmailVerificationService emailVerification;

  @InjectMocks private UserServiceImpl userService;

  @BeforeEach
  void setUp() {
    ReflectionTestUtils.setField(userService, "jwtExpirationMs", 3_600_000L);
  }

  @Nested
  @DisplayName("register()")
  class Register {

    @Test
    @DisplayName("should register user and return token when email is new")
    void shouldRegisterSuccessfully() {
      // Given
      var request = aRegisterRequest().build();
      var savedUser = aUser().withId(42L).build();
      when(userRepository.existsByEmail(request.getEmail())).thenReturn(false);
      when(passwordEncoder.encode(request.getPassword())).thenReturn("$2a$12$hashed");
      when(userRepository.save(any(User.class))).thenReturn(savedUser);
      when(jwtUtil.generateToken(savedUser, savedUser.getId())).thenReturn("jwt-token");

      // When
      AuthResponse response = userService.register(request);

      // Then
      assertThat(response.getToken()).isEqualTo("jwt-token");
      assertThat(response.getEmail()).isEqualTo(savedUser.getEmail());
      assertThat(response.getUserId()).isEqualTo(42L);
      verify(userRepository).save(any(User.class));
      verify(passwordEncoder).encode(request.getPassword());
      verify(emailVerification).sendVerification(savedUser);
    }

    @Test
    @DisplayName("should throw ValidationException when email is already registered")
    void shouldThrowWhenEmailAlreadyExists() {
      // Given
      var request = aRegisterRequest().build();
      when(userRepository.existsByEmail(request.getEmail())).thenReturn(true);

      // When / Then
      assertThatThrownBy(() -> userService.register(request))
          .isInstanceOf(ValidationException.class)
          .hasMessageContaining("Email already registered");

      verify(userRepository, never()).save(any());
    }
  }

  @Nested
  @DisplayName("login()")
  class Login {

    @Test
    @DisplayName("should return token when credentials are valid")
    void shouldLoginSuccessfully() {
      // Given
      var request = aLoginRequest().build();
      var user = aUser().build();
      when(userRepository.findByEmail(request.getEmail())).thenReturn(Optional.of(user));
      when(passwordEncoder.matches(request.getPassword(), user.getPasswordHash())).thenReturn(true);
      when(jwtUtil.generateToken(user, user.getId())).thenReturn("jwt-token");

      // When
      AuthResponse response = userService.login(request);

      // Then
      assertThat(response.getToken()).isEqualTo("jwt-token");
      assertThat(response.getEmail()).isEqualTo(user.getEmail());
    }

    @Test
    @DisplayName("should throw UnauthorizedException when password is wrong")
    void shouldThrowWhenPasswordIsWrong() {
      // Given
      var request = aLoginRequest().build();
      var user = aUser().build();
      when(userRepository.findByEmail(request.getEmail())).thenReturn(Optional.of(user));
      when(passwordEncoder.matches(request.getPassword(), user.getPasswordHash()))
          .thenReturn(false);

      // When / Then
      assertThatThrownBy(() -> userService.login(request))
          .isInstanceOf(UnauthorizedException.class)
          .hasMessageContaining("Invalid credentials");

      verify(jwtUtil, never()).generateToken(any(), any());
    }

    @Test
    @DisplayName("should throw UnauthorizedException when user does not exist")
    void shouldThrowWhenUserNotFound() {
      // Given
      var request = aLoginRequest().withEmail("ghost@example.com").build();
      when(userRepository.findByEmail(request.getEmail())).thenReturn(Optional.empty());

      // When / Then
      assertThatThrownBy(() -> userService.login(request))
          .isInstanceOf(UnauthorizedException.class)
          .hasMessageContaining("Invalid credentials");

      verify(passwordEncoder, never()).matches(anyString(), anyString());
    }

    @Test
    @DisplayName("should throw UnauthorizedException when account is not active")
    void shouldThrowWhenAccountIsInactive() {
      // Given
      var request = aLoginRequest().build();
      var inactiveUser = aUser().withStatus(UserStatus.INACTIVE).build();
      when(userRepository.findByEmail(request.getEmail())).thenReturn(Optional.of(inactiveUser));
      when(passwordEncoder.matches(request.getPassword(), inactiveUser.getPasswordHash()))
          .thenReturn(true);

      // When / Then
      assertThatThrownBy(() -> userService.login(request))
          .isInstanceOf(UnauthorizedException.class)
          .hasMessageContaining("Account is not active");
    }
  }

  @Nested
  @DisplayName("getPreferences()")
  class GetPreferences {

    @Test
    @DisplayName("should include businessTier from the stored user")
    void shouldIncludeBusinessTier() {
      // Given
      var user = aUser().withId(1L).withBusinessTier(true).build();
      when(userRepository.findById(1L)).thenReturn(Optional.of(user));

      // When
      UserPreferencesResponse response = userService.getPreferences(1L);

      // Then
      assertThat(response.getBusinessTier()).isTrue();
    }

    @Test
    @DisplayName("should default businessTier to false when never opted in")
    void shouldDefaultBusinessTierToFalse() {
      // Given
      var user = aUser().withId(1L).build();
      when(userRepository.findById(1L)).thenReturn(Optional.of(user));

      // When
      UserPreferencesResponse response = userService.getPreferences(1L);

      // Then
      assertThat(response.getBusinessTier()).isFalse();
    }

    @Test
    @DisplayName("should offer the local model for reasoning but not for vision")
    void shouldReportNoLocalVisionModel() {
      var user = aUser().withId(1L).build();
      when(userRepository.findById(1L)).thenReturn(Optional.of(user));

      UserPreferencesResponse response = userService.getPreferences(1L);

      assertThat(response.getVisionModelAvailability())
          .containsEntry("OLLAMA_GEMMA3", false)
          .containsEntry("OLLAMA_LLAVA", false)
          .containsEntry("PLANTNET", true);
      assertThat(response.getReasoningModelAvailability()).containsEntry("OLLAMA_QWEN4", true);
    }
  }

  @Nested
  @DisplayName("updatePreferences()")
  class UpdatePreferences {

    @Test
    @DisplayName("should set businessTier when present in the request")
    void shouldSetBusinessTierWhenPresent() {
      // Given
      var user = aUser().withId(1L).withBusinessTier(false).build();
      var request = UserPreferencesRequest.builder().businessTier(true).build();
      when(userRepository.findById(1L)).thenReturn(Optional.of(user));
      when(userRepository.save(any(User.class))).thenReturn(user);

      // When
      UserPreferencesResponse response = userService.updatePreferences(1L, request);

      // Then
      assertThat(response.getBusinessTier()).isTrue();
      assertThat(user.isBusinessTier()).isTrue();
    }

    @Test
    @DisplayName("should leave businessTier unchanged when omitted from the request")
    void shouldLeaveBusinessTierUnchangedWhenOmitted() {
      // Given
      var user = aUser().withId(1L).withBusinessTier(true).build();
      var request = UserPreferencesRequest.builder().build();
      when(userRepository.findById(1L)).thenReturn(Optional.of(user));
      when(userRepository.save(any(User.class))).thenReturn(user);

      // When
      UserPreferencesResponse response = userService.updatePreferences(1L, request);

      // Then
      assertThat(response.getBusinessTier()).isTrue();
    }
  }

  @Nested
  @DisplayName("updatePreferences() region (PLA-107)")
  class UpdateRegion {

    private User stubbedUser() {
      var user = aUser().withId(1L).build();
      when(userRepository.findById(1L)).thenReturn(Optional.of(user));
      lenient().when(userRepository.save(any(User.class))).thenReturn(user);
      return user;
    }

    @Test
    @DisplayName("should save the region and then change it")
    void shouldSaveAndChangeRegion() {
      var user = stubbedUser();

      var first =
          userService.updatePreferences(
              1L,
              UserPreferencesRequest.builder()
                  .regionCountry("fr")
                  .regionClimate("TEMPERATE")
                  .build());
      assertThat(first.getRegionCountry()).isEqualTo("FR");
      assertThat(first.getRegionClimate())
          .isEqualTo(com.plantpal.user.entity.ClimateZone.TEMPERATE);

      var second =
          userService.updatePreferences(
              1L,
              UserPreferencesRequest.builder()
                  .regionCountry("BR")
                  .regionClimate("TROPICAL")
                  .build());
      assertThat(second.getRegionCountry()).isEqualTo("BR");
      assertThat(user.getRegionClimate()).isEqualTo(com.plantpal.user.entity.ClimateZone.TROPICAL);
    }

    @Test
    @DisplayName("should leave the region unchanged when omitted")
    void shouldLeaveRegionWhenOmitted() {
      var user = stubbedUser();
      user.setRegionCountry("ES");

      userService.updatePreferences(1L, UserPreferencesRequest.builder().build());

      assertThat(user.getRegionCountry()).isEqualTo("ES");
    }

    @Test
    @DisplayName("should reject an unknown country")
    void shouldRejectUnknownCountry() {
      stubbedUser();
      var request = UserPreferencesRequest.builder().regionCountry("ZZ").build();
      assertThatThrownBy(() -> userService.updatePreferences(1L, request))
          .isInstanceOf(ValidationException.class);
    }

    @Test
    @DisplayName("should reject an unknown climate zone")
    void shouldRejectUnknownClimate() {
      stubbedUser();
      var request = UserPreferencesRequest.builder().regionClimate("SWAMP").build();
      assertThatThrownBy(() -> userService.updatePreferences(1L, request))
          .isInstanceOf(ValidationException.class);
    }
  }

  @Nested
  @DisplayName("loadUserByUsername()")
  class LoadUserByUsername {

    @Test
    @DisplayName("should return UserDetails when the email exists")
    void shouldReturnUserDetailsWhenFound() {
      // Given
      var user = aUser().withId(1L).build();
      when(userRepository.findByEmail(user.getEmail())).thenReturn(Optional.of(user));

      // When
      var result = userService.loadUserByUsername(user.getEmail());

      // Then
      assertThat(result.getUsername()).isEqualTo(user.getEmail());
    }

    @Test
    @DisplayName("should throw UsernameNotFoundException when email does not exist")
    void shouldThrowWhenEmailNotFound() {
      // Given
      String email = "ghost@example.com";
      when(userRepository.findByEmail(email)).thenReturn(Optional.empty());

      // When / Then
      assertThatThrownBy(() -> userService.loadUserByUsername(email))
          .isInstanceOf(UsernameNotFoundException.class);
    }
  }

  @Nested
  @DisplayName("changePassword() / requestEmailChange()")
  class AccountChanges {

    @Test
    @DisplayName("wrong current password is a 400 and changes nothing")
    void wrongCurrentPassword() {
      var user = aUser().withId(5L).withPasswordHash("old-hash").build();
      when(userRepository.findById(5L)).thenReturn(Optional.of(user));
      when(passwordEncoder.matches("nope", "old-hash")).thenReturn(false);
      var request = new ChangePasswordRequest();
      request.setCurrentPassword("nope");
      request.setNewPassword("brand-new-pass");

      assertThatThrownBy(() -> userService.changePassword(5L, "jti-1", request))
          .isInstanceOf(ValidationException.class)
          .hasMessage("Current password is incorrect");
      verify(userRepository, never()).save(any());
      verify(sessionRegistryService, never()).revokeOthersForUser(any(), any(), any());
    }

    @Test
    @DisplayName("a missing current password is refused the same way")
    void missingCurrentPassword() {
      var user = aUser().withId(5L).withPasswordHash("old-hash").build();
      when(userRepository.findById(5L)).thenReturn(Optional.of(user));
      var request = new ChangePasswordRequest();
      request.setNewPassword("brand-new-pass");

      assertThatThrownBy(() -> userService.changePassword(5L, "jti-1", request))
          .isInstanceOf(ValidationException.class);
      verify(userRepository, never()).save(any());
    }

    @Test
    @DisplayName("correct current password stores the new hash and revokes the other sessions")
    void changesPasswordAndRevokesOthers() {
      var user = aUser().withId(5L).withPasswordHash("old-hash").build();
      when(userRepository.findById(5L)).thenReturn(Optional.of(user));
      when(passwordEncoder.matches("current-pass", "old-hash")).thenReturn(true);
      when(passwordEncoder.encode("brand-new-pass")).thenReturn("new-hash");
      var request = new ChangePasswordRequest();
      request.setCurrentPassword("current-pass");
      request.setNewPassword("brand-new-pass");

      userService.changePassword(5L, "jti-1", request);

      assertThat(user.getPassword()).isEqualTo("new-hash");
      verify(userRepository).save(user);
      verify(sessionRegistryService)
          .revokeOthersForUser(5L, "jti-1", RevokedReason.PASSWORD_CHANGE);
    }

    @Test
    @DisplayName("an email change with a wrong password never reaches verification")
    void emailChangeNeedsPassword() {
      var user = aUser().withId(5L).withPasswordHash("old-hash").build();
      when(userRepository.findById(5L)).thenReturn(Optional.of(user));
      when(passwordEncoder.matches("nope", "old-hash")).thenReturn(false);
      var request = new ChangeEmailRequest();
      request.setNewEmail("new@example.test");
      request.setCurrentPassword("nope");

      assertThatThrownBy(() -> userService.requestEmailChange(5L, request))
          .isInstanceOf(ValidationException.class);
      verify(emailVerification, never()).requestEmailChange(any(), anyString());
    }

    @Test
    @DisplayName("an email change with the right password hands off to verification")
    void emailChangeHandsOff() {
      var user = aUser().withId(5L).withPasswordHash("old-hash").build();
      when(userRepository.findById(5L)).thenReturn(Optional.of(user));
      when(passwordEncoder.matches("current-pass", "old-hash")).thenReturn(true);
      var request = new ChangeEmailRequest();
      request.setNewEmail("new@example.test");
      request.setCurrentPassword("current-pass");

      userService.requestEmailChange(5L, request);

      verify(emailVerification).requestEmailChange(5L, "new@example.test");
    }
  }
}
