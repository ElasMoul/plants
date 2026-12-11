package com.plantpal.e2e;

import com.plantpal.user.entity.User;
import com.plantpal.user.repository.UserRepository;
import java.time.Clock;
import org.aspectj.lang.annotation.AfterReturning;
import org.aspectj.lang.annotation.Aspect;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Treats every newly registered account as verified under the {@code e2e} profile. No mail leaves
 * that profile, so the smoke test's fresh account could never open its verification link and would
 * be refused the scan and chat steps. {@link E2eProfileGuard} keeps the profile off deployments.
 */
@Aspect
@Component
@Profile("e2e")
public class E2eEmailAutoVerifier {

  private final UserRepository users;
  private final Clock clock;

  public E2eEmailAutoVerifier(UserRepository users, Clock clock) {
    this.users = users;
    this.clock = clock;
  }

  @AfterReturning(
      "execution(* com.plantpal.user.service.EmailVerificationService.sendVerification(..))"
          + " && args(user)")
  public void markVerified(User user) {
    users.markEmailVerified(user.getId(), clock.instant());
  }
}
