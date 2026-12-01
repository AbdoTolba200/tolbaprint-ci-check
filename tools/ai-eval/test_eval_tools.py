import json, os, subprocess, sys, tempfile, unittest
HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import score, run_llama_eval, rules_baseline

ITEMS = [json.loads(l) for l in open(os.path.join(HERE, "tolbaprint_eval120.jsonl"), encoding="utf-8") if l.strip()]

class T(unittest.TestCase):
    def test_set_shape(self):
        self.assertEqual(len(ITEMS), 120)
        self.assertEqual(len({i["id"] for i in ITEMS}), 120)
        for lang in ("EG", "MSA", "EN"): self.assertEqual(sum(i["lang"] == lang for i in ITEMS), 40)

    def test_gold_scores_100(self):
        preds = {i["id"]: {"id": i["id"], "output": i["gold"], "latency_ms": 100, "raw_valid": True} for i in ITEMS}
        r = score.evaluate(ITEMS, preds)
        self.assertEqual(r["overall"], (120, 120)); self.assertEqual(r["consistency"], (30, 30))
        g = {x["gate"]: x for x in score.gates(ITEMS, r, None)}
        self.assertTrue(g["overall %"]["pass"]); self.assertIsNone(g["beats rules-only (needs --rules)"]["pass"])

    def test_missing_and_wrong_fail(self):
        preds = {i["id"]: {"output": "WRONG", "latency_ms": 5000} for i in ITEMS[:60]}
        r = score.evaluate(ITEMS, preds)
        self.assertEqual(r["overall"][0], 0); self.assertEqual(len(r["missing"]), 60)
        g = {x["gate"]: x for x in score.gates(ITEMS, r, None)}
        self.assertFalse(g["overall %"]["pass"]); self.assertFalse(g["p95 latency ms"]["pass"])

    def test_t2_needs_all_fields(self):
        it = next(i for i in ITEMS if i["task"] == "T2")
        bad = it["gold"].replace("quality=HIGH", "quality=NORMAL").replace("quality=NORMAL", "quality=DRAFT") if "quality=HIGH" in it["gold"] else it["gold"] + "x"
        r = score.evaluate([it], {it["id"]: {"output": bad}})
        self.assertEqual(r["overall"][0], 0)

    def test_p95_and_mcnemar(self):
        self.assertEqual(score.p95(list(range(1, 101))), 95)
        self.assertEqual(score.mcnemar({1: True, 2: True}, {1: True, 2: True}), 1.0)

    def test_grammars_cover_every_gold(self):
        for it in ITEMS:
            self.assertTrue(run_llama_eval.RAW_OK[it["task"]](it["gold"]), it["id"])
            self.assertIn("root ::=", run_llama_eval.grammar(it))

    def test_rules_baseline_cli(self):
        out = subprocess.run([sys.executable, os.path.join(HERE, "rules_baseline.py"), os.path.join(HERE, "tolbaprint_eval120.jsonl")], capture_output=True, text=True, check=True).stdout
        self.assertEqual(len(out.strip().splitlines()), 120)

if __name__ == "__main__":
    unittest.main()
