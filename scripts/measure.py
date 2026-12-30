#!/usr/bin/env python3
"""측정 스크립트. 한 회차 = DB 초기화 → 수집기 새 컨테이너 → 잡 1건 → 저장된 표본 대조.

사용: scripts/measure.py check | live-set | heap-limit | elapsed | restart | all
결과: reports/*.csv, 대표 회차의 로그는 reports/logs/
"""
import csv
import json
import os
import re
import statistics
import subprocess
import sys
import time
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
REPORTS = Path(os.environ.get("REPORTS_DIR", ROOT / "reports"))
APP = "http://127.0.0.1:18090"
FROM = 1767225600            # 2026-01-01T00:00:00Z
RESOURCES, PER_HOUR = 120, 240   # 리소스 수, 리소스 하나의 시간당 표본 수(15초 간격)
FULL, WINDOW, BATCH, BATCH_RECOVER = "전체 조회", "시간 윈도우", "Spring Batch", "Spring Batch (기동 시 복구)"
METHOD_ENV = {FULL: "full", WINDOW: "window", BATCH: "spring-batch", BATCH_RECOVER: "spring-batch"}
RUN_TIMEOUT = 300
MB = 1024 * 1024


def sh(*args, env=None, check=True):
    r = subprocess.run(args, cwd=ROOT, env={**os.environ, **(env or {})}, text=True, capture_output=True, timeout=180)
    if check and r.returncode != 0:
        raise RuntimeError(f"{args}: {r.stderr[-500:]}")
    return r.stdout


def compose(*args, env=None, check=True):
    return sh("docker", "compose", "--profile", "collector", *args, env=env, check=check)


def sql_text(q):
    return sh("docker", "compose", "exec", "-T", "postgres", "psql", "-U", "lab", "-d", "lab", "-AtF", ",", "-c", q).strip()


def sql(q):
    return [line.split(",") for line in sql_text(q).splitlines()]


def http(path, method="GET"):
    with urllib.request.urlopen(urllib.request.Request(APP + path, method=method), timeout=10) as r:
        return r.read().decode()


def container():
    return compose("ps", "-aq", "collector").strip()


def state():
    s = json.loads(sh("docker", "inspect", "-f", "{{json .State}}", container()))
    return s["Status"], s["ExitCode"]


def logs():
    r = subprocess.run(["docker", "logs", "--timestamps", container()], text=True, stdout=subprocess.PIPE,
                       stderr=subprocess.STDOUT, timeout=60)
    return [l for l in r.stdout.splitlines() if re.match(r"\d{4}-\d\d-\d\dT", l)]


def at(line):
    """docker 로그 시각 → epoch 초"""
    base, frac = line.split(" ", 1)[0].rstrip("Z").split(".")
    return datetime.fromisoformat(base).replace(tzinfo=timezone.utc).timestamp() + float("0." + frac)


def wait_ready():
    end = time.time() + 120
    while time.time() < end:
        try:
            http("/ready")
            return
        except OSError:
            if state()[0] == "exited":
                break
            time.sleep(0.3)
    raise RuntimeError("수집기가 기동하지 않음")


def start(method, window_minutes, heap, **env):
    compose("rm", "-sf", "collector")
    sql_text("DROP SCHEMA public CASCADE; CREATE SCHEMA public;")
    compose("up", "-d", "collector",
            env={"METHOD": METHOD_ENV[method], "WINDOW_MINUTES": str(window_minutes or 60), "HEAP": heap, **env})
    wait_ready()


def trigger(hours):
    http(f"/runs?from={FROM}&to={FROM + hours * 3600}", "POST")


def wait_for(pattern, count=1, since=0.0, timeout=RUN_TIMEOUT):
    """로그에 pattern 이 count 번 나올 때까지. 컨테이너가 끝나거나 시간이 다하면 None"""
    end = time.time() + timeout
    while time.time() < end:
        status = state()[0]
        hits = [l for l in logs() if re.search(pattern, l) and at(l) >= since]
        if len(hits) >= count:
            return hits[count - 1]
        if status != "running":
            return None
        time.sleep(0.5)
    return None


def verify(hours):
    """기대 표본과 저장된 표본 대조. 값은 표본 API 와 같은 식으로 다시 계산한다."""
    expected = hours * PER_HOUR * RESOURCES
    rows, distinct, wrong = map(int, sql(f"""
        SELECT count(*), count(DISTINCT (resource_id, sampled_at)), count(*) FILTER (WHERE
          round(cpu_usage * 100) <> (right(resource_id, 3)::bigint * 37 + (extract(epoch FROM sampled_at)::bigint / 15) * 11) % 10000
          OR round(memory_usage * 100) <> (right(resource_id, 3)::bigint * 53 + (extract(epoch FROM sampled_at)::bigint / 15) * 17) % 10000)
        FROM usage_sample WHERE sampled_at >= to_timestamp({FROM}) AND sampled_at < to_timestamp({FROM + hours * 3600})""")[0])
    return {"expected_rows": expected, "rows": rows, "missing": expected - distinct,
            "duplicates": rows - distinct, "wrong_values": wrong}


def save(name, row):
    REPORTS.mkdir(parents=True, exist_ok=True)
    path = REPORTS / f"{name}.csv"
    new = not path.exists()
    with open(path, "a", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(row), lineterminator="\n")
        if new:
            w.writeheader()
        w.writerow(row)
    print(name, row, flush=True)


def save_log(name):
    d = REPORTS / "logs"
    d.mkdir(parents=True, exist_ok=True)
    keep = re.compile(r"lab\.collector|OutOfMemory|Terminating|[Oo]rphan|PSQLException|JobExecutionAlreadyRunning")
    (d / f"{name}.log").write_text("\n".join(l[:240] for l in logs() if keep.search(l)) + "\n")


def field(line, key):
    return re.search(rf"\b{key}=(\S+)", line).group(1)


def window_label(method, window):
    return "" if method == FULL else window


def live_set(rep, method, window, hours):
    start(method, window, "1g", MEASURE_LIVE_SET="true")
    trigger(hours)
    end = wait_for("RUN_END")
    points = [(field(l, "point"), int(field(l, "bytes"))) for l in logs() if " LIVE_SET " in l]
    before = [b for p, b in points if p == "before_fetch"]
    peak = max(points, key=lambda x: x[1])
    save("live-set", {"rep": rep, "method": method, "window_minutes": window_label(method, window), "range_hours": hours,
                      "completed": bool(end), "first_before_fetch_mb": round(before[0] / MB, 2),
                      "later_before_fetch_median_mb": round(statistics.median(before[1:]) / MB, 2) if len(before) > 1 else "",
                      "peak_mb": round(peak[1] / MB, 2), "peak_point": peak[0], **verify(hours)})
    if rep == 1:
        save_log(f"live-set-{METHOD_ENV[method]}-{window or 'all'}m-{hours}h")


def heap_limit(rep, method, window, hours):
    start(method, window, "128m")
    trigger(hours)
    end = wait_for("RUN_END")
    status, code = state()
    if end:
        outcome = "완료"
    elif status == "exited" and code == 3:
        outcome = "OOM 종료 (종료 코드 3)"
    else:
        outcome = f"미완료 ({status} {code})"
    save("heap-limit", {"rep": rep, "method": method, "window_minutes": window_label(method, window), "range_hours": hours,
                        "heap": "128m", "outcome": outcome, "run_ms": field(end, "ms") if end else "", **verify(hours)})
    if rep == 1:
        save_log(f"heap-limit-{METHOD_ENV[method]}-{hours}h")


def elapsed(rep, method, window, hours):
    start(method, window, "512m")
    trigger(hours)
    end = wait_for("RUN_END")
    fetches = [l for l in logs() if " FETCH " in l]
    save("elapsed", {"rep": rep, "method": method, "window_minutes": window_label(method, window), "range_hours": hours,
                     "run_ms": field(end, "ms") if end else "", "fetch_count": len(fetches),
                     "fetch_ms_total": sum(int(field(l, "ms")) for l in fetches),
                     "fetch_in_transaction": field(fetches[0], "in_transaction"), **verify(hours)})


def restart(rep, method, hours=12, chunk=140):
    start(method, 60, "512m", PAUSE_AT_CHUNK=str(chunk), RECOVER_ON_STARTUP=str(method == BATCH_RECOVER).lower())
    trigger(hours)
    if not wait_for("PAUSED_BEFORE_COMMIT"):
        raise RuntimeError("청크를 쓰는 중에 멈추지 않음")
    open_tx = int(sql_text("SELECT count(*) FROM pg_stat_activity WHERE datname = 'lab' "
                           "AND state = 'idle in transaction' AND backend_xid IS NOT NULL"))
    sh("docker", "kill", "-s", "KILL", container())
    killed = time.time()
    time.sleep(1)
    kept = int(sql_text("SELECT count(*) FROM usage_sample"))
    batch_status = sql_text("SELECT status FROM batch_job_execution") if METHOD_ENV[method] == "spring-batch" else ""
    events = [("SIGKILL", 0.0)]
    sh("docker", "start", container())
    manual = 0
    if method == BATCH:
        # 사람이 개입하지 않으면 재시도가 거부되는지 두 번 확인한 뒤 복구 API 를 부른다
        if not wait_for("RUN_FAILED", count=2, since=killed):
            raise RuntimeError("재시도가 두 번 거부되지 않음")
        http("/recover", "POST")
        events.append(("수동 복구 호출", time.time() - killed))
        manual = 1
    end = wait_for("RUN_END", since=killed)
    time.sleep(6)   # 잡 상태가 SUCCEEDED 로 저장될 때까지
    lines = [l for l in logs() if at(l) >= killed]
    names = (("Started CollectorApp", "재기동 완료"), ("RUN_START", "잡 시작"), ("RUN_FAILED", "잡 실패"),
             ("RECOVERED", "Spring Batch 실행 복구"), ("RUN_END", "잡 완료"))
    events += [(name, at(l) - killed) for l in lines for key, name in names if key in l]
    for h in json.loads(sql_text("SELECT jobasjson FROM jobrunr_jobs LIMIT 1"))["jobHistory"]:
        stamp = re.sub(r"(\.\d{1,6})\d*Z$", r"\1Z", h["createdAt"]).replace("Z", "+00:00")
        t = datetime.fromisoformat(stamp).timestamp()
        if t >= killed:
            events.append((f"JobRunr {h['state']}" + (f" ({h['message']})" if h.get("message") else ""), t - killed))
    events.sort(key=lambda e: e[1])
    refused = [l for l in lines if "RUN_FAILED" in l]
    last_start = [l for l in lines if "RUN_START" in l][-1]
    first_fetch = next(l for l in lines if " FETCH " in l)
    save("restart", {"rep": rep, "method": method, "range_hours": hours, "open_transactions_at_kill": open_tx,
                     "rows_after_kill": kept, "batch_status_after_kill": batch_status,
                     "resumed_at_row": (int(field(first_fetch, "from")) - FROM) // 15 * RESOURCES,
                     "orphan_detected_s": round(next(t for n, t in events if n.startswith("JobRunr FAILED")), 1),
                     "refused_retries": len(refused),
                     "refusal": re.search(r"error=\S*?(\w+Exception)", refused[0]).group(1) if refused else "",
                     "manual_steps": manual, "resumed_s": round(at(last_start) - killed, 1),
                     "completed_s": round(at(end) - killed, 1) if end else "", **verify(hours)})
    for name, t in events:
        save("restart-timeline", {"rep": rep, "method": method, "seconds_after_kill": round(t, 1), "event": name})
    if rep == 1:
        save_log(f"restart-{METHOD_ENV[method]}{'-recover' if method == BATCH_RECOVER else ''}")


LIVE_SET = [(FULL, 0, 6), (FULL, 0, 12), (FULL, 0, 24), (FULL, 0, 48), (WINDOW, 60, 6), (WINDOW, 60, 48),
            (WINDOW, 360, 48), (BATCH, 60, 6), (BATCH, 60, 48)]
HEAP_LIMIT = [(FULL, 0, 6), (FULL, 0, 12), (FULL, 0, 24), (FULL, 0, 48), (WINDOW, 60, 48), (BATCH, 60, 48)]
ELAPSED = [(FULL, 0, 24), (WINDOW, 60, 24), (BATCH, 60, 24)]
RESTART = [(FULL,), (WINDOW,), (BATCH,), (BATCH_RECOVER,)]


def rounds(n, fn, cells):
    """같은 칸을 이어서 돌리지 않고 전체 칸을 n 바퀴 돈다. 짝수 바퀴는 거꾸로 돈다."""
    for rep in range(1, n + 1):
        for cell in cells if rep % 2 else reversed(cells):
            fn(rep, *cell)


def check():
    live_set(1, WINDOW, 60, 2)
    heap_limit(1, BATCH, 60, 2)
    elapsed(1, FULL, 0, 2)
    for m in (FULL, BATCH, BATCH_RECOVER):
        restart(1, m, 2, 30)


STAGES = {
    "live-set": lambda: rounds(2, live_set, LIVE_SET),
    "heap-limit": lambda: rounds(3, heap_limit, HEAP_LIMIT),
    "elapsed": lambda: rounds(3, elapsed, ELAPSED),
    "restart": lambda: rounds(3, restart, RESTART),
    "check": check,
}


def main():
    stage = sys.argv[1]
    if stage == "check" and "REPORTS_DIR" not in os.environ:
        sys.exit("동작 확인은 REPORTS_DIR 을 레포 밖으로 지정하고 실행합니다")
    t = time.time()
    compose("up", "-d", "--wait", "postgres", "sample-api")
    try:
        for s in ["live-set", "heap-limit", "elapsed", "restart"] if stage == "all" else [stage]:
            STAGES[s]()
            print(f"== {s} 끝, 누적 {round((time.time() - t) / 60, 1)}분", flush=True)
    finally:
        compose("down", "-v", check=False)


if __name__ == "__main__":
    main()
