#!/usr/bin/env python3
"""
Final University (sis.final.edu.tr) snapshot probe.

The Final Mobile app (com.ufu.app, Ionic/Capacitor) uses HTTP Basic Auth:

    Authorization: Basic base64(studentNo:password)
    GET https://sis.final.edu.tr/api/ogrenci/      -> student info
    GET https://sis.final.edu.tr/std18/Default.aspx -> attendance summary HTML probe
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
STD18_PATH = "/std18/Default.aspx"
UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"

AUTH_REQUIRED_MARKERS: tuple[tuple[str, str], ...] = (
    ("access denied", "Access Denied"),
    ("window.top.location.reload()", "window.top.location.reload()"),
    ("google.com/recaptcha", "google.com/recaptcha"),
    ("g-recaptcha", "g-recaptcha"),
    ("mycaptcha", "myCaptcha"),
    ("captchaid-inputel", "captchaId-inputEl"),
    ("btn_edevletlogin", "btn_eDevletLogin"),
)

ATTENDANCE_TABLE_MARKERS: tuple[tuple[str, str], ...] = (
    ("my courses", "My Courses"),
    ("course code", "Course Code"),
    ("absenteeism percentage", "Absenteeism Percentage"),
    ("absentiseeim percentage", "Absentiseeim Percentage"),
    ("attendance status", "Attendance Status"),
    ("records of course attendance", "Records of Course Attendance"),
    ("ders kodu", "Ders Kodu"),
    ("devamsızlık", "Devamsızlık"),
    ("devamsizlik", "Devamsizlik"),
)


def classify_std18_response(
    status_code: int,
    html: str,
    final_url: str = "",
) -> tuple[str, str]:
    if status_code in (401, 403):
        return "AUTH_REQUIRED", f"HTTP {status_code}"

    lowered = html.lower()
    matched_auth = [label for needle, label in AUTH_REQUIRED_MARKERS if needle in lowered]
    if matched_auth:
        return "AUTH_REQUIRED", f"matched {', '.join(matched_auth)}"

    if final_url and "/std18" not in final_url.lower():
        return "AUTH_REQUIRED", f"redirected to {final_url}"

    matched_table = [label for needle, label in ATTENDANCE_TABLE_MARKERS if needle in lowered]
    if status_code == 200 and len(matched_table) >= 2:
        return "ACCESS_OK", f"matched {', '.join(matched_table)}"

    return "UNKNOWN", f"HTTP {status_code}, no recognized markers"


def force_utf8() -> None:
    for stream in (sys.stdout, sys.stderr):
        try:
            stream.reconfigure(encoding="utf-8", errors="replace")
        except Exception:
            pass


def prime_cookie(session: requests.Session) -> str | None:
    try:
        response = session.get(COOKIE_URL, headers={"User-Agent": UA}, timeout=20)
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


def probe_std18(
    session: requests.Session,
    auth: tuple[str, str],
    out_dir: str,
) -> tuple[int, str, str, str]:
    response = session.get(
        BASE + STD18_PATH,
        auth=auth,
        headers={
            "User-Agent": UA,
            "Accept": "text/html,application/xhtml+xml,*/*;q=0.8",
        },
        timeout=40,
    )
    html = response.text
    final_url = str(getattr(response, "url", BASE + STD18_PATH))
    with open(os.path.join(out_dir, "std18.html"), "w", encoding="utf-8") as fh:
        fh.write(html)
    verdict, reason = classify_std18_response(response.status_code, html, final_url)
    return response.status_code, final_url, verdict, reason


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

        print(f"→ GET {STD18_PATH} …")
        std18_status, std18_url, std18_verdict, std18_reason = probe_std18(
            session, auth, out_dir
        )
        verdict_icon = "✓" if std18_verdict == "ACCESS_OK" else "!"
        print(
            f"{verdict_icon} std18 verdict: {std18_verdict} "
            f"(HTTP {std18_status}, url={std18_url}, {std18_reason})"
        )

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
