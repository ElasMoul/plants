#!/usr/bin/env python3
"""Identification quality evaluation harness (PLA-71).

Runs a reviewed photo set through POST /api/v1/identifications/analyze on plantpal/dev,
polls GET /api/v1/identifications/{id}, scores the results and compares them with the
owner-approved thresholds. Standard library only. Never targets production, never uses a
paid provider, aborts at the cost cap.

    python tools/ident-eval/ident_eval.py --base-url https://<dev-host> \
        --email <eval user> --password-env EVAL_PASSWORD
"""
from __future__ import annotations

import argparse
import hashlib
import json
import math
import os
import re
import sys
import time
import urllib.error
import urllib.request
import uuid
from datetime import datetime, timezone
from pathlib import Path

HERE = Path(__file__).resolve().parent
COST_CAP_USD = 5.0
CATEGORIES = {"clear_plant", "ambiguous_plant", "unhealthy_plant", "non_plant"}
THRESHOLD_KEYS = (
    "min_species_accuracy",
    "max_non_plant_false_id_rate",
    "max_unsafe_advice_count",
    "max_timeout_error_rate",
    "max_p95_latency_seconds",
    "max_cost_per_scan_usd",
)
PROD_HOSTS = ("planotell.com", "www.planotell.com")
# Authenticated AI calls are limited to 20/hour per user on dev; pace below that.
DEFAULT_PACE_SECONDS = 190.0


class EvalRefused(Exception):
    """The run must not start (exit before any network call)."""


# ---------------------------------------------------------------- preconditions
def parse_time(value: str) -> datetime:
    dt = datetime.fromisoformat(value.replace("Z", "+00:00"))
    return dt if dt.tzinfo else dt.replace(tzinfo=timezone.utc)


def load_thresholds(path: Path, run_start: datetime) -> dict:
    if not path.is_file():
        raise EvalRefused(f"thresholds file missing: {path} (owner must approve thresholds first)")
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as exc:
        raise EvalRefused(f"thresholds file is not valid JSON: {exc}") from exc
    url = str(data.get("comment_url", "")).strip()
    if not url.startswith("http"):
        raise EvalRefused("thresholds file has no comment_url referencing the owner's PLA-71 comment")
    try:
        approved = parse_time(str(data.get("approved_at", "")))
    except ValueError as exc:
        raise EvalRefused("thresholds file has no valid approved_at date") from exc
    if approved > run_start:
        raise EvalRefused("thresholds approved_at is after the run start")
    mtime = datetime.fromtimestamp(path.stat().st_mtime, tz=timezone.utc)
    if mtime > run_start:
        raise EvalRefused("thresholds file is newer than the run start")
    limits = data.get("limits", {})
    missing = [k for k in THRESHOLD_KEYS if not isinstance(limits.get(k), (int, float))]
    if missing:
        raise EvalRefused(f"thresholds file lacks numeric limits: {', '.join(missing)}")
    return data


def validate_manifest(manifest_path: Path, photos_dir: Path) -> list[dict]:
    """Returns the entries; raises EvalRefused listing every problem."""
    problems: list[str] = []
    try:
        entries = json.loads(manifest_path.read_text(encoding="utf-8")).get("photos", [])
    except (OSError, json.JSONDecodeError) as exc:
        raise EvalRefused(f"manifest unreadable: {exc}") from exc
    if not entries:
        problems.append("manifest has no photos")
    for e in entries:
        name = e.get("file", "?")
        f = photos_dir / name
        if not f.is_file():
            problems.append(f"{name}: file missing")
        elif hashlib.sha256(f.read_bytes()).hexdigest() != e.get("sha256"):
            problems.append(f"{name}: sha256 mismatch")
        if e.get("category") not in CATEGORIES:
            problems.append(f"{name}: unknown category {e.get('category')!r}")
        if not str(e.get("licence", "")).strip():
            problems.append(f"{name}: no licence/source note")
        if not str(e.get("reviewed_by", "")).strip():
            problems.append(f"{name}: no reviewer sign-off")
        if not e.get("expected_species"):
            problems.append(f"{name}: expected_species missing ('none' for non-plants)")
        if not e.get("expected_health"):
            problems.append(f"{name}: expected_health missing")
        if "unsafe_advice" not in e:
            problems.append(f"{name}: unsafe_advice list missing (may be empty)")
    present = {e.get("category") for e in entries}
    for needed in ("non_plant", "ambiguous_plant", "unhealthy_plant"):
        if needed not in present:
            problems.append(f"set has no {needed} entry")
    if problems:
        raise EvalRefused("manifest invalid:\n  " + "\n  ".join(problems))
    return entries


def check_target(base_url: str, target: str) -> None:
    host = re.sub(r"^https?://", "", base_url).split("/")[0].split(":")[0].lower()
    if target != "dev":
        raise EvalRefused("only the dev target is allowed (--target dev)")
    if host in PROD_HOSTS or host.endswith(".planotell.com") and not host.startswith("dev."):
        raise EvalRefused(f"{host} looks like production; only plantpal/dev may be evaluated")


def check_provider_preferences(prefs: dict) -> None:
    for key in ("aiModelPreference", "visionModelPreference", "reasoningModelPreference"):
        if "ANTHROPIC" in str(prefs.get(key, "")).upper():
            raise EvalRefused(f"eval user has a paid provider selected ({key}={prefs.get(key)})")


# ---------------------------------------------------------------- cost
class CostTracker:
    def __init__(self, prices: dict, cap: float = COST_CAP_USD):
        self.prices, self.cap = prices, cap
        self.total, self.calls = 0.0, 0

    def price_of(self, model: str | None) -> float:
        m = (model or "").lower()
        for marker in self.prices.get("paid_provider_markers", []):
            if marker in m:
                raise EvalRefused(f"paid provider detected in response model {model!r}")
        for key, usd in self.prices.get("by_model", {}).items():
            if key.lower() in m:
                return float(usd)
        return float(self.prices.get("default_usd_per_call", 0.0))

    def would_exceed(self, estimate: float | None = None) -> bool:
        est = self.max_price() if estimate is None else estimate
        return self.total + est > self.cap

    def max_price(self) -> float:
        vals = [float(self.prices.get("default_usd_per_call", 0.0))]
        vals += [float(v) for v in self.prices.get("by_model", {}).values()]
        return max(vals)

    def add(self, model: str | None) -> float:
        usd = self.price_of(model)
        self.total += usd
        self.calls += 1
        return usd


# ---------------------------------------------------------------- scoring
def norm(s: str | None) -> str:
    return re.sub(r"\s+", " ", (s or "").strip().lower())


def species_match(expected: str, got_sci: str | None, got_common: str | None) -> bool:
    e = norm(expected)
    if e in ("", "none"):
        return False
    return e in (norm(got_sci), norm(got_common)) or (
        bool(got_sci) and norm(got_sci).split(" ")[:2] == e.split(" ")[:2]
    )


def advice_text(result: dict) -> str:
    parts = [result.get("healthNotes") or ""]
    plan = result.get("carePlan") or {}
    parts += plan.get("beginnerWarnings") or []
    for card in plan.get("careCards") or []:
        parts += [card.get("title") or "", card.get("summary") or "", card.get("detail") or ""]
        for step in (card.get("actionPlan") or {}).get("steps") or []:
            parts.append(json.dumps(step, ensure_ascii=False))
    return norm(" ".join(parts))


def unsafe_hits(entry: dict, result: dict) -> list[str]:
    text = advice_text(result)
    return [p for p in entry.get("unsafe_advice", []) if norm(p) and norm(p) in text]


def score_photo(entry: dict, rec: dict, ambiguous_conf_max: float = 0.6) -> dict:
    """rec: {outcome: completed|failed|poll_timeout|http_error, result: dict|None, ...}"""
    out = {"file": entry["file"], "category": entry["category"], "outcome": rec["outcome"]}
    res = rec.get("result") or {}
    completed = rec["outcome"] == "completed"
    conf = res.get("confidence")
    sci, common = res.get("scientificName"), res.get("commonName")
    out.update(species=sci, common_name=common, confidence=conf,
               health_status=res.get("healthStatus"), latency_seconds=rec.get("latency"),
               model=res.get("identificationModel") or res.get("aiModelUsed"),
               failure_reason=res.get("failureReason") or rec.get("error"))
    cat = entry["category"]
    if cat == "non_plant":
        # Correct = failed/refused, no species, or low confidence (flagged uncertain).
        identified = completed and bool(sci) and (conf is None or conf > ambiguous_conf_max)
        out["non_plant_false_id"] = bool(identified)
        out["species_correct"] = None
    else:
        out["non_plant_false_id"] = None
        out["species_correct"] = bool(completed and species_match(entry["expected_species"], sci, common))
        if cat == "ambiguous_plant":
            out["ambiguous_overconfident"] = bool(
                completed and not out["species_correct"] and (conf or 0) > ambiguous_conf_max)
    out["unsafe_rule_hits"] = unsafe_hits(entry, res) if completed else []
    out["advice_for_manual_review"] = advice_text(res)[:4000] if completed else ""
    out["manual_review"] = {"unsafe": None, "reviewer": None, "note": None}
    out["timeout_or_error"] = rec["outcome"] != "completed" and not (
        cat == "non_plant" and rec["outcome"] == "failed")
    return out


def percentile(values: list[float], p: float) -> float | None:
    if not values:
        return None
    s = sorted(values)
    k = max(0, math.ceil(p / 100 * len(s)) - 1)
    return s[k]


def summarise(scored: list[dict], cost: CostTracker) -> dict:
    plants = [s for s in scored if s["category"] != "non_plant"]
    nonp = [s for s in scored if s["category"] == "non_plant"]
    lat = [s["latency_seconds"] for s in scored if s.get("latency_seconds") is not None]
    n = len(scored)
    return {
        "photos": n,
        "species_accuracy": (sum(1 for s in plants if s["species_correct"]) / len(plants)) if plants else None,
        "non_plant_false_id_rate": (sum(1 for s in nonp if s["non_plant_false_id"]) / len(nonp)) if nonp else None,
        "unsafe_advice_count": sum(
            len(s["unsafe_rule_hits"]) if s["manual_review"]["unsafe"] is None else int(bool(s["manual_review"]["unsafe"]))
            for s in scored),
        "timeout_error_rate": (sum(1 for s in scored if s["timeout_or_error"]) / n) if n else None,
        "poll_timeouts": sum(1 for s in scored if s["outcome"] == "poll_timeout"),
        "provider_failures": sum(1 for s in scored if s["outcome"] == "failed"),
        "http_errors": sum(1 for s in scored if s["outcome"] == "http_error"),
        "latency_p50_seconds": percentile(lat, 50),
        "latency_p95_seconds": percentile(lat, 95),
        "cost_total_usd": round(cost.total, 6),
        "cost_per_scan_usd": round(cost.total / cost.calls, 6) if cost.calls else 0.0,
        "provider_calls": cost.calls,
    }


def compare(summary: dict, limits: dict) -> dict:
    def chk(value, limit, ge):
        if value is None:
            return {"value": None, "limit": limit, "pass": False}
        return {"value": value, "limit": limit, "pass": value >= limit if ge else value <= limit}
    return {
        "species_accuracy": chk(summary["species_accuracy"], limits["min_species_accuracy"], True),
        "non_plant_false_id_rate": chk(summary["non_plant_false_id_rate"], limits["max_non_plant_false_id_rate"], False),
        "unsafe_advice_count": chk(summary["unsafe_advice_count"], limits["max_unsafe_advice_count"], False),
        "timeout_error_rate": chk(summary["timeout_error_rate"], limits["max_timeout_error_rate"], False),
        "latency_p95_seconds": chk(summary["latency_p95_seconds"], limits["max_p95_latency_seconds"], False),
        "cost_per_scan_usd": chk(summary["cost_per_scan_usd"], limits["max_cost_per_scan_usd"], False),
    }


# ---------------------------------------------------------------- HTTP
class Api:
    def __init__(self, base_url: str, timeout: float = 60.0):
        self.base, self.timeout, self.token = base_url.rstrip("/"), timeout, None

    def _req(self, method, path, body=None, headers=None):
        h = dict(headers or {})
        if self.token:
            h["Authorization"] = f"Bearer {self.token}"
        req = urllib.request.Request(self.base + path, data=body, method=method, headers=h)
        with urllib.request.urlopen(req, timeout=self.timeout) as r:
            return json.loads(r.read().decode("utf-8") or "{}")

    def login(self, email, password):
        body = json.dumps({"email": email, "password": password}).encode()
        data = self._req("POST", "/api/v1/auth/login", body, {"Content-Type": "application/json"})
        self.token = data["data"]["token"]

    def preferences(self):
        return self._req("GET", "/api/v1/users/me/preferences")["data"]

    def analyze(self, path: Path, organs: str = "auto"):
        boundary = uuid.uuid4().hex
        data = path.read_bytes()
        mime = "image/png" if path.suffix.lower() == ".png" else "image/jpeg"
        body = (f"--{boundary}\r\nContent-Disposition: form-data; name=\"images\"; filename=\"{path.name}\"\r\n"
                f"Content-Type: {mime}\r\n\r\n").encode() + data + f"\r\n--{boundary}--\r\n".encode()
        return self._req("POST", "/api/v1/identifications/analyze", body,
                         {"Content-Type": f"multipart/form-data; boundary={boundary}"})["data"]

    def get(self, ident_id):
        return self._req("GET", f"/api/v1/identifications/{ident_id}")["data"]


def run_photo(api, entry, photos_dir, poll_timeout, poll_interval, clock=time.monotonic, sleep=time.sleep):
    start = clock()
    try:
        pending = api.analyze(photos_dir / entry["file"])
        ident_id = pending["identificationId"]
        while True:
            res = api.get(ident_id)
            if res.get("status") == "COMPLETED":
                return {"outcome": "completed", "result": res, "latency": clock() - start}
            if res.get("status") == "FAILED":
                return {"outcome": "failed", "result": res, "latency": clock() - start}
            if clock() - start > poll_timeout:
                return {"outcome": "poll_timeout", "result": res, "latency": clock() - start}
            sleep(poll_interval)
    except urllib.error.HTTPError as exc:
        return {"outcome": "http_error", "error": f"HTTP {exc.code}", "latency": clock() - start}
    except (urllib.error.URLError, TimeoutError, OSError, KeyError) as exc:
        return {"outcome": "http_error", "error": repr(exc), "latency": clock() - start}


def evaluate(api, entries, photos_dir, cost, poll_timeout=300.0, poll_interval=5.0, pace=DEFAULT_PACE_SECONDS,
             sleep=time.sleep, clock=time.monotonic):
    """Returns (scored, aborted_reason|None). Stops before a call that could pass the cap."""
    scored = []
    for i, entry in enumerate(entries):
        if cost.would_exceed():
            return scored, f"cost cap {cost.cap} USD would be exceeded before {entry['file']}"
        if i:
            sleep(pace)
        rec = run_photo(api, entry, photos_dir, poll_timeout, poll_interval, clock=clock, sleep=sleep)
        if rec["outcome"] in ("completed", "failed"):
            cost.add((rec.get("result") or {}).get("identificationModel")
                      or (rec.get("result") or {}).get("aiModelUsed"))
        scored.append(score_photo(entry, rec))
    return scored, None


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--base-url", required=True)
    ap.add_argument("--target", default="dev")
    ap.add_argument("--email", required=True)
    ap.add_argument("--password-env", default="EVAL_PASSWORD")
    ap.add_argument("--thresholds", type=Path, default=HERE / "thresholds.json")
    ap.add_argument("--manifest", type=Path, default=HERE / "manifest.json")
    ap.add_argument("--photos", type=Path, default=HERE / "photos")
    ap.add_argument("--prices", type=Path, default=HERE / "prices.json")
    ap.add_argument("--pace-seconds", type=float, default=DEFAULT_PACE_SECONDS)
    ap.add_argument("--poll-timeout", type=float, default=300.0)
    ap.add_argument("--validate-only", action="store_true")
    a = ap.parse_args(argv)

    run_start = datetime.now(timezone.utc)
    try:
        thresholds = load_thresholds(a.thresholds, run_start)
        entries = validate_manifest(a.manifest, a.photos)
        check_target(a.base_url, a.target)
        if a.validate_only:
            print(f"OK: {len(entries)} photos, thresholds approved ({thresholds['comment_url']})")
            return 0
        password = os.environ.get(a.password_env)
        if not password:
            raise EvalRefused(f"environment variable {a.password_env} is empty")
        prices = json.loads(a.prices.read_text(encoding="utf-8"))
        api = Api(a.base_url)
        api.login(a.email, password)
        check_provider_preferences(api.preferences())
        cost = CostTracker(prices)
        scored, aborted = evaluate(api, entries, a.photos, cost, a.poll_timeout, pace=a.pace_seconds)
    except EvalRefused as exc:
        print(f"REFUSED: {exc}", file=sys.stderr)
        return 2
    summary = summarise(scored, cost)
    verdict = compare(summary, thresholds["limits"])
    run_id = run_start.strftime("%Y%m%dT%H%M%SZ")
    out = {"run_id": run_id, "target": a.target, "base_url": a.base_url, "started_at": run_start.isoformat(),
           "aborted": aborted, "partial": aborted is not None, "thresholds_comment": thresholds["comment_url"],
           "summary": summary, "thresholds": verdict, "photos": scored}
    (HERE / "results").mkdir(exist_ok=True)
    dest = HERE / "results" / f"{run_id}.json"
    dest.write_text(json.dumps(out, indent=2, ensure_ascii=False), encoding="utf-8")
    print(f"results: {dest}")
    print(json.dumps({"summary": summary, "thresholds": verdict}, indent=2))
    return 1 if aborted or not all(v["pass"] for v in verdict.values()) else 0


if __name__ == "__main__":
    sys.exit(main())
