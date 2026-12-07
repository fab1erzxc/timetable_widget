#!/usr/bin/env python3
"""
Final University bus tracking diagnostic probe & offline track analyzer.

Discovered from Final Mobile (com.ufu.app) -> servis.e-final.com:
  GET https://servis.e-final.com/service_location.ashx?ID=555
  GET https://servis.e-final.com/service_durak.ashx?ID=555
  GET https://servis.e-final.com/service_route.ashx?plaka=<Plaka>

No Final SIS login or cookie is required.

Usage:
  python bus-tracker/bus_probe.py snapshot
  python bus-tracker/bus_probe.py record --minutes 15 --interval 5 --target 35.3321,33.3215
  python bus-tracker/bus_probe.py analyze bus-tracker/probe_out/<session>/locations.jsonl --target 35.3321,33.3215
"""
from __future__ import annotations

import argparse
import datetime as dt
import json
import math
import os
import statistics
import sys
import time
from dataclasses import dataclass, field
from typing import Any

import requests

# Windows consoles often default to cp1252; keep UTF-8 output safe.
for stream in (sys.stdout, sys.stderr):
    try:
        stream.reconfigure(encoding="utf-8", errors="replace")
    except Exception:
        pass

BASE_URL = "https://servis.e-final.com/"
USER_AGENT = (
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"
)
DEFAULT_CAMPUS = (35.330225, 33.361363)  # FIU Campus from service.aspx
CYPRUS_LAT_RANGE = (34.4, 35.8)
CYPRUS_LON_RANGE = (32.0, 34.8)

MIN_STEP_METERS = 15.0
MAX_REALISTIC_KMH = 140.0
MIN_MOVING_KMH = 5.0
DEFAULT_STALE_SECONDS = 90.0
APPROACH_MAX_ANGLE_DEG = 80.0
CLOSE_STOP_RADIUS_METERS = 250.0


@dataclass(frozen=True)
class GeoPoint:
    lat: float
    lon: float


@dataclass(frozen=True)
class BusReading:
    arac_id: str
    plaka: str
    point: GeoPoint | None
    raw_lat: Any
    raw_lon: Any
    derece: float | None
    derece_era: Any
    durum: Any
    mesafe: Any


@dataclass
class BusTrackState:
    arac_id: str
    plaka: str
    points: list[tuple[float, GeoPoint, float | None]] = field(default_factory=list)
    last_seen_ts: float = 0.0
    last_move_ts: float = 0.0
    last_speed_kmh: float = 0.0
    last_bearing: float | None = None
    total_distance_m: float = 0.0
    update_intervals_s: list[float] = field(default_factory=list)
    alert_state: str = "IDLE"  # IDLE -> APPROACHING -> NOTIFIED -> PASSED

    def push(self, ts: float, reading: BusReading) -> dict[str, Any]:
        """Update track state with a new reading and return movement metrics."""
        self.plaka = reading.plaka or self.plaka
        self.last_seen_ts = ts
        pt = reading.point
        if pt is None:
            return {"valid": False, "moved": False, "moving": False}

        if not self.points:
            self.points.append((ts, pt, reading.derece))
            self.last_move_ts = ts
            return {"valid": True, "moved": False, "moving": False, "point": pt}

        prev_ts, prev_pt, _ = self.points[-1]
        step_m = haversine_m(prev_pt, pt)
        dt_s = max(0.001, ts - prev_ts)

        moved = False
        if step_m >= 1.0:
            speed_kmh = (step_m / dt_s) * 3.6
            if speed_kmh <= MAX_REALISTIC_KMH:
                if step_m >= MIN_STEP_METERS:
                    moved = True
                    self.update_intervals_s.append(dt_s)
                    self.last_move_ts = ts
                    self.last_speed_kmh = speed_kmh
                    self.last_bearing = bearing_deg(prev_pt, pt)
                    self.total_distance_m += step_m
                    self.points.append((ts, pt, reading.derece))
            else:
                # Ignore impossible GPS jump, keep previous point as anchor.
                return {
                    "valid": True,
                    "moved": False,
                    "moving": False,
                    "glitch_kmh": speed_kmh,
                    "point": pt,
                }

        age_since_move = ts - self.last_move_ts
        is_moving = (
            len(self.points) >= 2
            and age_since_move <= DEFAULT_STALE_SECONDS
            and self.last_speed_kmh >= MIN_MOVING_KMH
        )
        return {
            "valid": True,
            "moved": moved,
            "moving": is_moving,
            "point": pt,
            "speed_kmh": self.last_speed_kmh if is_moving else 0.0,
            "bearing": self.last_bearing,
            "age_since_move_s": age_since_move,
        }


def haversine_m(a: GeoPoint, b: GeoPoint) -> float:
    """Great-circle distance in meters between two WGS84 points."""
    r = 6_371_000.0
    lat1, lon1 = math.radians(a.lat), math.radians(a.lon)
    lat2, lon2 = math.radians(b.lat), math.radians(b.lon)
    dlat = lat2 - lat1
    dlon = lon2 - lon1
    h = math.sin(dlat / 2) ** 2 + math.cos(lat1) * math.cos(lat2) * math.sin(dlon / 2) ** 2
    return 2.0 * r * math.asin(min(1.0, math.sqrt(h)))


def bearing_deg(a: GeoPoint, b: GeoPoint) -> float:
    """Initial compass bearing in degrees [0, 360) from a to b."""
    lat1, lat2 = math.radians(a.lat), math.radians(b.lat)
    dlon = math.radians(b.lon - a.lon)
    x = math.sin(dlon) * math.cos(lat2)
    y = math.cos(lat1) * math.sin(lat2) - math.sin(lat1) * math.cos(lat2) * math.cos(dlon)
    return (math.degrees(math.atan2(x, y)) + 360.0) % 360.0


def angle_diff_deg(a: float, b: float) -> float:
    """Smallest angular difference in degrees [0, 180]."""
    diff = abs((a - b) % 360.0)
    return diff if diff <= 180.0 else 360.0 - diff


def parse_geo_point(raw_lat: Any, raw_lon: Any) -> GeoPoint | None:
    """Parse lat/lon strings and reject zero or out-of-region coordinates."""
    try:
        lat = float(str(raw_lat).strip().replace(",", "."))
        lon = float(str(raw_lon).strip().replace(",", "."))
    except (TypeError, ValueError):
        return None
    if not (math.isfinite(lat) and math.isfinite(lon)):
        return None
    if lat == 0.0 and lon == 0.0:
        return None
    if not (CYPRUS_LAT_RANGE[0] <= lat <= CYPRUS_LAT_RANGE[1]):
        return None
    if not (CYPRUS_LON_RANGE[0] <= lon <= CYPRUS_LON_RANGE[1]):
        return None
    return GeoPoint(lat=lat, lon=lon)


def parse_bus_reading(item: dict[str, Any]) -> BusReading:
    """Convert raw service_location.ashx item into a normalized BusReading."""
    raw_derece = item.get("Derece")
    derece: float | None = None
    if raw_derece is not None:
        try:
            derece = float(raw_derece)
        except (TypeError, ValueError):
            derece = None
    return BusReading(
        arac_id=str(item.get("AracID") or "").strip(),
        plaka=str(item.get("Plaka") or "").strip(),
        point=parse_geo_point(item.get("Lat"), item.get("Lon")),
        raw_lat=item.get("Lat"),
        raw_lon=item.get("Lon"),
        derece=derece,
        derece_era=item.get("DereceERA"),
        durum=item.get("Durum"),
        mesafe=item.get("Mesafe"),
    )


def parse_target_arg(raw: str | None) -> GeoPoint:
    """Parse 'lat,lon' CLI string into GeoPoint, falling back to campus."""
    if not raw:
        return GeoPoint(*DEFAULT_CAMPUS)
    parts = [p.strip() for p in raw.split(",")]
    if len(parts) != 2:
        raise argparse.ArgumentTypeError("Target must be 'lat,lon', e.g. 35.3321,33.3215")
    try:
        return GeoPoint(lat=float(parts[0]), lon=float(parts[1]))
    except ValueError as exc:
        raise argparse.ArgumentTypeError(f"Invalid target coordinates: {raw}") from exc


def parse_plates_arg(raw: str | None) -> set[str]:
    """Parse comma-separated license plates into normalized uppercase set."""
    if not raw:
        return set()
    return {p.strip().upper() for p in raw.split(",") if p.strip()}


def evaluate_approach(
    track: BusTrackState,
    target: GeoPoint,
    radius_m: float,
    gate: GeoPoint | None = None,
    gate_radius_m: float = 500.0,
) -> dict[str, Any]:
    """Evaluate whether a moving bus is approaching target (and optionally passed gate)."""
    if not track.points:
        return {"in_radius": False, "approaching": False, "dist_m": None}

    _, curr_pt, _ = track.points[-1]
    dist_curr = haversine_m(curr_pt, target)
    in_radius = dist_curr <= radius_m

    if len(track.points) < 2 or track.last_bearing is None:
        return {
            "in_radius": in_radius,
            "approaching": False,
            "dist_m": dist_curr,
            "reason": "insufficient_movement",
        }

    _, prev_pt, _ = track.points[-2]
    dist_prev = haversine_m(prev_pt, target)
    is_moving = (
        track.last_seen_ts - track.last_move_ts <= DEFAULT_STALE_SECONDS
        and track.last_speed_kmh >= MIN_MOVING_KMH
    )
    if not is_moving:
        return {
            "in_radius": in_radius,
            "approaching": False,
            "dist_m": dist_curr,
            "reason": "stationary_or_stale",
        }

    closing = dist_curr < dist_prev
    angle_to_target = angle_diff_deg(track.last_bearing, bearing_deg(curr_pt, target))
    aligned = angle_to_target <= APPROACH_MAX_ANGLE_DEG or dist_curr <= CLOSE_STOP_RADIUS_METERS

    passed_gate = True
    if gate is not None:
        passed_gate = any(haversine_m(pt, gate) <= gate_radius_m for _, pt, _ in track.points)

    approaching = in_radius and closing and aligned and passed_gate
    eta_min = None
    if track.last_speed_kmh > 0:
        speed_mps = track.last_speed_kmh / 3.6
        eta_min = (dist_curr / speed_mps) / 60.0

    return {
        "in_radius": in_radius,
        "approaching": approaching,
        "closing": closing,
        "aligned": aligned,
        "passed_gate": passed_gate,
        "angle_delta_deg": angle_to_target,
        "dist_m": dist_curr,
        "eta_min": eta_min,
    }


def format_distance(meters: float | None) -> str:
    if meters is None:
        return "?"
    if meters < 1000:
        return f"{int(round(meters))} м"
    return f"{meters / 1000.0:.2f} км"


def fetch_json(
    session: requests.Session, path: str, params: dict[str, Any] | None = None
) -> tuple[int, float, Any]:
    """Fetch JSON from servis.e-final.com and return (status_code, latency_ms, payload)."""
    started = time.perf_counter()
    resp = session.get(BASE_URL + path.lstrip("/"), params=params, timeout=15)
    latency_ms = (time.perf_counter() - started) * 1000.0
    try:
        payload = resp.json()
    except ValueError:
        payload = {"raw": resp.text[:500]}
    return resp.status_code, latency_ms, payload


def check_aux_endpoints(
    session: requests.Session,
    plakas: list[str],
    check_durak: bool = True,
) -> dict[str, Any]:
    """Check service_durak.ashx and service_route.ashx for given plates."""
    out: dict[str, Any] = {"durak": None, "routes": {}}
    if check_durak:
        try:
            code, ms, data = fetch_json(session, "service_durak.ashx", {"ID": 555})
            out["durak"] = {
                "status": code,
                "latency_ms": round(ms, 1),
                "count": len(data) if isinstance(data, list) else None,
                "sample": data[:3] if isinstance(data, list) else data,
            }
        except Exception as exc:
            out["durak"] = {"error": str(exc)}

    for plaka in plakas:
        try:
            code, ms, data = fetch_json(session, "service_route.ashx", {"plaka": plaka})
            out["routes"][plaka] = {
                "status": code,
                "latency_ms": round(ms, 1),
                "count": len(data) if isinstance(data, list) else None,
                "sample": data[:3] if isinstance(data, list) else data,
            }
        except Exception as exc:
            out["routes"][plaka] = {"error": str(exc)}
    return out


def load_jsonl(path: str) -> list[dict[str, Any]]:
    records: list[dict[str, Any]] = []
    with open(path, "r", encoding="utf-8") as fh:
        for line in fh:
            line = line.strip()
            if line:
                records.append(json.loads(line))
    return records


def analyze_records(
    records: list[dict[str, Any]],
    target: GeoPoint,
    radius_m: float,
    gate: GeoPoint | None = None,
    gate_radius_m: float = 500.0,
    aux_checks: list[dict[str, Any]] | None = None,
) -> dict[str, Any]:
    """Analyze recorded location polls and produce structured diagnostics."""
    tracks: dict[str, BusTrackState] = {}
    errors: list[dict[str, Any]] = []
    latencies: list[float] = []
    non_empty_durum: list[Any] = []
    non_zero_era: list[Any] = []
    non_zero_mesafe: list[Any] = []
    invalid_coord_plates: set[str] = set()
    derece_errors: dict[str, list[float]] = {
        "compass_mod360": [],
        "negated_mod360": [],
        "math_ccw_east": [],
    }

    naive_triggers: list[dict[str, Any]] = []
    smart_triggers: list[dict[str, Any]] = []
    min_dist_by_bus: dict[str, float] = {}
    bus_bboxes: dict[str, list[float]] = {}

    for rec in records:
        if "error" in rec:
            errors.append(rec)
            continue
        ts = float(rec["epoch_s"])
        if "latency_ms" in rec:
            latencies.append(float(rec["latency_ms"]))
        buses = rec.get("buses") or []
        for item in buses:
            reading = parse_bus_reading(item)
            if not reading.arac_id:
                continue
            if reading.durum is not None:
                non_empty_durum.append((reading.plaka, reading.durum))
            if reading.derece_era not in (None, 0):
                non_zero_era.append((reading.plaka, reading.derece_era))
            if reading.mesafe not in (None, 0):
                non_zero_mesafe.append((reading.plaka, reading.mesafe))

            track = tracks.setdefault(
                reading.arac_id,
                BusTrackState(arac_id=reading.arac_id, plaka=reading.plaka),
            )
            metrics = track.push(ts, reading)
            pt: GeoPoint | None = metrics.get("point")
            if pt is None:
                invalid_coord_plates.add(reading.plaka or reading.arac_id)
                continue

            bbox = bus_bboxes.get(reading.arac_id)
            if bbox is None:
                bus_bboxes[reading.arac_id] = [pt.lat, pt.lat, pt.lon, pt.lon]
            else:
                bbox[0] = min(bbox[0], pt.lat)
                bbox[1] = max(bbox[1], pt.lat)
                bbox[2] = min(bbox[2], pt.lon)
                bbox[3] = max(bbox[3], pt.lon)

            if metrics.get("moved") and track.last_bearing is not None and reading.derece is not None:
                b = track.last_bearing
                d = reading.derece
                derece_errors["compass_mod360"].append(angle_diff_deg(b, d % 360.0))
                derece_errors["negated_mod360"].append(angle_diff_deg(b, (-d) % 360.0))
                derece_errors["math_ccw_east"].append(angle_diff_deg(b, (90.0 - d) % 360.0))

            ev = evaluate_approach(track, target, radius_m, gate=gate, gate_radius_m=gate_radius_m)
            dist_m = ev["dist_m"]
            if dist_m is not None:
                prev_min = min_dist_by_bus.get(reading.arac_id)
                if prev_min is None or dist_m < prev_min:
                    min_dist_by_bus[reading.arac_id] = dist_m

            if ev["in_radius"]:
                naive_triggers.append(
                    {
                        "ts": rec.get("iso"),
                        "plaka": track.plaka,
                        "dist_m": round(dist_m, 1),
                        "speed_kmh": round(metrics.get("speed_kmh", 0.0), 1),
                    }
                )

            if ev["approaching"] and track.alert_state in ("IDLE", "PASSED"):
                track.alert_state = "NOTIFIED"
                smart_triggers.append(
                    {
                        "ts": rec.get("iso"),
                        "plaka": track.plaka,
                        "dist_m": round(dist_m, 1),
                        "speed_kmh": round(metrics.get("speed_kmh", 0.0), 1),
                        "eta_min": round(ev["eta_min"], 1) if ev.get("eta_min") else None,
                    }
                )
            elif not ev["in_radius"] and track.alert_state == "NOTIFIED":
                track.alert_state = "PASSED"

    all_intervals = [s for t in tracks.values() for s in t.update_intervals_s]
    moving_buses = [t for t in tracks.values() if t.total_distance_m >= 50.0]
    moving_buses.sort(key=lambda t: t.total_distance_m, reverse=True)

    derece_summary = {
        k: round(statistics.median(v), 1) if v else None for k, v in derece_errors.items()
    }

    bus_rows = []
    for t in sorted(tracks.values(), key=lambda x: min_dist_by_bus.get(x.arac_id, 9e9)):
        bus_rows.append(
            {
                "arac_id": t.arac_id,
                "plaka": t.plaka,
                "fixes": len(t.points),
                "distance_m": round(t.total_distance_m, 1),
                "median_tick_s": round(statistics.median(t.update_intervals_s), 1)
                if t.update_intervals_s
                else None,
                "min_dist_to_target_m": round(min_dist_by_bus[t.arac_id], 1)
                if t.arac_id in min_dist_by_bus
                else None,
                "bbox": [round(x, 5) for x in bus_bboxes[t.arac_id]]
                if t.arac_id in bus_bboxes
                else None,
            }
        )

    return {
        "polls_total": len(records),
        "polls_ok": len(records) - len(errors),
        "errors_count": len(errors),
        "latency_median_ms": round(statistics.median(latencies), 1) if latencies else None,
        "latency_max_ms": round(max(latencies), 1) if latencies else None,
        "buses_seen": len(tracks),
        "buses_moved_gt_50m": len(moving_buses),
        "invalid_coord_plates": sorted(invalid_coord_plates),
        "tracker_interval_median_s": round(statistics.median(all_intervals), 1)
        if all_intervals
        else None,
        "tracker_interval_min_s": round(min(all_intervals), 1) if all_intervals else None,
        "non_empty_durum_count": len(non_empty_durum),
        "non_zero_derece_era_count": len(non_zero_era),
        "non_zero_mesafe_count": len(non_zero_mesafe),
        "derece_median_error_deg": derece_summary,
        "naive_radius_hits": len(naive_triggers),
        "smart_approach_alerts": smart_triggers,
        "target": {"lat": target.lat, "lon": target.lon, "radius_m": radius_m},
        "aux_checks": aux_checks or [],
        "buses": bus_rows,
    }


def render_report_md(summary: dict[str, Any]) -> str:
    """Format analysis summary as Markdown report."""
    t = summary["target"]
    med_ms = summary["latency_median_ms"]
    max_ms = summary["latency_max_ms"]
    tick_med = summary["tracker_interval_median_s"]
    tick_min = summary["tracker_interval_min_s"]
    lines = [
        "# Отчёт проверки автобусов Final (`servis.e-final.com`)",
        "",
        f"* Опросов: **{summary['polls_ok']}/{summary['polls_total']}** "
        f"(ошибок: {summary['errors_count']})",
        f"* Задержка HTTP: медиана **{med_ms if med_ms is not None else '—'} мс**, "
        f"макс **{max_ms if max_ms is not None else '—'} мс**",
        f"* Уникальных машин: **{summary['buses_seen']}**, "
        f"реально сдвинулись (>50 м): **{summary['buses_moved_gt_50m']}**",
        f"* Битые/нулевые координаты: `{', '.join(summary['invalid_coord_plates']) or 'нет'}`",
        f"* Реальный интервал обновления координат (медиана / мин): "
        f"**{f'{tick_med} с' if tick_med is not None else '—'}** / "
        f"**{f'{tick_min} с' if tick_min is not None else '—'}**",
        f"* Непустые поля `Durum` / `DereceERA` / `Mesafe`: "
        f"`{summary['non_empty_durum_count']}` / "
        f"`{summary['non_zero_derece_era_count']}` / "
        f"`{summary['non_zero_mesafe_count']}`",
        f"* Ошибка `Derece` относительно реального курса (медиана, чем меньше — тем точнее): "
        f"`{json.dumps(summary['derece_median_error_deg'])}`",
        "",
        f"## Цель: `({t['lat']}, {t['lon']})`, радиус `{t['radius_m']} м`",
        f"* Наивный круг (срабатываний на каждом тике): **{summary['naive_radius_hits']}**",
        f"* Умный детектор (движение + сближение, 1 алерт на подход): "
        f"**{len(summary['smart_approach_alerts'])}**",
    ]
    if summary["smart_approach_alerts"]:
        lines.append("")
        lines.append("### События подхода")
        for a in summary["smart_approach_alerts"]:
            lines.append(
                f"- `{a['ts']}` **{a['plaka']}** — {format_distance(a['dist_m'])}, "
                f"{a['speed_kmh']} км/ч (ETA ~{a['eta_min']} мин)"
            )

    if summary["aux_checks"]:
        lines.append("")
        lines.append("## Проверки `service_durak.ashx` и `service_route.ashx`")
        for chk in summary["aux_checks"]:
            durak = chk.get("durak")
            routes = chk.get("routes") or {}
            non_empty_routes = [k for k, v in routes.items() if (v.get("count") or 0) > 0]
            lines.append(
                f"- `{chk.get('when')}`: durak={durak}, "
                f"проверено маршрутов={len(routes)}, непустых={non_empty_routes or 'нет'}"
            )

    lines.extend(
        [
            "",
            "## Сводка по машинам (от ближайшей к цели)",
            "",
            "| Plaka | AracID | Фиксов | Путь | Тик (мед.) | Мин. до цели |",
            "|---|---|---:|---:|---:|---:|",
        ]
    )
    for b in summary["buses"]:
        tick = f"{b['median_tick_s']} с" if b["median_tick_s"] is not None else "—"
        lines.append(
            f"| {b['plaka']} | {b['arac_id']} | {b['fixes']} | "
            f"{format_distance(b['distance_m'])} | {tick} | "
            f"{format_distance(b['min_dist_to_target_m'])} |"
        )
    return "\n".join(lines) + "\n"


def run_snapshot(args: argparse.Namespace) -> int:
    target = parse_target_arg(args.target)
    plates = parse_plates_arg(args.plates)
    session = requests.Session()
    session.headers["User-Agent"] = USER_AGENT

    code, ms, data = fetch_json(session, "service_location.ashx", {"ID": 555})
    print(f"HTTP {code} ({ms:.0f} ms)")
    if code >= 400 or not isinstance(data, list):
        print("Unexpected payload:", data)
        return 2

    rows: list[tuple[float, BusReading]] = []
    invalid: list[str] = []
    for item in data:
        reading = parse_bus_reading(item)
        if plates and reading.plaka.upper() not in plates:
            continue
        if reading.point is None:
            invalid.append(reading.plaka or reading.arac_id)
            continue
        rows.append((haversine_m(reading.point, target), reading))

    rows.sort(key=lambda pair: pair[0])
    print(f"Машин всего: {len(data)}, валидных GPS: {len(rows)}, битых/0: {invalid or 'нет'}")
    print(f"Цель: ({target.lat:.5f}, {target.lon:.5f})")
    for dist_m, r in rows:
        print(
            f"  {r.plaka:<8} id={r.arac_id}  "
            f"до цели={format_distance(dist_m):<9} "
            f"({r.point.lat:.5f}, {r.point.lon:.5f})  "
            f"Derece={r.derece} Durum={r.durum}"
        )
    return 0


def run_record(args: argparse.Namespace) -> int:
    target = parse_target_arg(args.target)
    gate = parse_target_arg(args.gate) if args.gate else None
    plates = parse_plates_arg(args.plates)

    stamp = dt.datetime.now().strftime("%Y%m%d-%H%M%S")
    out_dir = os.path.join(args.out, stamp)
    os.makedirs(out_dir, exist_ok=True)
    jsonl_path = os.path.join(out_dir, "locations.jsonl")

    session = requests.Session()
    session.headers["User-Agent"] = USER_AGENT

    print(f"Запись в {os.path.abspath(out_dir)}")
    print(
        f"Цель: ({target.lat:.5f}, {target.lon:.5f}), радиус={args.radius:.0f} м, "
        f"шаг={args.interval} с, длительность={args.minutes} мин"
    )
    if gate:
        print(f"Ворота подхода: ({gate.lat:.5f}, {gate.lon:.5f}), радиус={args.gate_radius:.0f} м")
    print("Нажмите Ctrl+C в любой момент — собранные данные и отчёт сохранятся.\n")

    records: list[dict[str, Any]] = []
    tracks: dict[str, BusTrackState] = {}
    aux_checks: list[dict[str, Any]] = []
    checked_moving_routes: set[str] = set()

    end_monotonic = time.monotonic() + args.minutes * 60.0

    try:
        with open(jsonl_path, "a", encoding="utf-8") as log_fh:
            first_tick = True
            while time.monotonic() < end_monotonic:
                tick_started = time.monotonic()
                now = dt.datetime.now()
                epoch_s = time.time()
                iso = now.strftime("%H:%M:%S")

                try:
                    code, ms, data = fetch_json(session, "service_location.ashx", {"ID": 555})
                    if code >= 400 or not isinstance(data, list):
                        raise RuntimeError(f"HTTP {code}: {str(data)[:200]}")

                    rec = {
                        "epoch_s": epoch_s,
                        "iso": now.isoformat(timespec="seconds"),
                        "latency_ms": round(ms, 1),
                        "buses": data,
                    }
                    log_fh.write(json.dumps(rec, ensure_ascii=False) + "\n")
                    log_fh.flush()
                    records.append(rec)

                    if first_tick:
                        first_tick = False
                        all_plakas = [
                            str(x.get("Plaka") or "").strip()
                            for x in data
                            if x.get("Plaka")
                        ]
                        chk = check_aux_endpoints(session, all_plakas, check_durak=True)
                        chk["when"] = f"start ({iso})"
                        aux_checks.append(chk)

                    valid_cnt = 0
                    moving_items: list[str] = []
                    newly_moving_plakas: list[str] = []

                    for item in data:
                        r = parse_bus_reading(item)
                        if not r.arac_id:
                            continue
                        if plates and r.plaka.upper() not in plates:
                            continue
                        track = tracks.setdefault(
                            r.arac_id, BusTrackState(arac_id=r.arac_id, plaka=r.plaka)
                        )
                        metrics = track.push(epoch_s, r)
                        if not metrics.get("valid"):
                            continue
                        valid_cnt += 1
                        if metrics.get("moving"):
                            ev = evaluate_approach(
                                track,
                                target,
                                args.radius,
                                gate=gate,
                                gate_radius_m=args.gate_radius,
                            )
                            tag = (
                                f"{r.plaka}({format_distance(ev['dist_m'])},"
                                f"{metrics['speed_kmh']:.0f}км/ч"
                                + (",СБЛИЖ!" if ev["approaching"] else "")
                                + ")"
                            )
                            moving_items.append(tag)
                            if r.plaka and r.plaka not in checked_moving_routes:
                                checked_moving_routes.add(r.plaka)
                                newly_moving_plakas.append(r.plaka)
                            if ev["approaching"] and track.alert_state in ("IDLE", "PASSED"):
                                track.alert_state = "NOTIFIED"
                                print(
                                    f"\a>>> [{iso}] ПОДЪЕЗЖАЕТ {r.plaka}: "
                                    f"{format_distance(ev['dist_m'])}, "
                                    f"{metrics['speed_kmh']:.0f} км/ч, "
                                    f"ETA ~{ev['eta_min']:.1f} мин"
                                )
                            elif not ev["in_radius"] and track.alert_state == "NOTIFIED":
                                track.alert_state = "PASSED"

                    if newly_moving_plakas and len(aux_checks) < 6:
                        chk = check_aux_endpoints(
                            session, newly_moving_plakas[:4], check_durak=False
                        )
                        chk["when"] = f"moving ({iso})"
                        aux_checks.append(chk)

                    moving_str = ", ".join(moving_items[:4]) if moving_items else "нет"
                    if len(moving_items) > 4:
                        moving_str += f" (+{len(moving_items) - 4})"
                    print(
                        f"[{iso}] ok ({ms:.0f}ms) | валидных={valid_cnt}/{len(data)} | "
                        f"движутся ({len(moving_items)}): {moving_str}"
                    )
                except Exception as exc:
                    err_rec = {
                        "epoch_s": epoch_s,
                        "iso": now.isoformat(timespec="seconds"),
                        "error": str(exc),
                    }
                    log_fh.write(json.dumps(err_rec, ensure_ascii=False) + "\n")
                    log_fh.flush()
                    records.append(err_rec)
                    print(f"[{iso}] ОШИБКА: {exc}", file=sys.stderr)

                remaining = end_monotonic - time.monotonic()
                if remaining <= 0:
                    break
                sleep_s = args.interval - (time.monotonic() - tick_started)
                if sleep_s > 0:
                    time.sleep(min(sleep_s, remaining))
    except KeyboardInterrupt:
        print("\nОстановлено пользователем — строю отчёт…")

    summary = analyze_records(
        records,
        target=target,
        radius_m=args.radius,
        gate=gate,
        gate_radius_m=args.gate_radius,
        aux_checks=aux_checks,
    )
    with open(os.path.join(out_dir, "summary.json"), "w", encoding="utf-8") as fh:
        json.dump(summary, fh, ensure_ascii=False, indent=2)
    report_md = render_report_md(summary)
    report_path = os.path.join(out_dir, "report.md")
    with open(report_path, "w", encoding="utf-8") as fh:
        fh.write(report_md)

    print("\n" + report_md)
    print(f"Сохранено: {os.path.abspath(report_path)}")
    return 0


def run_analyze(args: argparse.Namespace) -> int:
    target = parse_target_arg(args.target)
    gate = parse_target_arg(args.gate) if args.gate else None
    path = args.input
    if os.path.isdir(path):
        path = os.path.join(path, "locations.jsonl")
    records = load_jsonl(path)
    summary = analyze_records(
        records,
        target=target,
        radius_m=args.radius,
        gate=gate,
        gate_radius_m=args.gate_radius,
    )
    report_md = render_report_md(summary)
    print(report_md)
    if args.save_report:
        out_path = os.path.join(os.path.dirname(path) or ".", "report_reanalyzed.md")
        with open(out_path, "w", encoding="utf-8") as fh:
            fh.write(report_md)
        print(f"Сохранено: {os.path.abspath(out_path)}")
    return 0


def build_parser() -> argparse.ArgumentParser:
    default_out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "probe_out")
    parser = argparse.ArgumentParser(
        description="Final University bus probe (servis.e-final.com)"
    )
    sub = parser.add_subparsers(dest="command", required=True)

    p_snap = sub.add_parser("snapshot", help="Single snapshot of all buses")
    p_snap.add_argument("--target", help="Target lat,lon (default: FIU campus)")
    p_snap.add_argument("--plates", help="Comma-separated Plaka filter")

    p_rec = sub.add_parser("record", help="Record live bus positions and check approach alerts")
    p_rec.add_argument("--minutes", type=float, default=15.0, help="Duration in minutes (default: 15)")
    p_rec.add_argument("--interval", type=float, default=5.0, help="Poll interval in seconds (default: 5)")
    p_rec.add_argument("--target", help="Target stop lat,lon (default: FIU campus)")
    p_rec.add_argument("--radius", type=float, default=800.0, help="Alert radius in meters (default: 800)")
    p_rec.add_argument("--gate", help="Optional upstream gate lat,lon")
    p_rec.add_argument("--gate-radius", type=float, default=500.0, help="Gate radius in meters (default: 500)")
    p_rec.add_argument("--plates", help="Comma-separated Plaka filter")
    p_rec.add_argument("--out", default=default_out, help="Output base directory")

    p_ana = sub.add_parser("analyze", help="Re-analyze a saved locations.jsonl offline")
    p_ana.add_argument("input", help="Path to locations.jsonl or session directory")
    p_ana.add_argument("--target", help="Target stop lat,lon (default: FIU campus)")
    p_ana.add_argument("--radius", type=float, default=800.0, help="Alert radius in meters (default: 800)")
    p_ana.add_argument("--gate", help="Optional upstream gate lat,lon")
    p_ana.add_argument("--gate-radius", type=float, default=500.0, help="Gate radius in meters (default: 500)")
    p_ana.add_argument("--save-report", action="store_true", help="Write report_reanalyzed.md next to input")

    return parser


def main() -> int:
    parser = build_parser()
    args = parser.parse_args()
    if args.command == "snapshot":
        return run_snapshot(args)
    if args.command == "record":
        return run_record(args)
    if args.command == "analyze":
        return run_analyze(args)
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
