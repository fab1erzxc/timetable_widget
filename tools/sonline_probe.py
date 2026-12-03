#!/usr/bin/env python3
"""
Sonline Pro API probe.

Verifies the internal mobile API discovered from the 1.3.8 Flutter build:
  POST login {login, password}
  GET  places
  GET  get_global_data?place_id=
  GET  timeline_get_day_data?place_id=&date_from=&date_to=

Usage:
  python sonline_probe.py --login you@example.com
  python sonline_probe.py --login you@example.com --password 'secret' --place-id 123
  python sonline_probe.py --token <token> --place-id 123

The password is requested interactively if omitted. Raw responses are written
to ./probe_out/<timestamp>/ for inspection.
"""
from __future__ import annotations

import argparse
import datetime as dt
import getpass
import json
import os
import sys
from typing import Any

import requests

# Windows consoles often default to cp1252; make Russian output and arrows safe.
for stream in (sys.stdout, sys.stderr):
    try:
        stream.reconfigure(encoding="utf-8", errors="replace")
    except Exception:
        pass

BASE = "https://api.sonline.su/v3/"
BASE_HEADERS = {
    "app": "sonlinepro",
    "min-version": "1.0.96",
    "Accept": "application/json",
}


class ApiError(RuntimeError):
    def __init__(self, status: int, code: str, message: str, payload: Any):
        super().__init__(f"HTTP {status} [{code}] {message}")
        self.status = status
        self.code = code
        self.payload = payload


def call(
    method: str,
    path: str,
    *,
    token: str | None = None,
    params: dict[str, Any] | None = None,
    body: dict[str, Any] | None = None,
) -> dict[str, Any]:
    url = BASE + path.lstrip("/")
    headers = dict(BASE_HEADERS)
    if token:
        headers["token"] = token

    response = requests.request(
        method, url, params=params, json=body, headers=headers, timeout=40
    )
    try:
        payload = response.json()
    except ValueError:
        payload = {"raw": response.text[:2000]}

    code = payload.get("code", "") if isinstance(payload, dict) else ""
    message = payload.get("message", "") if isinstance(payload, dict) else ""
    if not response.ok or (isinstance(payload, dict) and payload.get("result") == "error"):
        raise ApiError(response.status_code, code, message, payload)
    return payload


def mask(value: str) -> str:
    if len(value) <= 10:
        return value[:3] + "…"
    return value[:6] + "…" + value[-4:]


def main() -> int:
    parser = argparse.ArgumentParser(description="Probe the Sonline Pro mobile API")
    parser.add_argument("--login", help="Sonline login (email/phone)")
    parser.add_argument("--password", help="Sonline password (prompted if omitted)")
    parser.add_argument("--token", help="Existing access token (skip login)")
    parser.add_argument("--place-id", type=int, default=0, help="Salon id (default: first)")
    parser.add_argument("--date", help="Date yyyy-MM-dd (default: today)")
    parser.add_argument("--days", type=int, default=2, help="How many days to fetch (default: 2)")
    parser.add_argument("--staff-id", type=int, default=0, help="Only this employee id")
    parser.add_argument("--only-mine", action="store_true", help="Only the logged-in master's orders")
    parser.add_argument("--out", default="probe_out", help="Output directory")
    args = parser.parse_args()

    if not args.token and not args.login:
        parser.error("Provide --login or --token")

    stamp = dt.datetime.now().strftime("%Y%m%d-%H%M%S")
    out_dir = os.path.join(args.out, stamp)
    os.makedirs(out_dir, exist_ok=True)

    def save(name: str, payload: Any) -> None:
        with open(os.path.join(out_dir, name), "w", encoding="utf-8") as fh:
            json.dump(payload, fh, ensure_ascii=False, indent=2)

    token = args.token
    user: dict[str, Any] = {}

    try:
        if not token:
            password = args.password
            if password is None:
                password = getpass.getpass("Sonline password: ")
            print(f"→ POST login as {args.login} …")
            login_payload = call(
                "POST",
                "login",
                body={"login": args.login, "password": password},
            )
            save("login.json", login_payload)
            user = login_payload.get("data") or {}
            token = user.get("token") or ""
            if not token:
                print("✗ Login succeeded but no token was returned", file=sys.stderr)
                return 2
            print(
                "✓ Logged in:",
                f"id={user.get('id')}",
                f"login={user.get('login')}",
                f"name={user.get('name')}",
                f"staff_id={user.get('staff_id')}",
                f"is_master={user.get('is_master')}",
                f"token={mask(token)}",
            )

        print("→ GET places …")
        places_payload = call("GET", "places", token=token)
        save("places.json", places_payload)
        data = places_payload.get("data") or {}
        places = data.get("places") if isinstance(data, dict) else data
        places = places or []
        print(f"✓ Places: {len(places)}")
        for place in places:
            print(f"   {place.get('id')}: {place.get('title')} — {place.get('address', '')}")

        place_id = args.place_id or (places[0].get("id") if places else 0)
        if not place_id:
            print("✗ No salon id available", file=sys.stderr)
            return 3
        print(f"→ Using place_id={place_id}")

        print("→ GET get_global_data …")
        try:
            global_payload = call(
                "GET", "get_global_data", token=token, params={"place_id": place_id}
            )
            save("global_data.json", global_payload)
            gdata = global_payload.get("data") or {}
            employees = {e.get("id"): e.get("name") for e in gdata.get("employees", [])}
            services = {s.get("id"): s.get("name") for s in gdata.get("services", [])}
            statuses = {
                s.get("id"): s.get("name")
                for s in (gdata.get("place") or {}).get("orders_custom_statuses", [])
            }
            print(
                f"✓ Global data: {len(employees)} employees, "
                f"{len(services)} services, {len(statuses)} custom statuses"
            )
        except ApiError as error:
            print(f"! get_global_data failed ({error}); continuing without names")
            employees, services, statuses = {}, {}, {}

        start = dt.date.fromisoformat(args.date) if args.date else dt.date.today()
        staff_id = args.staff_id or 0
        if args.only_mine and not staff_id:
            staff_id = int(user.get("staff_id") or 0)
        if staff_id:
            print(f"→ Filtering orders by employee id={staff_id}")

        for offset in range(max(1, args.days)):
            day = start + dt.timedelta(days=offset)
            print(f"→ GET timeline_get_day_data {day} …")
            timeline_payload = call(
                "GET",
                "timeline_get_day_data",
                token=token,
                params={
                    "place_id": place_id,
                    "date_from": day.isoformat(),
                    "date_to": day.isoformat(),
                },
            )
            save(f"timeline-{day.isoformat()}.json", timeline_payload)

            day_data = timeline_payload.get("data") or []
            if isinstance(day_data, dict):
                day_data = [day_data]

            employees_today: list[dict[str, Any]] = []
            for day_obj in day_data:
                employees_today.extend(day_obj.get("employees") or [])

            staff_filter = staff_id or 0
            total = 0
            print(f"✓ {day}: days={len(day_data)}, employees={len(employees_today)}")
            for employee in employees_today:
                emp_id = employee.get("id")
                emp_key = int(emp_id) if str(emp_id).isdigit() else emp_id
                emp_name = employees.get(emp_key, f"employee {emp_id}")
                orders = employee.get("orders") or []
                for order in orders:
                    info_raw = order.get("info") or []
                    if isinstance(info_raw, list):
                        info = info_raw[0] if info_raw else {}
                    else:
                        info = info_raw
                    services_order = order.get("services_order") or {}
                    source = services_order or info

                    order_emp = None
                    order_employees = order.get("employees") or []
                    if order_employees and isinstance(order_employees[0], dict):
                        order_emp = order_employees[0].get("id")
                    if staff_filter and str(order_emp or emp_id) != str(staff_filter):
                        continue
                    total += 1

                    client = (order.get("client") or {}).get("name") or "(no client)"
                    service_names = []
                    price = 0
                    for service in order.get("services") or []:
                        sid = service.get("id")
                        service_names.append(services.get(sid, f"service {sid}"))
                        try:
                            price += float(service.get("price_manual") or 0)
                        except (TypeError, ValueError):
                            pass

                    status = source.get("status", info.get("status"))
                    status_name = None
                    try:
                        status_name = statuses.get(int(status))
                    except (TypeError, ValueError):
                        pass

                    raw_sum = source.get("discount_price")
                    try:
                        sum_value = float(raw_sum) if raw_sum not in (None, "") else price
                    except (TypeError, ValueError):
                        sum_value = price

                    print(
                        f"   {source.get('from_time', '??:??')}–{source.get('to_time', '??:??')}"
                        f"  {client.strip()}"
                        f"  [{emp_name}]"
                        f"  {', '.join(service_names) if service_names else '—'}"
                        f"  status={status_name or status}"
                        f"  sum={sum_value:.0f}"
                    )
            print(f"   orders total: {total}")

        print(f"\nRaw responses saved to: {os.path.abspath(out_dir)}")
        return 0

    except ApiError as error:
        save("error.json", error.payload)
        print(f"✗ API error: {error}", file=sys.stderr)
        if error.code:
            print(f"  code={error.code}", file=sys.stderr)
        return 1
    except requests.RequestException as error:
        print(f"✗ Network error: {error}", file=sys.stderr)
        return 4


if __name__ == "__main__":
    raise SystemExit(main())
