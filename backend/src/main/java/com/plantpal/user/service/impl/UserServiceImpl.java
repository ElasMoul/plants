package com.plantpal.user.service.impl;

import com.plantpal.admin.service.ModelCatalogService;
import com.plantpal.identification.client.AnthropicClient;
import com.plantpal.identification.client.DeepSeekDirectClient;
import com.plantpal.session.config.SessionProperties;
import com.plantpal.session.entity.RevokedReason;
import com.plantpal.session.service.SessionRegistryService;
import com.plantpal.shared.exception.ResourceNotFoundException;
import com.plantpal.shared.exception.UnauthorizedException;
import com.plantpal.shared.exception.ValidationException;
import com.plantpal.shared.util.JwtUtil;
import com.plantpal.user.dto.AuthResponse;
import com.plantpal.user.dto.ChangeEmailRequest;
import com.plantpal.user.dto.ChangePasswordRequest;
import com.plantpal.user.dto.LoginRequest;
import com.plantpal.user.dto.RegisterRequest;
import com.plantpal.user.dto.UserPreferencesRequest;
import com.plantpal.user.dto.UserPreferencesResponse;
import com.plantpal.user.entity.ClimateZone;
import com.plantpal.user.entity.ReasoningModelPreference;
import com.plantpal.user.entity.User;
import com.plantpal.user.entity.UserStatus;
import com.plantpal.user.entity.VisionModelPreference;
import com.plantpal.user.repository.UserRepository;
import com.plantpal.user.service.EmailVerificationService;
import com.plantpal.user.service.UserService;
import jakarta.validation.Valid;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class UserServiceImpl implements UserService, UserDetailsService {

  private static final Logger log = LoggerFactory.getLogger(UserServiceImpl.class);
  private static final String USER_NOT_FOUND = "User not found";

  private final UserRepository userRepository;
  private final PasswordEncoder passwordEncoder;
  private final JwtUtil jwtUtil;
  private final DeepSeekDirectClient deepSeekDirect;
  private final AnthropicClient anthropicClient;
  private final SessionRegistryService sessionRegistryService;
  private final SessionProperties sessionProperties;
  private final Clock clock;
  private final ModelCatalogService modelCatalog;
  private final EmailVerificationService emailVerification;

  @Value("${app.jwt.expiration-ms}")
  private long jwtExpirationMs;

  public UserServiceImpl(
      UserRepository userRepository,
      PasswordEncoder passwordEncoder,
      JwtUtil jwtUtil,
      AnthropicClient anthropicClient,
      DeepSeekDirectClient deepSeekDirect,
      SessionRegistryService sessionRegistryService,
      SessionProperties sessionProperties,
      Clock clock,
      ModelCatalogService modelCatalog,
      EmailVerificationService emailVerification) {
    this.userRepository = userRepository;
    this.passwordEncoder = passwordEncoder;
    this.jwtUtil = jwtUtil;
    this.anthropicClient = anthropicClient;
    this.deepSeekDirect = deepSeekDirect;
    this.sessionRegistryService = sessionRegistryService;
    this.sessionProperties = sessionProperties;
    this.clock = clock;
    this.modelCatalog = modelCatalog;
    this.emailVerification = emailVerification;
  }

  @Override
  @Transactional
  public AuthResponse register(RegisterRequest request) {
    if (userRepository.existsByEmail(request.getEmail())) {
      throw new ValidationException("Email already registered");
    }

    User user =
        User.builder()
            .language(request.getLanguage() == null ? "en" : request.getLanguage())
            .email(request.getEmail())
            .passwordHash(passwordEncoder.encode(request.getPassword()))
            .firstName(request.getFirstName())
            .lastName(request.getLastName())
            .status(UserStatus.ACTIVE)
            .build();

    user = userRepository.save(user);
    log.info("New user registered: id={}, email={}", user.getId(), user.getEmail());
    // Queued through the outbox, so a mail-provider outage never fails registration.
    emailVerification.sendVerification(user);

    String token = jwtUtil.generateToken(user, user.getId());
    openSession(user, token);
    return buildAuthResponse(user, token);
  }

  @Override
  @Transactional(readOnly = true)
  public AuthResponse login(LoginRequest request) {
    User user =
        userRepository
            .findByEmail(request.getEmail())
            .orElseThrow(() -> new UnauthorizedException("Invalid credentials"));

    if (!passwordEncoder.matches(request.getPassword(), user.getPasswordHash())) {
      log.warn("Failed login attempt for email={}", request.getEmail());
      throw new UnauthorizedException("Invalid credentials");
    }

    if (!user.isEnabled()) {
      throw new UnauthorizedException("Account is not active");
    }

    log.info("User logged in: id={}, email={}", user.getId(), user.getEmail());

    String token = jwtUtil.generateToken(user, user.getId());
    openSession(user, token);
    return buildAuthResponse(user, token);
  }

  private void openSession(User user, String token) {
    try {
      sessionRegistryService.createSession(
          jwtUtil.extractJti(token),
          user.getId(),
          clock.instant(),
          jwtUtil.extractSessionAbsoluteExp(token));
    } catch (RuntimeException e) {
      if (sessionProperties.isEnforcementEnabled()) {
        throw e;
      }
      log.warn("Session registry unavailable while enforcement is inert", e);
    }
  }

  @Override
  @Transactional(readOnly = true)
  public UserPreferencesResponse getPreferences(Long userId) {
    User user =
        userRepository
            .findById(userId)
            .orElseThrow(() -> new ResourceNotFoundException(USER_NOT_FOUND));
    return toPreferencesResponse(user);
  }

  @Override
  @Transactional
  public UserPreferencesResponse updatePreferences(Long userId, UserPreferencesRequest request) {
    User user =
        userRepository
            .findById(userId)
            .orElseThrow(() -> new ResourceNotFoundException(USER_NOT_FOUND));
    if (request.getLanguage() != null) {
      user.setLanguage(request.getLanguage());
    }
    if (request.getFirstName() != null) {
      user.setFirstName(request.getFirstName().trim());
    }
    if (request.getLastName() != null) {
      user.setLastName(request.getLastName().trim());
    }
    if (request.getAiModelPreference() != null) {
      user.setAiModelPreference(request.getAiModelPreference());
    }
    if (request.getVisionModelPreference() != null) {
      if (request.getVisionModelPreference() != user.getVisionModelPreference()) {
        modelCatalog.validateSelection("VISION", request.getVisionModelPreference().name());
      }
      user.setVisionModelPreference(request.getVisionModelPreference());
    }
    if (request.getReasoningModelPreference() != null) {
      if (request.getReasoningModelPreference() != user.getReasoningModelPreference()) {
        modelCatalog.validateSelection("REASONING", request.getReasoningModelPreference().name());
      }
      user.setReasoningModelPreference(request.getReasoningModelPreference());
    }
    if (request.getPlantnetProject() != null) {
      user.setPlantnetProject(request.getPlantnetProject());
    }
    if (request.getPlantnetLang() != null) {
      user.setPlantnetLang(request.getPlantnetLang());
    }
    if (request.getBusinessTier() != null) {
      user.setBusinessTier(request.getBusinessTier());
    }
    applyRegion(user, request);
    userRepository.save(user);
    log.info(
        "User preference updated: userId={}, visionModelPreference={}, reasoningModelPreference={},"
            + " plantnetProject={}, plantnetLang={}, businessTier={}",
        userId,
        user.getVisionModelPreference(),
        user.getReasoningModelPreference(),
        user.getPlantnetProject(),
        user.getPlantnetLang(),
        user.isBusinessTier());
    return toPreferencesResponse(user);
  }

  @Override
  @Transactional
  public void changePassword(Long userId, String currentJti, @Valid ChangePasswordRequest request) {
    User user = requireUser(userId);
    requireCurrentPassword(user, request.getCurrentPassword());
    user.setPasswordHash(passwordEncoder.encode(request.getNewPassword()));
    userRepository.save(user);
    sessionRegistryService.revokeOthersForUser(userId, currentJti, RevokedReason.PASSWORD_CHANGE);
    log.info("Password changed: userId={}", userId);
  }

  @Override
  @Transactional
  public void requestEmailChange(Long userId, @Valid ChangeEmailRequest request) {
    requireCurrentPassword(requireUser(userId), request.getCurrentPassword());
    emailVerification.requestEmailChange(userId, request.getNewEmail());
  }

  private User requireUser(Long userId) {
    return userRepository
        .findById(userId)
        .orElseThrow(() -> new ResourceNotFoundException(USER_NOT_FOUND));
  }

  // 400 rather than 401: the caller IS authenticated, and a 401 makes the client sign them out.
  private void requireCurrentPassword(User user, String currentPassword) {
    if (currentPassword == null
        || !passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
      log.warn("Wrong current password: userId={}", user.getId());
      throw new ValidationException("Current password is incorrect");
    }
  }

  private void applyRegion(User user, UserPreferencesRequest request) {
    if (request.getRegionCountry() != null) {
      String code = request.getRegionCountry().toUpperCase(java.util.Locale.ROOT);
      if (!java.util.Locale.getISOCountries(java.util.Locale.IsoCountryCode.PART1_ALPHA2)
          .contains(code)) {
        throw new ValidationException("Unknown region country: " + request.getRegionCountry());
      }
      user.setRegionCountry(code);
    }
    if (request.getRegionClimate() != null) {
      try {
        user.setRegionClimate(ClimateZone.valueOf(request.getRegionClimate()));
      } catch (IllegalArgumentException e) {
        throw new ValidationException("Unknown region climate: " + request.getRegionClimate());
      }
    }
  }

  private UserPreferencesResponse toPreferencesResponse(User user) {
    return UserPreferencesResponse.builder()
        .language(user.getLanguage())
        .firstName(user.getFirstName())
        .lastName(user.getLastName())
        .email(user.getEmail())
        .pendingEmail(emailVerification.pendingEmail(user.getId()).orElse(null))
        .aiModelPreference(user.getAiModelPreference())
        .visionModelPreference(user.getVisionModelPreference())
        .reasoningModelPreference(user.getReasoningModelPreference())
        .visionModelAvailability(visionModelAvailability())
        .reasoningModelAvailability(reasoningModelAvailability())
        .visionModelVisibility(modelCatalog.visibility("VISION"))
        .reasoningModelVisibility(modelCatalog.visibility("REASONING"))
        .plantnetProject(user.getPlantnetProject())
        .plantnetLang(user.getPlantnetLang())
        .businessTier(user.isBusinessTier())
        .regionCountry(user.getRegionCountry())
        .regionClimate(user.getRegionClimate())
        .emailVerified(user.isEmailVerified())
        .build();
  }

  /**
   * The local (OLLAMA_*) vision options are never available: there is no local vision model. Every
   * other option here besides ANTHROPIC_CLAUDE has its required config (github.token,
   * app.plantnet.api-key) enforced at application startup, so it's always available once the app is
   * running — only Claude's API key is genuinely optional (see {@link AnthropicClient}).
   */
  private Map<String, Boolean> visionModelAvailability() {
    Map<String, Boolean> availability = new LinkedHashMap<>();
    for (VisionModelPreference option : VisionModelPreference.values()) {
      availability.put(
          option.name(),
          option == VisionModelPreference.DEEPSEEK_FLASH
              ? deepSeekDirect.isAvailable()
              : option == VisionModelPreference.ANTHROPIC_CLAUDE
                  ? anthropicClient.isAvailable()
                  : !option.name().startsWith("OLLAMA_"));
    }
    return availability;
  }

  private Map<String, Boolean> reasoningModelAvailability() {
    Map<String, Boolean> availability = new LinkedHashMap<>();
    for (ReasoningModelPreference option : ReasoningModelPreference.values()) {
      availability.put(
          option.name(),
          option == ReasoningModelPreference.DEEPSEEK_FLASH
              ? deepSeekDirect.isAvailable()
              : option == ReasoningModelPreference.ANTHROPIC_CLAUDE
                  ? anthropicClient.isAvailable()
                  : true);
    }
    return availability;
  }

  @Override
  @Transactional(readOnly = true)
  public UserDetails loadUserByUsername(String email) throws UsernameNotFoundException {
    return userRepository
        .findByEmail(email)
        .orElseThrow(() -> new UsernameNotFoundException("User not found: " + email));
  }

  private AuthResponse buildAuthResponse(User user, String token) {
    return AuthResponse.builder()
        .language(user.getLanguage())
        .token(token)
        .role(user.getRole().name())
        .expiresIn(jwtExpirationMs)
        .userId(user.getId())
        .email(user.getEmail())
        .firstName(user.getFirstName())
        .build();
  }
}
