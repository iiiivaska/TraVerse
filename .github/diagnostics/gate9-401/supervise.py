import os
from pathlib import Path
import re
import selectors
import signal
import subprocess
import threading
import time

MARKER = re.compile(
    rb"GATE9_OBSERVE (?:test|suite)-(?:start|end) "
    rb"[A-Za-z0-9_.$-]{1,160} [A-Za-z0-9_.$-]{1,160}(?: SUCCESS| FAILURE| SKIPPED)?"
)
TASK = re.compile(rb"> Task :[A-Za-z0-9:_-]+(?: [A-Z-]+)?")
STATE = re.compile(r"\s+java\.lang\.Thread\.State: ([A-Z_]+)")
FRAME = re.compile(r"\s+at ((?:java|jdk|org\.gradle|com\.traverse)\.[\w.$<>]+)\(")


def observe(line):
    if MARKER.fullmatch(line) or TASK.fullmatch(line):
        print(line.decode("ascii"), flush=True)


def owned_jvms(group):
    for proc in Path("/proc").iterdir():
        if not proc.name.isdecimal():
            continue
        pid = int(proc.name)
        try:
            if os.getpgid(pid) != group:
                continue
            args = (proc / "cmdline").read_bytes().split(b"\0")
        except OSError:
            continue
        for main_class, role in (
            (b"worker.org.gradle.process.internal.worker.GradleWorkerMain", "worker"),
            (b"org.gradle.launcher.daemon.bootstrap.GradleDaemon", "daemon"),
        ):
            if main_class in args:
                yield pid, role


def sample_threads(group):
    found = sorted(owned_jvms(group), key=lambda entry: (entry[1] != "worker", entry[0]))
    print(f"Thread sample: {len(found)} owned Gradle JVMs", flush=True)
    for pid, role in found[:4]:
        try:
            if os.getpgid(pid) != group:
                continue
            dump = subprocess.run(
                ["jcmd", str(pid), "Thread.print"],
                stdin=subprocess.DEVNULL,
                capture_output=True,
                timeout=5,
                text=True,
                errors="replace",
            )
        except (OSError, subprocess.TimeoutExpired):
            print(f"Thread sample unavailable: {role} pid={pid}", flush=True)
            continue
        print(f"Thread sample: {role} pid={pid} exit={dump.returncode}", flush=True)
        for line in dump.stdout.splitlines():
            state = STATE.fullmatch(line)
            frame = FRAME.match(line)
            if state:
                print(f"  state={state[1]}", flush=True)
            elif frame:
                print(f"  at {frame[1]}", flush=True)


def supervise(command, sample_after=420, limit=480, sampler=sample_threads):
    start = time.monotonic()
    process = subprocess.Popen(
        command,
        stdin=subprocess.DEVNULL,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        start_new_session=True,
    )
    pending = b""
    sampled = False
    dropping = False
    try:
        with selectors.DefaultSelector() as selector:
            selector.register(process.stdout, selectors.EVENT_READ)
            while True:
                elapsed = time.monotonic() - start
                if elapsed >= limit:
                    print(f"Diagnostic invocation exceeded {limit} seconds", flush=True)
                    return 124
                if not sampled and elapsed >= sample_after:
                    sampled = True
                    threading.Thread(target=sampler, args=(process.pid,), daemon=True).start()
                if not selector.get_map() and process.poll() is not None:
                    print(f"Gradle process exited: {process.returncode}", flush=True)
                    return process.returncode
                for event, _ in selector.select(
                    min(0.2, (limit if sampled else sample_after) - elapsed)
                ):
                    chunk = os.read(event.fd, 8192)
                    if not chunk:
                        selector.unregister(event.fd)
                        continue
                    data = pending + chunk
                    *complete, pending = data.split(b"\n")
                    for line in complete:
                        if not dropping:
                            observe(line)
                        dropping = False
                    if len(pending) > 1024:
                        pending = b""
                        dropping = True
    finally:
        try:
            os.killpg(process.pid, signal.SIGKILL)
        except ProcessLookupError:
            pass
        process.wait(timeout=3)
        process.stdout.close()


def terminate(signum, _frame):
    raise SystemExit(128 + signum)


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, terminate)
    signal.signal(signal.SIGINT, terminate)
    init_script = Path(__file__).with_name("lifecycle.init.gradle").resolve()
    raise SystemExit(supervise([
        "gradle", ":apps:android:testDebugUnitTest",
        "--no-daemon", "--no-configuration-cache", "--stacktrace",
        "--info", "--console=plain", "-I", str(init_script),
    ]))
