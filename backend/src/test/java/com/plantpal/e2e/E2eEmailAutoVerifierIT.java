package com.plantpal.e2e;

import static org.assertj.core.api.Assertions.assertThatCode;

import com.plantpal.AbstractIntegrationTest;
import com.plantpal.user.dto.RegisterRequest;
import com.plantpal.user.repository.UserRepository;
import com.plantpal.user.service.EmailVerificationService;
import com.plantpal.user.service.UserService;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.ActiveProfiles;

@ActiveProfiles({"test", "e2e"})
@DisplayName("e2e profile - new accounts are verified")
class E2eEmailAutoVerifierIT extends AbstractIntegrationTest {

  @Autowired private UserService userService;
  @Autowired private UserRepository users;
  @Autowired private EmailVerificationService verification;

  @Test
  @DisplayName("a freshly registered account passes the verified-email gate")
  void registeredAccountIsVerified() {
    String email = "e2e-" + UUID.randomUUID() + "@plantpal.test";
    RegisterRequest request = new RegisterRequest();
    request.setEmail(email);
    request.setPassword("e2e-Passw0rd!");
    request.setFirstName("Smoke");
    request.setLastName("Tester");

    userService.register(request);

    Long id = users.findByEmail(email).orElseThrow().getId();
    assertThatCode(() -> verification.requireVerified(id)).doesNotThrowAnyException();
  }
}
