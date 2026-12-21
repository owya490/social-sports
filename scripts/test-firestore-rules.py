"""Checks firestore.rules allow and deny decisions in the running Firestore emulator.

Run via: firebase emulators:exec --only firestore --project demo-rules-check "python3 scripts/test-firestore-rules.py firestore.rules"
"""
import base64
import json
import os
import sys
import urllib.error
import urllib.request

PROJECT = "demo-rules-check"
BASE = f"http://{os.environ['FIRESTORE_EMULATOR_HOST']}"
DOCS = f"{BASE}/v1/projects/{PROJECT}/databases/(default)/documents"
ADMIN = "admin"
OWNER = "owner-uid"
OTHER = "other-uid"
ALLOW = "allow"
DENY = "deny"


def _b64(obj):
    return base64.urlsafe_b64encode(json.dumps(obj).encode()).decode().rstrip("=")


def _bearer(uid):
    if uid == ADMIN:
        # The emulator treats this token as the Admin SDK and skips the rules.
        return "owner"
    claims = {
        "iss": f"https://securetoken.google.com/{PROJECT}",
        "aud": PROJECT,
        "auth_time": 1,
        "iat": 1,
        "exp": 9999999999,
        "sub": uid,
        "user_id": uid,
        "firebase": {"sign_in_provider": "password", "identities": {}},
    }
    # The emulator accepts unsigned ID tokens.
    return f"{_b64({'alg': 'none', 'kid': 'fakekid'})}.{_b64(claims)}."


def _request(method, url, uid=None, body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if uid is not None:
        req.add_header("Authorization", f"Bearer {_bearer(uid)}")
    try:
        with urllib.request.urlopen(req) as resp:
            return resp.status
    except urllib.error.HTTPError as err:
        return err.code


def _decision(status, missing_doc=False):
    # A read of a missing document that passes the rules returns 404, not 200.
    if status == 200 or (missing_doc and status == 404):
        return ALLOW
    if status == 403:
        return DENY
    return f"HTTP {status}"


def _series(organiser_id):
    fields = {"recurrenceData": {"mapValue": {"fields": {"recurrenceEnabled": {"booleanValue": True}}}}}
    if organiser_id is not None:
        fields["eventData"] = {
            "mapValue": {"fields": {"organiserId": {"stringValue": organiser_id}, "name": {"stringValue": "Series"}}}
        }
    return {"fields": fields}


def _seed(path, body):
    status = _request("PATCH", f"{DOCS}/{path}", ADMIN, body)
    if status != 200:
        sys.exit(f"Could not seed {path}: HTTP {status}")


def recurring_events_cases():
    series_paths = ["Active/Public", "Active/Private", "InActive/Public", "InActive/Private"]
    for path in series_paths:
        _seed(f"RecurringEvents/{path}/series-1", _series(OWNER))
    _seed("RecurringEvents/Active/Private/no-event-data", _series(None))

    cases = []
    for path in series_paths:
        series = f"{DOCS}/RecurringEvents/{path}/series-1"
        missing = f"{DOCS}/RecurringEvents/{path}/missing"
        cases += [
            (f"{path}: owner reads own series", ALLOW, _decision(_request("GET", series, OWNER))),
            (f"{path}: other organiser reads series", DENY, _decision(_request("GET", series, OTHER))),
            (f"{path}: signed-out user reads series", DENY, _decision(_request("GET", series))),
            (
                f"{path}: signed-in user reads missing series",
                ALLOW,
                _decision(_request("GET", missing, OTHER), missing_doc=True),
            ),
        ]

    series = f"{DOCS}/RecurringEvents/Active/Private/series-1"
    new_series = f"{DOCS}/RecurringEvents/Active/Private/new-series"
    cases += [
        (
            "signed-out user reads missing series",
            DENY,
            _decision(_request("GET", f"{DOCS}/RecurringEvents/Active/Private/missing"), missing_doc=True),
        ),
        (
            "owner reads series without eventData",
            DENY,
            _decision(_request("GET", f"{DOCS}/RecurringEvents/Active/Private/no-event-data", OWNER)),
        ),
        ("owner creates series", DENY, _decision(_request("PATCH", new_series, OWNER, _series(OWNER)))),
        ("owner updates own series", DENY, _decision(_request("PATCH", series, OWNER, _series(OWNER)))),
        ("owner deletes own series", DENY, _decision(_request("DELETE", series, OWNER))),
        ("other organiser overwrites series", DENY, _decision(_request("PATCH", series, OTHER, _series(OTHER)))),
        ("signed-out user creates series", DENY, _decision(_request("PATCH", new_series, None, _series(OTHER)))),
        (
            "other organiser lists series",
            DENY,
            _decision(_request("GET", f"{DOCS}/RecurringEvents/Active/Private", OTHER)),
        ),
    ]
    return cases


def main():
    rules_file = sys.argv[1] if len(sys.argv) > 1 else "firestore.rules"
    with open(rules_file) as f:
        rules = f.read()
    status = _request(
        "PUT",
        f"{BASE}/emulator/v1/projects/{PROJECT}:securityRules",
        ADMIN,
        {"rules": {"files": [{"name": "firestore.rules", "content": rules}]}},
    )
    if status != 200:
        sys.exit(f"Could not load {rules_file}: HTTP {status}")

    failures = 0
    for name, expected, actual in recurring_events_cases():
        passed = expected == actual
        failures += not passed
        print(f"{'PASS' if passed else 'FAIL'}  expected={expected:<5} actual={actual:<5}  {name}")
    if failures:
        sys.exit(f"{failures} Firestore rules case(s) failed")
    print("All Firestore rules cases passed")


if __name__ == "__main__":
    main()
