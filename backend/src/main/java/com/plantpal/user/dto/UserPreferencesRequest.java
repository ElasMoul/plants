package com.plantpal.user.dto;

import com.plantpal.user.entity.AiModelPreference;
import com.plantpal.user.entity.ReasoningModelPreference;
import com.plantpal.user.entity.VisionModelPreference;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class UserPreferencesRequest {

  @jakarta.validation.constraints.Pattern(regexp = "en|fr|ar")
  private String language;

  // Profile names (PLA-24). Nullable - omit to leave unchanged; when present they must be
  // non-blank and at most 100 characters (the registration limit).
  @jakarta.validation.constraints.Size(max = 100)
  @jakarta.validation.constraints.Pattern(regexp = "\\s*+\\S.*+", message = "must not be blank")
  private String firstName;

  @jakarta.validation.constraints.Size(max = 100)
  @jakarta.validation.constraints.Pattern(regexp = "\\s*+\\S.*+", message = "must not be blank")
  private String lastName;

  // Deprecated — superseded by visionModelPreference/reasoningModelPreference below. Nullable:
  // the current frontend never sends this field anymore (it only sends the two below), so a
  // @NotNull here made every save fail with a 400. When omitted, the user's existing stored
  // value is left untouched (same as the two fields below).
  private AiModelPreference aiModelPreference;

  // Nullable: old frontend callers don't send these yet (additive this phase) — when
  // omitted, the user's existing stored preference is left untouched.
  private VisionModelPreference visionModelPreference;
  private ReasoningModelPreference reasoningModelPreference;

  // PlantNet flora and common-name language (T8.4). Nullable — omit to leave existing value.
  private String plantnetProject;
  private String plantnetLang;

  // Self-declared business/professional tier (D027, PP-086). Nullable — omit to leave existing
  // value unchanged, same convention as every other field above.
  private Boolean businessTier;

  // Coarse region (PLA-107). Nullable — omit to leave unchanged. Validated server-side:
  // country against ISO 3166-1 alpha-2, climate against ClimateZone; anything else is a 400.
  private String regionCountry;
  private String regionClimate;
}
