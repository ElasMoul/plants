#!/usr/bin/env node
// Single entry point for the backend and frontend unit + integration tests (PLA-143).
//
//   node scripts/run-tests.mjs
//
// Step 1 runs the Backend CI command in backend/, step 2 runs `npm ci` and
// `npm test` in frontend/. Both steps always run; the script exits 0 only when
// both passed. Every command line below is a fixed constant: nothing from argv
// or the environment is ever put into a command. The script reads no .env or
// other config and neither builds nor fetches the contracts bindings (they must
// already be in the local Maven repository). E2E, production builds, lint,
// Sonar and secret scans stay in CI.

import { spawn } from 'node:child_process';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const IS_WINDOWS = process.platform === 'win32';

const STEPS = [
  {
    name: 'Backend',
    cwd: path.join(ROOT, 'backend'),
    env: process.env,
    commands: [
      {
        command: 'mvn',
        args: ['clean', 'verify', '--batch-mode', '--no-transfer-progress', '-Ddependency.check.skip=true'],
      },
    ],
  },
  {
    name: 'Frontend',
    cwd: path.join(ROOT, 'frontend'),
    // CI mode for the child processes only; the parent environment is not touched.
    env: { ...process.env, CI: 'true' },
    commands: [
      { command: 'npm', args: ['ci', '--prefer-offline', '--no-audit', '--no-fund'] },
      { command: 'npm', args: ['test'] },
    ],
  },
];

/**
 * Runs one fixed command with inherited stdio and resolves to its exit code.
 * Never rejects: a spawn error (for example ENOENT) or a signal-terminated
 * child resolves to a non-zero code.
 *
 * On Windows mvn and npm are .cmd launchers, which need a shell; the shell gets
 * one command string built only from the constants above. Elsewhere the bare
 * executable is spawned with an args array and no shell.
 */
function run(command, args, cwd, env) {
  return new Promise((resolve) => {
    let settled = false;
    const finish = (code) => {
      if (!settled) {
        settled = true;
        resolve(code);
      }
    };

    let child;
    try {
      child = IS_WINDOWS
        ? spawn([command, ...args].join(' '), { cwd, env, stdio: 'inherit', shell: true })
        : spawn(command, args, { cwd, env, stdio: 'inherit' });
    } catch (err) {
      console.error(`Could not start "${command}": ${err.message}`);
      finish(1);
      return;
    }

    child.on('error', (err) => {
      console.error(`Could not start "${command}": ${err.message}`);
      finish(1);
    });
    child.on('close', (code, signal) => {
      if (code === null) {
        console.error(`"${command}" was terminated by signal ${signal}`);
        finish(1);
      } else {
        finish(code);
      }
    });
  });
}

/** Runs a step's commands in order and stops at the first failure. */
async function runStep(step) {
  for (const { command, args } of step.commands) {
    console.log(`> ${[command, ...args].join(' ')}  (in ${path.relative(ROOT, step.cwd)}/)`);
    const code = await run(command, args, step.cwd, step.env);
    if (code !== 0) {
      return code;
    }
  }
  return 0;
}

function formatDuration(ms) {
  const totalSeconds = Math.round(ms / 1000);
  const minutes = String(Math.floor(totalSeconds / 60)).padStart(2, '0');
  const seconds = String(totalSeconds % 60).padStart(2, '0');
  return `${minutes}:${seconds}`;
}

async function main() {
  const results = [];
  for (const [index, step] of STEPS.entries()) {
    console.log(`\n=== Step ${index + 1}/${STEPS.length}: ${step.name} ===`);
    const started = Date.now();
    const code = await runStep(step);
    console.log(`${step.name}: exit ${code} in ${formatDuration(Date.now() - started)}`);
    results.push({ name: step.name, passed: code === 0 });
  }

  const allPassed = results.every((r) => r.passed);
  const line = results.map((r) => `${r.name}: ${r.passed ? 'PASS' : 'FAIL'}`).join(' | ');
  console.log(`\n${line} -> ${allPassed ? 'PASSED' : 'FAILED'}`);
  process.exitCode = allPassed ? 0 : 1;
}

main().catch((err) => {
  console.error(`Unexpected error: ${err?.message ?? err}`);
  process.exitCode = 1;
});
