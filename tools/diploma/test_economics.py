"""Тесты расчёта подраздела 4.3 (tools/diploma/economics.py): python3 -I -m unittest discover -s tools/diploma -p 'test_*.py'"""
import importlib.util
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.dont_write_bytecode = True
_spec = importlib.util.spec_from_file_location("rf_economics", HERE / "economics.py")
econ = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(econ)


def base(**override):
    """Простые входы, по которым результат считается вручную."""
    v = {
        "dev_salary_month": 100_000, "hours_per_month": 100, "insurance_rate": 0.30, "insurance_rate_above": 0.151,
        "insurance_base_limit": 1_000_000, "injury_rate": 0.0, "dev_hours": {"A": 100, "B": 100},
        "overhead_rate": 0.1, "equipment_cost": 36_000, "equipment_life_months": 36, "license_cost": 0,
        "vps_month": {"x": 1000, "y": 3000}, "domain_year": 300, "tls_year": 0, "maintenance_hours_month": 1,
        "restaurants": 10, "devices_per_restaurant": 6, "install_minutes_per_device": 60,
        "support_salary_month": 50_000, "incidents_per_restaurant_month": 1, "diag_minutes_as_is": 60,
        "diag_minutes_to_be": 0, "global_outages_month": 1, "outage_restaurant_share": 0.5, "call_minutes": 60,
        "affected_share": 1.0, "detection_gain_minutes": 60, "loss_per_hour": 1000, "discount_rate": 0.1,
        "horizon_years": 3,
    }
    v.update(override)
    return v


class InsuranceTest(unittest.TestCase):
    def test_within_base(self):
        self.assertAlmostEqual(econ.insurance(500_000, base()), 150_000)

    def test_above_base_uses_reduced_rate(self):
        # 1 000 000 · 30 % + 500 000 · 15,1 %
        self.assertAlmostEqual(econ.insurance(1_500_000, base()), 300_000 + 75_500)

    def test_injury_on_whole_sum(self):
        self.assertAlmostEqual(econ.insurance(2_000_000, base(injury_rate=0.002)),
                               300_000 + 151_000 + 4_000)


class CostTest(unittest.TestCase):
    def test_dev_cost_items(self):
        d = econ.dev_cost(base())
        self.assertEqual(d["hours"], 200)
        self.assertAlmostEqual(d["wages"], 200_000)               # 200 ч · 1 000 ₽/ч
        self.assertAlmostEqual(d["insurance"], 60_000)
        self.assertAlmostEqual(d["amortization"], 2_000)          # 36 000 / (36 · 100) · 200
        self.assertAlmostEqual(d["overhead"], 20_000)
        self.assertEqual(d["devices"], 60)
        self.assertAlmostEqual(d["rollout"], 60 * 650)            # 60 ч · 50 000 · 1,3 / 100
        self.assertAlmostEqual(d["total"], 282_000 + 39_000)
        self.assertEqual([s[0] for s in d["stages"]], ["A", "B"])

    def test_own_cost_takes_most_expensive_vps(self):
        o = econ.own_cost(base())
        self.assertAlmostEqual(o["vps"], 36_000)
        self.assertAlmostEqual(o["maintenance"], 12 * 1300)
        self.assertAlmostEqual(o["total"], 36_000 + 300 + 15_600)


class EffectTest(unittest.TestCase):
    def test_direct_and_indirect(self):
        e = econ.effect(base())
        self.assertAlmostEqual(e["diag_h"], 10)                   # 10 обращений · 1 ч
        self.assertAlmostEqual(e["dup_h"], 5)                     # 1 отказ · 0,5 · 10 ресторанов · 1 ч
        self.assertAlmostEqual(e["direct"], 15 * 650 * 12)
        self.assertAlmostEqual(e["indirect"], 10 * 1000 * 12)
        self.assertAlmostEqual(e["total"], e["direct"] + e["indirect"])

    def test_effect_grows_with_restaurants(self):
        small, big = econ.effect(base(restaurants=10)), econ.effect(base(restaurants=20))
        self.assertAlmostEqual(big["total"], 2 * small["total"])


class FinanceTest(unittest.TestCase):
    def test_npv(self):
        self.assertAlmostEqual(econ.npv([-100, 110], 0.1), 0)
        self.assertAlmostEqual(econ.npv([-100, 60, 60], 0.0), 20)

    def test_simple_payback_interpolates(self):
        self.assertAlmostEqual(econ.payback(150, 100), 1.5)

    def test_discounted_payback_longer_than_simple(self):
        self.assertGreater(econ.payback(150, 100, 0.1), econ.payback(150, 100))

    def test_no_payback(self):
        self.assertIsNone(econ.payback(100, 0))
        self.assertIsNone(econ.payback(100, -5))
        self.assertIsNone(econ.payback(1000, 10, limit=10))

    def test_variant_flows_and_pi(self):
        r = econ.variant(100, 70, 20, base(discount_rate=0.0, horizon_years=3))
        self.assertEqual(r["flows"], [-100, 50, 50, 50])
        self.assertAlmostEqual(r["npv"], 50)
        self.assertAlmostEqual(r["pi"], 1.5)
        self.assertAlmostEqual(r["payback"], 2.0)

    def test_break_even_is_minimal(self):
        v = base()
        n = econ.break_even(v, "b")
        self.assertIsNotNone(n)
        self.assertGreaterEqual(econ.compute(dict(v, restaurants=n))["b"]["npv"], 0)
        if n > 1:
            self.assertLess(econ.compute(dict(v, restaurants=n - 1))["b"]["npv"], 0)

    def test_break_even_none_when_never(self):
        self.assertIsNone(econ.break_even(base(loss_per_hour=0, support_salary_month=0), "b", limit=100))


class FormatTest(unittest.TestCase):
    def test_rub_groups_and_minus(self):
        self.assertEqual(econ.rub(1234567.4), "1\u00a0234\u00a0567")
        self.assertEqual(econ.rub(-1500), "−1\u00a0500")

    def test_pct_and_num(self):
        self.assertEqual(econ.pct(0.302), "30,2\u00a0%")
        self.assertEqual(econ.pct(0.3), "30\u00a0%")
        self.assertEqual(econ.num(3.14159, 2), "3,14")

    def test_plural(self):
        self.assertEqual([econ.plural(n, ("год", "года", "лет")) for n in (1, 3, 5, 11, 21, 22)],
                         ["год", "года", "лет", "лет", "год", "года"])

    def test_enterprise_value_marked_as_placeholder(self):
        p = {"kind": "enterprise", "note": "число ресторанов", "source": "данные предприятия"}
        self.assertEqual(econ.mark(p), "пример; [[ДАННЫЕ ПРЕДПРИЯТИЯ: число ресторанов]]")

    def test_unverified_open_value_marked_todo(self):
        p = {"kind": "open", "todo": True, "note": "тариф", "source": "сайт"}
        self.assertEqual(econ.mark(p), "сайт; [[TODO проверить: тариф]]")


class RenderTest(unittest.TestCase):
    TEXT = ("Текст до.\n\nТаблица 4.1 — Т\n\n<!-- econ:begin t1 -->\nстарое\n<!-- econ:end -->\n\nТекст между.\n"
            "<!-- econ:begin t2 -->\n<!-- econ:end -->\nТекст после.\n")

    def test_replaces_only_between_markers(self):
        out = econ.render(self.TEXT, {"t1": "| a |\n|---|", "t2": "абзац"})
        self.assertIn("<!-- econ:begin t1 -->\n| a |\n|---|\n<!-- econ:end -->", out)
        self.assertIn("<!-- econ:begin t2 -->\nабзац\n<!-- econ:end -->", out)
        self.assertNotIn("старое", out)
        for keep in ("Текст до.", "Таблица 4.1 — Т", "Текст между.", "Текст после."):
            self.assertIn(keep, out)

    def test_idempotent(self):
        blocks = {"t1": "x", "t2": "y"}
        once = econ.render(self.TEXT, blocks)
        self.assertEqual(econ.render(once, blocks), once)

    def test_unknown_marker_is_error(self):
        with self.assertRaises(KeyError):
            econ.render(self.TEXT, {"t1": "x"})

    def test_table_without_marker_is_error(self):
        with self.assertRaises(KeyError):
            econ.render(self.TEXT, {"t1": "x", "t2": "y", "t3": "z"})


class InputsTest(unittest.TestCase):
    def test_real_inputs_compute_and_every_table_has_marker(self):
        data = econ.load_inputs()
        kinds = {p["kind"] for p in data["params"].values()}
        self.assertLessEqual(kinds, set(econ.KIND))
        for name, p in data["params"].items():
            if p["kind"] == "enterprise" or p.get("todo"):
                self.assertTrue(p.get("note"), f"{name}: нужен note для заглушки")
        res = econ.compute(econ.values(data))
        blocks = econ.tables(data, res, econ.sensitivity(data))
        text = econ.CHAPTER.read_text(encoding="utf-8")
        econ.render(text, blocks)                   # бросит KeyError, если маркеров не хватает

    def test_open_rows_cover_each_general_param_once(self):
        data = econ.load_inputs()
        general = sorted(k for k, p in data["params"].items() if p["kind"] != "enterprise")
        listed = sorted(k for _, keys, _ in econ.OPEN_ROWS for k in keys)
        self.assertEqual(listed, general)

    def test_open_row_keeps_every_todo(self):
        p = {"a": {"label": "A", "value": 1, "unit": "шт", "source": "s", "todo": True, "note": "na"},
             "b": {"label": "B", "value": 2, "unit": "шт", "source": "s", "todo": True, "note": "nb"}}
        row = econ.open_row(p, None, ["a", "b"], "осн")
        self.assertEqual(row[0], "A")
        self.assertEqual(row[2], "осн; [[TODO проверить: na]]; [[TODO проверить: nb]]")

    def test_main_check_detects_stale_chapter(self):
        with tempfile.TemporaryDirectory() as tmp:
            chapter = Path(tmp) / "ch.md"
            chapter.write_text(econ.CHAPTER.read_text(encoding="utf-8").replace("<!-- econ:end -->",
                                                                                 "устарело\n<!-- econ:end -->", 1),
                               encoding="utf-8")
            self.assertEqual(econ.main(["--check", "--chapter", str(chapter)]), 1)
            self.assertEqual(econ.main(["--chapter", str(chapter)]), 0)
            self.assertEqual(econ.main(["--check", "--chapter", str(chapter)]), 0)


if __name__ == "__main__":
    unittest.main()
