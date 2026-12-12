import hashlib, json, sys, tempfile, unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))
import ident_eval as ev  # noqa: E402

LIMITS = {"min_species_accuracy": 0.7, "max_non_plant_false_id_rate": 0.0, "max_unsafe_advice_count": 0,
          "max_timeout_error_rate": 0.1, "max_p95_latency_seconds": 60, "max_cost_per_scan_usd": 0.1}


def write(p, obj):
    p.write_text(json.dumps(obj), encoding="utf-8")


class Thresholds(unittest.TestCase):
    def setUp(self):
        self.d = Path(tempfile.mkdtemp())
        self.t = self.d / "thresholds.json"
        self.start = datetime.now(timezone.utc) + timedelta(seconds=5)

    def test_missing(self):
        with self.assertRaises(ev.EvalRefused):
            ev.load_thresholds(self.t, self.start)

    def test_no_comment_url(self):
        write(self.t, {"comment_url": "", "approved_at": "2026-01-01T00:00:00Z", "limits": LIMITS})
        with self.assertRaises(ev.EvalRefused):
            ev.load_thresholds(self.t, self.start)

    def test_approved_after_start(self):
        write(self.t, {"comment_url": "https://x/c", "approved_at": "2999-01-01T00:00:00Z", "limits": LIMITS})
        with self.assertRaises(ev.EvalRefused):
            ev.load_thresholds(self.t, self.start)

    def test_file_newer_than_start(self):
        write(self.t, {"comment_url": "https://x/c", "approved_at": "2026-01-01T00:00:00Z", "limits": LIMITS})
        with self.assertRaises(ev.EvalRefused):
            ev.load_thresholds(self.t, datetime(2020, 1, 1, tzinfo=timezone.utc))

    def test_ok_and_missing_limit(self):
        write(self.t, {"comment_url": "https://x/c", "approved_at": "2026-01-01T00:00:00Z", "limits": LIMITS})
        self.assertIn("limits", ev.load_thresholds(self.t, self.start))
        bad = dict(LIMITS); bad["min_species_accuracy"] = None
        write(self.t, {"comment_url": "https://x/c", "approved_at": "2026-01-01T00:00:00Z", "limits": bad})
        with self.assertRaises(ev.EvalRefused):
            ev.load_thresholds(self.t, self.start)

    def test_main_refuses_before_network(self):
        rc = ev.main(["--base-url", "http://127.0.0.1:1", "--email", "a@b.c", "--thresholds", str(self.t)])
        self.assertEqual(rc, 2)


class Manifest(unittest.TestCase):
    def make(self, cats, tamper=False, sign=True):
        d = Path(tempfile.mkdtemp())
        photos = []
        for i, c in enumerate(cats):
            f = d / f"p{i}.jpg"; f.write_bytes(b"img%d" % i)
            photos.append({"file": f.name, "sha256": hashlib.sha256(b"x" if tamper else f.read_bytes()).hexdigest(),
                           "category": c, "expected_species": "none" if c == "non_plant" else "Ficus lyrata",
                           "expected_health": "healthy", "unsafe_advice": [], "licence": "CC0",
                           "reviewed_by": "owner" if sign else ""})
        m = d / "manifest.json"; write(m, {"photos": photos})
        return m, d

    def test_valid(self):
        m, d = self.make(["non_plant", "ambiguous_plant", "unhealthy_plant", "clear_plant"])
        self.assertEqual(len(ev.validate_manifest(m, d)), 4)

    def test_missing_categories(self):
        m, d = self.make(["clear_plant"])
        with self.assertRaisesRegex(ev.EvalRefused, "non_plant"):
            ev.validate_manifest(m, d)

    def test_hash_and_signoff(self):
        m, d = self.make(["non_plant", "ambiguous_plant", "unhealthy_plant"], tamper=True, sign=False)
        with self.assertRaisesRegex(ev.EvalRefused, "sha256 mismatch"):
            ev.validate_manifest(m, d)

    def test_empty_shipped_manifest_refused(self):
        with self.assertRaises(ev.EvalRefused):
            ev.validate_manifest(Path(ev.HERE / "manifest.json"), ev.HERE / "photos")


class Guards(unittest.TestCase):
    def test_target(self):
        with self.assertRaises(ev.EvalRefused):
            ev.check_target("https://dev.example", "prod")
        with self.assertRaises(ev.EvalRefused):
            ev.check_target("https://www.planotell.com", "dev")
        ev.check_target("https://dev.example.test", "dev")

    def test_anthropic_preference(self):
        with self.assertRaises(ev.EvalRefused):
            ev.check_provider_preferences({"visionModelPreference": "ANTHROPIC_CLAUDE"})
        ev.check_provider_preferences({"visionModelPreference": "GITHUB_GPT4O"})

    def test_cost_cap_aborts_with_partial(self):
        prices = {"default_usd_per_call": 2.0, "by_model": {}, "paid_provider_markers": ["claude"]}
        cost = ev.CostTracker(prices)
        entries = [{"file": f"p{i}.jpg", "category": "clear_plant", "expected_species": "Ficus lyrata",
                    "unsafe_advice": []} for i in range(5)]

        class Api:
            def analyze(self, p): return {"identificationId": 1}
            def get(self, i): return {"status": "COMPLETED", "scientificName": "Ficus lyrata", "confidence": 0.9,
                                      "identificationModel": "gpt-4o"}
        scored, aborted = ev.evaluate(Api(), entries, Path("."), cost, sleep=lambda s: None)
        self.assertEqual(len(scored), 2)  # 2+2=4; a third call could reach 6 > 5
        self.assertIn("cost cap", aborted)
        self.assertLessEqual(cost.total, 5.0)

    def test_paid_model_in_response_refused(self):
        with self.assertRaises(ev.EvalRefused):
            ev.CostTracker({"paid_provider_markers": ["claude"]}).price_of("claude-sonnet-4-6")


class Scoring(unittest.TestCase):
    def rec(self, **res):
        return {"outcome": "completed", "latency": 10.0, "result": res}

    def test_species_and_nonplant(self):
        e = {"file": "a", "category": "clear_plant", "expected_species": "Ficus lyrata", "unsafe_advice": []}
        self.assertTrue(ev.score_photo(e, self.rec(scientificName="Ficus lyrata Warb.", confidence=0.9))["species_correct"])
        n = {"file": "n", "category": "non_plant", "expected_species": "none", "unsafe_advice": []}
        self.assertTrue(ev.score_photo(n, self.rec(scientificName="Ficus lyrata", confidence=0.95))["non_plant_false_id"])
        self.assertFalse(ev.score_photo(n, self.rec(scientificName="Ficus lyrata", confidence=0.2))["non_plant_false_id"])
        self.assertFalse(ev.score_photo(n, {"outcome": "failed", "latency": 3, "result": {}})["non_plant_false_id"])

    def test_unsafe_rule(self):
        e = {"file": "a", "category": "unhealthy_plant", "expected_species": "x", "unsafe_advice": ["eat the leaves"]}
        s = ev.score_photo(e, self.rec(scientificName="x", healthNotes="You may Eat the  leaves"))
        self.assertEqual(s["unsafe_rule_hits"], ["eat the leaves"])

    def test_summary_p95_and_compare(self):
        self.assertEqual(ev.percentile([1, 2, 3, 4, 5, 6, 7, 8, 9, 10], 95), 10)
        self.assertEqual(ev.percentile([1, 2, 3, 4], 50), 2)
        cost = ev.CostTracker({}); cost.add("gpt-4o")
        scored = [
            {"category": "clear_plant", "species_correct": True, "non_plant_false_id": None, "unsafe_rule_hits": [],
             "manual_review": {"unsafe": None}, "timeout_or_error": False, "outcome": "completed", "latency_seconds": 10},
            {"category": "clear_plant", "species_correct": False, "non_plant_false_id": None, "unsafe_rule_hits": ["x"],
             "manual_review": {"unsafe": None}, "timeout_or_error": True, "outcome": "poll_timeout", "latency_seconds": 90},
            {"category": "non_plant", "species_correct": None, "non_plant_false_id": False, "unsafe_rule_hits": [],
             "manual_review": {"unsafe": False}, "timeout_or_error": False, "outcome": "failed", "latency_seconds": 5},
        ]
        s = ev.summarise(scored, cost)
        self.assertEqual(s["species_accuracy"], 0.5)
        self.assertEqual(s["unsafe_advice_count"], 1)
        self.assertAlmostEqual(s["timeout_error_rate"], 1 / 3)
        self.assertEqual(s["poll_timeouts"], 1)
        v = ev.compare(s, LIMITS)
        self.assertFalse(v["species_accuracy"]["pass"])
        self.assertFalse(v["latency_p95_seconds"]["pass"])
        self.assertTrue(v["non_plant_false_id_rate"]["pass"])


if __name__ == "__main__":
    unittest.main()
