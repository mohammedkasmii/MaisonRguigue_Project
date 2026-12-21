#!/usr/bin/env python3
"""Local development helper for the Maison Rguig backend (Python 3 standard library only).

  python3 supabase/scripts/dev_tablets.py enroll CODE counter|production [--teams PAT,VIE]
      Creates a tablet Auth account on the LOCAL stack, enrolls it, and prints its sign-in details.

  python3 supabase/scripts/dev_tablets.py smoke-test
      Exercises the real API (Auth + REST) end to end: tablet A uploads an order twice as if the
      first response was lost, tablet B receives it exactly once with its reference and the
      identity of the person who took it, and a production tablet sees only its team's work.

  python3 supabase/scripts/dev_tablets.py hash-pin
      Asks for a staff PIN (not echoed) and prints the hash to pass to admin_upsert_staff. Refuses
      PINs that are not 6 to 12 digits, the same rule the app applies. Needs no stack.

enroll and smoke-test refuse to run unless `supabase status` reports a local API URL. Nothing is
written to disk; generated passwords are printed once.
"""

from __future__ import annotations

import argparse
import base64
import getpass
import hashlib
import json
import re
import secrets
import string
import subprocess
import sys
import urllib.error
import urllib.request
import uuid
from pathlib import Path
from typing import Any

REPO_ROOT = Path(__file__).resolve().parents[2]

# Fictional staff from supabase/seed.sql.
CAISSIER_ID = "10000000-0000-4000-8000-000000000003"
PRODUCTION_PAT_ID = "10000000-0000-4000-8000-000000000004"


def local_env() -> dict[str, str]:
    out = subprocess.run(
        ["supabase", "status", "-o", "env"], cwd=REPO_ROOT, check=True, capture_output=True, text=True
    ).stdout
    env = {}
    for line in out.splitlines():
        key, sep, value = line.partition("=")
        if sep:
            env[key.strip()] = value.strip().strip('"')
    api_url = env.get("API_URL", "")
    if not api_url.startswith(("http://127.0.0.1:", "http://localhost:")):
        sys.exit(f"Refusing to run: API_URL is not a local stack ({api_url!r}).")
    return env


def request(
    env: dict[str, str], method: str, path: str, body: object | None, token: str | None = None
) -> tuple[int, Any]:
    headers = {"apikey": env["ANON_KEY"], "Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = None if body is None else json.dumps(body).encode()
    req = urllib.request.Request(env["API_URL"] + path, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=30) as response:
            raw = response.read()
            return response.status, (json.loads(raw) if raw else None)
    except urllib.error.HTTPError as error:
        raw = error.read()
        try:
            return error.code, json.loads(raw)
        except ValueError:
            return error.code, raw.decode(errors="replace")


def enroll(env: dict[str, str], code: str, kind: str, teams: list[str]) -> tuple[str, str]:
    email = f"tablet-{code.lower()}-{secrets.token_hex(3)}@maisonrguig.test"
    password = "".join(secrets.choice(string.ascii_letters + string.digits) for _ in range(24))
    service = dict(env, ANON_KEY=env["SERVICE_ROLE_KEY"])
    status, user = request(
        service, "POST", "/auth/v1/admin/users",
        {"email": email, "password": password, "email_confirm": True}, token=env["SERVICE_ROLE_KEY"],
    )
    if status != 200:
        sys.exit(f"Could not create the tablet account ({status}): {user}")
    status, body = request(
        service, "POST", "/rest/v1/rpc/admin_enroll_tablet",
        {"p_auth_user_id": user["id"], "p_code": code, "p_kind": kind,
         "p_label": f"Tablette de développement {code}", "p_team_codes": teams},
        token=env["SERVICE_ROLE_KEY"],
    )
    if status != 200:
        sys.exit(f"Could not enroll tablet {code} ({status}): {body}")
    return email, password


def sign_in(env: dict[str, str], email: str, password: str) -> str:
    status, body = request(env, "POST", "/auth/v1/token?grant_type=password", {"email": email, "password": password})
    if status != 200:
        sys.exit(f"Sign-in failed for {email} ({status}): {body}")
    return body["access_token"]


def rpc(env: dict[str, str], token: str, name: str, args: dict) -> tuple[int, dict[str, Any]]:
    """Calls a database function; a non-object response is wrapped so checks can report it."""
    status, body = request(env, "POST", f"/rest/v1/rpc/{name}", args, token=token)
    return status, body if isinstance(body, dict) else {"unexpected_response": body}


def order_payload(tablet_code: str, reference: str, actor: str) -> dict:
    lines = [
        ("Gâteau d'anniversaire (fictif)", 1000, 25000, "PAT"),
        ("Croissants (fictifs)", 12000, 250, "VIE"),
    ]
    payload_lines = []
    for number, (article, quantity_milli, price, team) in enumerate(lines, start=1):
        payload_lines.append({
            "lineId": str(uuid.uuid4()), "lineNumber": number, "articleName": article,
            "quantityMilli": quantity_milli, "unit": "pièce", "unitPriceCentimes": price,
            # Half-up rounding of price × quantity / 1000; these values divide exactly.
            "lineTotalCentimes": price * quantity_milli // 1000,
            "instructions": "Inscription fictive", "teamCode": team,
        })
    return {
        "schemaVersion": 2, "orderId": str(uuid.uuid4()), "reference": reference,
        "tabletCode": tablet_code, "actorStaffId": actor, "customerName": "Client Fictif",
        "customerPhone": "0600000000", "pickupLocalDate": "2026-12-24", "pickupLocalTime": "17:30",
        "pickupTimeZone": "Africa/Casablanca", "description": "Commande d'essai",
        "totalCentimes": sum(line["lineTotalCentimes"] for line in payload_lines),
        "createdAtEpochMs": 1797000000000, "lines": payload_lines,
    }


class Checks:
    def __init__(self) -> None:
        self.failures = 0

    def check(self, condition: bool, description: str, detail: object = None) -> None:
        print(("PASS  " if condition else "FAIL  ") + description)
        if not condition:
            self.failures += 1
            if detail is not None:
                print(f"      {detail}")


def smoke_test(env: dict[str, str]) -> int:
    suffix = "".join(secrets.choice(string.digits) for _ in range(2))
    code_a, code_b, code_p = f"A{suffix}", f"B{suffix}", f"P{suffix}"
    tokens = {}
    for code, kind, teams in ((code_a, "counter", []), (code_b, "counter", []), (code_p, "production", ["PAT"])):
        tokens[code] = sign_in(env, *enroll(env, code, kind, teams))
    print(f"Enrolled test tablets {code_a}, {code_b} (counter) and {code_p} (production, PAT)")
    checks = Checks()

    status, directory = rpc(env, tokens[code_a], "pull_directory", {})
    checks.check(status == 200 and directory.get("tablet", {}).get("code") == code_a, "tablet A reads its own directory", directory)
    staff_ids = {person["id"] for person in directory.get("staff", [])} if status == 200 else set()
    checks.check(CAISSIER_ID in staff_ids, "the directory lists the fictional caissier from seed.sql")

    reference = f"{code_a}-0001"
    payload = order_payload(code_a, reference, CAISSIER_ID)
    command = {"p_command_id": str(uuid.uuid4()), "p_command_type": "CREATE_ORDER", "p_payload": payload}
    status, first = rpc(env, tokens[code_a], "submit_command", command)
    checks.check(status == 200 and first.get("status") == "accepted", "tablet A's order is accepted", first)
    status, second = rpc(env, tokens[code_a], "submit_command", command)
    checks.check(status == 200 and second.get("replayed") is True, "the repeated upload is a replay", second)

    status, pulled = rpc(env, tokens[code_b], "pull_changes", {"p_after_seq": 0, "p_limit": 500})
    matches = [order for order in pulled.get("orders", []) if order["reference"] == reference] if status == 200 else []
    checks.check(len(matches) == 1, "tablet B receives the order exactly once", pulled)
    if matches:
        order = matches[0]
        checks.check(order["takenByStaffId"] == CAISSIER_ID, "tablet B sees who took the order")
        checks.check(
            all(line["assignedByStaffId"] == CAISSIER_ID for line in order["lines"]),
            "tablet B sees who assigned each article",
        )
        checks.check(order["totalCentimes"] == payload["totalCentimes"], "the total is unchanged")

    status, work = rpc(env, tokens[code_p], "pull_changes", {"p_after_seq": 0, "p_limit": 500})
    mine = [item for item in work.get("workItems", []) if item["sourceReference"] == reference] if status == 200 else []
    checks.check(status == 200 and work.get("orders") == [], "the production tablet receives no orders", work)
    checks.check([item["teamCode"] for item in mine] == ["PAT"], "it receives only its team's article")
    checks.check("Client Fictif" not in json.dumps(work), "its data contains no customer name")
    checks.check(work.get("catalogueItems") == [], "it receives no catalogue", work.get("catalogueItems"))
    checks.check("Centimes" not in json.dumps(work), "its data contains no price")
    names = {item["name"] for item in pulled.get("catalogueItems", [])} if isinstance(pulled, dict) else set()
    checks.check("Croissant" in names, "a counter tablet receives the fictional catalogue from seed.sql")

    rejected_payload = order_payload(code_a, f"{code_a}-0002", PRODUCTION_PAT_ID)
    status, rejected = rpc(
        env, tokens[code_a], "submit_command",
        {"p_command_id": str(uuid.uuid4()), "p_command_type": "CREATE_ORDER", "p_payload": rejected_payload},
    )
    checks.check(rejected.get("code") == "ACTOR_NOT_PERMITTED", "production staff cannot take an order", rejected)

    status, body = request(env, "POST", "/rest/v1/rpc/pull_changes", {"p_after_seq": 0})
    checks.check(status in (401, 403, 404), f"an anonymous call is refused (HTTP {status})", body)
    status, body = request(env, "GET", "/rest/v1/orders?select=*", None, token=tokens[code_b])
    checks.check(status >= 400, f"tables are not exposed through the REST API (HTTP {status})", body)

    print(f"\n{'All checks passed' if checks.failures == 0 else f'{checks.failures} check(s) failed'}.")
    return 1 if checks.failures else 0


PIN_PATTERN = re.compile(r"^[0-9]{6,12}$")
PIN_ITERATIONS = 100_000


def hash_pin(pin: str, salt: bytes | None = None) -> str:
    """PBKDF2-SHA256 in the format the app verifies: pbkdf2-sha256$iterations$salt$hash (base64)."""
    if not PIN_PATTERN.fullmatch(pin):
        raise ValueError("A PIN must have 6 to 12 digits.")
    salt = salt if salt is not None else secrets.token_bytes(16)
    derived = hashlib.pbkdf2_hmac("sha256", pin.encode(), salt, PIN_ITERATIONS)
    return f"pbkdf2-sha256${PIN_ITERATIONS}${base64.b64encode(salt).decode()}${base64.b64encode(derived).decode()}"


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="command", required=True)
    enroll_parser = sub.add_parser("enroll", help="enroll one development tablet")
    enroll_parser.add_argument("code", help="tablet code, for example A")
    enroll_parser.add_argument("kind", choices=["counter", "production"])
    enroll_parser.add_argument("--teams", default="", help="comma-separated team codes for a production tablet")
    enroll_parser.add_argument(
        "--credentials-only", action="store_true",
        help="print only email:password (for the Android integration test in CI)",
    )
    sub.add_parser("smoke-test", help="run the end-to-end API check")
    sub.add_parser("hash-pin", help="hash a staff PIN (6 to 12 digits) for admin_upsert_staff")
    args = parser.parse_args()

    if args.command == "hash-pin":
        pin = getpass.getpass("PIN (6 to 12 digits): ") if sys.stdin.isatty() else sys.stdin.readline().strip()
        try:
            print(hash_pin(pin))
        except ValueError as error:
            print(error, file=sys.stderr)
            return 2
        return 0

    env = local_env()
    if args.command == "enroll":
        teams = [team for team in args.teams.split(",") if team]
        email, password = enroll(env, args.code.upper(), args.kind, teams)
        if args.credentials_only:
            print(f"{email}:{password}")
            return 0
        print(f"Tablet {args.code.upper()} enrolled on {env['API_URL']}")
        print(f"  email:    {email}")
        print(f"  password: {password}")
        print("Enter these on the tablet's sign-in screen. They are not stored anywhere else.")
        return 0
    return smoke_test(env)


if __name__ == "__main__":
    sys.exit(main())
