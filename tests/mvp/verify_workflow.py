"""Run the MVP HTTP workflow against disposable local services and PostgreSQL.

Build both bootJar tasks first. Requires Docker, Python 3 and Java 25.
The caller's running services and database are never used by this test.
"""

import argparse
import concurrent.futures
import json
import socket
import subprocess
import tempfile
import threading
import time
import urllib.error
import urllib.request
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
PASSWORD = "projectms-test"
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def check(condition, message):
    if not condition:
        raise AssertionError(message)


def command(*args):
    return subprocess.check_output(args, text=True, stderr=subprocess.STDOUT).strip()


def free_port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


def request(method, url, body=None, key=None):
    data = None if body is None else json.dumps(body).encode()
    headers = {"Content-Type": "application/json"} if data is not None else {}
    if key is not None:
        headers["Idempotency-Key"] = key
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        response = OPENER.open(req, timeout=12)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        payload = response.read()
        if payload and "json" in response.headers.get("Content-Type", ""):
            payload = json.loads(payload)
        return response.status, response.headers, payload


def expect(response, status):
    check(response[0] == status, f"Expected HTTP {status}, got {response[0]}: {response[2]}")
    return response[2]


def wait_until_ready(probe, description, timeout=40):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        try:
            if probe():
                return
        except (OSError, subprocess.SubprocessError):
            pass
        time.sleep(0.25)
    raise RuntimeError(f"Timed out waiting for {description}")


def sql(container, query):
    return command(
        "docker", "exec", container, "psql", "-U", "postgres", "-d", "postgres",
        "-v", "ON_ERROR_STOP=1", "-Atq", "-c", query
    )


def start_service(java, jar, port, db_port, schema, log_path, logistics_url=None):
    url = f"jdbc:postgresql://127.0.0.1:{db_port}/postgres?currentSchema={schema}"
    args = [
        java, "-jar", str(jar), f"--server.port={port}", "--server.address=127.0.0.1",
        f"--spring.datasource.url={url}", "--spring.datasource.username=postgres",
        f"--spring.datasource.password={PASSWORD}", f"--spring.flyway.url={url}",
        "--spring.flyway.user=postgres", f"--spring.flyway.password={PASSWORD}",
    ]
    if logistics_url:
        args.extend([f"--projectms.logistics.base-url={logistics_url}",
                     "--projectms.logistics.connect-timeout-ms=1000",
                     "--projectms.logistics.read-timeout-ms=3000"])
    with log_path.open("w", encoding="utf-8") as log:
        process = subprocess.Popen(
            args, stdout=log, stderr=subprocess.STDOUT,
            creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
        )
    try:
        def ready():
            if process.poll() is not None:
                raise RuntimeError(f"{jar.name} stopped unexpectedly")
            return request("GET", f"http://127.0.0.1:{port}/openapi.yaml")[0] == 200
        wait_until_ready(ready, jar.name)
        return process
    except Exception:
        stop_service(process)
        print(log_path.read_text(encoding="utf-8", errors="replace")[-8000:])
        raise


def stop_service(process):
    if process is not None and process.poll() is None:
        process.terminate()
        try:
            process.wait(timeout=10)
        except subprocess.TimeoutExpired:
            process.kill()
            process.wait(timeout=10)


def concurrent_calls(first, second):
    barrier = threading.Barrier(2)
    def run(action):
        barrier.wait(timeout=5)
        return action()
    with concurrent.futures.ThreadPoolExecutor(max_workers=2) as executor:
        a = executor.submit(run, first)
        b = executor.submit(run, second)
        return a.result(timeout=15), b.result(timeout=15)


class DelayedReplyProxy:
    """Forward a real reservation call and delay one reply after Logistics responds."""

    def __init__(self, logistics_url):
        self.delay_next = threading.Event()
        self.delay_next.set()
        self.received_result = threading.Event()
        proxy = self

        class Handler(BaseHTTPRequestHandler):
            def read_request_body(self):
                if self.headers.get("Transfer-Encoding", "").lower() == "chunked":
                    chunks = []
                    while True:
                        size = int(self.rfile.readline().split(b";", 1)[0].strip(), 16)
                        if size == 0:
                            # Consume optional trailers and the terminating blank line.
                            while self.rfile.readline().strip():
                                pass
                            return b"".join(chunks)
                        chunks.append(self.rfile.read(size))
                        self.rfile.read(2)  # CRLF after each chunk.
                return self.rfile.read(int(self.headers.get("Content-Length", 0)))

            def do_PUT(self):
                body = self.read_request_body()
                upstream = urllib.request.Request(
                    logistics_url + self.path, data=body, method="PUT",
                    headers={"Content-Type": "application/json"},
                )
                try:
                    response = OPENER.open(upstream, timeout=10)
                except urllib.error.HTTPError as error:
                    response = error
                with response:
                    payload = response.read()
                    code = response.status
                    content_type = response.headers.get("Content-Type", "application/json")
                if proxy.delay_next.is_set() and code == 200:
                    proxy.delay_next.clear()
                    proxy.received_result.set()
                    time.sleep(4.5)
                try:
                    self.send_response(code)
                    self.send_header("Content-Type", content_type)
                    self.send_header("Content-Length", str(len(payload)))
                    self.end_headers()
                    self.wfile.write(payload)
                except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
                    pass  # The client has already timed out.

            def log_message(self, *_args):
                pass

        self.server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)

    @property
    def url(self):
        return f"http://127.0.0.1:{self.server.server_port}"

    def __enter__(self):
        self.thread.start()
        return self

    def __exit__(self, *_args):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=5)


def verify_workflow(java):
    mission_jar = ROOT / "services/mission-control/build/libs/mission-control-0.0.1-SNAPSHOT.jar"
    logistics_jar = ROOT / "services/logistics/build/libs/logistics-0.0.1-SNAPSHOT.jar"
    check(mission_jar.is_file() and logistics_jar.is_file(), "Build both bootJar tasks first.")
    container_name = f"projectms-mvp-test-{uuid.uuid4().hex[:12]}"
    started = False
    mission_process = logistics_process = None
    mission_port, logistics_port = free_port(), free_port()
    while logistics_port == mission_port:
        logistics_port = free_port()
    mission_url = f"http://127.0.0.1:{mission_port}"
    logistics_url = f"http://127.0.0.1:{logistics_port}"
    with tempfile.TemporaryDirectory(prefix="projectms-mvp-") as directory:
        logs = Path(directory)
        try:
            command("docker", "run", "--rm", "-d", "--name", container_name,
                    "-p", "127.0.0.1::5432", "-e", f"POSTGRES_PASSWORD={PASSWORD}", "postgres:17")
            started = True
            wait_until_ready(
                lambda: "accepting connections" in command(
                    "docker", "exec", container_name, "pg_isready", "-h", "127.0.0.1", "-U", "postgres"),
                "isolated PostgreSQL",
            )
            db_port = int(command("docker", "port", container_name, "5432/tcp").rsplit(":", 1)[1])
            sql(container_name, "create schema mission_control; create schema logistics;")

            logistics_process = start_service(java, logistics_jar, logistics_port, db_port, "logistics",
                                               logs / "logistics.log")
            seed = (ROOT / "services/logistics/db/seed-logistics.sql").read_text(encoding="utf-8")
            sql(container_name, seed)
            mission_process = start_service(java, mission_jar, mission_port, db_port, "mission_control",
                                             logs / "mission.log", logistics_url)
            for url in (mission_url, logistics_url):
                expect(request("GET", url + "/swagger-ui.html"), 200)
                expect(request("GET", url + "/openapi.yaml"), 200)
            for schema in ("mission_control", "logistics"):
                check(sql(container_name, f"select version from {schema}.flyway_schema_history where success") == "1",
                      f"Expected V1 applied in {schema}")
            print("PASS: both services start independently, apply Flyway V1, and serve Swagger/OpenAPI")

            def stock(sku="FUEL-UNIT"):
                return int(sql(container_name, f"select available_quantity from logistics.inventory_items where sku='{sku}'"))

            def post(key, units=10, name="Lunar Survey"):
                return request("POST", mission_url + "/missions",
                               {"missionName": name, "fuelUnits": units}, key)

            def get_mission(mission_id):
                return expect(request("GET", f"{mission_url}/missions/{mission_id}"), 200)

            def reservation_for(attempt_id):
                return sql(container_name, f"select reservation_id from logistics.reservations where attempt_id='{attempt_id}'")

            def mission_count():
                return int(sql(container_name, "select count(*) from mission_control.missions"))

            check(stock() == 100, "Unexpected initial stock")
            key = str(uuid.uuid4())
            response = post(key)
            created = expect(response, 201)
            check(created["status"] == "RESOURCES_RESERVED", "Expected reservation")
            check(response[1]["Location"] == f"/missions/{created['missionId']}", "Incorrect Location")
            check(get_mission(created["missionId"]) == created, "GET does not match created mission")
            check(stock() == 90, "Expected 90 available units")
            check(reservation_for(created["preparationAttemptId"]) == created["reservationResult"]["reservationId"],
                  "Reservation mismatch between schemas")
            check(expect(post(key), 201) == created and stock() == 90 and mission_count() == 1, "Duplicate replay effect")
            expect(post(key, 20), 409)
            check(stock() == 90 and mission_count() == 1, "Conflict mutated state")
            print("PASS: create, GET, replay, conflict, consistent persisted reservation")

            rejected_key = str(uuid.uuid4())
            rejected = expect(post(rejected_key, 1000), 201)
            check(rejected["status"] == "REJECTED" and stock() == 90, "Incorrect business rejection")
            check(expect(post(rejected_key, 1000), 201) == rejected, "Rejection replay changed outcome")
            check(not reservation_for(rejected["preparationAttemptId"]), "Rejected reservation exists")
            print("PASS: insufficient inventory and replayed business rejection")

            concurrent_key = str(uuid.uuid4())
            a, b = concurrent_calls(lambda: post(concurrent_key), lambda: post(concurrent_key))
            a, b = expect(a, 201), expect(b, 201)
            check(a == b and a["status"] == "RESOURCES_RESERVED" and stock() == 80 and mission_count() == 3,
                  "Concurrent replays did not converge")
            check(bool(reservation_for(a["preparationAttemptId"])), "No reservation for concurrent mission")
            print("PASS: simultaneous mission POSTs with the same idempotency key")

            def reserve(attempt_id, sku):
                return request("PUT", f"{logistics_url}/internal/reservation-attempts/{attempt_id}",
                               {"missionId": str(mission_id), "fuelSku": sku, "quantity": 10})

            mission_id = uuid.uuid4()
            for sku in ("CONCURRENT-SAME", "CONCURRENT-DIFFERENT"):
                sql(container_name, f"insert into logistics.inventory_items values ('{sku}', 10)")
            attempt_id = uuid.uuid4()
            a, b = concurrent_calls(lambda: reserve(attempt_id, "CONCURRENT-SAME"),
                                    lambda: reserve(attempt_id, "CONCURRENT-SAME"))
            a, b = expect(a, 200), expect(b, 200)
            check(a == b and a["status"] == "RESERVED" and stock("CONCURRENT-SAME") == 0,
                  "Concurrent duplicate Logistics reservation")
            first_id, second_id = uuid.uuid4(), uuid.uuid4()
            a, b = concurrent_calls(lambda: reserve(first_id, "CONCURRENT-DIFFERENT"),
                                    lambda: reserve(second_id, "CONCURRENT-DIFFERENT"))
            a, b = expect(a, 200), expect(b, 200)
            check({a["status"], b["status"]} == {"RESERVED", "REJECTED"}
                  and stock("CONCURRENT-DIFFERENT") == 0, "Competing attempts oversold inventory")
            check(int(sql(container_name, "select count(*) from logistics.reservations r join logistics.reservation_attempts a on a.attempt_id=r.attempt_id where a.fuel_sku in ('CONCURRENT-SAME','CONCURRENT-DIFFERENT')")) == 2,
                  "Incorrect number of concurrency-test reservations")
            print("PASS: concurrent Logistics replays and competition for the last units")

            for invalid_key in (None, "", "   ", "x" * 256):
                expect(post(invalid_key), 400)
            for invalid_body in (
                {"missionName": "Lunar Survey"}, {"missionName": "Lunar Survey", "fuelUnits": 0},
                {"missionName": "   ", "fuelUnits": 10}, {"missionName": "x" * 151, "fuelUnits": 10},
            ):
                expect(request("POST", mission_url + "/missions", invalid_body, str(uuid.uuid4())), 400)
            expect(request("GET", f"{mission_url}/missions/{uuid.uuid4()}"), 404)
            expect(request("GET", f"{mission_url}/missions/invalid"), 400)
            check(mission_count() == 3 and stock() == 80, "Invalid requests changed persisted state")
            print("PASS: missing/invalid headers, invalid bodies, unknown and malformed mission IDs")

            stop_service(logistics_process)
            logistics_process = None
            unavailable_key = str(uuid.uuid4())
            started_at = time.monotonic()
            response = post(unavailable_key)
            pending = expect(response, 202)
            check(time.monotonic() - started_at < 8, "Unbounded unavailable-service call")
            check(response[1]["Location"] == f"/missions/{pending['missionId']}", "Pending Location missing")
            check(pending["status"] == "PENDING_RECONCILIATION", "Expected pending reconciliation")
            check(get_mission(pending["missionId"]) == pending and stock() == 80, "Unexpected pending state")
            logistics_process = start_service(java, logistics_jar, logistics_port, db_port, "logistics",
                                               logs / "logistics-restarted.log")
            recovered = expect(post(unavailable_key), 201)
            check(recovered["missionId"] == pending["missionId"]
                  and recovered["preparationAttemptId"] == pending["preparationAttemptId"]
                  and recovered["status"] == "RESOURCES_RESERVED" and stock() == 70,
                  "Replay after unavailable Logistics did not recover")
            print("PASS: stopped Logistics, bounded failure, restart and replay")

            stop_service(mission_process)
            mission_process = None
            with DelayedReplyProxy(logistics_url) as proxy:
                mission_process = start_service(java, mission_jar, mission_port, db_port, "mission_control",
                                                 logs / "mission-proxy.log", proxy.url)
                lost_reply_key = str(uuid.uuid4())
                pending = expect(post(lost_reply_key), 202)
                check(proxy.received_result.is_set(), "The proxy did not receive a committed Logistics reply")
                check(pending["status"] == "PENDING_RECONCILIATION" and stock() == 60,
                      "Expected unknown outcome after Logistics committed")
                check(get_mission(pending["missionId"]) == pending, "Pending mission cannot be queried")
                saved_reservation = reservation_for(pending["preparationAttemptId"])
                check(bool(saved_reservation), "No persisted reservation before timeout recovery")
                stop_service(mission_process)
                mission_process = None

            mission_process = start_service(java, mission_jar, mission_port, db_port, "mission_control",
                                             logs / "mission-restarted.log", logistics_url)
            recovered = expect(post(lost_reply_key), 201)
            check(recovered["missionId"] == pending["missionId"]
                  and recovered["preparationAttemptId"] == pending["preparationAttemptId"]
                  and recovered["reservationResult"]["reservationId"] == saved_reservation
                  and recovered["status"] == "RESOURCES_RESERVED"
                  and stock() == 60 and mission_count() == 5,
                  "Recovery after Mission Control restart duplicated or lost the reservation")
            print("PASS: reply lost after commit, pending lookup, Mission Control restart, same reservation recovered")
            print("All MVP cross-process checks passed.")
        except Exception:
            for log in sorted(logs.glob("*.log")):
                print(f"--- {log.name} (tail) ---")
                print(log.read_text(encoding="utf-8", errors="replace")[-4000:])
            raise
        finally:
            stop_service(mission_process)
            stop_service(logistics_process)
            if started:
                command("docker", "stop", container_name)
                print("Removed disposable PostgreSQL container.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java", default="java", help="Path to Java 25 executable")
    verify_workflow(parser.parse_args().java)
