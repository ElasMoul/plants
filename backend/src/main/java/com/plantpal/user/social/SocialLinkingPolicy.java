package com.plantpal.user.social;

import java.time.Duration;
import java.time.Instant;

/**
 * Pure decision rules for attaching and detaching a social identity. No I/O, no Spring wiring.
 * Every social login flow must call this class and act on its decision (see
 * docs/social-account-linking.md).
 */
public final class SocialLinkingPolicy {

  /** A re-authentication older than this (or exactly this old) no longer counts as fresh. */
  public static final Duration REAUTH_WINDOW = Duration.ofMinutes(5);

  /** Social providers; the pair (provider, subject) is the only identity key. */
  public enum Provider {
    GOOGLE,
    FACEBOOK
  }

  /** Immutable provider identity. There is deliberately no email field and no email lookup. */
  public record SocialIdentity(Provider provider, String subject) {
    public SocialIdentity {
      if (provider == null || subject == null || subject.isBlank()) {
        throw new IllegalArgumentException("provider and subject are required");
      }
    }
  }

  /**
   * Provider email claim: profile metadata only, never used to select or match an account. Kept out
   * of {@link SocialIdentity} so it cannot take part in the decision.
   */
  public record EmailClaim(String email, boolean verified) {
    /** Whether the claim may be stored (as metadata) and shown as verified. */
    public boolean storableAsVerified() {
      return verified && email != null && !email.isBlank();
    }
  }

  /**
   * Link request. {@code existingOwnerId} is the account already holding the identity (null if
   * free); {@code providerAlreadyLinkedWithOtherSubject} is true when the acting account already
   * holds a different identity of the same provider. {@code lastReauthenticatedAt} is null when the
   * session never re-authenticated.
   */
  public record LinkRequest(
      Long sessionAccountId,
      Instant lastReauthenticatedAt,
      SocialIdentity identity,
      Long existingOwnerId,
      boolean providerAlreadyLinkedWithOtherSubject) {}

  /** Unlink request; {@code otherSignInMethodsRemaining} counts password and other identities. */
  public record UnlinkRequest(
      Long sessionAccountId, Instant lastReauthenticatedAt, boolean otherSignInMethodsRemaining) {}

  /** Outcomes. */
  public enum Decision {
    LINK,
    ALREADY_LINKED_SAME_ACCOUNT,
    REJECT_NOT_AUTHENTICATED,
    REJECT_REAUTH_REQUIRED,
    REJECT_COLLISION,
    REJECT_PROVIDER_ALREADY_LINKED,
    ALLOW_UNLINK,
    REJECT_LAST_SIGN_IN_METHOD
  }

  private SocialLinkingPolicy() {}

  public static Decision decideLink(LinkRequest request, Instant now) {
    if (request.sessionAccountId() == null) {
      return Decision.REJECT_NOT_AUTHENTICATED;
    }
    if (!isFresh(request.lastReauthenticatedAt(), now)) {
      return Decision.REJECT_REAUTH_REQUIRED;
    }
    if (request.existingOwnerId() != null) {
      return request.existingOwnerId().equals(request.sessionAccountId())
          ? Decision.ALREADY_LINKED_SAME_ACCOUNT
          : Decision.REJECT_COLLISION;
    }
    if (request.providerAlreadyLinkedWithOtherSubject()) {
      return Decision.REJECT_PROVIDER_ALREADY_LINKED;
    }
    return Decision.LINK;
  }

  public static Decision decideUnlink(UnlinkRequest request, Instant now) {
    if (request.sessionAccountId() == null) {
      return Decision.REJECT_NOT_AUTHENTICATED;
    }
    if (!isFresh(request.lastReauthenticatedAt(), now)) {
      return Decision.REJECT_REAUTH_REQUIRED;
    }
    return request.otherSignInMethodsRemaining()
        ? Decision.ALLOW_UNLINK
        : Decision.REJECT_LAST_SIGN_IN_METHOD;
  }

  private static boolean isFresh(Instant reauthAt, Instant now) {
    if (reauthAt == null || reauthAt.isAfter(now)) {
      return false;
    }
    return Duration.between(reauthAt, now).compareTo(REAUTH_WINDOW) < 0;
  }
}
