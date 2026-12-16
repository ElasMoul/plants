import { buildSentryOptions, SentryEnvironment } from './sentry-options';

const SHA = '0123456789abcdef0123456789abcdef01234567';

function env(overrides: Partial<SentryEnvironment> = {}): SentryEnvironment {
  return { production: true, sentryDsn: '', sentryRelease: '', ...overrides };
}

describe('buildSentryOptions', () => {
  it('leaves the release undefined when nothing was stamped', () => {
    expect(buildSentryOptions(env({ sentryRelease: '' })).release).toBeUndefined();
  });

  it('uses the stamped commit SHA as the release', () => {
    expect(buildSentryOptions(env({ sentryRelease: SHA })).release).toBe(SHA);
  });

  it('never sends default PII, stamped or not', () => {
    expect(buildSentryOptions(env({ sentryRelease: '' })).sendDefaultPii).toBe(false);
    expect(buildSentryOptions(env({ sentryRelease: SHA })).sendDefaultPii).toBe(false);
  });

  it('stays disabled without a DSN and enabled with one', () => {
    expect(buildSentryOptions(env()).enabled).toBe(false);
    expect(buildSentryOptions(env({ sentryDsn: 'https://key@example.invalid/1' })).enabled).toBe(true);
  });

  it('reports the environment from the build flavour', () => {
    expect(buildSentryOptions(env({ production: true })).environment).toBe('production');
    expect(buildSentryOptions(env({ production: false })).environment).toBe('development');
  });
});
