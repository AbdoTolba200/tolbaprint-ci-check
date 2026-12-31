"""Offline chain-of-custody checks for an extracted private WS02 delivery.

No Android device, GitHub credentials, network, or application checkout required.
Verify the delivery ZIP against its separately supplied digest before extraction.
"""
import csv
from hashlib import sha256
import json
from pathlib import Path
import sys


def require(ok, reason):
    if not ok:
        raise ValueError(reason)


def digest(file):
    h = sha256()
    with file.open("rb") as f:
        for data in iter(lambda: f.read(1024 * 1024), b""):
            h.update(data)
    return h.hexdigest()


def manifest(path):
    seen = set()
    base = path.parent.resolve()
    for line in path.read_text().splitlines():
        expected, name = line.split(None, 1)
        item = (base / name).resolve()
        require(item.is_relative_to(base) and item not in seen, "ambiguous path")
        require(digest(item) == expected, f"changed file {item.name}")
        seen.add(item)
    require(seen, "missing manifest entries")
    return seen


def rows(path):
    with path.open(encoding="utf-8-sig", newline="") as stream:
        content = list(csv.reader(stream))
    ids = {"D-03", "D-06", "D-07", "D-08"}
    ids.update(f"V2-P{n:04}" for n in [*range(631, 652), *range(1108, 1129)])
    require(len(content) == 47 and {row[0] for row in content[1:]} == ids, "ID coverage")
    require(all(len(row) == len(content[0]) and all(s.strip() for s in row)
                for row in content), "missing evidence or limits")
    return len(ids)


def stage_ledger(runs):
    accepted = {}
    for run_id, stages in sorted(runs.items()):
        for line in stages:
            status, name = line.split()
            require(status in {"PASS", "FAIL"}, "unknown stage status")
            require(name not in accepted, f"repeated accepted case {name}")
            if status == "PASS":
                accepted[name] = run_id
    return accepted


def audit(folder):
    folder = folder.resolve()
    checked = manifest(folder / "FILES.sha256")
    present = {p for p in folder.rglob("*") if p.is_file()}
    require(checked == present - {folder / "FILES.sha256"}, "unlisted delivery file")
    count = rows(folder / "MATRIX.csv")
    runs = {}
    for d in sorted((folder / "runs").iterdir()):
        raw = d / "raw"
        manifest(raw / "EVIDENCE.sha256")
        run = json.loads((d / "completion.json").read_text())
        job = json.loads((d / "job.json").read_text())
        artifact = json.loads((d / "sealed.json").read_text())
        require(artifact["digest"] == "sha256:" + digest(d / "sealed.zip"), "sealed digest")
        require(run["id"] == job["run_id"] == artifact["workflow_run"]["id"] == int(d.name),
                "run identity")
        sha, run_id, attempt, code = (raw / "run.txt").read_text().splitlines()
        require(d.name == run_id and attempt == "1", "unexpected attempt")
        require(sha == job["head_sha"] == run["head_sha"] == artifact["workflow_run"]["head_sha"],
                "commit mismatch")
        require((code == "0") == (run["conclusion"] == "success"), "job status mismatch")
        if not (raw / "stages.txt").exists():
            require(code != "0" and not (raw / "device").exists(), "missing instrumentation")
            print(d.name, "stopped before installation")
            continue
        require("kvm-vm" in (raw / "accel/kvm-fds.txt").read_text(), "KVM not active")
        hashes = [s.split()[0] for s in (raw / "device/installed.txt").read_text().splitlines()]
        expected = [s.split()[0] for s in (raw / "build/SHA256SUMS").read_text().splitlines()]
        require(len(hashes) == 2 and hashes == expected, "installed APK mismatch")
        require(hashes[0] == "f4a9129b45fb1f9e638cb9082ad1c249800041d29933d113e82874f45f570d2d",
                "application changed")
        variant = (raw / "REVISION").read_text().strip().rsplit("-", 1)[1]
        require(variant.isalnum(), "invalid version")
        harness = folder / "harness" / variant
        require(hashes[1] == digest(harness / "app-debug-androidTest.apk"), "test APK changed")
        require(digest(harness / "INPUT.sha256") == digest(raw / "INPUT.sha256"), "input changed")
        stages = (raw / "stages.txt").read_text().splitlines()
        require((code == "0") == all(line.startswith("PASS ") for line in stages), "stage result")
        for line in stages:
            status, name = line.split()
            require(name.isalnum(), "invalid stage")
            if status == "PASS":
                record = (raw / name / "instrumentation.txt").read_text()
                require("OK (1 test)" in record and record.count("INSTRUMENTATION_STATUS_CODE: 0") == 1,
                        "missing Android success")
        runs[int(d.name)] = stages
    accepted = stage_ledger(runs)
    require(set(accepted) == {"cancelAdf", "dropAdf", "multi", "article", "protected", "rtl"},
            "missing or unknown stage")
    print("Verified", len(checked), "file hashes,", count, "IDs")
    for name, identifier in sorted(accepted.items()):
        print(name, identifier)


if __name__ == "__main__":
    audit(Path(sys.argv[1]))
