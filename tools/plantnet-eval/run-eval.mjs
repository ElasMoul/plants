#!/usr/bin/env node
// PLA-19: run an owner-supplied photo set through PlantNet's /v2/identify/all and
// /v2/diseases/identify (the two endpoints the backend calls) and record the raw outcomes.
//
//   PLANTNET_API_KEY=... node tools/plantnet-eval/run-eval.mjs \
//       --photos <dir> [--manifest <file>] [--out <dir>] [--lang en] [--nb-results 6] \
//       [--delay-ms 1000] --confirm-upload [--allow-gps]
//
// No dependencies (Node 18+: built-in fetch, FormData, Blob). Every input is validated BEFORE the
// first network call. The API key is read from the environment only; it is never printed, never
// written to the output files, and is redacted from any error text.
// See tools/plantnet-eval/README.md for the manifest format.

import { readFile, writeFile, mkdir, access } from 'node:fs/promises';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const DEFAULT_BASE_URL = 'https://my-api.plantnet.org';
let BASE_URL = DEFAULT_BASE_URL;
const CATEGORIES = ['healthy', 'unhealthy', 'non-plant'];
const ORGANS = ['leaf', 'flower', 'fruit', 'bark', 'auto'];
const MIME = { '.jpg': 'image/jpeg', '.jpeg': 'image/jpeg', '.png': 'image/png' };
const MAX_BYTES = 50 * 1024 * 1024;

class UsageError extends Error {}

function parseArgs(argv) {
  const opts = {
    photos: null,
    manifest: null,
    out: path.join(path.dirname(fileURLToPath(import.meta.url)), 'out'),
    lang: 'en',
    nbResults: 6,
    delayMs: 1000,
    baseUrl: DEFAULT_BASE_URL,
    confirmUpload: false,
    allowGps: false,
  };
  const valueFlags = {
    '--photos': 'photos',
    '--manifest': 'manifest',
    '--out': 'out',
    '--lang': 'lang',
    '--nb-results': 'nbResults',
    '--delay-ms': 'delayMs',
    '--base-url': 'baseUrl',
  };
  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === '--confirm-upload') opts.confirmUpload = true;
    else if (arg === '--allow-gps') opts.allowGps = true;
    else if (arg in valueFlags) {
      const value = argv[++i];
      if (value === undefined || value.startsWith('--')) throw new UsageError(`${arg} needs a value`);
      opts[valueFlags[arg]] = value;
    } else throw new UsageError(`unknown argument: ${arg}`);
  }
  opts.nbResults = Number(opts.nbResults);
  opts.delayMs = Number(opts.delayMs);
  if (!Number.isInteger(opts.nbResults) || opts.nbResults < 1) throw new UsageError('--nb-results must be an integer >= 1');
  if (!Number.isFinite(opts.delayMs) || opts.delayMs < 0) throw new UsageError('--delay-ms must be >= 0');
  // Only loopback may replace the PlantNet host (local mock for testing); the key never goes elsewhere.
  if (opts.baseUrl !== DEFAULT_BASE_URL && !/^http:\/\/(127\.0\.0\.1|localhost)(:\d+)?$/.test(opts.baseUrl)) {
    throw new UsageError('--base-url may only be a loopback http URL');
  }
  BASE_URL = opts.baseUrl;
  if (!/^[a-z]{2}(-[A-Za-z]{2,4})?$/.test(opts.lang)) throw new UsageError('--lang must be a language code such as en or fr');
  return opts;
}

async function exists(p) {
  try {
    await access(p);
    return true;
  } catch {
    return false;
  }
}

/** True when a JPEG carries an EXIF GPS IFD (tag 0x8825 in IFD0). PNG carries none we look for. */
function jpegHasGps(buf) {
  if (buf.length < 4 || buf[0] !== 0xff || buf[1] !== 0xd8) return false;
  let pos = 2;
  while (pos + 4 < buf.length && buf[pos] === 0xff) {
    const marker = buf[pos + 1];
    if (marker === 0xda || marker === 0xd9) break;
    const len = buf.readUInt16BE(pos + 2);
    if (marker === 0xe1 && buf.toString('latin1', pos + 4, pos + 10) === 'Exif\0\0') {
      const tiff = pos + 10;
      const little = buf.toString('latin1', tiff, tiff + 2) === 'II';
      const u16 = (o) => (little ? buf.readUInt16LE(o) : buf.readUInt16BE(o));
      const u32 = (o) => (little ? buf.readUInt32LE(o) : buf.readUInt32BE(o));
      const ifd = tiff + u32(tiff + 4);
      if (ifd + 2 > buf.length) return false;
      const count = u16(ifd);
      for (let i = 0; i < count; i++) {
        const entry = ifd + 2 + i * 12;
        if (entry + 12 > buf.length) return false;
        if (u16(entry) === 0x8825) return true;
      }
      return false;
    }
    pos += 2 + len;
  }
  return false;
}

/** Validate key, directory, manifest and every referenced file. No network. */
async function loadInputs(opts, env) {
  const key = env.PLANTNET_API_KEY;
  if (!key || !key.trim()) throw new UsageError('PLANTNET_API_KEY is not set in the environment');
  if (!opts.photos) throw new UsageError('--photos <directory> is required');
  if (!(await exists(opts.photos))) throw new UsageError(`photo directory not found: ${opts.photos}`);
  const manifestPath = opts.manifest ?? path.join(opts.photos, 'manifest.json');
  if (!(await exists(manifestPath))) throw new UsageError(`manifest not found: ${manifestPath}`);
  if (!opts.confirmUpload) {
    throw new UsageError(
      'refusing to upload: the photos are sent to PlantNet (third party, uses the project key and quota). ' +
        'Re-run with --confirm-upload once the owner has approved that.',
    );
  }

  let manifest;
  try {
    manifest = JSON.parse(await readFile(manifestPath, 'utf8'));
  } catch (e) {
    throw new UsageError(`manifest is not valid JSON: ${e.message}`);
  }
  if (!manifest || !Array.isArray(manifest.photos) || manifest.photos.length === 0) {
    throw new UsageError('manifest must be {"photos": [ ... ]} with at least one entry');
  }

  const seen = new Set();
  const entries = [];
  let total = 0;
  for (const [i, p] of manifest.photos.entries()) {
    const where = `manifest.photos[${i}]`;
    if (!p || typeof p.file !== 'string' || !p.file) throw new UsageError(`${where}.file is required`);
    if (!CATEGORIES.includes(p.category)) throw new UsageError(`${where}.category must be one of ${CATEGORIES.join(', ')}`);
    const organ = p.organ ?? 'auto';
    if (!ORGANS.includes(organ)) throw new UsageError(`${where}.organ must be one of ${ORGANS.join(', ')}`);
    const id = p.id ?? `p${String(i + 1).padStart(2, '0')}`;
    if (seen.has(id)) throw new UsageError(`${where}.id duplicated: ${id}`);
    seen.add(id);
    const resolved = path.resolve(opts.photos, p.file);
    if (path.relative(path.resolve(opts.photos), resolved).startsWith('..')) {
      throw new UsageError(`${where}.file must stay inside the photo directory`);
    }
    const mime = MIME[path.extname(p.file).toLowerCase()];
    if (!mime) throw new UsageError(`${where}.file must be .jpg, .jpeg or .png (PlantNet accepts only those)`);
    if (!(await exists(resolved))) throw new UsageError(`${where}: photo file not found: ${p.file}`);
    const bytes = await readFile(resolved);
    if (bytes.length > MAX_BYTES) throw new UsageError(`${where}: file larger than 50 MB`);
    if (!opts.allowGps && jpegHasGps(bytes)) {
      throw new UsageError(`${where}: ${p.file} carries EXIF GPS data. Strip it, or pass --allow-gps if the owner accepts the upload`);
    }
    total += bytes.length;
    entries.push({
      id,
      category: p.category,
      organ,
      expected: typeof p.expected === 'string' ? p.expected : null,
      mime,
      bytes,
    });
  }
  return { key: key.trim(), entries, manifestPath, totalBytes: total };
}

function redact(text, key) {
  return String(text).split(key).join('[redacted]').replace(/api-key=[^&\s"']+/gi, 'api-key=[redacted]');
}

async function call(url, init, key) {
  try {
    const res = await fetch(url, init);
    const text = await res.text();
    let json = null;
    try {
      json = JSON.parse(text);
    } catch {
      /* non-JSON body */
    }
    return { status: res.status, json, retryAfter: res.headers.get('retry-after'), error: null };
  } catch (e) {
    return { status: null, json: null, retryAfter: null, error: redact(e.cause?.code ?? e.message, key) };
  }
}

function outcomeOf(r, results) {
  if (r.status === null) return 'network-error';
  if (r.status === 429) return 'rate-limited';
  if (r.status === 404) return 'no-match-404';
  if (r.status >= 200 && r.status < 300) return results.length === 0 ? 'empty' : 'ok';
  return 'http-error';
}

function summarize(r, topN) {
  const results = Array.isArray(r.json?.results) ? r.json.results : [];
  return {
    status: r.status,
    outcome: outcomeOf(r, results),
    error: r.error,
    retryAfter: r.retryAfter,
    remaining: r.json?.remainingIdentificationRequests ?? null,
    top: results.slice(0, topN).map((x) => ({
      name: x.species?.scientificNameWithoutAuthor ?? x.name ?? null,
      commonNames: x.species?.commonNames?.slice(0, 2) ?? undefined,
      description: typeof x.description === 'string' ? x.description.slice(0, 160) : undefined,
      score: typeof x.score === 'number' ? Math.round(x.score * 1000) / 1000 : null,
    })),
  };
}

function form(entry) {
  const f = new FormData();
  f.append('images', new Blob([entry.bytes], { type: entry.mime }), entry.mime === 'image/png' ? 'image.png' : 'image.jpg');
  f.append('organs', entry.organ);
  return f;
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function evaluate(inputs, opts) {
  const { key, entries } = inputs;
  const q = (extra) => new URLSearchParams({ 'api-key': key, lang: opts.lang, 'nb-results': String(opts.nbResults), ...extra });

  const quota = await call(`${BASE_URL}/v2/quota/daily?${new URLSearchParams({ 'api-key': key })}`, {}, key);
  const quotaBefore = { status: quota.status, error: quota.error, body: quota.json };
  console.log(`quota check: HTTP ${quota.status ?? quota.error}`);

  const rows = [];
  let halted = null;
  for (const entry of entries) {
    const row = { id: entry.id, category: entry.category, organ: entry.organ, expected: entry.expected };
    if (halted) {
      row.identify = { outcome: 'not-run', reason: halted };
      row.disease = { outcome: 'not-run', reason: halted };
      rows.push(row);
      continue;
    }
    // Same parameters as PlantNetClient (type=kt, no-reject=false) and PlantNetDiseaseClient.
    const idUrl = `${BASE_URL}/v2/identify/all?${q({ type: 'kt', 'include-related-images': 'false', 'no-reject': 'false' })}`;
    const dzUrl = `${BASE_URL}/v2/diseases/identify?${q({ 'include-related-images': 'false' })}`;
    row.identify = summarize(await call(idUrl, { method: 'POST', body: form(entry) }, key), 3);
    await sleep(opts.delayMs);
    row.disease = summarize(await call(dzUrl, { method: 'POST', body: form(entry) }, key), 5);
    rows.push(row);
    console.log(`${entry.id} [${entry.category}] identify=${row.identify.outcome} disease=${row.disease.outcome}`);
    if (row.identify.outcome === 'rate-limited' || row.disease.outcome === 'rate-limited') {
      halted = 'halted after HTTP 429 (quota) - run is incomplete';
    }
    await sleep(opts.delayMs);
  }

  const last = [...rows].reverse().map((r) => r.disease.remaining ?? r.identify.remaining).find((v) => v != null) ?? null;
  return { quotaBefore, rows, remainingAfter: last, incomplete: halted !== null };
}

const cell = (s) => String(s ?? '-').replace(/\|/g, '/').replace(/\s+/g, ' ');

function describe(side) {
  if (side.outcome === 'not-run') return 'not run';
  const head = `${side.status ?? 'ERR'} ${side.outcome}`;
  const top = side.top.slice(0, 2).map((t) => `${t.name} (${t.score})`).join('; ');
  return top ? `${head}: ${top}` : head;
}

function toMarkdown(run, opts, meta) {
  const lines = [];
  lines.push(`Generated by tools/plantnet-eval/run-eval.mjs at ${meta.generatedAt}. lang=${opts.lang}, nb-results=${opts.nbResults}, single run.`);
  lines.push('');
  lines.push('| id | category | organ | expected | identify/all | diseases/identify |');
  lines.push('|---|---|---|---|---|---|');
  for (const r of run.rows) {
    lines.push(`| ${cell(r.id)} | ${r.category} | ${r.organ} | ${cell(r.expected)} | ${cell(describe(r.identify))} | ${cell(describe(r.disease))} |`);
  }
  lines.push('');
  lines.push('Outcome counts per category (identify/all | diseases/identify):');
  lines.push('');
  lines.push('| category | photos | ' + ['ok', 'empty', 'no-match-404', 'rate-limited', 'http-error', 'network-error', 'not-run'].join(' | ') + ' |');
  lines.push('|---|---|---|---|---|---|---|---|---|');
  for (const c of CATEGORIES) {
    const sub = run.rows.filter((r) => r.category === c);
    const n = (side, o) => sub.filter((r) => r[side].outcome === o).length;
    const cells = ['ok', 'empty', 'no-match-404', 'rate-limited', 'http-error', 'network-error', 'not-run'].map((o) => `${n('identify', o)} \\| ${n('disease', o)}`);
    lines.push(`| ${c} | ${sub.length} | ${cells.join(' | ')} |`);
  }
  lines.push('');
  lines.push(`Remaining quota after the run (last reported): ${run.remainingAfter ?? 'unknown'}. Run complete: ${run.incomplete ? 'NO (halted on 429)' : 'yes'}.`);
  return lines.join('\n') + '\n';
}

async function main() {
  const opts = parseArgs(process.argv.slice(2));
  const inputs = await loadInputs(opts, process.env);
  console.log(`${inputs.entries.length} photos, ${(inputs.totalBytes / 1024 / 1024).toFixed(1)} MB. Calling PlantNet...`);
  const run = await evaluate(inputs, opts);
  const meta = { generatedAt: new Date().toISOString() };
  await mkdir(opts.out, { recursive: true });
  // Output holds ids, categories and PlantNet responses only: no key, no photo, no file path.
  await writeFile(path.join(opts.out, 'results.json'), JSON.stringify({ meta, options: { lang: opts.lang, nbResults: opts.nbResults }, ...run }, null, 2));
  await writeFile(path.join(opts.out, 'results.md'), toMarkdown(run, opts, meta));
  console.log(`wrote ${path.join(opts.out, 'results.json')} and results.md`);
  if (run.incomplete) process.exitCode = 3;
}

main().catch((e) => {
  if (e instanceof UsageError) {
    console.error(`error: ${e.message}`);
    process.exitCode = 2;
  } else {
    console.error(`unexpected error: ${redact(e.stack ?? e.message, process.env.PLANTNET_API_KEY ?? '\u0000')}`);
    process.exitCode = 1;
  }
});
