import json
import os
import subprocess


AWS = "588081155987.dkr.ecr.ap-southeast-2.amazonaws.com/petclinic/preview"
GCP = "asia-southeast1-docker.pkg.dev/petclinic-multicloud/petclinic"
SERVICES = {
    **{name: ("aws", AWS) for name in ("customers", "billing", "gateway")},
    **{name: ("gcp", f"{GCP}/preview-{name}") for name in ("vets", "visits", "appointments")},
}
SHARED = (".github/workflows/", ".github/scripts/", "tests/", "tools/local/")


def preview_base():
    repo = os.environ["GITHUB_REPOSITORY"]
    deployments = subprocess.check_output(
        ["gh", "api", f"repos/{repo}/deployments?environment=preview&per_page=30"],
        text=True,
    )
    for deployment in json.loads(deployments):
        statuses = subprocess.check_output(
            ["gh", "api", f"repos/{repo}/deployments/{deployment['id']}/statuses?per_page=1"],
            text=True,
        )
        latest = json.loads(statuses)
        if latest and latest[0]["state"] == "success":
            base = deployment["sha"]
            if subprocess.run(["git", "merge-base", "--is-ancestor", base, "HEAD"]).returncode:
                raise ValueError("Preview is ahead of this run or uses a different history")
            return base
    return None


def changed_services(base):
    if not base or set(base) == {"0"}:
        return SERVICES
    diff = subprocess.run(
        ["git", "diff", "--no-renames", "--name-only", "-z", base, "HEAD"],
        capture_output=True,
        check=True,
    )
    paths = diff.stdout.decode().split("\0")
    if any(path.startswith(SHARED) for path in paths):
        return SERVICES
    return {
        path.split("/")[1]
        for path in paths
        if path.startswith("services/") and path.split("/")[1] in SERVICES
    }


if __name__ == "__main__":
    base = os.environ.get("DIFF_BASE")
    if (os.environ.get("GITHUB_EVENT_NAME") == "push"
            and os.environ.get("GITHUB_REF") == "refs/heads/main"
            and os.environ.get("PREVIEW_ENABLED") == "true"):
        base = preview_base()
    selected = changed_services(base)
    matrix = [
        {"service": name, "cloud": cloud, "image": image}
        for name, (cloud, image) in SERVICES.items()
        if name in selected
    ]
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
        print(f"services={json.dumps(matrix, separators=(',', ':'))}", file=output)
