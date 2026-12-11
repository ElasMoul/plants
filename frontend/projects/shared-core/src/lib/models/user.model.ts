export type AiModelPreference = 'DEEPSEEK' | 'DEEPSEEK_FLASH' | 'PLANTNET' | 'OLLAMA_LLAVA' | 'GITHUB_GPT4O';

// Split out from AiModelPreference (T7.1/T7.2) — vision (identification + annotation) and
// reasoning (care plans, cure advice, disease description, species enrichment) are now
// independent choices. PLANTNET restored as a vision choice — PlantNetClient was never actually
// removed backend-side, only dropped from this picker (see ARCHITECT.md).
// T8.0: expanded to 5 options each + Claude (ANTHROPIC_CLAUDE serves both menus — Claude is
// multimodal). OLLAMA_LLAVA and OLLAMA_GEMMA3 are kept only so older stored preference rows still
// type-check; no picker offers them. The local reasoning choice is OLLAMA_QWEN4; there is no local
// vision model.
export type VisionModelPreference =
  | 'GITHUB_GPT4O'
  | 'GITHUB_GPT41'
  | 'OLLAMA_GEMMA3'
  | 'PLANTNET'
  | 'DEEPSEEK_FLASH'
  | 'ANTHROPIC_CLAUDE'
  | 'OLLAMA_LLAVA';
export type ReasoningModelPreference =
  | 'DEEPSEEK_R1'
  | 'GITHUB_O4_MINI'
  | 'GITHUB_GPT41_MINI'
  | 'OLLAMA_QWEN4'
  | 'OLLAMA_GEMMA3'
  | 'DEEPSEEK_FLASH'
  | 'ANTHROPIC_CLAUDE'
  | 'OLLAMA_LLAVA';

export type ClimateZone = 'TROPICAL' | 'ARID' | 'TEMPERATE' | 'CONTINENTAL' | 'POLAR';

export interface UserPreferences {
  language?: 'en' | 'fr' | 'ar';
  // Profile (PLA-24). pendingEmail is an unconfirmed email change; `email` stays the login
  // address until the link sent to pendingEmail is used.
  firstName?: string;
  lastName?: string;
  email?: string;
  pendingEmail?: string | null;
  visionModelVisibility?: Partial<Record<VisionModelPreference, boolean>>;
  reasoningModelVisibility?: Partial<Record<ReasoningModelPreference, boolean>>;
  // Deprecated by the vision/reasoning split below — backend keeps the column for now (T7.1),
  // not read by any UI built after this point.
  aiModelPreference: AiModelPreference;
  visionModelPreference: VisionModelPreference;
  reasoningModelPreference: ReasoningModelPreference;
  // Keyed by enum name -> whether that option is actually usable right now (e.g. Claude needs an
  // API key configured server-side). Optional so cached pre-T8.0 sessionStorage entries don't
  // break — ModelSelectorComponent treats a missing entry as available.
  visionModelAvailability?: Partial<Record<VisionModelPreference, boolean>>;
  reasoningModelAvailability?: Partial<Record<ReasoningModelPreference, boolean>>;
  // PlantNet flora (project code e.g. "k-world-flora") and common-name language (T8.4).
  plantnetProject?: string;
  plantnetLang?: string;
  // Self-declared business/professional tier (D027, PP-086). No client-side enforcement — the
  // 10+ plants upgrade prompt on the Home dashboard is purely presentational.
  businessTier?: boolean;
  // Coarse region (PLA-107): ISO 3166-1 alpha-2 country + climate zone. Never a precise location.
  regionCountry?: string | null;
  regionClimate?: ClimateZone | null;
  // Whether the account's email address is verified (PLA-26). Read-only; optional so cached
  // pre-PLA-26 sessionStorage entries still parse (treated as unknown, not as verified).
  emailVerified?: boolean;
}

export interface User {
  id: number;
  email: string;
  firstName: string;
  lastName: string;
  status: 'ACTIVE' | 'INACTIVE';
}

export interface AuthTokenPayload {
  sub: string;
  userId: number;
  email: string;
  exp: number;
  iat: number;
}
