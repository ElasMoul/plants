# Social account linking policy

Policy for attaching a social identity (Google, Facebook) to a PlantPal account. It is enforced
by the pure class `com.plantpal.user.social.SocialLinkingPolicy`, pinned by
`SocialLinkingPolicyTest`. The Google and Facebook login work must call that class for every
link and unlink decision and must not bypass it. This policy ships no endpoint and no storage.

1. **Identity key.** An identity is the immutable pair `(provider, subject)`: the Google `sub`
   or the Facebook app-scoped id. Email, name and avatar are never identifiers.
2. **Linking is explicit only.** It needs a valid authenticated session and a re-authentication
   of an existing credential within the last **5 minutes** (`REAUTH_WINDOW`; exactly 5 minutes
   is already stale). A social sign-in with no existing link never attaches to an account,
   whether or not the email matches (`REJECT_NOT_AUTHENTICATED` / `REJECT_REAUTH_REQUIRED`).
3. **Provider email is a claim, not proof.** A verified email is stored only as profile
   metadata. An unverified or missing email is ignored and never shown as verified. Neither
   ever selects an account (the policy input has no email field).
4. **Collision.** If `(provider, subject)` belongs to another account, linking is refused with a
   generic conflict (`REJECT_COLLISION`): no merge, no takeover, no disclosure of the other
   account. If it already belongs to the same account the call is an idempotent no-op
   (`ALREADY_LINKED_SAME_ACCOUNT`). An account holds at most one identity per provider
   (`REJECT_PROVIDER_ALREADY_LINKED`).
5. **Unlink.** Needs a session and a fresh re-authentication, and is refused if it would leave
   the account with no sign-in method (`REJECT_LAST_SIGN_IN_METHOD`). Afterwards the identity
   is free to link elsewhere. Recovery is through the password-reset email flow. Callers
   count the password and other linked identities as remaining methods; accounts with no
   password re-authenticate with a linked identity.
6. **Out of scope.** Social sign-up and account merging.

| Rule | Test |
| --- | --- |
| Email never selects an account | `noEmailInDecisionInputs`, `emailOnlyNeverLinks` |
| Session + fresh re-auth | `freshLinks`, `staleRefused`, `missingReauthRefused` |
| Email metadata handling | `unverifiedEmailIgnored` |
| Collision, idempotence, one per provider | `collision`, `idempotent`, `oneIdentityPerProvider` |
| Unlink | `unlinkNeedsAuth`, `unlinkLastMethod` |
