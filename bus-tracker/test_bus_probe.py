#!/usr/bin/env python3
"""Unit tests for bus_probe.py geo math, filtering, and approach detection."""
from __future__ import annotations

import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import bus_probe as bp


def make_tick(epoch_s: float, buses: list[dict]) -> dict:
    return {
        "epoch_s": epoch_s,
        "iso": f"2026-12-07T08:00:{int(epoch_s) % 60:02d}",
        "latency_ms": 42.0,
        "buses": buses,
    }


def bus_item(
    arac_id: str,
    plaka: str,
    lat: str,
    lon: str,
    derece: float = 0.0,
) -> dict:
    return {
        "AracID": arac_id,
        "Plaka": plaka,
        "Lat": lat,
        "Lon": lon,
        "Durum": None,
        "Derece": derece,
        "DereceERA": 0,
        "Mesafe": 0,
    }


class BusProbeTests(unittest.TestCase):
    def test_parse_geo_point_filters_zero_and_outside_region(self) -> None:
        self.assertIsNone(bp.parse_geo_point("0", "0"))
        self.assertIsNone(bp.parse_geo_point("0.0", "0.0"))
        self.assertIsNone(bp.parse_geo_point(None, "33.36"))
        self.assertIsNone(bp.parse_geo_point("10.0", "20.0"))
        pt = bp.parse_geo_point("35.330225", "33.361363")
        self.assertEqual(pt, bp.GeoPoint(35.330225, 33.361363))

    def test_bearing_and_angle_diff(self) -> None:
        a = bp.GeoPoint(35.3300, 33.3500)
        east = bp.GeoPoint(35.3300, 33.3600)
        north = bp.GeoPoint(35.3400, 33.3500)
        self.assertAlmostEqual(bp.bearing_deg(a, east), 90.0, delta=1.0)
        self.assertAlmostEqual(bp.bearing_deg(a, north), 0.0, delta=1.0)
        self.assertAlmostEqual(bp.angle_diff_deg(350.0, 10.0), 20.0, delta=1e-6)

    def test_parked_bus_inside_radius_does_not_alert(self) -> None:
        target = bp.GeoPoint(35.3302, 33.3614)
        # Bus parked ~100m away with tiny 2m GPS jitter
        records = [
            make_tick(0.0, [bus_item("1", "TJN 559", "35.33100", "33.36140")]),
            make_tick(10.0, [bus_item("1", "TJN 559", "35.33101", "33.36141")]),
            make_tick(20.0, [bus_item("1", "TJN 559", "35.33099", "33.36139")]),
        ]
        summary = bp.analyze_records(records, target=target, radius_m=500.0)
        self.assertEqual(summary["naive_radius_hits"], 3)
        self.assertEqual(summary["smart_approach_alerts"], [])
        self.assertEqual(summary["buses_moved_gt_50m"], 0)

    def test_bus_driving_away_does_not_alert(self) -> None:
        target = bp.GeoPoint(35.3300, 33.3500)
        # Moving east away from target (~36 km/h)
        records = [
            make_tick(0.0, [bus_item("2", "TPF 435", "35.3300", "33.3520", derece=90)]),
            make_tick(20.0, [bus_item("2", "TPF 435", "35.3300", "33.3542", derece=90)]),
            make_tick(40.0, [bus_item("2", "TPF 435", "35.3300", "33.3564", derece=90)]),
        ]
        summary = bp.analyze_records(records, target=target, radius_m=1000.0)
        self.assertGreater(summary["naive_radius_hits"], 0)
        self.assertEqual(summary["smart_approach_alerts"], [])

    def test_bus_approaching_alerts_once_and_resets_after_passing(self) -> None:
        target = bp.GeoPoint(35.3300, 33.3600)
        # Bus starts west (1.1 km away), approaches east at ~36 km/h, then passes past target
        lons = [33.3470, 33.3492, 33.3514, 33.3536, 33.3558, 33.3690, 33.3720]
        records = [
            make_tick(i * 20.0, [bus_item("3", "TPS 469", "35.3300", f"{lon:.5f}", derece=90)])
            for i, lon in enumerate(lons)
        ]
        summary = bp.analyze_records(records, target=target, radius_m=800.0)
        self.assertEqual(len(summary["smart_approach_alerts"]), 1)
        self.assertEqual(summary["smart_approach_alerts"][0]["plaka"], "TPS 469")
        self.assertLess(summary["derece_median_error_deg"]["compass_mod360"], 2.0)

    def test_gate_filters_bus_not_passing_through_gate(self) -> None:
        target = bp.GeoPoint(35.3300, 33.3600)
        gate = bp.GeoPoint(35.3300, 33.3480)
        # Approaches from south instead of west gate
        records = [
            make_tick(0.0, [bus_item("4", "TRU 669", "35.3200", "33.3600")]),
            make_tick(30.0, [bus_item("4", "TRU 669", "35.3240", "33.3600")]),
            make_tick(60.0, [bus_item("4", "TRU 669", "35.3270", "33.3600")]),
        ]
        summary_no_gate = bp.analyze_records(records, target=target, radius_m=800.0)
        summary_with_gate = bp.analyze_records(
            records, target=target, radius_m=800.0, gate=gate, gate_radius_m=300.0
        )
        self.assertEqual(len(summary_no_gate["smart_approach_alerts"]), 1)
        self.assertEqual(len(summary_with_gate["smart_approach_alerts"]), 0)

    def test_gps_teleport_glitch_is_ignored(self) -> None:
        target = bp.GeoPoint(35.3300, 33.3600)
        # Sudden 20 km jump in 5 seconds (~14400 km/h) must not fire alert
        records = [
            make_tick(0.0, [bus_item("5", "TMA 802", "35.3500", "33.1900")]),
            make_tick(5.0, [bus_item("5", "TMA 802", "35.3305", "33.3595")]),
        ]
        summary = bp.analyze_records(records, target=target, radius_m=800.0)
        self.assertEqual(summary["smart_approach_alerts"], [])


if __name__ == "__main__":
    unittest.main()
