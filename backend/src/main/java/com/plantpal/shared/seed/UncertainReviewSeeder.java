package com.plantpal.shared.seed;

import com.plantpal.identification.entity.Identification;
import com.plantpal.identification.entity.IdentificationStageStatus;
import com.plantpal.identification.entity.IdentificationStatus;
import com.plantpal.identification.repository.IdentificationRepository;
import com.plantpal.user.entity.User;
import com.plantpal.user.entity.UserRole;
import com.plantpal.user.entity.UserStatus;
import com.plantpal.user.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Dev/review-only test data for the uncertain identification result (PLA-103): one account with a
 * low-confidence scan (four PlantNet candidates, top score 0.42) and a confident scan (top 0.93).
 * Idempotent; never active outside the {@code dev} profile.
 */
@Component
@Profile("dev")
public class UncertainReviewSeeder implements ApplicationRunner {

  static final String EMAIL = "pla103-uncertain@plantpal.test";
  static final String PASSWORD = "pla103-password-1";

  private static final Logger log = LoggerFactory.getLogger(UncertainReviewSeeder.class);
  private static final String UNCERTAIN_CANDIDATES =
      "[{\"score\":0.42,\"scientificName\":\"Ficus lyrata\",\"commonNames\":[\"Fiddle-leaf fig\"]},"
          + "{\"score\":0.31,\"scientificName\":\"Ficus elastica\",\"commonNames\":[\"Rubber plant\"]},"
          + "{\"score\":0.15,\"scientificName\":\"Ficus benjamina\",\"commonNames\":[\"Weeping fig\"]},"
          + "{\"score\":0.07,\"scientificName\":\"Ficus pumila\",\"commonNames\":[\"Creeping fig\"]}]";
  private static final String CONFIDENT_CANDIDATES =
      "[{\"score\":0.93,\"scientificName\":\"Monstera deliciosa\","
          + "\"commonNames\":[\"Swiss cheese plant\"]},"
          + "{\"score\":0.03,\"scientificName\":\"Monstera adansonii\"}]";

  private final UserRepository users;
  private final IdentificationRepository identifications;
  private final PasswordEncoder passwordEncoder;

  public UncertainReviewSeeder(
      UserRepository users,
      IdentificationRepository identifications,
      PasswordEncoder passwordEncoder) {
    this.users = users;
    this.identifications = identifications;
    this.passwordEncoder = passwordEncoder;
  }

  @Override
  @Transactional
  public void run(ApplicationArguments args) {
    if (users.findByEmail(EMAIL).isPresent()) return;
    User user =
        users.save(
            User.builder()
                .firstName("PLA-103")
                .lastName("Reviewer")
                .email(EMAIL)
                .passwordHash(passwordEncoder.encode(PASSWORD))
                .status(UserStatus.ACTIVE)
                .role(UserRole.USER)
                .build());
    seedScan(user.getId(), "Ficus lyrata", "Fiddle-leaf fig", 0.42, UNCERTAIN_CANDIDATES);
    seedScan(user.getId(), "Monstera deliciosa", "Swiss cheese plant", 0.93, CONFIDENT_CANDIDATES);
    log.info("Seeded PLA-103 uncertain-result review account {}", EMAIL);
  }

  private void seedScan(
      Long userId, String scientific, String common, double confidence, String candidates) {
    identifications.save(
        Identification.builder()
            .userId(userId)
            .photoUrl("/photos/seed.jpg")
            .status(IdentificationStatus.COMPLETED)
            .identificationStatus(IdentificationStageStatus.COMPLETED)
            .annotationStatus(IdentificationStageStatus.SKIPPED)
            .candidateStatus(IdentificationStageStatus.SKIPPED)
            .scientificName(scientific)
            .commonName(common)
            .confidence(confidence)
            .plantnetCandidates(candidates)
            .plantnetBestMatch(scientific)
            .build());
  }
}
