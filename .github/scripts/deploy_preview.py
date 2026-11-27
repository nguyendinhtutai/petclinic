import json
import os
from pathlib import Path
import re
import socket
import subprocess
import time
from urllib.request import urlopen

from changed_services import SERVICES


CONTEXT = {"aws": "petclinic-aws-preview", "gcp": "petclinic-gcp-preview"}
ORDER = ("customers", "vets", "visits", "appointments", "billing", "gateway")


def kubectl(cloud, *args, capture=False):
    return subprocess.run(
        ["kubectl", "--context", CONTEXT[cloud], "-n", "petclinic-preview", *args],
        check=True, text=True, capture_output=capture,
    ).stdout


def release_images():
    release = {}
    commit = os.environ["GITHUB_SHA"]
    for path in Path("release").glob("*.json"):
        item = json.loads(path.read_text(encoding="utf-8"))
        service = item["service"]
        cloud, repo = SERVICES[service]
        image = item["image"]
        if (service in release or item["cloud"] != cloud or item["commit"] != commit
                or not re.fullmatch(re.escape(repo) + r"@sha256:[a-f0-9]{64}", image)):
            raise ValueError(f"Invalid release artifact for {service}")
        release[service] = image
    if not release:
        raise ValueError("Release has no service images")
    return release


def rollout(service, image):
    cloud, _ = SERVICES[service]
    kubectl(cloud, "set", "image", f"deployment/{service}", f"{service}={image}", "--request-timeout=30s")
    kubectl(cloud, "rollout", "status", f"deployment/{service}", "--timeout=660s")


def smoke():
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        port = listener.getsockname()[1]
    base = f"http://127.0.0.1:{port}"
    with subprocess.Popen(
        ["kubectl", "--context", CONTEXT["aws"], "-n", "petclinic-preview", "port-forward",
         "--address", "127.0.0.1", "svc/gateway", f"{port}:8080"]
    ) as forward:
        try:
            for _ in range(20):
                if forward.poll() is not None:
                    raise RuntimeError("Preview port-forward exited")
                try:
                    with urlopen(f"{base}/actuator/health", timeout=2) as response:
                        if json.load(response)["status"] == "UP":
                            break
                except OSError:
                    time.sleep(1)
            else:
                raise RuntimeError("Preview gateway failed its health check")
            subprocess.run(["bash", "tests/smoke-test.sh"], check=True, timeout=160,
                           env={**os.environ, "BASE_URL": base, "EXPECT_VISITS_AVAILABLE": "true"})
        finally:
            forward.terminate()


def main():
    if not os.environ.get("API_KEY"):
        raise ValueError("Missing preview smoke test key")
    release = release_images()
    previous = {}
    for service in release:
        cloud, _ = SERVICES[service]
        workload = json.loads(kubectl(cloud, "get", "deployment", service,
                                      "-o", "json", "--request-timeout=20s", capture=True))
        if workload["metadata"]["namespace"] != "petclinic-preview":
            raise ValueError("Unexpected deployment namespace")
        containers = workload["spec"]["template"]["spec"]["containers"]
        image = next(container["image"] for container in containers if container["name"] == service)
        if not re.search(r"@sha256:[a-f0-9]{64}$", image):
            raise ValueError(f"Previous {service} image is not pinned by digest")
        previous[service] = image

    attempted = []
    try:
        for service in ORDER:
            if service in release and release[service] != previous[service]:
                attempted.append(service)
                rollout(service, release[service])
        smoke()
    except (Exception, KeyboardInterrupt):
        failed = []
        for service in reversed(attempted):
            try:
                rollout(service, previous[service])
            except subprocess.CalledProcessError:
                failed.append(service)
        if failed:
            print("Rollback needs attention for: " + ", ".join(failed), flush=True)
        elif attempted:
            print("Restored previous image digests; checking preview health.", flush=True)
            smoke()
        raise


if __name__ == "__main__":
    main()
