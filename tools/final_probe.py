#!/usr/bin/env python3
"""
Final University (sis.final.edu.tr) snapshot probe.

The Final Mobile app (com.ufu.app, Ionic/Capacitor) uses HTTP Basic Auth:

    Authorization: Basic base64(studentNo:password)
    GET https://sis.final.edu.tr/api/ogrenci/      -> student info
    GET https://sis.final.edu.tr/DersProgrami      -> schedule JSON
    GET https://sis.final.edu.tr/api/ogrenciders   -> course list

It also primes an ASP.NET_SessionId cookie from
https://www.final.edu.tr/finalapp/hizmetler/cookie.php.

Usage:
    python final_probe.py --student 202012345
    python final_probe.py --student 202012345 --password 'secret'

The password is requested interactively if omitted. Raw responses are saved
to ./final_probe_out/<timestamp>/.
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

BASE = "https://sis.final.edu.tr"
COOKIE_URL = "https://www.final.edu.tr/finalapp/hizmetler/cookie.php"
UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"


def force_utf8() -> None:
    for stream in (sys.stdout, sys.stderr):
        try:
            stream.reconfigure(encoding="utf-8", errors="replace")
        except Exception:
            pass


def prime_cookie(session: requests.Session) -> str | None:
    try:
        response = session.get(COOKIE_URL, timeout=20)
        response.raise_for_status()
        payload = response.json()
        value = payload.get("ASP_NET_SessionId") or payload.get("ASP.NET_SessionId")
        if value:
            session.cookies.set("ASP.NET_SessionId", str(value), domain="sis.final.edu.tr")
            return str(value)
    except Exception as error:
        print(f"! cookie.php failed: {error}", file=sys.stderr)
    return None


def call(
    session: requests.Session,
    path: str,
    auth: tuple[str, str],
) -> tuple[int, Any]:
    url = path if path.startswith("http") else BASE + path
    response = session.get(url, auth=auth, headers={"User-Agent": UA}, timeout=40)
    try:
        body = response.json()
    except ValueError:
        body = {"raw": response.text[:4000]}
    return response.status_code, body


def main() -> int:
    force_utf8()
    parser = argparse.ArgumentParser(description="Snapshot Final University schedule")
    parser.add_argument("--student", required=True, help="Student number")
    parser.add_argument("--password", help="Password (prompted if omitted)")
    parser.add_argument("--out", default="final_probe_out", help="Output directory")
    args = parser.parse_args()

    password = args.password or getpass.getpass("Final SIS password: ")
    auth = (args.student.strip(), password)

    stamp = dt.datetime.now().strftime("%Y%m%d-%H%M%S")
    out_dir = os.path.join(args.out, stamp)
    os.makedirs(out_dir, exist_ok=True)

    def save(name: str, payload: Any) -> None:
        with open(os.path.join(out_dir, name), "w", encoding="utf-8") as fh:
            json.dump(payload, fh, ensure_ascii=False, indent=2)

    session = requests.Session()
    cookie = prime_cookie(session)
    print(f"→ ASP.NET_SessionId: {cookie or 'not set'}")

    try:
        print("→ GET /api/ogrenci/ …")
        status, student = call(session, "/api/ogrenci/", auth)
        save("student.json", student)
        if status >= 400 or (isinstance(student, dict) and student.get("success") is False):
            print(f"✗ login failed: HTTP {status} {student}", file=sys.stderr)
            return 2
        print("✓ login OK")
        print(json.dumps(student, ensure_ascii=False)[:1200])

        print("→ GET /DersProgrami …")
        status, schedule = call(session, "/DersProgrami", auth)
        save("dersprogrami.json", schedule)
        if status >= 400:
            print(f"✗ schedule HTTP {status}", file=sys.stderr)
            return 3

        if isinstance(schedule, dict):
            if schedule.get("success") is False:
                print(f"✗ schedule error: {schedule.get('message')}", file=sys.stderr)
            data = schedule.get("data")
            if isinstance(data, list):
                print(f"✓ schedule items: {len(data)}")
                for item in data[:12]:
                    if isinstance(item, dict):
                        print(
                            f"   {item.get('start')} → {item.get('end')}  "
                            f"{str(item.get('title'))[:40]}  "
                            f"{item.get('loc', '')}  {item.get('notes', '')}"
                        )
            else:
                print("! unexpected schedule shape:", json.dumps(schedule, ensure_ascii=False)[:800])

        print("→ GET /api/ogrenciders …")
        status, courses = call(session, "/api/ogrenciders", auth)
        save("ogrenciders.json", courses)
        if status < 400:
            count = len(courses.get("data") or []) if isinstance(courses, dict) else "?"
            print(f"✓ courses: {count}")
        else:
            print(f"! courses HTTP {status}")

        print(f"\nRaw responses saved to: {os.path.abspath(out_dir)}")
        return 0

    except requests.RequestException as error:
        print(f"✗ network error: {error}", file=sys.stderr)
        return 4


if __name__ == "__main__":
    raise SystemExit(main())
