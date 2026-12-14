"""Copy one S3 bucket to another (the netcup move, December 2026).

    uv run python tools/copy_store.py <old .env.sops> <new .env.sops> [--dry]

Each file is a sops-encrypted dotenv: s3.env.sops (the world store: S3_ENDPOINT, S3_BUCKET,
S3_ACCESS_KEY, S3_SECRET_KEY) or backup.env.sops (the restic repository: RESTIC_REPOSITORY
s3:<endpoint>/<bucket>, AWS_ACCESS_KEY_ID, AWS_SECRET_ACCESS_KEY). A restic repository copied
file by file is the same repository, with the same password.
Objects already in the new bucket with the same size are skipped, so it can be run again (for
example right before the cutover) to pick up what was uploaded since. Nothing is ever deleted.
"""

import subprocess
import sys
import tempfile

import boto3


def env(path):
    out = subprocess.run(["sops", "-d", "--input-type", "dotenv", "--output-type", "dotenv", path],
                         capture_output=True, text=True, check=True).stdout
    e = dict(line.split("=", 1) for line in out.splitlines() if "=" in line)
    if "RESTIC_REPOSITORY" in e:
        endpoint, bucket = e["RESTIC_REPOSITORY"].removeprefix("s3:").rsplit("/", 1)
        e = {"S3_ENDPOINT": endpoint, "S3_BUCKET": bucket,
             "S3_ACCESS_KEY": e["AWS_ACCESS_KEY_ID"], "S3_SECRET_KEY": e["AWS_SECRET_ACCESS_KEY"]}
    return e


def client(e):
    region = e["S3_ENDPOINT"].split("//")[1].split(".")[0]
    return boto3.client("s3", endpoint_url=e["S3_ENDPOINT"], aws_access_key_id=e["S3_ACCESS_KEY"],
                        aws_secret_access_key=e["S3_SECRET_KEY"], region_name=region)


def listing(c, bucket):
    objects = {}
    for page in c.get_paginator("list_objects_v2").paginate(Bucket=bucket):
        for o in page.get("Contents", []):
            objects[o["Key"]] = o["Size"]
    return objects


def main():
    old_env, new_env = env(sys.argv[1]), env(sys.argv[2])
    dry = "--dry" in sys.argv
    old, new = client(old_env), client(new_env)
    old_bucket, new_bucket = old_env["S3_BUCKET"], new_env["S3_BUCKET"]
    have = listing(new, new_bucket)
    todo = {k: s for k, s in listing(old, old_bucket).items() if have.get(k) != s}
    print(f"{len(todo)} objects to copy, {sum(todo.values()) / 1e9:.2f} GB" + (" (dry run)" if dry else ""))
    for i, (key, size) in enumerate(sorted(todo.items()), 1):
        print(f"[{i}/{len(todo)}] {key} ({size / 1e6:.1f} MB)", flush=True)
        if dry:
            continue
        with tempfile.TemporaryFile() as f:
            old.download_fileobj(old_bucket, key, f)
            f.seek(0)
            new.upload_fileobj(f, new_bucket, key)
    if not dry:
        now = listing(new, new_bucket)
        missing = {k for k, s in listing(old, old_bucket).items() if now.get(k) != s}
        print("all objects present with the same size" if not missing else f"MISSING or different: {sorted(missing)}")


if __name__ == "__main__":
    main()
