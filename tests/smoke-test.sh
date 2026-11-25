#!/usr/bin/env bash
set -euo pipefail
: "${API_KEY:?Đặt API_KEY trước khi chạy}"
if command -v python >/dev/null 2>&1; then runner=python; else runner=python3; fi
"$runner" - <<'PY'
import datetime as dt
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request

sys.stdout.reconfigure(encoding="utf-8")
base = os.getenv("BASE_URL", "http://localhost:8080").rstrip("/")
key = os.environ["API_KEY"]
failed = 0
zone = dt.timezone(dt.timedelta(hours=7))

class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None

opener = urllib.request.build_opener(NoRedirect)

def request(path, expected=200, method="GET", payload=None, token=key):
    headers = {"X-API-Key": token} if token is not None else {}
    if payload is not None:
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(base + path, headers=headers, method=method,
                                 data=None if payload is None else json.dumps(payload).encode())
    try:
        with opener.open(req, timeout=18) as response:
            status, result_headers, raw = response.status, response.headers, response.read()
    except urllib.error.HTTPError as response:
        status, result_headers, raw = response.code, response.headers, response.read()
    if status != expected:
        raise AssertionError(f"{method} {path}: HTTP {status} thay vì {expected} {raw[:300]!r}")
    if result_headers.get_content_subtype() == "json" or result_headers.get_content_subtype().endswith("+json"):
        return json.loads(raw), result_headers
    return raw, result_headers

def data(path, **kwargs):
    return request(path, **kwargs)[0]

def check(name, action):
    global failed
    try:
        action()
        print(f"PASS {name}")
    except Exception as error:
        failed += 1
        print(f"FAIL {name}: {error or error.__class__.__name__}")

def auth():
    assert data("/api/owners", expected=401, token=None)["error"] == "UNAUTHORIZED"
    assert data("/api/owners", expected=401, token="invalid-demo-key")["error"] == "UNAUTHORIZED"
    assert len(data("/api/owners?q=" + urllib.parse.quote("Nguyễn"))) > 0

def health():
    assert data("/actuator/health", token=None)["status"] == "UP"
    assert b"PetClinic" in data("/", token=None)
    assert b"public.js" in data("/pet.html", token=None)

def vets():
    assert data("/api/vets")[0]["specialties"] == ["Nội khoa"]

def pets():
    pet = data("/api/pets/code/PET-000001")
    assert data(f"/api/pets/id/{pet['id']}")["name"] == "Mít"
    png, headers = request("/api/pets/PET-000001/qr")
    assert headers.get_content_type() == "image/png" and png.startswith(b"\x89PNG\r\n\x1a\n")
    _, headers = request("/pet/PET-000001", expected=302, token=None)
    assert urllib.parse.urlsplit(headers["Location"]).path == "/pet.html"
    assert urllib.parse.urlsplit(headers["Location"]).query == "code=PET-000001"

def details():
    public = data("/api/public/pets/PET-000001", token=None)
    private = data("/api/pet-details/PET-000001")
    assert private["owner"]["name"] == "Nguyễn An"
    assert {"owner", "ownerId", "phone", "address"}.isdisjoint(public)
    assert {"ownerId", "phone", "address"}.isdisjoint(public["pet"])
    available = os.environ.get("EXPECT_VISITS_AVAILABLE", "true").lower() == "true"
    for profile in (public, private):
        assert profile["visitsAvailable"] is available
        assert bool(profile["visits"]) is available

def booking():
    day = (dt.datetime.now(zone).date() + dt.timedelta(days=1)).isoformat()
    choices = data("/api/appointments/available?vetId=1&petId=1&date=" + day)
    assert len(choices) == 18
    slot = next(item for item in choices if item["available"])
    payload = {"petId": 1, "vetId": 1, "startTime": slot["startTime"]}
    created = data("/api/appointments", expected=201, method="POST", payload=payload)
    try:
        assert created["status"] == "BOOKED"
        assert data("/api/appointments", expected=409, method="POST", payload=payload)["error"] == "SLOT_CONFLICT"
    finally:
        cancelled = data(f"/api/appointments/{created['id']}", method="PATCH", payload={"status": "CANCELLED"})
        assert cancelled["status"] == "CANCELLED"

def invoice():
    today = dt.datetime.now(zone).date().isoformat()
    visit = data("/api/visits", expected=201, method="POST",
                 payload={"petId": 1, "visitDate": today, "description": "Lượt khám smoke test"})
    payload = {"visitId": visit["id"], "items": [{"priceId": 1, "quantity": 2}]}
    created = data("/api/invoices", expected=201, method="POST", payload=payload)
    assert created["total"] == 300000 and created["ownerName"] == "Nguyễn An"
    invoice_path = f"/api/invoices/{created['id']}"
    assert data(invoice_path)["items"][0]["unitPrice"] == 150000
    raw, headers = request(invoice_path + "/pdf")
    assert headers.get_content_type() == "application/pdf" and raw.startswith(b"%PDF-")
    assert data("/api/invoices", expected=409, method="POST", payload=payload)["error"] == "INVOICE_EXISTS"

check("Health và frontend", health)
check("Xác thực và tìm chủ nuôi", auth)
check("Bác sĩ", vets)
check("Tra cứu, PNG và chuyển hướng QR", pets)
check("Chi tiết riêng tư và công khai", details)
if os.environ.get("EXPECT_VISITS_AVAILABLE", "true").lower() == "true":
    check("Đặt lịch, xung đột và hủy", booking)
    check("Tạo lượt khám, hóa đơn, PDF và xung đột", invoice)

sys.exit(bool(failed))
PY
