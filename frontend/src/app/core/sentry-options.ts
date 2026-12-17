import * as Sentry from '@sentry/angular';

/** The slice of the environment files that configures Sentry. */
export interface SentryEnvironment {
  production: boolean;
  sentryDsn: string;
  /** Full commit SHA the bundle was built from; stamped by deploy.yml, empty otherwise. */
  sentryRelease: string;
}

/**
 * Options for `Sentry.init`. Sentry stays off while no DSN is set. The release is the build's
 * commit SHA, or `undefined` when nothing was stamped (never a made-up value), and default PII
 * is never sent.
 */
export function buildSentryOptions(env: SentryEnvironment): Sentry.BrowserOptions {
  return {
    dsn: env.sentryDsn,
    release: env.sentryRelease || undefined,
    environment: env.production ? 'production' : 'development',
    integrations: [Sentry.browserTracingIntegration()],
    tracesSampleRate: 0.1,
    sendDefaultPii: false,
    enabled: !!env.sentryDsn,
  };
}
