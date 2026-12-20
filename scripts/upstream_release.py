#!/usr/bin/env python3
"""Automation helpers for the fork's upstream-stable release workflow.

The GitHub Actions workflow (`.github/workflows/auto-upstream-release.yml`) calls
the subcommands in this file:

  detect   find the newest upstream stable release and decide whether to run
  prepare  re-apply fork submodule commits and merge the upstream tag
  validate check fork-specific release settings before building
  package  verify signed APKs, create the update manifest and release notes
  push     push submodule branches, master, merge branch and release tag
  release  idempotently create/update the GitHub Release and upload assets
  verify   verify the latest release manifest and APK URLs

Only the Python standard library and the git/Android build-tools CLI are used.
"""

import argparse
import json
import os
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request

DEFAULT_REPO = "mahmoudmardini-sw/SmartTube"
UPSTREAM_REPO = "yuliskov/SmartTube"
UPSTREAM_GIT = f"https://github.com/{UPSTREAM_REPO}.git"
EXPECTED_PACKAGE = "org.smarttube.stable"
EXPECTED_CERT_SHA256 = (
    "00d71e7408b969c32f9a59ce6981e85df83a9167339bd3c2cc5ca04fcc5966de"
)
STABLE_MANIFEST_URL = (
    "https://github.com/mahmoudmardini-sw/SmartTube/"
    "releases/latest/download/smarttube_stable.json"
)
SUBMODULES = {
    "SharedModules": {
        "fork_url": "https://github.com/mahmoudmardini-sw/SharedModules.git",
        "upstream_url": "https://github.com/yuliskov/SharedModules.git",
    },
    "MediaServiceCore": {
        "fork_url": "https://github.com/mahmoudmardini-sw/MediaServiceCore.git",
        "upstream_url": "https://github.com/yuliskov/MediaServiceCore.git",
    },
}
ABIS = ("arm64-v8a", "armeabi-v7a", "x86", "universal")
STABLE_TAG_RE = re.compile(r"^(\d+)\.(\d+)s$")


class AutomationError(Exception):
    pass


def repository():
    return os.environ.get("GITHUB_REPOSITORY", DEFAULT_REPO)


def github_token(required=True):
    token = os.environ.get("FORK_RELEASE_TOKEN") or os.environ.get("GITHUB_TOKEN") or ""
    if required and not token:
        raise AutomationError(
            "FORK_RELEASE_TOKEN is not set. Add it as a repository Actions secret."
        )
    return token


def write_summary(markdown):
    path = os.environ.get("GITHUB_STEP_SUMMARY")
    if path:
        with open(path, "a", encoding="utf-8") as f:
            f.write(markdown.rstrip() + "\n")


def emit_outputs(path, values):
    lines = [f"{key}={value}" for key, value in values.items()]
    text = "\n".join(lines)
    if path:
        with open(path, "a", encoding="utf-8") as f:
            f.write(text + "\n")
    else:
        print(text)


def git(args, cwd=None, check=True, capture=True, env=None):
    command = ["git"] + args
    proc = subprocess.run(
        command,
        cwd=cwd,
        text=True,
        stdout=subprocess.PIPE if capture else None,
        stderr=subprocess.PIPE if capture else None,
        env=env,
    )
    if check and proc.returncode != 0:
        detail = (proc.stderr or proc.stdout or "").strip()
        raise AutomationError(
            f"git {' '.join(args)} failed with exit code {proc.returncode}"
            + (f":\n{detail}" if detail else "")
        )
    return proc


def git_out(args, cwd=None):
    return git(args, cwd=cwd).stdout.strip()


def git_ok(args, cwd=None):
    return git(args, cwd=cwd, check=False).returncode == 0


def is_ancestor(ancestor, descendant, cwd=None):
    return git_ok(["merge-base", "--is-ancestor", ancestor, descendant], cwd=cwd)


def api_request(method, url, token, data=None, content_type=None, timeout=180, allow_404=False):
    headers = {
        "User-Agent": "SmartTube-upstream-release",
        "Accept": "application/vnd.github+json",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"
    if content_type:
        headers["Content-Type"] = content_type
    request = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            body = response.read()
            if response.status == 204 or not body:
                return None
            content_header = response.headers.get("Content-Type", "")
            if "json" in content_header:
                return json.loads(body.decode("utf-8"))
            return body
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", "replace")
        if allow_404 and exc.code == 404:
            return None
        raise AutomationError(
            f"GitHub API {method} {url} failed with HTTP {exc.code}: {body[:500]}"
        )


def fetch_upstream_tag(tag):
    ref = f"refs/tags/{tag}"
    if git_ok(["rev-parse", "--verify", "--quiet", f"{ref}^{{commit}}"]):
        return
    git(["fetch", "--no-tags", UPSTREAM_GIT, f"{ref}:{ref}"])


def parse_build_gradle(text):
    code_match = re.search(r"^\s*versionCode\s+(\d+)\s*$", text, re.MULTILINE)
    name_match = re.search(r"""^\s*versionName\s+["']([^"']+)["']""", text, re.MULTILINE)
    if not code_match or not name_match:
        raise AutomationError("Could not parse versionCode/versionName from build.gradle")
    return int(code_match.group(1)), name_match.group(1)


def parse_gitlink(ref, path, cwd=None):
    out = git_out(["ls-tree", ref, path], cwd=cwd)
    parts = out.split()
    if len(parts) < 3 or parts[1] != "commit":
        raise AutomationError(f"{ref} does not contain a gitlink at {path}")
    return parts[2]


def read_state(path):
    try:
        with open(path, "r", encoding="utf-8") as f:
            return json.load(f)
    except FileNotFoundError:
        raise AutomationError(f"Release state file not found: {path}")


def write_state(path, state):
    target = pathlib.Path(path)
    target.parent.mkdir(parents=True, exist_ok=True)
    tmp = target.with_suffix(target.suffix + ".tmp")
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(state, f, indent=2, ensure_ascii=False)
        f.write("\n")
    tmp.replace(target)


def expected_asset_names(version_name):
    return [
        f"SmartTube_stable_{version_name}_{abi}.apk" for abi in ABIS
    ] + ["smarttube_stable.json"]


def release_is_complete(release, version_name):
    if not release or release.get("draft") or release.get("prerelease"):
        return False
    assets = {a.get("name"): a for a in release.get("assets", [])}
    for name in expected_asset_names(version_name):
        asset = assets.get(name)
        if not asset or asset.get("state") != "uploaded" or asset.get("size", 0) <= 0:
            return False
    return True


def cmd_detect(args):
    token = github_token(required=False)
    state_path = args.state
    tag_input = (args.upstream_tag or os.environ.get("UPSTREAM_TAG_INPUT") or "").strip()

    if tag_input:
        if not STABLE_TAG_RE.match(tag_input):
            raise AutomationError(
                f"Tag {tag_input!r} is not an upstream stable tag (expected e.g. 33.01s)"
            )
        release = api_request(
            "GET",
            f"https://api.github.com/repos/{UPSTREAM_REPO}/releases/tags/"
            f"{urllib.parse.quote(tag_input)}",
            token,
            allow_404=True,
        )
        if release is None:
            raise AutomationError(f"Upstream release tag not found: {tag_input}")
        if release.get("draft") or release.get("prerelease"):
            raise AutomationError(
                f"Upstream release {tag_input} is not a published stable release"
            )
        upstream_tag = release["tag_name"]
    else:
        releases = api_request(
            "GET",
            f"https://api.github.com/repos/{UPSTREAM_REPO}/releases?per_page=100",
            token,
        )
        candidates = [
            r
            for r in releases
            if not r.get("draft")
            and not r.get("prerelease")
            and STABLE_TAG_RE.match(r.get("tag_name", ""))
        ]
        if not candidates:
            raise AutomationError("No published upstream stable release was found")
        latest = max(
            candidates,
            key=lambda r: tuple(
                int(x) for x in STABLE_TAG_RE.match(r["tag_name"]).groups()
            ),
        )
        upstream_tag = latest["tag_name"]

    fetch_upstream_tag(upstream_tag)
    upstream_gradle = git_out(["show", f"{upstream_tag}:smarttubetv/build.gradle"])
    version_code, version_name = parse_build_gradle(upstream_gradle)
    fork_tag = f"v{version_name}-fork"

    merged = is_ancestor(f"{upstream_tag}^{{commit}}", "HEAD")
    if not merged:
        current_gradle = pathlib.Path("smarttubetv/build.gradle").read_text(
            encoding="utf-8"
        )
        current_code, _ = parse_build_gradle(current_gradle)
        if version_code <= current_code:
            raise AutomationError(
                f"Upstream release {upstream_tag} has versionCode {version_code}, "
                f"which is not newer than current fork master ({current_code})"
            )

    fork_release = api_request(
        "GET",
        f"https://api.github.com/repos/{repository()}/releases/tags/"
        f"{urllib.parse.quote(fork_tag)}",
        token,
        allow_404=True,
    )
    dry_run = (os.environ.get("DRY_RUN_INPUT") or "").strip().lower() in (
        "true",
        "1",
        "yes",
    )
    already_released = release_is_complete(fork_release, version_name)
    if dry_run:
        already_released = False

    state = {
        "upstream_tag": upstream_tag,
        "version_name": version_name,
        "version_code": version_code,
        "fork_tag": fork_tag,
        "release_title": f"SmartTube fork {version_name} (upstream {upstream_tag})",
        "need_merge": not merged,
        "already_released": already_released,
        "dry_run": dry_run,
    }
    write_state(state_path, state)

    emit_outputs(
        args.output,
        {
            "skip": "true" if already_released else "false",
            "need_merge": "true" if not merged else "false",
            "upstream_tag": upstream_tag,
            "version_name": version_name,
            "version_code": version_code,
            "fork_tag": fork_tag,
            "release_title": state["release_title"],
        },
    )

    if already_released:
        write_summary(
            f"## Upstream stable release already published\n\n"
            f"- Upstream stable tag: `{upstream_tag}`\n"
            f"- Fork release: `{fork_tag}` is already published and complete.\n"
        )
    else:
        write_summary(
            f"## Upstream stable release detected"
            f"{' (dry run)' if dry_run else ''}\n\n"
            f"- Upstream stable tag: `{upstream_tag}`\n"
            f"- Version: `{version_name}` (`{version_code}`)\n"
            f"- Fork release tag: `{fork_tag}`\n"
            f"- Merge required: `{'yes' if not merged else 'no (resuming)'}`\n"
        )


def ensure_sub_history(path, upstream_url, new_pin):
    shallow = git_out(["rev-parse", "--is-shallow-repository"], cwd=path)
    if shallow == "true":
        git(["-C", path, "fetch", "--unshallow", "origin"], check=False)
    git(
        [
            "-C",
            path,
            "fetch",
            "--no-tags",
            upstream_url,
            "refs/heads/master:refs/remotes/upstream/master",
        ],
        check=False,
    )
    if not git_ok(["-C", path, "cat-file", "-e", f"{new_pin}^{{commit}}"]):
        git(["-C", path, "fetch", "--no-tags", upstream_url, new_pin])


def fix_nested_gitmodules(worktree):
    path = pathlib.Path(worktree) / ".gitmodules"
    if not path.is_file():
        return False
    original = path.read_text(encoding="utf-8")
    updated = original.replace(
        "https://github.com/yuliskov/SharedModules",
        "https://github.com/mahmoudmardini-sw/SharedModules",
    )
    if updated == original:
        return False
    path.write_text(updated, encoding="utf-8")
    git(["-C", worktree, "add", ".gitmodules"])
    return True


def create_pointer_commit(path, base_commit, shared_tip):
    tmp = tempfile.mkdtemp(prefix="smarttube-sub-")
    try:
        git(["-C", path, "worktree", "add", "--detach", tmp, base_commit])
        changed = False
        current = parse_gitlink("HEAD", "SharedModules", cwd=tmp)
        if current != shared_tip:
            git(
                [
                    "-C",
                    tmp,
                    "update-index",
                    "--cacheinfo",
                    f"160000,{shared_tip},SharedModules",
                ]
            )
            changed = True
        if fix_nested_gitmodules(tmp):
            changed = True
        if changed:
            git(
                [
                    "-C",
                    tmp,
                    "commit",
                    "-m",
                    "chore: update SharedModules to fork hardening branch",
                ]
            )
        return git_out(["rev-parse", "HEAD"], cwd=tmp)
    finally:
        git(["-C", path, "worktree", "remove", "--force", tmp], check=False)
        shutil.rmtree(tmp, ignore_errors=True)


def reapply_fork_commits(path, new_pin, base, current_tip, shared_tip=None):
    commits = git_out(["rev-list", "--reverse", f"{base}..{current_tip}"], cwd=path).splitlines()
    tmp = tempfile.mkdtemp(prefix="smarttube-sub-")
    try:
        git(["-C", path, "worktree", "add", "--detach", tmp, new_pin])
        for commit in commits:
            subject = git_out(["show", "-s", "--format=%s", commit], cwd=path)
            changed = git_out(
                ["diff-tree", "--no-commit-id", "--name-only", "-r", commit], cwd=path
            ).splitlines()
            if changed == ["SharedModules"]:
                # The nested SharedModules pointer is regenerated below.
                continue
            proc = git(["-C", tmp, "cherry-pick", commit], check=False)
            if proc.returncode != 0:
                git(["-C", tmp, "cherry-pick", "--abort"], check=False)
                detail = (proc.stderr or proc.stdout or "").strip()
                raise AutomationError(
                    f"Cannot automatically re-apply {path} fork commit "
                    f"{commit[:12]} ({subject}) onto upstream {new_pin[:12]}.\n"
                    f"Resolve it manually, push a new fix/hardening branch, then re-run "
                    f"the workflow.\n{detail}"
                )
        if shared_tip is not None:
            changed = False
            current = parse_gitlink("HEAD", "SharedModules", cwd=tmp)
            if current != shared_tip:
                git(
                    [
                        "-C",
                        tmp,
                        "update-index",
                        "--cacheinfo",
                        f"160000,{shared_tip},SharedModules",
                    ]
                )
                changed = True
            if fix_nested_gitmodules(tmp):
                changed = True
            if changed:
                git(
                    [
                        "-C",
                        tmp,
                        "commit",
                        "-m",
                        "chore: update SharedModules to fork hardening branch",
                    ]
                )
        return git_out(["rev-parse", "HEAD"], cwd=tmp)
    finally:
        git(["-C", path, "worktree", "remove", "--force", tmp], check=False)
        shutil.rmtree(tmp, ignore_errors=True)


def prepare_submodule(path, branch, new_pin, shared_tip=None):
    info = SUBMODULES[path]
    git(["-C", path, "remote", "set-url", "origin", info["fork_url"]])
    ensure_sub_history(path, info["upstream_url"], new_pin)

    current_tip = git_out(["rev-parse", "HEAD"], cwd=path)
    base = git_out(["merge-base", "HEAD", new_pin], cwd=path)
    remote_line = git_out(
        ["ls-remote", "origin", f"refs/heads/{branch}"], cwd=path
    ).strip()
    remote_exists = bool(remote_line)

    if remote_exists:
        git(
            [
                "-C",
                path,
                "fetch",
                "--no-tags",
                "origin",
                f"refs/heads/{branch}:refs/remotes/origin/{branch}",
            ]
        )
        tip = git_out(["rev-parse", f"refs/remotes/origin/{branch}"], cwd=path)
        if not is_ancestor(new_pin, tip, cwd=path):
            raise AutomationError(
                f"Remote {path} branch {branch} does not contain upstream pin "
                f"{new_pin[:12]}; refusing to reuse it"
            )
        if shared_tip is not None:
            nested = parse_gitlink(tip, "SharedModules", cwd=path)
            if nested != shared_tip:
                raise AutomationError(
                    f"Remote {path} branch {branch} points nested SharedModules to "
                    f"{nested[:12]}, expected {shared_tip[:12]}"
                )
        reused = True
    else:
        if new_pin == base:
            if shared_tip is not None:
                nested = parse_gitlink(current_tip, "SharedModules", cwd=path)
                if nested != shared_tip:
                    tip = create_pointer_commit(path, current_tip, shared_tip)
                else:
                    tip = current_tip
            else:
                tip = current_tip
        else:
            tip = reapply_fork_commits(path, new_pin, base, current_tip, shared_tip)
        reused = False

    git(["-C", path, "branch", "-f", branch, tip])
    return {
        "branch": branch,
        "tip": tip,
        "previous_tip": current_tip,
        "upstream_base": base,
        "upstream_pin": new_pin,
        "reused_remote": reused,
    }


def checkout_submodule(path, branch, tip):
    git(["-C", path, "checkout", "-B", branch, tip])


def cmd_prepare(args):
    state = read_state(args.state)
    if state.get("already_released"):
        raise AutomationError("Refusing to prepare a release that is already published")
    upstream_tag = state["upstream_tag"]
    version_name = state["version_name"]
    fetch_upstream_tag(upstream_tag)

    if git_out(["status", "--porcelain"]).strip():
        raise AutomationError(
            "Working tree is not clean before the merge:\n"
            + git_out(["status", "--short"])
        )

    shared_branch = f"fix/hardening-{version_name}"
    new_shared_pin = parse_gitlink(upstream_tag, "SharedModules")
    new_msc_pin = parse_gitlink(upstream_tag, "MediaServiceCore")

    shared_info = prepare_submodule(
        "SharedModules", shared_branch, new_shared_pin
    )
    msc_info = prepare_submodule(
        "MediaServiceCore",
        shared_branch,
        new_msc_pin,
        shared_tip=shared_info["tip"],
    )

    merge_branch = f"merge/{version_name}"
    git(["checkout", "master"])
    git(["checkout", "-B", merge_branch, "master"])

    proc = git(
        ["merge", "--no-ff", "--no-commit", f"{upstream_tag}^{{commit}}"],
        check=False,
    )
    if proc.returncode not in (0, 1):
        git(["merge", "--abort"], check=False)
        raise AutomationError(
            f"git merge failed with exit code {proc.returncode}:\n"
            f"{(proc.stderr or proc.stdout or '').strip()}"
        )

    conflicts = [
        line
        for line in git_out(["diff", "--name-only", "--diff-filter=U"]).splitlines()
        if line.strip()
    ]
    non_submodule_conflicts = [p for p in conflicts if p not in SUBMODULES]
    if non_submodule_conflicts:
        git(["merge", "--abort"], check=False)
        files = "\n".join(f"- `{p}`" for p in non_submodule_conflicts)
        raise AutomationError(
            f"Upstream {upstream_tag} conflicts with fork changes in files that "
            f"cannot be resolved automatically:\n{files}\n\n"
            "Resolve the merge manually following FORK.md (and handle any "
            "relocated upstream code), push the merge to master, then re-run this "
            "workflow. No release was published."
        )

    checkout_submodule("SharedModules", shared_branch, shared_info["tip"])
    checkout_submodule("MediaServiceCore", shared_branch, msc_info["tip"])
    git(["add", "SharedModules", "MediaServiceCore"])

    nested_expected = parse_gitlink(
        "HEAD", "SharedModules", cwd="MediaServiceCore"
    )
    nested_actual = git_out(
        ["-C", "MediaServiceCore/SharedModules", "rev-parse", "HEAD"]
    )
    if nested_expected != nested_actual:
        git(
            [
                "-C",
                "MediaServiceCore/SharedModules",
                "fetch",
                "--no-tags",
                os.path.abspath("SharedModules"),
                f"+refs/heads/{shared_branch}:refs/remotes/fork-sync/{shared_branch}",
            ]
        )
        git(
            [
                "-C",
                "MediaServiceCore/SharedModules",
                "checkout",
                "--detach",
                nested_expected,
            ]
        )

    unresolved = git_out(["diff", "--name-only", "--diff-filter=U"]).strip()
    if unresolved:
        raise AutomationError(
            "Unresolved paths remain after automatic merge preparation:\n" + unresolved
        )

    git(
        [
            "commit",
            "-m",
            f"Merge upstream release {upstream_tag}",
            "-m",
            "Automated upstream stable release merge by GitHub Actions.",
        ]
    )
    merge_commit = git_out(["rev-parse", "HEAD"])

    state["merge_branch"] = merge_branch
    state["merge_commit"] = merge_commit
    state["submodules"] = {
        "SharedModules": shared_info,
        "MediaServiceCore": msc_info,
    }
    write_state(args.state, state)

    write_summary(
        f"## Merge prepared\n\n"
        f"- Merge commit: `{merge_commit}` on `{merge_branch}`\n"
        f"- SharedModules fork branch: `{shared_branch}` at `{shared_info['tip'][:12]}`\n"
        f"- MediaServiceCore fork branch: `{shared_branch}` at `{msc_info['tip'][:12]}`\n"
    )


def cmd_validate(args):
    state = read_state(args.state)
    version_name = state["version_name"]
    version_code = state["version_code"]

    gradle_path = pathlib.Path("smarttubetv/build.gradle")
    gradle_text = gradle_path.read_text(encoding="utf-8")
    actual_code, actual_name = parse_build_gradle(gradle_text)
    if actual_code != version_code or actual_name != version_name:
        raise AutomationError(
            f"Merged build.gradle version {actual_name} ({actual_code}) does not "
            f"match upstream stable release {version_name} ({version_code})"
        )
    if not re.search(
        r"""applicationId\s+["']org\.smarttube\.stable["']""", gradle_text
    ):
        raise AutomationError(
            "smarttubetv/build.gradle no longer declares ststable applicationId "
            "org.smarttube.stable"
        )

    stable_urls = pathlib.Path(
        "common/src/ststable/res/values/update_urls.xml"
    ).read_text(encoding="utf-8")
    if STABLE_MANIFEST_URL not in stable_urls:
        raise AutomationError(
            "Stable flavor update_urls.xml no longer points at the fork manifest: "
            + STABLE_MANIFEST_URL
        )

    beta_urls = pathlib.Path(
        "common/src/stbeta/res/values/update_urls.xml"
    ).read_text(encoding="utf-8")
    beta_no_comments = re.sub(r"<!--.*?-->", "", beta_urls, flags=re.DOTALL)
    beta_match = re.search(
        r"""<string-array\s+name=["']update_urls["'][^>]*>(.*?)</string-array>""",
        beta_no_comments,
        flags=re.DOTALL,
    )
    if not beta_match or "<item" in beta_match.group(1):
        raise AutomationError(
            "Beta flavor update_urls.xml must stay empty (beta builds are not published)"
        )

    gitmodules = pathlib.Path(".gitmodules").read_text(encoding="utf-8")
    for info in SUBMODULES.values():
        expected = info["fork_url"].removesuffix(".git")
        if expected not in gitmodules:
            raise AutomationError(
                f".gitmodules does not point at the fork URL {expected}"
            )


def find_build_tools():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk:
        raise AutomationError("ANDROID_HOME/ANDROID_SDK_ROOT is not set")
    root = pathlib.Path(sdk) / "build-tools"
    if not root.is_dir():
        raise AutomationError(f"Android build-tools directory not found: {root}")
    def version_key(path):
        return tuple(int(x) for x in re.findall(r"\d+", path.name))
    choices = [p for p in root.iterdir() if p.is_dir()]
    if not choices:
        raise AutomationError(f"No Android build-tools installed in {root}")
    return max(choices, key=version_key)


def find_tool(directory, name):
    for candidate in (
        directory / name,
        directory / f"{name}.exe",
        directory / f"{name}.bat",
    ):
        if candidate.exists():
            return str(candidate)
    raise AutomationError(f"Required Android build-tool not found: {name}")


def run_tool(args, cwd=None):
    if args and args[0].lower().endswith((".bat", ".cmd")):
        args = ["cmd", "/c"] + list(args)
    proc = subprocess.run(
        args,
        cwd=cwd,
        text=True,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
    )
    if proc.returncode != 0:
        raise AutomationError(
            f"Command failed ({proc.returncode}): {' '.join(args)}\n"
            f"{(proc.stderr or proc.stdout or '').strip()[:1500]}"
        )
    return proc.stdout


def normalize_cert(value):
    return value.replace(":", "").strip().lower()


def manifest_payload(state, repo):
    version_name = state["version_name"]
    version_code = state["version_code"]
    fork_tag = state["fork_tag"]
    base_url = f"https://github.com/{repo}/releases/download/{fork_tag}"
    payload = {
        "package": {"name": EXPECTED_PACKAGE},
        "versionName": version_name,
        "versionCode": version_code,
        "changelog": [
            f"Merged upstream SmartTube {state['upstream_tag']}",
            "Fork features preserved: family control, Home cleanup and row/channel hiding, Arabic UI, and in-app self-update",
            "One-button in-app update from GitHub Releases (same signing key; settings preserved)",
        ],
        "changelog_ar": [
            f"دمج إصدار SmartTube {state['upstream_tag']} من المصدر",
            "الحفاظ على ميزات النسخة المعدلة: التحكم العائلي، تنظيف الرئيسية وإخفاء الصفوف والقنوات، الواجهة العربية، والتحديث من داخل التطبيق",
            "تحديث التطبيق بضغطة واحدة من إصدارات GitHub مع الحفاظ على الإعدادات",
        ],
    }
    for abi in ABIS:
        payload[f"downloadUrlList_{abi}"] = (
            f"{base_url}/SmartTube_stable_{version_name}_{abi}.apk"
        )
    payload["downloadUrl"] = payload["downloadUrlList_universal"]
    return payload


def release_notes(state, repo):
    version_name = state["version_name"]
    version_code = state["version_code"]
    fork_tag = state["fork_tag"]
    return f"""SmartTube fork release {version_name} (upstream {state['upstream_tag']}).

Highlights:
- Merged upstream SmartTube {state['upstream_tag']}
- Preserves fork features: family control, Home cleanup and row/channel hiding, Arabic UI, and in-app self-update
- One-button in-app updates from this fork's GitHub Releases; settings are preserved

Install:
- Package: {EXPECTED_PACKAGE}
- Version: {version_name} (versionCode {version_code})
- APK variants: arm64-v8a, armeabi-v7a, x86, universal
- Install over the existing app; do NOT uninstall first if you want to keep settings and family-control data.
- Builds from 32.99 onward can update in-app. Older 32.72 builds need one manual install first.
- Signing certificate SHA-256: 00:D7:1E:74:08:B9:69:C3:2F:9A:59:CE:69:81:E8:5D:F8:3A:91:67:33:9B:D3:C2:CC:5C:A0:4F:CC:59:66:DE

Manifest:
https://github.com/{repo}/releases/latest/download/smarttube_stable.json
"""


def cmd_package(args):
    state = read_state(args.state)
    version_name = state["version_name"]
    version_code = state["version_code"]
    apk_dir = pathlib.Path("smarttubetv/build/outputs/apk/ststable/release")
    dist_dir = pathlib.Path(args.output_dir)
    if dist_dir.exists():
        shutil.rmtree(dist_dir)
    dist_dir.mkdir(parents=True)

    build_tools = find_build_tools()
    apksigner = find_tool(build_tools, "apksigner")
    aapt2 = find_tool(build_tools, "aapt2")

    for abi in ABIS:
        apk_name = f"SmartTube_stable_{version_name}_{abi}.apk"
        apk_path = apk_dir / apk_name
        if not apk_path.is_file():
            raise AutomationError(f"Expected APK was not built: {apk_path}")

        cert_out = run_tool([apksigner, "verify", "--print-certs", str(apk_path)])
        certs = re.findall(r"SHA-256 digest:\s*([0-9a-fA-F:]+)", cert_out)
        if not certs:
            raise AutomationError(f"Could not read signing certificate of {apk_name}")
        for cert in certs:
            if normalize_cert(cert) != EXPECTED_CERT_SHA256:
                raise AutomationError(
                    f"{apk_name} is signed with the wrong certificate: {cert}"
                )

        badging = run_tool([aapt2, "dump", "badging", str(apk_path)])
        match = re.search(
            r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']+)'",
            badging,
        )
        if not match:
            raise AutomationError(f"Could not read package metadata from {apk_name}")
        package_name, package_code, package_version = match.groups()
        if package_name != EXPECTED_PACKAGE:
            raise AutomationError(
                f"{apk_name} has package {package_name}, expected {EXPECTED_PACKAGE}"
            )
        if int(package_code) != version_code or package_version != version_name:
            raise AutomationError(
                f"{apk_name} has version {package_version} ({package_code}), "
                f"expected {version_name} ({version_code})"
            )
        if "REQUEST_INSTALL_PACKAGES" not in badging:
            raise AutomationError(
                f"{apk_name} does not declare android.permission.REQUEST_INSTALL_PACKAGES"
            )

        shutil.copy2(apk_path, dist_dir / apk_name)
        print(f"Verified {apk_name} ({apk_path.stat().st_size} bytes)")

    manifest = manifest_payload(state, repository())
    (dist_dir / "smarttube_stable.json").write_text(
        json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )
    (dist_dir / "release-notes.md").write_text(
        release_notes(state, repository()), encoding="utf-8"
    )
    print(f"Generated {dist_dir / 'smarttube_stable.json'}")
    print(f"Generated {dist_dir / 'release-notes.md'}")


def cmd_push(args):
    state = read_state(args.state)
    fork_tag = state["fork_tag"]
    version_name = state["version_name"]
    token = github_token()
    git_env = os.environ.copy()
    git_env["GIT_TERMINAL_PROMPT"] = "0"

    # Push submodule fork branches first, so the main commit never points at
    # commits that aren't available on the fork remotes.
    for path, info in state.get("submodules", {}).items():
        branch = info["branch"]
        tip = info["tip"]
        git(
            ["-C", path, "remote", "set-url", "origin", SUBMODULES[path]["fork_url"]],
            env=git_env,
        )
        git(
            [
                "-C",
                path,
                "push",
                "origin",
                f"{tip}:refs/heads/{branch}",
            ],
            env=git_env,
        )
        print(f"Pushed {path} branch {branch} ({tip[:12]})")

    def ensure_tag(target):
        if git_ok(["rev-parse", "--verify", f"refs/tags/{fork_tag}"]):
            existing = git_out(["rev-parse", f"refs/tags/{fork_tag}^{{commit}}"])
            if existing != target:
                raise AutomationError(
                    f"Local tag {fork_tag} already points at {existing[:12]}, "
                    f"expected {target[:12]}"
                )
            return
        git(
            [
                "tag",
                "-a",
                fork_tag,
                target,
                "-m",
                f"SmartTube fork {version_name} (upstream {state['upstream_tag']})",
            ]
        )

    if state.get("need_merge"):
        merge_branch = state["merge_branch"]
        git(["checkout", "master"])
        proc = git(["merge", "--ff-only", merge_branch], check=False)
        if proc.returncode != 0:
            raise AutomationError(
                "Could not fast-forward master to the automated merge commit:\n"
                + (proc.stderr or proc.stdout or "")
            )
        target = git_out(["rev-parse", "HEAD"])
        expected = state.get("merge_commit")
        if expected and target != expected:
            raise AutomationError(
                f"master is at {target[:12]}, expected merge commit {expected[:12]}"
            )
        ensure_tag(target)
        git(
            [
                "push",
                "--atomic",
                "origin",
                "refs/heads/master:refs/heads/master",
                f"refs/heads/{merge_branch}:refs/heads/{merge_branch}",
                f"refs/tags/{fork_tag}:refs/tags/{fork_tag}",
            ],
            env=git_env,
        )
        print(f"Pushed master, {merge_branch} and {fork_tag} ({target[:12]})")
    else:
        # Resume case: master already contains the upstream tag, but the release
        # or tag may still be missing (e.g. a previous run failed during upload).
        target = git_out(["rev-parse", "HEAD"])
        ensure_tag(target)
        git(
            [
                "push",
                "--atomic",
                "origin",
                "refs/heads/master:refs/heads/master",
                f"refs/tags/{fork_tag}:refs/tags/{fork_tag}",
            ],
            env=git_env,
        )
        print(f"Pushed master and {fork_tag} ({target[:12]})")


def cmd_release(args):
    state = read_state(args.state)
    token = github_token()
    repo = repository()
    fork_tag = state["fork_tag"]
    version_name = state["version_name"]
    dist_dir = pathlib.Path(args.output_dir)
    notes = (dist_dir / "release-notes.md").read_text(encoding="utf-8")

    release = api_request(
        "GET",
        f"https://api.github.com/repos/{repo}/releases/tags/"
        f"{urllib.parse.quote(fork_tag)}",
        token,
        allow_404=True,
    )
    if release is None:
        payload = {
            "tag_name": fork_tag,
            "name": state["release_title"],
            "body": notes,
            "draft": True,
            "prerelease": False,
        }
        release = api_request(
            "POST",
            f"https://api.github.com/repos/{repo}/releases",
            token,
            data=json.dumps(payload).encode("utf-8"),
            content_type="application/json",
        )
        print(f"Created draft release {release['id']} for {fork_tag}")
    else:
        print(f"Using existing release {release['id']} for {fork_tag}")

    existing_assets = {a.get("name"): a for a in release.get("assets", [])}
    for name in expected_asset_names(version_name):
        file_path = dist_dir / name
        if not file_path.is_file():
            raise AutomationError(f"Missing release asset to upload: {file_path}")
        existing = existing_assets.get(name)
        if (
            existing
            and existing.get("state") == "uploaded"
            and existing.get("size") == file_path.stat().st_size
        ):
            print(f"Asset already uploaded: {name}")
            continue
        if existing:
            api_request(
                "DELETE",
                f"https://api.github.com/repos/{repo}/releases/assets/"
                f"{existing['id']}",
                token,
            )
        content_type = (
            "application/vnd.android.package-archive"
            if file_path.suffix == ".apk"
            else "application/json"
        )
        upload_url = (
            f"https://uploads.github.com/repos/{repo}/releases/{release['id']}"
            f"/assets?name={urllib.parse.quote(name)}"
        )
        uploaded = api_request(
            "POST",
            upload_url,
            token,
            data=file_path.read_bytes(),
            content_type=content_type,
            timeout=600,
        )
        print(f"Uploaded {uploaded['name']} ({uploaded['size']} bytes)")

    updated = api_request(
        "PATCH",
        f"https://api.github.com/repos/{repo}/releases/{release['id']}",
        token,
        data=json.dumps(
            {
                "name": state["release_title"],
                "body": notes,
                "draft": False,
                "prerelease": False,
                "make_latest": "true",
            }
        ).encode("utf-8"),
        content_type="application/json",
    )
    print(f"Published release: {updated['html_url']}")


def remote_size(url):
    headers = {
        "User-Agent": "SmartTube-upstream-release",
        "Cache-Control": "no-cache",
    }
    try:
        req = urllib.request.Request(url, method="HEAD", headers=headers)
        with urllib.request.urlopen(req, timeout=90) as resp:
            length = resp.headers.get("Content-Length")
            if length is not None:
                return int(length)
    except Exception:
        pass
    req = urllib.request.Request(
        url, headers={**headers, "Range": "bytes=0-0"}
    )
    with urllib.request.urlopen(req, timeout=90) as resp:
        content_range = resp.headers.get("Content-Range")
        if content_range and "/" in content_range:
            return int(content_range.rsplit("/", 1)[1])
    raise AutomationError(f"Could not determine remote size for {url}")


def cmd_verify(args):
    state = read_state(args.state)
    token = github_token(required=False)
    repo = repository()
    fork_tag = state["fork_tag"]
    version_name = state["version_name"]
    version_code = state["version_code"]
    dist_dir = pathlib.Path(args.output_dir)
    latest_manifest_url = (
        f"https://github.com/{repo}/releases/latest/download/smarttube_stable.json"
    )

    manifest = None
    last_error = None
    for attempt in range(12):
        try:
            req = urllib.request.Request(
                latest_manifest_url,
                headers={
                    "User-Agent": "SmartTube-upstream-release",
                    "Cache-Control": "no-cache",
                },
            )
            with urllib.request.urlopen(req, timeout=60) as resp:
                manifest = json.loads(resp.read().decode("utf-8"))
            break
        except Exception as exc:
            last_error = exc
            time.sleep(5)
    if manifest is None:
        raise AutomationError(
            f"Latest manifest URL did not return valid JSON: {last_error}"
        )

    package_name = (manifest.get("package") or {}).get("name")
    if package_name != EXPECTED_PACKAGE:
        raise AutomationError(
            f"Latest manifest package is {package_name}, expected {EXPECTED_PACKAGE}"
        )
    if manifest.get("versionName") != version_name or int(
        manifest.get("versionCode", -1)
    ) != version_code:
        raise AutomationError(
            "Latest manifest version does not match the release: "
            f"{manifest.get('versionName')} ({manifest.get('versionCode')})"
        )
    if not isinstance(manifest.get("changelog"), list) or not manifest["changelog"]:
        raise AutomationError("Latest manifest has no changelog")
    if not isinstance(manifest.get("changelog_ar"), list) or not manifest["changelog_ar"]:
        raise AutomationError("Latest manifest has no Arabic changelog")

    for abi in ABIS:
        file_name = f"SmartTube_stable_{version_name}_{abi}.apk"
        expected_url = (
            f"https://github.com/{repo}/releases/download/{fork_tag}/{file_name}"
        )
        actual_url = manifest.get(f"downloadUrlList_{abi}")
        if actual_url != expected_url:
            raise AutomationError(
                f"Manifest downloadUrlList_{abi} is {actual_url}, expected {expected_url}"
            )
        local_file = dist_dir / file_name
        size = remote_size(actual_url)
        if size != local_file.stat().st_size:
            raise AutomationError(
                f"Remote size for {file_name} is {size}, local is {local_file.stat().st_size}"
            )

    release = None
    last_error = None
    for attempt in range(12):
        try:
            release = api_request(
                "GET",
                f"https://api.github.com/repos/{repo}/releases/latest",
                token,
                timeout=60,
            )
            if release and release.get("tag_name") == fork_tag and release_is_complete(
                release, version_name
            ):
                break
        except Exception as exc:
            last_error = exc
        release = None
        time.sleep(5)
    if release is None:
        raise AutomationError(
            f"GitHub latest release is not a complete {fork_tag} release: {last_error}"
        )

    release_url = f"https://github.com/{repo}/releases/tag/{fork_tag}"
    write_summary(
        f"## ✅ Published upstream stable release {fork_tag}\n\n"
        f"- Upstream stable tag: `{state['upstream_tag']}`\n"
        f"- Version: `{version_name}` (`{version_code}`)\n"
        f"- Release: {release_url}\n"
        f"- Release manifest: {latest_manifest_url}\n"
        f"- Commit: `{state.get('merge_commit', 'HEAD')}`\n"
        f"- Signed APKs verified: {', '.join(ABIS)}\n"
        f"- Signing certificate SHA-256 verified\n"
        f"- Latest manifest and all APK URLs verified over HTTPS\n"
    )
    print(f"Verified release {fork_tag}: {release_url}")


def build_parser():
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="command", required=True)

    detect = sub.add_parser("detect")
    detect.add_argument("--state", required=True)
    detect.add_argument("--output")
    detect.add_argument("--upstream-tag")
    detect.set_defaults(func=cmd_detect)

    prepare = sub.add_parser("prepare")
    prepare.add_argument("--state", required=True)
    prepare.set_defaults(func=cmd_prepare)

    validate = sub.add_parser("validate")
    validate.add_argument("--state", required=True)
    validate.set_defaults(func=cmd_validate)

    package = sub.add_parser("package")
    package.add_argument("--state", required=True)
    package.add_argument("--output-dir", required=True)
    package.set_defaults(func=cmd_package)

    push = sub.add_parser("push")
    push.add_argument("--state", required=True)
    push.set_defaults(func=cmd_push)

    release = sub.add_parser("release")
    release.add_argument("--state", required=True)
    release.add_argument("--output-dir", required=True)
    release.set_defaults(func=cmd_release)

    verify = sub.add_parser("verify")
    verify.add_argument("--state", required=True)
    verify.add_argument("--output-dir", required=True)
    verify.set_defaults(func=cmd_verify)

    return parser


def main():
    parser = build_parser()
    args = parser.parse_args()
    try:
        args.func(args)
        return 0
    except AutomationError as exc:
        message = str(exc)
        first_line = message.splitlines()[0] if message.splitlines() else "Automation failed"
        print(f"::error title=Upstream stable release automation::{first_line}")
        print(message, file=sys.stderr)
        # Escape backticks/code fences for the summary
        summary_detail = message.replace("```", "'''")
        write_summary(
            "## ❌ Upstream stable release automation stopped\n\n"
            f"{first_line}\n\n"
            f"```\n{summary_detail}\n```\n\n"
            "No release was published. Fix the issue above and re-run the workflow "
            "(Actions → Auto upstream stable release → Run workflow).\n"
        )
        return 1


if __name__ == "__main__":
    sys.exit(main())
