"""Copy GitHub wallet secrets into versioned Google Secret Manager bindings."""

import os
import subprocess
import sys

PROJECTS = {"dev": "socialsports-44162", "prod": "socialsportsprod"}
CERT = "APPLE_WALLET_CERT_P12_BASE64"
PASSWORD = "APPLE_WALLET_CERT_PASSWORD"
SIGNING = "WALLET_LINK_SIGNING_SECRET"


def gcloud(project, *args, data=None):
    return subprocess.run(
        ["gcloud", "secrets", *args, "--project", project, "--quiet"],
        input=data, stdout=subprocess.PIPE, check=True,
    ).stdout


def sync_version(project, name, value):
    existing = gcloud(project, "list", f"--filter=name:{name}", "--format=value(name)")
    if name not in [line.rsplit("/", 1)[-1] for line in existing.decode().splitlines()]:
        gcloud(project, "create", name, "--replication-policy=automatic")

    latest = gcloud(project, "versions", "list", name, "--sort-by=~createTime",
                    "--limit=1", "--format=value(name,state)").decode().strip()
    if latest:
        version, state = latest.split()
        version = version.rsplit("/", 1)[-1]
        if state.upper() == "ENABLED" and gcloud(
            project, "versions", "access", version, f"--secret={name}"
        ) == value:
            return version

    added = gcloud(project, "versions", "add", name, "--data-file=-",
                   "--format=value(name)", data=value)
    return added.decode().strip().rsplit("/", 1)[-1]


def configure(environment):
    project = PROJECTS[environment]
    values = {name: os.environ.get(name, "").encode() for name in (CERT, SIGNING, PASSWORD)}
    if not all(values.values()) or len(values[SIGNING]) < 32:
        raise ValueError("Check Apple credentials and the signing secret for " + environment)

    bindings = {}
    for name, value in values.items():
        version = sync_version(project, name, value)
        if not version.isdecimal():
            raise ValueError("Missing secret version for " + name)
        bindings[name] = f"{name}={name}:{version}"

    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
        print("endpoint=" + ",".join(bindings.values()), file=output)
        print("email=" + bindings[CERT] + "," + bindings[SIGNING], file=output)


if __name__ == "__main__":
    configure(sys.argv[1])
