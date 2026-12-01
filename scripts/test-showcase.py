#!/usr/bin/env python3
"""HTTP-only smoke. No browser automation. Requires a running fresh local lab."""
import argparse
import json
import time
import urllib.parse
import urllib.request
from pathlib import Path


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--origin", required=True)
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    url = urllib.parse.urlparse(args.origin)
    if url.scheme != "http" or url.hostname != "127.0.0.1" or not url.port or url.path or url.query or url.fragment or url.username:
        raise SystemExit("Use exactly http://127.0.0.1:PORT")
    args.output.mkdir(parents=True, exist_ok=False)

    def get(path):
        with urllib.request.urlopen(args.origin + path, timeout=10) as response:
            return json.load(response)

    def save(name, value):
        (args.output / name).write_text(json.dumps(value, ensure_ascii=False, indent=2), encoding="utf-8")

    with urllib.request.urlopen(args.origin + "/", timeout=10) as response:
        html = response.read().decode("utf-8")
        assert response.headers["Content-Type"].startswith("text/html")
        assert "default-src 'self'" in response.headers["Content-Security-Policy"]
        assert "/assets/" in html, "Expected built Vite dashboard, not a test placeholder"
    state = get("/api/state")
    assert not state["lab"]["live"] and not state["busy"], "Full demo must start fresh"
    request = urllib.request.Request(args.origin + "/api/action", data=b'{"action":"DEMO"}',
                                     headers={"Content-Type": "application/json", "X-QuorumLab-Control": "1"})
    with urllib.request.urlopen(request, timeout=10) as response:
        assert response.status == 202 and json.load(response)["accepted"]
    deadline = time.monotonic() + 210
    observations = []
    while True:
        state = get("/api/state")
        observations.append(state)
        save("observations.json", observations)
        if not state["busy"]:
            break
        if time.monotonic() > deadline:
            raise AssertionError("Demo exceeded deadline; recorded observations retained")
        time.sleep(0.5)
    save("state.json", state)
    assert state["phase"] == "DONE", state.get("error")
    assert len(state["steps"]) >= 15 and all(step["passed"] for step in state["steps"])
    assert state["lab"]["lastValue"] == "200"
    assert state["lab"]["checker"]["verdict"] == "Ok"
    assert state["lab"]["checker"]["unknownOperations"] >= 2
    assert state["lab"]["replay"]["detail"] == "MATCH / PASS"
    for seed in range(10):
        page = get(f"/api/replay?seed={seed}&offset=0")
        assert page["verification"]["matches"] and page["verification"]["detail"] == "MATCH / PASS"
        assert page["events"] and page["total"] >= len(page["events"])
        save(f"replay-{seed}.json", page)
    evidence = get("/api/evidence")
    assert evidence["benchmarks"]["executed"] == 72
    assert len(evidence["acceptance"]["scenarios"]) == 18
    save("evidence.json", evidence)
    save("result.json", {"outcome": "PASS", "steps": len(state["steps"]), "ui": "served built assets over HTTP; no browser/visual check"})
    print(f"PASS: {len(state['steps'])} steps, real history Ok, ten exact replays; {args.output}")


if __name__ == "__main__":
    main()
