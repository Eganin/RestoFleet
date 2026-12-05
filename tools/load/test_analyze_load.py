"""Тесты analyze_load.py (stdlib unittest). Запуск: python3 -I tools/load/test_analyze_load.py"""
import csv
import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import analyze_load  # noqa: E402

SUMMARY = (
    "name,mode,network,devices,poll_interval_sec,telemetry_interval_sec,started_at_ms,ramp_end_ms,window_start_ms,"
    "window_end_ms,window_sec,connected_at_window_start,connected_at_window_end,msgs_out,msgs_in,requests,"
    "request_errors,publish_errors,connect_failures,connection_losses,payload_bytes_out,payload_bytes_in,rx_bytes,"
    "tx_bytes,commands_sent,command_send_failures,commands_received,latency_p50_ms,latency_p95_ms,latency_max_ms,"
    "latency_mean_ms,loss_devices,loss_detected,detection_p50_ms,detection_max_ms,loss_mode\n"
    "load-10k,mqtt,baseline,10000,,30,0,50000,60000,660000,600,9990,9995,240000,700,0,0,3,10,2,1,1,,,"
    "100,0,100,40.0,90.0,200.0,50.0,,,,,\n"
)


def write(path: Path, header: list, rows: list):
    with path.open("w", newline="") as handle:
        writer = csv.writer(handle)
        writer.writerow(header)
        writer.writerows(rows)


class AnalyzeLoadTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self.tmp.name)
        (self.dir / "summary.csv").write_text(SUMMARY)
        write(self.dir / "commands.csv", ["cmd_id", "device_id", "sent_at_ms", "latency_ms", "final_status"],
              [[f"c{i}", "d", 0, i, "succeeded"] for i in range(1, 101)] + [["lost", "d", 0, "", ""]])
        write(self.dir / "db.csv", ["ts_ms", "telemetry_rows", "probe_rows", "event_rows", "lag_ms"], [
            [50_000, 0, 0, 0, 9999],          # до окна — не учитывается
            [60_000, 1_000, 100, 10, 200],
            [360_000, 101_000, 50_100, 1_010, 400],
            [660_000, 201_000, 100_100, 2_010, 600],
        ])
        write(self.dir / "docker-stats.csv",
              ["ts_ms", "name", "cpu_pct", "mem_used_bytes", "mem_limit_bytes", "net_rx_bytes", "net_tx_bytes",
               "pids"], [
                  [60_000, "restofleet-vps-backend-1", 100.0, 512 * 1024 * 1024, 1792 * 1024 * 1024, 0, 0, 40],
                  [70_000, "restofleet-vps-backend-1", 50.0, 600 * 1024 * 1024, 1792 * 1024 * 1024, 0, 0, 40],
                  [70_000, "restofleet-vps-mosquitto-1", 20.0, 256 * 1024 * 1024, 768 * 1024 * 1024, 0, 0, 1],
                  [70_000, "restofleet-vps-simulator-run-1a2b", 80.0, 1024 * 1024 * 1024, 0, 0, 0, 90],
                  [999_999, "restofleet-vps-backend-1", 400.0, 0, 0, 0, 0, 0],  # после окна
                  [70_000, "kind_fermi", 99.0, 0, 0, 0, 0, 0],                   # чужой контейнер
              ])
        (self.dir / "db-size.txt").write_text("before 10485760\nafter 20971520\n")
        (self.dir / "broker-restart.txt").write_text("restart_sec 4.2 clients 10001\n")
        write(self.dir / "registration.csv",
              ["at_ms", "requested", "cached", "registered", "failed", "duration_ms", "failures"],
              [[1, 10000, 0, 10000, 0, 90_500, ""]])

    def tearDown(self):
        self.tmp.cleanup()

    def test_metrics_from_the_run_directory(self):
        m = analyze_load.analyze(self.dir)

        self.assertEqual(m["devices"], 10_000)
        self.assertEqual(m["connected_at_window_end"], 9_995)
        self.assertEqual(m["msgs_in_per_sec"], 400.0)
        self.assertEqual(m["msgs_per_day"], 34_560_000)
        self.assertEqual(m["commands_sent"], 101)
        self.assertEqual(m["commands_answered"], 100)
        self.assertEqual(m["command_p95_ms"], 95.0)
        self.assertEqual(m["db"]["telemetry_per_sec"], 333.3)
        self.assertEqual(m["db"]["probe_per_sec"], 166.7)
        self.assertEqual(m["db"]["written_per_sec"], 503.3)
        self.assertEqual(m["db"]["lag_p95_ms"], 600.0)
        self.assertEqual(m["db_growth_mib"], 10.0)
        self.assertEqual(m["db_growth_per_day_mib"], 1440.0)
        self.assertEqual(m["broker_restart_sec"], 4.2)
        self.assertEqual(m["broker_clients"], 10_001)
        self.assertEqual(m["registration_sec"], 90.5)
        self.assertEqual(m["registered"], 10_000)

    def test_resources_are_per_service_inside_the_window(self):
        r = analyze_load.analyze(self.dir)["resources"]

        self.assertEqual(sorted(r), ["backend", "mosquitto", "simulator"])
        self.assertEqual(r["backend"]["cpu_avg_pct"], 75.0)
        self.assertEqual(r["backend"]["cpu_max_pct"], 100.0)
        self.assertEqual(r["backend"]["mem_max_mib"], 600.0)
        self.assertEqual(r["backend"]["mem_limit_mib"], 1792.0)
        self.assertEqual(r["backend"]["samples"], 2)

    def test_missing_files_give_dashes_not_crashes(self):
        empty = tempfile.TemporaryDirectory()
        try:
            m = analyze_load.analyze(Path(empty.name))
            text = analyze_load.markdown(m)
        finally:
            empty.cleanup()
        self.assertEqual(m["db"], {})
        self.assertIsNone(m["command_p95_ms"])
        self.assertIn("| Доставка команды p50 / p95 | — / — |", text)

    def test_main_writes_metrics_json_and_markdown(self):
        out = self.dir / "table.md"

        self.assertEqual(analyze_load.main([str(self.dir), "--md", str(out)]), 0)

        metrics = json.loads((self.dir / "metrics.json").read_text())
        self.assertEqual(metrics["scenario"], "load-10k")
        text = out.read_text()
        self.assertIn("| Сообщений на входе брокера | 400 в с |", text)
        self.assertIn("| backend | 75 / 100 | 600 / 1 792 |", text)

    def test_nearest_rank_matches_the_simulator(self):
        self.assertEqual(analyze_load.nearest_rank([5, 1, 3], 50), 3)
        self.assertEqual(analyze_load.nearest_rank([1, 2, 3, 4], 95), 4)
        self.assertIsNone(analyze_load.nearest_rank([], 50))

    def test_service_names(self):
        self.assertEqual(analyze_load.service_of("restofleet-vps-pg-backup-1"), "pg-backup")
        self.assertEqual(analyze_load.service_of("restofleet-vps-apk-host-1"), "apk-host")
        self.assertIsNone(analyze_load.service_of("restofleet-vps-toxiproxy-1"))
        self.assertEqual(analyze_load.fmt(1234567), "1 234 567")
        self.assertEqual(analyze_load.fmt(None), "—")


if __name__ == "__main__":
    unittest.main()
