package com.plantpal.user.social;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.plantpal.user.social.SocialLinkingPolicy.Decision;
import com.plantpal.user.social.SocialLinkingPolicy.EmailClaim;
import com.plantpal.user.social.SocialLinkingPolicy.LinkRequest;
import com.plantpal.user.social.SocialLinkingPolicy.Provider;
import com.plantpal.user.social.SocialLinkingPolicy.SocialIdentity;
import com.plantpal.user.social.SocialLinkingPolicy.UnlinkRequest;
import java.lang.reflect.RecordComponent;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@DisplayName("SocialLinkingPolicy - Unit Tests")
class SocialLinkingPolicyTest {

  private static final Instant NOW = Instant.parse("2026-12-11T10:00:00Z");
  private static final Long ME = 1L;
  private static final Long OTHER = 2L;
  private static final SocialIdentity GOOGLE = new SocialIdentity(Provider.GOOGLE, "sub-123");

  private static Instant ago(Duration d) {
    return NOW.minus(d);
  }

  private static LinkRequest link(Long session, Instant reauth, Long owner, boolean providerTaken) {
    return new LinkRequest(session, reauth, GOOGLE, owner, providerTaken);
  }

  @Test
  @DisplayName("identity and link request carry no email, so no email lookup path exists")
  void noEmailInDecisionInputs() {
    assertThat(
            Arrays.stream(SocialIdentity.class.getRecordComponents()).map(RecordComponent::getName))
        .containsExactly("provider", "subject");
    assertThat(Arrays.stream(LinkRequest.class.getRecordComponents()).map(RecordComponent::getName))
        .noneMatch(n -> n.toLowerCase().contains("email"));
  }

  @ParameterizedTest
  @CsvSource({"true,a@x.io", "false,a@x.io", "false,", "true,"})
  @DisplayName("an email claim alone never links: no session, no link")
  void emailOnlyNeverLinks(boolean verified, String email) {
    var claim = new EmailClaim(email, verified);
    // The email (even equal to an account email) is not an input; a sign-in with no session and
    // no existing link is refused whatever the claim says.
    assertThat(SocialLinkingPolicy.decideLink(link(null, null, null, false), NOW))
        .isEqualTo(Decision.REJECT_NOT_AUTHENTICATED);
    assertThat(claim.storableAsVerified()).isEqualTo(verified && email != null);
  }

  @Test
  @DisplayName("unverified or missing email is never shown as verified")
  void unverifiedEmailIgnored() {
    assertThat(new EmailClaim("a@x.io", false).storableAsVerified()).isFalse();
    assertThat(new EmailClaim(null, true).storableAsVerified()).isFalse();
    assertThat(new EmailClaim(" ", true).storableAsVerified()).isFalse();
    assertThat(new EmailClaim("a@x.io", true).storableAsVerified()).isTrue();
  }

  @Test
  @DisplayName("fresh re-authentication inside the window links")
  void freshLinks() {
    assertThat(
            SocialLinkingPolicy.decideLink(
                link(ME, ago(Duration.ofSeconds(299)), null, false), NOW))
        .isEqualTo(Decision.LINK);
    assertThat(SocialLinkingPolicy.decideLink(link(ME, NOW, null, false), NOW))
        .isEqualTo(Decision.LINK);
  }

  @ParameterizedTest
  @ValueSource(longs = {300, 301, 3600})
  @DisplayName("boundary and stale re-authentication is refused")
  void staleRefused(long seconds) {
    assertThat(
            SocialLinkingPolicy.decideLink(
                link(ME, ago(Duration.ofSeconds(seconds)), null, false), NOW))
        .isEqualTo(Decision.REJECT_REAUTH_REQUIRED);
  }

  @Test
  @DisplayName("never re-authenticated or future timestamp is refused")
  void missingReauthRefused() {
    assertThat(SocialLinkingPolicy.decideLink(link(ME, null, null, false), NOW))
        .isEqualTo(Decision.REJECT_REAUTH_REQUIRED);
    assertThat(SocialLinkingPolicy.decideLink(link(ME, NOW.plusSeconds(60), null, false), NOW))
        .isEqualTo(Decision.REJECT_REAUTH_REQUIRED);
  }

  @Test
  @DisplayName("identity owned by another account is a collision, no merge")
  void collision() {
    assertThat(SocialLinkingPolicy.decideLink(link(ME, NOW, OTHER, false), NOW))
        .isEqualTo(Decision.REJECT_COLLISION);
    assertThat(SocialLinkingPolicy.decideLink(link(ME, NOW, OTHER, true), NOW))
        .isEqualTo(Decision.REJECT_COLLISION);
  }

  @Test
  @DisplayName("repeat link to the same account is an idempotent no-op")
  void idempotent() {
    assertThat(SocialLinkingPolicy.decideLink(link(ME, NOW, ME, false), NOW))
        .isEqualTo(Decision.ALREADY_LINKED_SAME_ACCOUNT);
  }

  @Test
  @DisplayName("a second identity for the same provider is refused")
  void oneIdentityPerProvider() {
    assertThat(SocialLinkingPolicy.decideLink(link(ME, NOW, null, true), NOW))
        .isEqualTo(Decision.REJECT_PROVIDER_ALREADY_LINKED);
  }

  @Test
  @DisplayName("unlink needs a session and fresh re-authentication")
  void unlinkNeedsAuth() {
    assertThat(SocialLinkingPolicy.decideUnlink(new UnlinkRequest(null, NOW, true), NOW))
        .isEqualTo(Decision.REJECT_NOT_AUTHENTICATED);
    assertThat(SocialLinkingPolicy.decideUnlink(new UnlinkRequest(ME, null, true), NOW))
        .isEqualTo(Decision.REJECT_REAUTH_REQUIRED);
    assertThat(
            SocialLinkingPolicy.decideUnlink(
                new UnlinkRequest(ME, ago(Duration.ofMinutes(5)), true), NOW))
        .isEqualTo(Decision.REJECT_REAUTH_REQUIRED);
  }

  @Test
  @DisplayName("unlinking the last sign-in method is refused; allowed when another remains")
  void unlinkLastMethod() {
    assertThat(SocialLinkingPolicy.decideUnlink(new UnlinkRequest(ME, NOW, false), NOW))
        .isEqualTo(Decision.REJECT_LAST_SIGN_IN_METHOD);
    assertThat(SocialLinkingPolicy.decideUnlink(new UnlinkRequest(ME, NOW, true), NOW))
        .isEqualTo(Decision.ALLOW_UNLINK);
  }

  @Test
  @DisplayName("identity requires provider and subject")
  void identityValidation() {
    assertThatThrownBy(() -> new SocialIdentity(Provider.GOOGLE, " "))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new SocialIdentity(null, "x"))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
