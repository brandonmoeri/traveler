#!/usr/bin/env python3
"""Simulated test station: posts schema-v1 result events to the Traveler ingest endpoint.

Examples (local profile, demo key for STN-09):
  python tools/sim_test_station.py --serial SAT-000001 --result FAIL --attempt 1
  python tools/sim_test_station.py --serial SAT-000001 --result PASS --attempt 2
  python tools/sim_test_station.py --serial SAT-000001 --fail-rate 0.3   # random verdict

Standard library only. Each run sends one event with a fresh eventId (or --event-id to replay one).
"""
import argparse
import json
import random
import sys
import urllib.error
import urllib.request
import uuid
from datetime import datetime, timedelta, timezone


def main() -> int:
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--url", default="http://localhost:8080/api/v1/test-results")
    p.add_argument("--key", default="tsk_demo_STN09_local_only", help="station API key (X-Api-Key)")
    p.add_argument("--station", default="STN-09", help="station code the key belongs to")
    p.add_argument("--serial", required=True)
    p.add_argument("--result", choices=["PASS", "FAIL"])
    p.add_argument("--fail-rate", type=float, default=0.0, help="random FAIL probability when --result is omitted")
    p.add_argument("--attempt", type=int, default=1)
    p.add_argument("--event-id", help="reuse an eventId to test duplicate delivery")
    p.add_argument("--procedure", default="tvac-acceptance")
    p.add_argument("--revision", default="A")
    a = p.parse_args()

    verdict = a.result or ("FAIL" if random.random() < a.fail_rate else "PASS")
    done = datetime.now(timezone.utc).replace(microsecond=0)
    tx = 33.1 if verdict == "PASS" else 31.8
    event = {
        "schemaVersion": 1,
        "eventId": a.event_id or str(uuid.uuid4()),
        "stationId": a.station,
        "unitSerial": a.serial,
        "procedure": {"name": a.procedure, "revision": a.revision},
        "attempt": a.attempt,
        "startedAt": (done - timedelta(seconds=96)).isoformat().replace("+00:00", "Z"),
        "completedAt": done.isoformat().replace("+00:00", "Z"),
        "result": verdict,
        "measurements": [
            {"name": "tx_power", "value": tx, "unit": "dBm", "low": 32.0, "high": 34.0, "pass": verdict == "PASS"},
            {"name": "temp_board", "value": 41.2, "unit": "C", "low": 0.0, "high": 60.0, "pass": True},
        ],
        "equipment": {"id": "SIM-1", "firmware": "0.1.0"},
    }
    req = urllib.request.Request(a.url, data=json.dumps(event).encode(), method="POST",
                                 headers={"Content-Type": "application/json", "X-Api-Key": a.key})
    try:
        with urllib.request.urlopen(req, timeout=10) as res:
            print(res.status, res.read().decode())
            return 0
    except urllib.error.HTTPError as e:
        print(e.code, e.read().decode(), file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
