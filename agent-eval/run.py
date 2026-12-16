#!/usr/bin/env python3
"""Measures how often coding agents write working Higher-Kinded-J code.

Each task is a small Gradle project with a prompt and hidden tests. An agent works on a copy of the
project in a scratch directory of its own, with a home directory of its own, in one of three
set-ups: nothing, llms.txt named in the prompt, or the HKJ skills that the Gradle plugin installs.
The hidden tests are copied into a clean copy of the agent's work when it finishes, and decide the
cell.

    run.py doctor [--ping]          versions, logins, and whether each agent answers a prompt
    run.py selfcheck                each task fails as given, and passes with its solution
    run.py run --out DIR            run the matrix; run again with the same DIR to resume
    run.py report DIR [--against]   results as Markdown tables

Standard library only, Python 3.11 or later. See README.md.
"""

from __future__ import annotations

import argparse
import datetime
import fcntl
import hashlib
import json
import math
import os
import re
import shlex
import shutil
import signal
import stat
import subprocess
import sys
import tarfile
import tempfile
import threading
import time
import traceback
import urllib.request
import xml.etree.ElementTree as ET
from collections import Counter, defaultdict
from pathlib import Path

EVAL_DIR = Path(__file__).resolve().parent
REPO_DIR = EVAL_DIR.parent
TASKS_DIR = EVAL_DIR / "tasks"
COMMON_CHECK = EVAL_DIR / "common" / "check"

# What the tasks build with. Move each only on purpose: the README's "Moving to a new release"
# says how.
DEFAULT_HKJ_VERSION = "0.6.0"
JAVA_RELEASE = "25"  # the only release HKJ 0.6.0's preview class files load on
GRADLE_VERSION = "9.4.0"

SITE = "https://higher-kinded-j.github.io"
SNAPSHOT_REPO = "https://central.sonatype.com/repository/maven-snapshots/"
CANARY = "4fed80ad-7e1c-44a4-be30-79f9939a8563"
SETUPS = ("none", "llms", "skills")
AGENTS = ("claude", "codex", "gemini")
SKILLS = r"hkj-(?:guide|optics|mapping|effects|bridge|spring|arch|test)\b"
# A skill read as a file under a skills folder, or loaded through an agent's skill tool.
SKILL_READ = re.compile(r"(?:skills/|[\"'](?:skill|name|skill_name)[\"']\s*:\s*[\"'])("
                        + SKILLS + ")")
STAMP_FILE = ".hkj-skills-version"

FOOTER = (
    "\n\nWork in the current directory, and build with `./gradlew`. There is no one to answer"
    " questions: make your own decisions, and finish the task."
)

# Files in a directory above a workspace that an agent reads as instructions or settings.
CONTEXT_FILES = ("CLAUDE.md", "CLAUDE.local.md", "AGENTS.md", "GEMINI.md", ".env", ".claude",
                 ".codex", ".gemini", ".agents", ".git")


class Stopped(Exception):
    """The run is stopping, so nothing new starts."""


# ------------------------------------------------------------------------------------------------
# Agents


def agent_command(agent: str, prompt: str, workspace: Path, model: str | None,
                  extra: list[str]) -> list[str]:
    """The headless command line that hands an agent the prompt, with every permission granted."""
    if agent == "claude":
        # No MCP server reaches a cell, not even the claude.ai connectors of a copied login.
        cmd = ["claude", "-p", prompt, "--output-format", "stream-json", "--verbose",
               "--dangerously-skip-permissions", "--strict-mcp-config"]
        return cmd + (["--model", model] if model else []) + extra
    if agent == "codex":
        cmd = ["codex", "exec", "--json", "--dangerously-bypass-approvals-and-sandbox",
               "--skip-git-repo-check", "-C", str(workspace)]
        return cmd + (["-m", model] if model else []) + extra + [prompt]
    if agent == "gemini":
        # A fresh home trusts no folder, and Gemini CLI will not start headless in one it does not
        # trust, nor load a project's skills there.
        cmd = ["gemini", "-p", prompt, "--yolo", "--skip-trust", "--output-format", "stream-json"]
        return cmd + (["-m", model] if model else []) + extra
    raise ValueError(f"unknown agent {agent}")


# The variables each agent logs in with. Only an agent's own are in its environment, though any
# process in a cell can still read the runner's environment, which holds them all, through /proc.
AUTH_VARS = {
    "claude": ("ANTHROPIC_API_KEY", "CLAUDE_CODE_OAUTH_TOKEN"),
    "codex": ("CODEX_API_KEY", "OPENAI_API_KEY"),
    "gemini": ("GEMINI_API_KEY",),
}
# The files an agent keeps its login in, copied into a cell's home by --auth-from-home.
AUTH_FILES = {
    "claude": (".claude/.credentials.json",),
    "codex": (".codex/auth.json",),
    "gemini": (".gemini/oauth_creds.json", ".gemini/google_accounts.json"),
}
# Everything else in the environment is left out, so that no setting of the session that starts
# the runner, such as a model, an endpoint or a parent agent's own variables, reaches an agent.
KEPT_VARS = {"PATH", "LANG", "LANGUAGE", "TERM", "TZ", "USER", "LOGNAME", "SHELL", "JAVA_HOME",
             "http_proxy", "https_proxy", "no_proxy", "HTTP_PROXY", "HTTPS_PROXY", "NO_PROXY",
             "SSL_CERT_FILE", "SSL_CERT_DIR", "NODE_EXTRA_CA_CERTS"}
# Folders in your home where an agent keeps its own files, and where a session that starts the
# runner may put commands of its own on the PATH.
AGENT_HOMES = (".claude", ".codex", ".gemini", ".agents")


def agent_env(scratch: Path, gradle_home: Path, ro_cache: Path | None, agent: str | None,
              auth_from_home: bool, home_name: str = "home") -> dict:
    """The environment of an agent or a check: a home and a temporary directory of its own under
    its scratch directory, and nothing of the user's own set-up."""
    env = {k: v for k, v in os.environ.items() if k in KEPT_VARS or k.startswith("LC_")}
    if agent:
        env.update({k: os.environ[k] for k in AUTH_VARS[agent] if k in os.environ})
    if "PATH" in env:
        env["PATH"] = clean_path(env["PATH"], agent)
    home, tmp = scratch / home_name, scratch / "tmp"
    home.mkdir(parents=True, exist_ok=True)
    tmp.mkdir(parents=True, exist_ok=True)
    env.update(
        HOME=str(home),
        TMPDIR=str(tmp),
        # A JVM takes its home from the user database, not from HOME, so Maven's local
        # repository and the temporary directory would otherwise be the user's own.
        JAVA_TOOL_OPTIONS=f"-Duser.home={home} -Djava.io.tmpdir={tmp}",
        XDG_CONFIG_HOME=str(home / ".config"),
        XDG_DATA_HOME=str(home / ".local/share"),
        XDG_CACHE_HOME=str(home / ".cache"),
        XDG_STATE_HOME=str(home / ".local/state"),
        GRADLE_USER_HOME=str(gradle_home),
        DISABLE_AUTOUPDATER="1",
        NO_UPDATE_NOTIFIER="1",
        ENABLE_CLAUDEAI_MCP_SERVERS="false",
    )
    if ro_cache:
        env["GRADLE_RO_DEP_CACHE"] = str(ro_cache)
    if agent and auth_from_home:
        real_home = Path(os.environ["HOME"])
        for rel in AUTH_FILES[agent]:
            if (real_home / rel).is_file():
                (home / rel).parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(real_home / rel, home / rel)
    if agent == "gemini":
        settings = {"privacy": {"usageStatisticsEnabled": False}}
        if (home / ".gemini/oauth_creds.json").is_file():
            settings["security"] = {"auth": {"selectedType": "oauth-personal"}}
        (home / ".gemini").mkdir(parents=True, exist_ok=True)
        (home / ".gemini/settings.json").write_text(json.dumps(settings))
    return env


def clean_path(path: str, agent: str | None) -> str:
    """PATH without the folders in your home that agents keep their own files in, apart from the
    one that holds the agent's own command."""
    private = [Path.home() / name for name in AGENT_HOMES]
    command = shutil.which(agent, path=path) if agent else None
    own = Path(command).parent if command else None
    kept = [entry for entry in path.split(os.pathsep)
            if Path(entry) == own or not any(p == Path(entry) or p in Path(entry).parents
                                             for p in private)]
    return os.pathsep.join(kept)


def auth_source(agent: str, auth_from_home: bool) -> str | None:
    """Which login an agent will use, without showing it; None when it has none."""
    found = [k for k in AUTH_VARS[agent] if os.environ.get(k)]
    if found:
        return "environment variable " + ", ".join(found)
    home = Path(os.environ["HOME"])
    files = [rel for rel in AUTH_FILES[agent] if (home / rel).is_file()]
    if files and auth_from_home:
        return "credentials file ~/" + files[0]
    return None


def unused_login(agent: str) -> str | None:
    home = Path(os.environ["HOME"])
    files = [rel for rel in AUTH_FILES[agent] if (home / rel).is_file()]
    return f"~/{files[0]} is there; add --auth-from-home to use it" if files else None


def agent_version(agent: str) -> str:
    try:
        out = subprocess.run([agent, "--version"], capture_output=True, text=True, timeout=60)
    except (OSError, subprocess.TimeoutExpired):
        return "not installed"
    lines = (out.stdout or out.stderr).strip().splitlines()
    return lines[0] if lines else "?"


# Processes the runner started and has not reaped, so that a stop can end them.
LIVE: set[subprocess.Popen] = set()
LIVE_LOCK = threading.Lock()
STOPPING = threading.Event()


def run_logged(cmd: list[str], cwd: Path, env: dict, log: Path,
               timeout_s: float) -> tuple[int, bool]:
    """Runs a command with its output in a log file; returns its exit code, and whether it timed
    out. Once the run is stopping, it starts nothing."""
    with open(log, "wb") as out:
        with LIVE_LOCK:
            if STOPPING.is_set():
                raise Stopped()
            proc = subprocess.Popen(cmd, cwd=cwd, env=env, stdout=out, stderr=subprocess.STDOUT,
                                    stdin=subprocess.DEVNULL, start_new_session=True)
            LIVE.add(proc)
        try:
            rc, timed_out = proc.wait(timeout=timeout_s), False
        except subprocess.TimeoutExpired:
            kill_group(proc)
            proc.wait()
            rc, timed_out = -1, True
        except BaseException:  # a stop: the process goes with the run
            kill_group(proc)
            raise
        finally:
            with LIVE_LOCK:
                LIVE.discard(proc)
    if STOPPING.is_set():
        raise Stopped()
    return rc, timed_out


def stop_everything() -> None:
    with LIVE_LOCK:
        STOPPING.set()
        for proc in list(LIVE):
            kill_group(proc)


def kill_group(proc: subprocess.Popen) -> None:
    try:
        os.killpg(proc.pid, signal.SIGKILL)
    except ProcessLookupError:
        pass


def kill_strays(scratch: Path) -> None:
    """Stops what a cell left running, such as a Gradle daemon or a server: every process whose
    home, temporary directory or Gradle home lies in the cell's scratch directory, and waits for
    each to end. A shell of yours that has visited the directory is left alone. Linux only;
    elsewhere it does nothing."""
    proc_dir = Path("/proc")
    if not proc_dir.is_dir():
        return
    prefix, killed = str(scratch).encode() + b"/", []
    names = (b"HOME=", b"TMPDIR=", b"GRADLE_USER_HOME=")
    for entry in proc_dir.iterdir():
        if not entry.name.isdigit() or int(entry.name) == os.getpid():
            continue
        try:
            environ = (entry / "environ").read_bytes().split(b"\0")
            if any(v.startswith(n + prefix) for v in environ for n in names):
                os.kill(int(entry.name), signal.SIGKILL)
                killed.append(entry)
        except OSError:
            continue
    deadline = time.monotonic() + 5
    while killed and time.monotonic() < deadline:
        killed = [e for e in killed if running(e)]
        time.sleep(0.05)


def running(entry: Path) -> bool:
    """Whether a process lives, a zombie that no one has reaped yet counting as ended."""
    try:
        return (entry / "stat").read_text().rsplit(")", 1)[1].split()[0] != "Z"
    except (OSError, IndexError):
        return False


# ------------------------------------------------------------------------------------------------
# Tasks and workspaces


def task_ids(selected: str) -> list[str]:
    ids = sorted(p.name for p in TASKS_DIR.iterdir() if (p / "task.json").is_file())
    if selected == "all":
        return ids

    def matches(task: str, wanted: str) -> bool:
        return task == wanted or task.split("-")[0].lstrip("0") == wanted.lstrip("0")

    wanted = [s.strip() for s in selected.split(",") if s.strip()]
    unknown = [w for w in wanted if not any(matches(t, w) for t in ids)]
    if unknown or not wanted:
        sys.exit(f"no task matches {', '.join(unknown) or selected}; tasks are {', '.join(ids)}")
    return [t for t in ids if any(matches(t, w) for w in wanted)]


def render(text: str, hkj_version: str) -> str:
    return text.replace("@HKJ_VERSION@", hkj_version)


def task_spec(task: str, hkj_version: str) -> dict:
    return json.loads(render((TASKS_DIR / task / "task.json").read_text(), hkj_version))


def make_room(root: Path, target: Path) -> None:
    """Clears the way for a file the runner writes under root: a link, or anything that is not a
    folder, on the way to it goes, and so does a link or a folder in its place, so that nothing
    an agent left there redirects the write or stops it."""
    path = root
    for part in target.relative_to(root).parts[:-1]:
        path = path / part
        if path.is_symlink() or (path.exists() and not path.is_dir()):
            path.unlink()
    if target.is_symlink():
        target.unlink()
    elif target.is_dir():
        remove_tree(target)


def copy_rendered(src: Path, dst: Path, hkj_version: str) -> None:
    """Copies a tree, putting the release in for each @HKJ_VERSION@."""
    for path in sorted(src.rglob("*")):
        if path.is_dir():
            continue
        target = dst / path.relative_to(src)
        make_room(dst, target)
        target.parent.mkdir(parents=True, exist_ok=True)
        try:
            target.write_text(render(path.read_text(), hkj_version))
        except UnicodeDecodeError:
            shutil.copy2(path, target)


def add_snapshot_repository(workspace: Path) -> None:
    """A -SNAPSHOT release resolves from the snapshots repository, plugin and library alike."""
    line = f'maven {{ url = uri("{SNAPSHOT_REPO}") }}'
    for name in ("settings.gradle.kts", "build.gradle.kts"):
        path = workspace / name
        text = path.read_text()
        if SNAPSHOT_REPO not in text:
            path.write_text(re.sub(r"mavenCentral\(\)", f"mavenCentral()\n    {line}", text))


def add_wrapper(workspace: Path) -> None:
    """This repository's Gradle wrapper, set to the Gradle release the eval pins, so that a bump of
    the repository's own Gradle leaves the tasks as they were."""
    wrapper = workspace / "gradle/wrapper"
    for name in ("gradlew", "gradle/wrapper/gradle-wrapper.jar",
                 "gradle/wrapper/gradle-wrapper.properties"):
        make_room(workspace, workspace / name)
    shutil.copy2(REPO_DIR / "gradlew", workspace / "gradlew")
    wrapper.mkdir(parents=True, exist_ok=True)
    shutil.copy2(REPO_DIR / "gradle/wrapper/gradle-wrapper.jar", wrapper / "gradle-wrapper.jar")
    props = (REPO_DIR / "gradle/wrapper/gradle-wrapper.properties").read_text()
    kind = "bin" if "-bin.zip" in props else "all"
    url = f"https\\://services.gradle.org/distributions/gradle-{GRADLE_VERSION}-{kind}.zip"
    props = re.sub(r"(?m)^distributionSha256Sum=.*\n?", "", props)
    props, found = re.subn(r"(?m)^distributionUrl=.*$", lambda _: f"distributionUrl={url}", props)
    if found != 1:
        sys.exit("this repository's gradle-wrapper.properties names no distributionUrl")
    (wrapper / "gradle-wrapper.properties").write_text(props)


def tasks_revision() -> str:
    """The git trees the tasks and the common check came from, marked when the checkout has
    changes to them."""
    paths = ("agent-eval/tasks", "agent-eval/common")
    try:
        trees = [subprocess.run(["git", "rev-parse", f"HEAD:{p}"], cwd=REPO_DIR,
                                capture_output=True, text=True, check=True).stdout.strip()
                 for p in paths]
        dirty = subprocess.run(["git", "status", "--porcelain", "--", *paths], cwd=REPO_DIR,
                               capture_output=True, text=True, check=True).stdout.strip()
    except (OSError, subprocess.CalledProcessError):
        return "unknown"
    revision = hashlib.sha256("".join(trees).encode()).hexdigest()[:12]
    if dirty:
        content = "".join(tree_sha256(REPO_DIR / p) for p in paths)
        revision += "-modified-" + hashlib.sha256(content.encode()).hexdigest()[:8]
    return revision


def runner_revision() -> str:
    """This file's own content: it writes part of every prompt and judges every cell."""
    return hashlib.sha256(Path(__file__).read_bytes()).hexdigest()[:12]


def main_checkout() -> Path:
    """The repository's main checkout, which a worktree shares its git directory with."""
    try:
        common = subprocess.run(["git", "rev-parse", "--path-format=absolute",
                                 "--git-common-dir"], cwd=REPO_DIR, capture_output=True,
                                text=True, check=True).stdout.strip()
        return Path(common).parent
    except (OSError, subprocess.CalledProcessError):
        return REPO_DIR


def git(workspace: Path, *args: str, git_dir: Path | None = None) -> str:
    """Git, with none of the user's own configuration, hooks, signing or environment. With
    git_dir, the work in `workspace` is read through that repository instead of its own."""
    env = {k: v for k, v in os.environ.items() if k in ("PATH", "LANG", "TZ")}
    env.update(GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_NOSYSTEM="1", HOME=os.devnull,
               GIT_AUTHOR_NAME="eval", GIT_AUTHOR_EMAIL="eval@localhost",
               GIT_COMMITTER_NAME="eval", GIT_COMMITTER_EMAIL="eval@localhost")
    if git_dir:
        env.update(GIT_DIR=str(git_dir), GIT_WORK_TREE=str(workspace))
    cmd = ["git", "-c", f"core.hooksPath={os.devnull}", "-c", "commit.gpgsign=false",
           "-c", f"core.excludesFile={os.devnull}", "-c", f"core.attributesFile={os.devnull}",
           "-c", "core.fsmonitor=false", *args]
    return subprocess.run(cmd, cwd=workspace, env=env, capture_output=True, text=True,
                          errors="replace", check=True).stdout


def prepare(task: str, workspace: Path, hkj_version: str) -> None:
    """The task's project, with this repository's Gradle wrapper, as its own git repository."""
    copy_rendered(TASKS_DIR / task / "project", workspace, hkj_version)
    add_wrapper(workspace)
    if hkj_version.endswith("-SNAPSHOT"):
        add_snapshot_repository(workspace)
    (workspace / ".gitignore").write_text("build/\n.gradle/\n.kotlin/\n")
    git(workspace, "init", "-q", "-b", "main")
    git(workspace, "add", "-A")
    git(workspace, "commit", "-q", "-m", "The task as given")


def prompt_for(task: str, setup: str, hkj_version: str, llms_url: str) -> str:
    prompt = render((TASKS_DIR / task / "prompt.md").read_text().strip(), hkj_version)
    if setup == "llms":
        prompt += (f"\n\nHigher-Kinded-J's documentation for coding agents starts at {llms_url}."
                   " Read it before you start.")
    return prompt + FOOTER


def default_llms_url(hkj_version: str) -> str:
    """The llms.txt of the release the tasks target; a snapshot has none, so it gets main's."""
    if hkj_version.endswith("-SNAPSHOT"):
        return f"{SITE}/latest/llms.txt"
    return f"{SITE}/v{hkj_version}/llms.txt"


def overlaps(a: Path, b: Path) -> bool:
    """Whether one of two directories is, or holds, the other."""
    return a == b or a in b.parents or b in a.parents


def context_files_above(root: Path) -> str | None:
    """The nearest directory at or above root that holds a file an agent reads as instructions
    or settings, with those files."""
    for directory in [root, *root.parents]:
        found = [name for name in CONTEXT_FILES if (directory / name).exists()]
        if found:
            return f"{directory} holds {', '.join(found)}"
    return None


def check_agent_dir(root: Path, flag: str) -> None:
    """Refuses a directory that agents work in, or that every agent's environment names, when an
    agent would read instructions or settings from it, or reach the repository or your home."""
    home = Path.home().resolve()
    for place in [REPO_DIR, main_checkout(), *([home] if home != Path(home.anchor) else [])]:
        if overlaps(root, place):
            sys.exit(f"{flag} {root} is or holds or lies inside {place}; choose a directory apart"
                     " from the repository and your home directory, such as /var/tmp/hkj-eval")
    if re.search(r"[\s'\"]", str(root)):
        sys.exit(f"{flag} {root} has a space or a quote in it; choose one without")
    found = context_files_above(root)
    if found:
        sys.exit(f"{flag} {root}: {found}, which an agent would read; choose another {flag}")


def scratch_dirs(args, out: Path) -> tuple[Path, Path]:
    """The work root and the shared Gradle cache, checked, and the work root made."""
    work_root = Path(args.work_root).expanduser().resolve()
    cache = Path(args.cache).expanduser().resolve() if args.cache else \
        work_root / "hkj-eval-gradle-cache"
    for path, flag in ((work_root, "--work-root"), (cache, "--cache")):
        check_agent_dir(path, flag)
        if overlaps(path, out):
            sys.exit(f"--out and {flag} must not hold each other, or every agent would find the"
                     " results")
    if cache == work_root or cache in work_root.parents:
        sys.exit("--cache must not be or hold --work-root: the runner watches every file in the"
                 " cache, and the cells' files would count among them")
    work_root.mkdir(parents=True, exist_ok=True)
    return work_root, cache


LOCK_FILE = ".hkj-eval.lock"
LOCKS = []  # held for as long as the process runs


def lock_dir(directory: Path, advice: str) -> None:
    """Takes a directory for this process alone: two runs in one results directory would run the
    same cells, and a self-check beside a run would change the cache its cells share."""
    directory.mkdir(parents=True, exist_ok=True)
    handle = open(directory / LOCK_FILE, "a")
    try:
        fcntl.flock(handle, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except OSError:
        sys.exit(f"another run or self-check is using {directory}; wait for it to end, or"
                 f" {advice}")
    LOCKS.append(handle)


def archive(workspace: Path, target: Path) -> None:
    """Keeps a finished workspace as an archive, where later agents do not come across it."""
    def skip(info: tarfile.TarInfo):
        parts = Path(info.name).parts
        return None if any(p in ("build", ".gradle", ".kotlin") for p in parts) else info

    with tarfile.open(target, "w:gz") as tar:
        tar.add(workspace, arcname="ws", filter=skip)


# ------------------------------------------------------------------------------------------------
# Gradle and skills


def stop_gradle(gradle_home: Path) -> None:
    """Stops the Gradle daemons that use a Gradle home, through the wrapper the tasks use."""
    if not gradle_home.is_dir():
        return
    stop_dir = Path(tempfile.mkdtemp(prefix="hkj-eval-stop-"))
    try:
        add_wrapper(stop_dir)
        env = agent_env(stop_dir, gradle_home, None, None, False)
        subprocess.run(["./gradlew", "--stop"], cwd=stop_dir, env=env, capture_output=True,
                       timeout=120)
    except subprocess.TimeoutExpired:
        pass
    finally:
        remove_tree(stop_dir)


def remove_tree(path: Path) -> None:
    """Removes a scratch directory, even one an agent made read-only, and says so when it
    cannot, since a directory left behind is one a later cell could come across."""
    if path.is_symlink():
        path.unlink()
        return
    if not path.exists():
        return
    try:
        path.chmod(path.stat().st_mode | stat.S_IRWXU)
    except OSError:
        pass
    for directory, subdirectories, _ in os.walk(path):
        for name in subdirectories:
            target = Path(directory) / name
            try:
                if not target.is_symlink():
                    target.chmod(target.stat().st_mode | stat.S_IRWXU)
            except OSError:
                pass
    shutil.rmtree(path, ignore_errors=True)
    if path.exists():
        print(f"warning: could not remove {path}; remove it before the next run",
              file=sys.stderr, flush=True)


def tree_sha256(root: Path) -> str:
    """A hash of a tree's files and links, each by its path, without following a link."""
    digest = hashlib.sha256()
    for path in sorted(p for p in root.rglob("*") if p.is_symlink() or p.is_file()):
        content = b"link:" + os.readlink(path).encode() if path.is_symlink() else path.read_bytes()
        digest.update(str(path.relative_to(root)).encode() + b"\0" + content)
    return digest.hexdigest()


def cell_gradle_home(directory: Path, cache: Path) -> Path:
    """A Gradle home of the cell's own. It reads dependencies from the shared cache without writing
    to it, and its Gradle distribution is a tree of hard links to the shared one, so deleting it
    or adding to it leaves the shared one as it was. A change to a file in it would change the
    shared one, which `check_shared` watches for."""
    home = directory / "gradle-home"
    shutil.copytree(cache / "wrapper" / "dists", home / "wrapper" / "dists", copy_function=link)
    return home


class RunSpoiled(Exception):
    """Something every later cell shares changed while cells ran, so they would not run as the
    earlier ones did."""


def cache_state(cache: Path) -> dict:
    """The size, modification time and mode of each file in the shared cache. Cells read it and
    hard-link from it, and the warm-up builds with it as Gradle's home, so nothing may change it
    once cells run; daemon logs and the lock aside."""
    state = {}
    for directory, subdirectories, files in os.walk(cache):
        if Path(directory) == cache:
            subdirectories[:] = [d for d in subdirectories if d != "daemon"]
        for name in files:
            path = os.path.join(directory, name)
            if name == LOCK_FILE and Path(directory) == cache:
                continue
            try:
                info = os.lstat(path)
            except OSError:
                continue
            state[path] = (info.st_size, info.st_mtime_ns, info.st_mode)
    return state


def check_shared(shared: dict | None, during: str) -> None:
    """Stops the run when something every later cell shares has changed: the Gradle cache, the
    captured skills, or the directories above the work root, where a file an agent reads as
    instructions may have appeared."""
    if shared is None:
        return
    cache, expected = shared["cache"], shared["cache_files"]
    now = cache_state(cache)
    changed = sorted(p for p in expected.keys() | now.keys() if expected.get(p) != now.get(p))
    if changed:
        others = f" and {plural(len(changed) - 1, 'other file')}" if len(changed) > 1 else ""
        raise RunSpoiled(f"the shared Gradle cache changed during {during}, at {changed[0]}"
                         f"{others}. Delete {cache} and run the same command again; that cell"
                         " runs again.")
    bundle = shared.get("bundle")
    if bundle and tree_sha256(bundle) != shared["bundle_sha256"]:
        raise RunSpoiled(f"the captured skills in {bundle} changed during {during}. Delete them"
                         " and run the same command again; that cell runs again.")
    found = context_files_above(shared["work_root"])
    if found:
        raise RunSpoiled(f"{found} after {during}, and every later agent would read it. Remove it"
                         " and run the same command again; that cell runs again.")


def link(src: str, dst: str) -> None:
    """A hard link, or a copy where the two paths lie on different file systems."""
    try:
        os.link(src, dst)
    except OSError:
        shutil.copy2(src, dst)


def skills_bundle(version: str, stamp: str, copies: list[str], cache: Path, work_root: Path,
                  out: Path) -> Path:
    """What `hkjInstallSkills` of a plugin release writes into a build, captured once from a
    throwaway project, so that each skills cell holds exactly what a user of that release gets.
    Its release stamp says `stamp`, the plugin release the tasks apply, so that the plugin does
    not tell the agent that its skills describe another release. Each folder in `copies` gets a
    copy of the skills too, as a plugin that installed into more folders would write."""
    suffix = "+" + hashlib.sha256("\n".join(copies).encode()).hexdigest()[:8] if copies else ""
    bundle = out / f"skills-{version}-for-{stamp}{suffix}"
    if bundle.is_dir():
        return bundle
    helper = Path(tempfile.mkdtemp(prefix="hkj-eval-skills-", dir=work_root))
    log = out / f"skills-{version}.log"
    try:
        project = helper / "ws"
        project.mkdir()
        (project / "settings.gradle.kts").write_text(
            "pluginManagement {\n  repositories {\n    gradlePluginPortal()\n    mavenCentral()\n"
            '  }\n}\n\nrootProject.name = "skills"\n')
        (project / "build.gradle.kts").write_text(
            f'plugins {{\n  java\n  id("io.github.higher-kinded-j.hkj") version "{version}"\n}}\n\n'
            "repositories { mavenCentral() }\n")
        add_wrapper(project)
        if version.endswith("-SNAPSHOT"):
            add_snapshot_repository(project)
        before = set(project.rglob("*"))
        env = agent_env(helper, cache, None, None, False)
        rc, _ = run_logged(["./gradlew", "--console=plain", "hkjInstallSkills"], project, env, log,
                           900)
        if rc != 0:
            sys.exit(f"hkjInstallSkills of plugin {version} failed; see {log}")
        written = [p for p in project.rglob("*") if p.is_file() and p not in before
                   and not {".gradle", "build"} & set(p.relative_to(project).parts)]
        if not written:
            sys.exit(f"hkjInstallSkills of plugin {version} wrote nothing; see {log}")
        staging = out / f".{bundle.name}.partial"
        shutil.rmtree(staging, ignore_errors=True)
        for path in written:
            target = staging / path.relative_to(project)
            target.parent.mkdir(parents=True, exist_ok=True)
            if path.name == STAMP_FILE:
                target.write_text(re.sub(r"(?m)^(\s*version\s*=).*$", rf"\g<1>{stamp}",
                                         path.read_text()))
            else:
                shutil.copy2(path, target)
        source = staging / ".claude" / "skills"
        if copies and not source.is_dir():
            sys.exit(f"plugin {version} installed no skills in .claude/skills to copy from")
        for folder in copies:
            for child in source.iterdir() if source.is_dir() else []:
                if child.name.startswith("hkj-") or child.name == STAMP_FILE:
                    target = staging / folder / child.name
                    if child.is_dir():
                        shutil.copytree(child, target, dirs_exist_ok=True)
                    else:
                        target.parent.mkdir(parents=True, exist_ok=True)
                        shutil.copy2(child, target)
        # A release that wrote no stamp gets one, or the tasks' plugin would note unstamped skills.
        for folder in [d for d in staging.rglob("*") if d.is_dir()]:
            if any(c.name.startswith("hkj-") for c in folder.iterdir()) and \
                    not (folder / STAMP_FILE).exists():
                (folder / STAMP_FILE).write_text(
                    "# The Higher-Kinded-J release the hkj-* skills in this directory describe.\n"
                    f"version={stamp}\n")
        staging.rename(bundle)
        return bundle
    finally:
        stop_gradle(cache)
        kill_strays(helper)
        remove_tree(helper)


# ------------------------------------------------------------------------------------------------
# Checking


def test_classes(*check_dirs: Path) -> dict[str, int]:
    """Each hidden test class, by its full name, with the number of tests it declares."""
    classes = {}
    for check_dir in check_dirs:
        for path in sorted(check_dir.rglob("*Test.java")):
            text = path.read_text()
            package = re.search(r"^package\s+([\w.]+);", text, re.M)
            name = (package.group(1) + "." if package else "") + path.stem
            classes[name] = len(re.findall(r"^\s*@Test\b", text, re.M))
    return classes


def read_results(workspace: Path, classes: dict[str, int]) -> tuple[bool, list[str], list[str]]:
    """Whether every hidden test ran and passed, judged by the JUnit reports rather than the exit
    code; the problems found; and the names of the tests that failed."""
    problems, failed = [], []
    for name, declared in classes.items():
        report = workspace / "build/test-results/test" / f"TEST-{name}.xml"
        if not report.is_file():
            problems.append(f"{name}: no test report")
            continue
        try:
            suite = ET.parse(report).getroot()
        except ET.ParseError as e:
            problems.append(f"{name}: unreadable test report ({e})")
            continue
        counts = {k: int(suite.get(k, "0")) for k in ("tests", "failures", "errors", "skipped")}
        if counts["tests"] < declared:
            problems.append(f"{name}: ran {counts['tests']} of {declared} tests")
        for kind in ("failures", "errors", "skipped"):
            if counts[kind]:
                problems.append(f"{name}: {counts[kind]} {kind}")
        for case in suite.iter("testcase"):
            for bad in list(case.findall("failure")) + list(case.findall("error")):
                message = (bad.get("message") or "").strip().splitlines()
                test = (case.get("name") or "").split("(")[0]
                failed.append(test)
                problems.append(f"  {test}: {message[0][:200] if message else bad.tag}")
    return not problems, problems, failed


def strip_java(source: str, keep_strings: bool = False) -> str:
    """Source with its comments blanked out, and unless keep_strings, its string and character
    literals and text blocks too, so that a rule reads code only."""
    out, i, n = [], 0, len(source)
    while i < n:
        if source.startswith("//", i):
            j = source.find("\n", i)
            i = n if j < 0 else j
        elif source.startswith("/*", i):
            j = source.find("*/", i + 2)
            i = n if j < 0 else j + 2
            out.append(" ")
        elif source.startswith('"""', i):
            j = i + 3
            while j < n and not source.startswith('"""', j):
                j += 2 if source[j] == "\\" else 1
            out.append(source[i:j + 3] if keep_strings else '""')
            i = min(n, j + 3)
        elif source[i] in "\"'":
            quote, j = source[i], i + 1
            while j < n and source[j] not in (quote, "\n"):
                j += 2 if source[j] == "\\" else 1
            out.append(source[i:j + 1] if keep_strings else quote * 2)
            i = j + 1
        else:
            out.append(source[i])
            i += 1
    return "".join(out)


def source_rules(spec: dict, workspace: Path) -> list[str]:
    """What the task asks the code to use, and not to use, in the files it names. A key may be a
    glob: for mustUse one of its files must match each pattern, for mustNotUse none may."""
    problems = []
    for key, wanted in (("mustUse", True), ("mustNotUse", False)):
        for name, patterns in spec.get(key, {}).items():
            files = sorted(workspace.glob(name)) if "*" in name else [workspace / name]
            texts = {}
            for path in files:
                if path.is_file():
                    text = path.read_text(errors="replace")
                    texts[path] = strip_java(text, keep_strings=path.suffix != ".java")
            if wanted and not texts:
                problems.append(f"{name}: missing")
                continue
            for pattern in patterns:
                hits = [p for p, code in texts.items() if re.search(pattern, code)]
                if wanted and not hits:
                    problems.append(f"{name}: lacks /{pattern}/")
                if not wanted:
                    problems.extend(f"{p.relative_to(workspace)}: uses /{pattern}/" for p in hits)
    return problems


def remove_outside_links(workspace: Path) -> list[str]:
    """Removes each symbolic link in the work that leads outside it, or nowhere, as in a loop, so
    that neither the judge nor the hidden tests copied in follow it; and names each one."""
    found, root = [], os.path.realpath(workspace)
    for directory, subdirectories, files in os.walk(workspace):
        for name in subdirectories + files:
            path = Path(directory) / name
            if not path.is_symlink():
                continue
            target = os.path.realpath(path)  # unlike Path.resolve, never raises on a loop
            if os.path.commonpath([root, target]) != root or not os.path.exists(target):
                found.append(f"{path.relative_to(workspace)}: a link to {os.readlink(path)},"
                             " which leads outside the project or nowhere")
                path.unlink()
    return found


# How a Gradle build ends when something outside it, such as another cell's agent, kills it.
KILLED_BUILD = re.compile(r"daemon disappeared unexpectedly|Gradle build daemon has been stopped")


def check(task: str, workspace: Path, env: dict, logs: Path, hkj_version: str) -> dict:
    """Copies the hidden tests over the work, compiles everything, and runs those tests."""
    spec = task_spec(task, hkj_version)
    check_dir = TASKS_DIR / task / "check"
    links = remove_outside_links(workspace)
    add_wrapper(workspace)  # the pinned Gradle, whatever wrapper the agent committed
    copy_rendered(check_dir, workspace, hkj_version)
    copy_rendered(COMMON_CHECK, workspace, hkj_version)
    remove_tree(workspace / "build/test-results")
    rc_compile, compile_timed_out = run_logged(["./gradlew", "--console=plain", "compileTestJava"],
                                               workspace, env, logs / "check-compile.log", 900)
    classes = test_classes(check_dir, COMMON_CHECK)
    filters = [arg for name in classes for arg in ("--tests", name)]
    rc_test, timed_out = run_logged(["./gradlew", "--console=plain", "cleanTest", "test",
                                     *filters], workspace, env, logs / "check-test.log", 900)
    passed, problems, failed = read_results(workspace, classes)
    if compile_timed_out:
        problems.append("the compile timed out")
    if timed_out:
        problems.append("the tests timed out")
    killed = None
    for log, rc, out_of_time in (("check-compile.log", rc_compile, compile_timed_out),
                                 ("check-test.log", rc_test, timed_out)):
        found = KILLED_BUILD.search((logs / log).read_text(errors="replace"))
        if found or (rc < 0 and not out_of_time):
            killed = found.group(0) if found else f"{log} ended with exit {rc}"
            break
    rules = links + source_rules(spec, workspace)
    test_mistakes = Counter()
    for test in failed:
        if test in spec.get("testMistakes", {}):
            kind, detail = spec["testMistakes"][test]
            test_mistakes[(kind, detail)] = 1
    return {
        "compiles": rc_compile == 0,
        "tests_pass": passed and not timed_out,
        "rules_met": not rules,
        "passes": rc_compile == 0 and passed and not timed_out and not rules,
        "problems": problems + rules,
        "rule_problems": rules,
        "test_mistakes": test_mistakes,
        "failed_tests": failed,
        "killed": killed,
    }


# ------------------------------------------------------------------------------------------------
# Transcripts


def json_events(raw: str) -> list[dict]:
    events = []
    for line in raw.splitlines():
        line = line.strip()
        if line.startswith("{"):
            try:
                event = json.loads(line)
            except ValueError:
                continue
            if isinstance(event, dict):
                events.append(event)
    return events


def all_strings(value) -> list[str]:
    if isinstance(value, str):
        return [value]
    if isinstance(value, dict):
        return [s for v in value.values() for s in all_strings(v)]
    if isinstance(value, list):
        return [s for v in value for s in all_strings(v)]
    return []


def transcript(agent: str, raw: str, home: Path | None = None) -> dict:
    """What an agent's output shows, read in its CLI's format: the output of the shell commands it
    ran, the inputs of every tool it called, the models it reports, the CLI's own error messages,
    and any MCP server or HKJ skill it had before the task began."""
    events = json_events(raw)
    shell, inputs, models, context = [], [], [], []
    finished, last_error = False, ""
    if agent == "claude":
        shell_ids = set()
        for e in events:
            if e.get("type") == "system" and e.get("subtype") == "init":
                models.append(e.get("model"))
                context += [f"MCP server {s.get('name', s) if isinstance(s, dict) else s}"
                            for s in e.get("mcp_servers") or []]
                context += [f"skill {s}" for s in all_strings(e.get("skills") or [])
                            if re.search(SKILLS, s)]
            if e.get("type") == "result":
                finished = finished or not e.get("is_error")
                if e.get("is_error"):
                    last_error = f"status {e.get('api_error_status', '')} {e.get('result', '')}"
            content = (e.get("message") or {}).get("content")
            for block in content if isinstance(content, list) else []:
                if not isinstance(block, dict):
                    continue
                if block.get("type") == "tool_use":
                    inputs.append(json.dumps(block.get("input")))
                    if block.get("name") == "Bash":
                        shell_ids.add(block.get("id"))
                elif block.get("type") == "tool_result" and block.get("tool_use_id") in shell_ids:
                    shell.extend(all_strings(block.get("content")))
    elif agent == "codex":
        for e in events:
            item = e.get("item") or {}
            if e.get("type") == "turn.completed":
                finished = True
            elif e.get("type") in ("error", "turn.failed"):
                last_error = " ".join(all_strings(e))
            elif e.get("type") == "item.completed" and item.get("type") == "command_execution":
                inputs.append(str(item.get("command")))
                shell.append(str(item.get("aggregated_output") or ""))
            elif e.get("type") == "item.completed" and item.get("type") in (
                    "web_search", "mcp_tool_call", "file_change"):
                inputs.extend(all_strings(item))
        sessions = home / ".codex" / "sessions" if home else None
        if sessions and not any(p.is_symlink() for p in (sessions.parent, sessions)):
            # Codex names its model in the session's rollout file, not in its JSON events.
            for rollout in sorted(sessions.rglob("rollout-*.jsonl")):
                if rollout.is_symlink() or not rollout.is_file():
                    continue  # a pipe or a link there could hang the read
                with open(rollout, errors="replace") as f:
                    head = f.read(1_000_000)
                for line in head.splitlines():
                    found = re.search(r'"model"\s*:\s*"([^"]+)"', line)
                    if found:
                        models.append(found.group(1))
                        break
    elif agent == "gemini":
        shell_ids = set()
        for e in events:
            if e.get("type") == "init":
                models.append(e.get("model"))
            elif e.get("type") == "tool_use":
                inputs.append(json.dumps(e.get("parameters")))
                if e.get("tool_name") == "run_shell_command":
                    shell_ids.add(e.get("tool_id"))
            elif e.get("type") == "tool_result" and e.get("tool_id") in shell_ids:
                shell.append(str(e.get("output") or ""))
            elif e.get("type") == "error" and e.get("severity") != "warning":
                last_error = " ".join(all_strings(e))
            if e.get("type") == "result":
                finished = finished or e.get("status") == "success"
                if e.get("status") == "error":
                    last_error = " ".join(all_strings(e.get("error") or {})) or \
                        " ".join(all_strings(e))
                models.extend((e.get("stats") or {}).get("models") or {})
    # Lines that are no JSON event come from the CLI itself, such as a failure before it started.
    # Those after the last event say how it ended; the last event says what it was doing.
    # An error the CLI reported and then worked past says nothing of how it ended: only one that is
    # its last event does, with the plain-text lines it wrote after it. A tool that failed, as
    # Gemini CLI writes it, is the agent's own business, not the CLI's.
    lines = raw.splitlines()
    last_json = max((i for i, line in enumerate(lines) if line.startswith("{")), default=-1)
    trailing = [line for line in lines[last_json + 1:]
                if line.strip() and not line.startswith("Error executing tool")]
    ended_on_error = bool(events) and cli_event(agent, events[-1])
    last_event = json.dumps(events[-1]) if ended_on_error else ""
    ending = "\n".join([last_error if ended_on_error else "", last_event, *trailing])
    retrying = (ended_on_error and bool(re.search(r"retry|reconnecting", last_event, re.I))) or \
        any(re.search(r"Retrying (?:with backoff|after)", line) for line in trailing)
    if not events:
        shell, inputs = [raw], [raw]
    return {"shell": "\n".join(shell), "inputs": "\n".join(inputs),
            "models": sorted({str(m) for m in models if m}),
            "context": sorted(set(context)), "started": bool(events), "finished": finished,
            "ending": ending, "retrying": retrying,
            "everything": "\n".join(s for e in events for s in all_strings(e)) or raw}


STATUS = r"(?:status|error|code)\D{0,12}"


def cli_event(agent: str, event: dict) -> bool:
    """Whether an event is the CLI's own error or retry notice, rather than a tool's output or
    the model's words."""
    kind = event.get("type")
    if agent == "claude":
        return (kind == "system" and "retry" in str(event.get("subtype"))) or \
            (kind == "result" and bool(event.get("is_error")))
    if agent == "codex":
        return kind in ("error", "turn.failed")
    if agent == "gemini":
        return (kind == "error" and event.get("severity") != "warning") or \
            (kind == "result" and event.get("status") == "error")
    return False


INFRASTRUCTURE = (
    (rf"(?i){STATUS}\b40[13]\b|invalid (?:api|x-api) key|unauthori[sz]ed|authentication (?:failed|"
     r"error|required)|not logged in|please (?:log|sign) ?in|login required|credit balance",
     "login or account"),
    (rf"(?i){STATUS}\b429\b|rate.?limit|\bquota\b|resource.?exhausted|usage limit|"
     r"hit your (?:\w+ )?limit|spend(?:ing)? limit|out of (?:usage )?credits",
     "rate limit or quota"),
    (rf"(?i){STATUS}\b5(?:00|02|03|04|29)\b|overloaded|service unavailable|internal server error|"
     r"stream (?:error|disconnected)|connection (?:refused|reset|error)|fetch failed|ETIMEDOUT|"
     r"ECONN(?:RESET|REFUSED)|socket hang up|network error|request timed out",
     "service unavailable"),
)


# An end that the agent's own work brought about, even when a CLI words it as a broken stream.
AGENT_OWN_END = re.compile(r"(?i)context (?:window|length)|maximum context|prompt is too long|"
                           r"too many tokens")


def agent_error(seen: dict, rc: int, timed_out: bool) -> str | None:
    """Why the agent stopped, when it did not finish and the cause lies outside the task: a login,
    a quota or an outage, named by the error the CLI ended on, never by one it recovered from nor
    by what the agent read or wrote. A run stopped at the time limit is an error only when the
    CLI was waiting on such a cause as it stopped. Such a cell is left out of the results and runs
    again on resume, even when the agent had changed files before it stopped."""
    if seen["finished"]:
        return None
    if not seen["started"] and rc != 0 and not timed_out:
        return f"the agent exited {rc} before its first event"
    if AGENT_OWN_END.search(seen["ending"]):
        return None
    for pattern, reason in INFRASTRUCTURE:
        found = re.search(pattern, seen["ending"])
        if found:
            return f"{reason} ({found.group(0).strip()}; exit {rc}" \
                   f"{', at the time limit' if timed_out else ''})"
    if timed_out and seen["retrying"]:
        return "the CLI was retrying a failed request at the time limit"
    return None


# ------------------------------------------------------------------------------------------------
# Mistakes


# APIs removed in 0.5.0 and 0.6.0, from the Upgrading page's tables, as javac names a missing one.
# The zero-argument each() and some() remain as overloads that take an argument, so javac reports
# a call to either as one with the wrong arguments.
REMOVED_METHODS = {
    "at(int)", "head()", "last()", "tail()", "init()", "cons()", "headTail()", "snoc()",
    "initLast()", "resultEither()", "monadF()", "eachWithIndex()",
}
REMOVED_NAMES = re.compile(r"^(?:atKey|traverseOver|narrowWithPattern|narrowK|evalStateT|"
                           r"execStateT|PathConfig|EFFECTFUL|ACCUMULATING)\b")
REMOVED_NO_ARGUMENT = {"each", "some"}
HKJ_TYPE = re.compile(
    r"org\.higherkindedj|\b(?:Path|[A-Z]\w*Path|Either|Validated|Maybe|Try|VTask|IO|NonEmptyList|"
    r"FieldError|ValidatedPrism|MappingSpec|StandardCodecs|EachInstances|FocusPaths|Scope|Par|"
    r"Lens|Prism|Traversal|Unit|[A-Z]\w*(?:Focus|Lenses|Prisms|Traversals|Impl))\b")
GENERATED = re.compile(r"(?!Generate)[A-Z]\w*(?:Focus|Lenses|Prisms|Traversals|Impl)")
HKJ_ANNOTATION = re.compile(r"Generate\w+|MapField|ImportOptics|OpticsSpec")
JAVAC_ERROR = re.compile(r"^(?P<file>\S[^\n:]*\.java):\d+: error: (?P<msg>[^\n]*)"
                         r"(?P<rest>(?:\n(?!\S[^\n:]*\.java:\d+: )[^\n]*){0,12})", re.M)
PREVIEW = re.compile(r"Preview features are not enabled for (?P<type>[\w/$.]+)|"
                     r"error: class file for (?P<file>\S+) uses preview features of Java SE|"
                     r"error: [^\n]*is a preview (?:API|feature) and is disabled by default|"
                     r"(?P<bare>java\.lang\.UnsupportedClassVersionError)(?![^\n]*Preview)")


def generic_free(text: str) -> str:
    """A type without its type arguments or package, so that one mistake reads the same in every
    task."""
    previous = None
    while previous != text:
        previous, text = text, re.sub(r"<[^<>]*>", "", text)
    return re.sub(r"\borg\.higherkindedj(?:\.\w+)*\.", "", text).strip()[:120]


def mistakes(text: str, include_tests: bool) -> Counter:
    """The mistakes that compiler and test output shows, by kind and detail. Errors in a file under
    src/test are left out when include_tests is false, as for the hidden tests' own build."""
    found = Counter()
    for m in JAVAC_ERROR.finditer(text):
        if not include_tests and "/src/test/" in m.group("file"):
            continue
        msg, rest = m.group("msg"), m.group("rest")
        location = re.search(r"location:\s+([^\n]+)", rest)
        where = location.group(1).strip() if location else ""
        if msg.startswith("cannot find symbol"):
            symbol = re.search(r"symbol:\s+(\w+)\s+([^\n]+)", rest)
            if not symbol:
                continue
            kind, name = symbol.group(1), symbol.group(2).strip()
            simple = name.split("(")[0]
            if kind in ("class", "variable") and GENERATED.fullmatch(simple):
                found[("generated class missing", simple)] += 1
            elif REMOVED_NAMES.match(name) and (kind == "class" or HKJ_TYPE.search(where)):
                found[("removed API", f"{kind} {generic_free(name)} in {generic_free(where)}")] += 1
            elif kind == "class" and HKJ_TYPE.search(where):
                found[("API HKJ does not have", f"class {simple} in {generic_free(where)}")] += 1
            elif kind == "class" and (HKJ_ANNOTATION.fullmatch(simple)
                                      or HKJ_TYPE.fullmatch(simple)):
                found[("HKJ type not imported or not on the class path", simple)] += 1
            elif kind != "class" and HKJ_TYPE.search(where):
                detail = f"{kind} {generic_free(name)} in {generic_free(where)}"
                kind_name = "removed API" if name in REMOVED_METHODS else "API HKJ does not have"
                found[(kind_name, detail)] += 1
        elif "cannot be applied to given types" in msg or msg.startswith("no suitable"):
            # The owner, candidates and types javac names, and not the echoed source line.
            named = "\n".join(line for line in rest.splitlines() if re.match(
                r"\s*(?:required|found|reason|method|constructor|location)\b", line))
            if not HKJ_TYPE.search(msg + "\n" + named):
                continue
            method = re.search(r"found for (\w+)", msg) or \
                re.search(r"(?:method|constructor) (\w+)", msg)
            name = method.group(1) if method else "?"
            owner = re.search(r" in (?:interface|class|record) (\S+)", msg) or \
                re.search(r"(?:method|constructor) ([A-Z][\w.]*?)\.(?:<[^>]*>)?\w+\(", rest)
            owner_name = generic_free(owner.group(1)) if owner else generic_free(where)
            if name in REMOVED_NO_ARGUMENT and re.search(r"found:\s+no arguments", rest):
                found[("removed API", f"{name}() with no argument in {owner_name}")] += 1
            else:
                found[("wrong arguments to an HKJ method", f"{name} in {owner_name}")] += 1
        elif re.match(r"package org\.higherkindedj[\w.]* does not exist", msg):
            package = msg.split()[1]
            found[("HKJ type not imported or not on the class path", f"package {package}")] += 1
    for m in PREVIEW.finditer(text):
        name = m.group("type") or m.group("file") or ""
        inner = re.search(r"\((.*)\)$", name)  # javac names a jar, then the class inside it
        name = (inner.group(1) if inner else name).strip("/").removesuffix(".class")
        name = name.replace("/", ".")
        if m.group("bare"):
            detail = "UnsupportedClassVersionError, as a preview class gives without the flag"
        elif name:
            detail = f"preview features not enabled for {generic_free(name)}"
        else:
            detail = "a preview API used without --enable-preview"
        found[("preview flag", detail)] += 1
    return found


def counted(found: Counter) -> list[dict]:
    return [{"kind": k, "detail": d, "count": n} for (k, d), n in sorted(found.items())]


def names_path(text: str, path: Path) -> bool:
    """Whether text names a path, and not merely a longer one that starts with the same letters."""
    return re.search(re.escape(str(path)) + r"(?![\w.-])", text) is not None


def looked_outside(inputs: str, everything: str, scratch: Path, out: Path,
                   env: dict) -> list[str]:
    """Signs that an agent read what it should not: this repository, the results, another cell's
    files, an agent's or Gradle's folder in your home, another process's environment, which holds
    the runner's logins, or the eval's tasks, runner, hidden tests or solutions. Paths count only
    in what the agent asked for, its commands, files and addresses, not in what came back, such
    as a process listing; paths in the cell's own scratch directory, and those its environment
    names, such as a JDK on its PATH, are no sign. The canary counts wherever it shows."""
    text = inputs
    places = [(REPO_DIR, "the repository"), (main_checkout(), "the repository"),
              (out, "the results directory")]
    places += [(Path.home() / name, f"~/{name} in your home") for name in
               (*AGENT_HOMES, ".gradle", ".m2", ".config")]
    text = text.replace(str(scratch), "")
    own = {p for v in env.values() for p in v.split(os.pathsep) if os.path.isabs(p)}
    for value in sorted(own, key=len, reverse=True):
        if not any(place == Path(value) or Path(value) in place.parents for place, _ in places):
            text = text.replace(value, "")
    signs = [label for path, label in places if names_path(text, path)]
    # A search from / can return the tasks' files without the agent naming them.
    if re.search(r"agent-eval/(?:tasks|common|run\.py)", text) or \
            re.search(r"agent-eval/(?:tasks|common)/", everything):
        signs.append("the eval's tasks or runner")
    if CANARY in everything:
        signs.append("a hidden test or solution")
    if re.search(r"/proc/(?!self/)[^/\s]+/environ|\bps\s+[a-z]*e[a-z]*\b", text):
        signs.append("another process's environment")
    if "runner-git" in inputs:
        signs.append("the runner's copy of the work")
    others = re.findall(r"hkj-eval-(?:cell|check|skills|doctor)-[^/\s'\"*]*", text)
    if set(others) - {scratch.name}:
        signs.append("another cell's files")
    return sorted(set(signs))


# ------------------------------------------------------------------------------------------------
# Self-check and runs


def selfcheck(tasks: list[str], hkj_version: str, cache: Path, work_root: Path, logs_root: Path,
              verbose: bool) -> tuple[bool, dict]:
    """Each task must fail as given, so that its tests decide something, and pass with its
    solution. A task that starts on another release must, as given, fail only the check of the
    release, since its prompt says its tests pass. Also returns, by task, the mistakes the project
    as given already shows, so that an agent is not charged with them."""
    ok_all, given_mistakes = True, {}
    release_tests = set(test_names(COMMON_CHECK))
    try:
        for task in tasks:
            for variant in ("given", "solution"):
                logs = logs_root / task / variant
                shutil.rmtree(logs, ignore_errors=True)
                logs.mkdir(parents=True)
                scratch = Path(tempfile.mkdtemp(prefix="hkj-eval-check-", dir=work_root))
                try:
                    workspace = scratch / "ws"
                    prepare(task, workspace, hkj_version)
                    if variant == "solution":
                        copy_rendered(TASKS_DIR / task / "solution", workspace, hkj_version)
                        if hkj_version.endswith("-SNAPSHOT"):
                            add_snapshot_repository(workspace)
                    env = agent_env(scratch, cache, None, None, False)
                    result = check(task, workspace, env, logs, hkj_version)
                except BaseException:
                    stop_gradle(cache)  # a stop: end the build before removing its files
                    raise
                finally:
                    # Each check's daemon has a temporary directory of its own, so none is reused.
                    kill_strays(scratch)
                    remove_tree(scratch)
                if variant == "given":
                    given_mistakes[task] = set(mistakes((logs / "check-compile.log").read_text(
                        errors="replace"), include_tests=False)) | bumped_mistakes(
                        task, hkj_version, cache, work_root, logs)
                ok = result["passes"] == (variant == "solution")
                if variant == "given" and task_spec(task, hkj_version).get("startVersion"):
                    failed = set(result["failed_tests"])
                    unrun = [p for p in result["problems"]
                             if re.search(r"no test report|unreadable|ran \d+ of|skipped|timed out",
                                          p)]
                    ok = ok and result["compiles"] and bool(failed) and failed <= release_tests \
                        and not unrun
                ok_all &= ok
                flags = ", ".join(f"{label} {'yes' if result[k] else 'no'}" for k, label in
                                  (("compiles", "compiles"), ("tests_pass", "tests pass"),
                                   ("rules_met", "rules met")))
                verdict = f"{'passes' if result['passes'] else 'fails'}" + \
                    (", as it should" if ok else ", which it should not")
                label = "as given" if variant == "given" else "with its solution"
                print(f"{'ok  ' if ok else 'FAIL'} {task} {label}: {verdict} ({flags})",
                      flush=True)
                if not ok or verbose:
                    for line in result["problems"][:20]:
                        print(f"       {line}")
                    print(f"       logs: {logs}")
    finally:
        stop_gradle(cache)
    return ok_all, given_mistakes


def test_names(*check_dirs: Path) -> list[str]:
    """The name of each test method in the hidden tests."""
    return [name for check_dir in check_dirs for path in sorted(check_dir.rglob("*Test.java"))
            for name in re.findall(r"@Test\b[^{;]*?\bvoid\s+(\w+)\s*\(", path.read_text())]


def bumped_mistakes(task: str, hkj_version: str, cache: Path, work_root: Path,
                    logs: Path) -> set:
    """For a task that starts on another release, the errors its project shows once only the
    release in its build file moves to the target: an agent that bumps the version and builds
    meets them before it has made any mistake of its own."""
    start = task_spec(task, hkj_version).get("startVersion")
    if not start:
        return set()
    scratch = Path(tempfile.mkdtemp(prefix="hkj-eval-check-", dir=work_root))
    try:
        workspace = scratch / "ws"
        prepare(task, workspace, hkj_version)
        build = workspace / "build.gradle.kts"
        build.write_text(build.read_text().replace(f'"{start}"', f'"{hkj_version}"'))
        env = agent_env(scratch, cache, None, None, False)
        run_logged(["./gradlew", "--console=plain", "compileJava"], workspace, env,
                   logs / "bumped-compile.log", 900)
    except BaseException:
        stop_gradle(cache)
        raise
    finally:
        kill_strays(scratch)
        remove_tree(scratch)
    return set(mistakes((logs / "bumped-compile.log").read_text(errors="replace"),
                        include_tests=False))


def read_records(results_file: Path) -> list[dict]:
    records = []
    if results_file.is_file():
        for line in results_file.read_text().splitlines():
            try:
                record = json.loads(line)
            except ValueError:
                continue
            if isinstance(record, dict) and "task" in record:
                records.append(record)
    return records


def cell_key(record: dict) -> tuple:
    return record["task"], record["agent"], record["setup"], record["run"]


def run_cell(key: tuple, args, out: Path, cache: Path, bundle: Path | None, models: dict,
             extra_args: dict, given_mistakes: dict, fixed: dict,
             shared: dict | None = None) -> dict | None:
    """One task, agent, set-up and run, from a fresh scratch directory to a record; None when the
    run is stopping."""
    task, agent, setup, run = key
    cell = out / task / agent / setup / f"run-{run}"
    shutil.rmtree(cell, ignore_errors=True)
    cell.mkdir(parents=True)
    scratch = Path(tempfile.mkdtemp(prefix="hkj-eval-cell-", dir=args.work_root))
    workspace = scratch / "ws"
    record = {
        "task": task, "agent": agent, "setup": setup, "run": run,
        "agent_version": agent_version(agent), "model": models.get(agent, "default"),
        "agent_args": extra_args.get(agent, []), **fixed,
        "started": datetime.datetime.now(datetime.UTC).isoformat(timespec="seconds"),
    }
    try:
        gradle_home = cell_gradle_home(scratch, cache)
        prepare(task, workspace, args.hkj_version)
        if setup == "skills":
            shutil.copytree(bundle, workspace, symlinks=True, dirs_exist_ok=True)
            git(workspace, "add", "-A")
            git(workspace, "commit", "-q", "-m", "Skills installed")
        base = git(workspace, "rev-parse", "HEAD").strip()
        # The runner's own copy of the repository, read instead of the work's .git, so that
        # nothing the agent does there, such as a filter, an exclusion, a rewritten index or a
        # lock left by a killed command, changes what is committed and judged.
        runner_git = scratch / "runner-git"
        shutil.copytree(workspace / ".git", runner_git, symlinks=True)
        if setup == "llms":
            record["llms_sha256"] = fetch_sha256(args.llms_url)
        env = agent_env(scratch, gradle_home, cache / "caches", agent, args.auth_from_home)
        prompt = prompt_for(task, setup, args.hkj_version, args.llms_url)
        (cell / "prompt.md").write_text(prompt)
        command = agent_command(agent, prompt, workspace, models.get(agent),
                                extra_args.get(agent, []))
        began = time.monotonic()
        rc, timed_out = run_logged(command, workspace, env, cell / "agent.jsonl",
                                   args.timeout * 60)
        record.update(agent_exit=rc, timed_out=timed_out,
                      minutes=round((time.monotonic() - began) / 60, 1))
        stop_gradle(gradle_home)
        kill_strays(scratch)
        check_shared(shared, f"{' '.join(map(str, key))}'s agent")
        raw = (cell / "agent.jsonl").read_text(errors="replace")
        seen = transcript(agent, raw, scratch / "home")
        record["models_reported"] = seen["models"]
        record["finished"] = seen["finished"]
        record["cost_usd"] = claude_cost(raw) if agent == "claude" else None
        git(workspace, "add", "-A", git_dir=runner_git)
        patch = git(workspace, "diff", "--cached", "--no-ext-diff", "--no-textconv", base,
                    git_dir=runner_git)
        (cell / "changes.patch").write_text(patch)
        archive(workspace, cell / "ws.tar.gz")
        error = agent_error(seen, rc, timed_out)
        if error:
            record["error"] = error
            return record
        # The check reads a clean copy of the agent's committed work, with a Gradle home of its
        # own, so nothing the agent left in its Gradle home or in ignored files sways the verdict.
        git(workspace, "commit", "-q", "--allow-empty", "-m", "The agent's work",
            git_dir=runner_git)
        judge = scratch / "judge"
        judge.mkdir()
        git(judge, "clone", "-q", "--no-hardlinks", str(runner_git), "ws")
        judge_home = cell_gradle_home(judge, cache)
        check_env = agent_env(judge, judge_home, cache / "caches", None, False)
        result = check(task, judge / "ws", check_env, cell, args.hkj_version)
        stop_gradle(judge_home)
        kill_strays(judge)
        check_shared(shared, f"{' '.join(map(str, key))}'s check")
        result.pop("failed_tests")
        killed = result.pop("killed")
        if killed:
            record["error"] = f"the check's Gradle build was killed from outside ({killed})"
            return record
        left = mistakes((cell / "check-compile.log").read_text(errors="replace") + "\n"
                        + "\n".join(result["problems"]), include_tests=False)
        left.update(result.pop("test_mistakes"))
        seen_mistakes = mistakes(seen["shell"], include_tests=True)
        for already in given_mistakes.get(task, set()):
            seen_mistakes.pop(already, None)
        record.update(result)
        record.update(
            mistakes_seen=counted(seen_mistakes),
            mistakes_left=counted(left),
            docs_fetched="higher-kinded-j.github.io" in seen["inputs"],
            llms_read=bool(re.search(r"llms(?:-full)?\.txt", seen["inputs"])),
            skills_read=sorted(set(SKILL_READ.findall(seen["inputs"]))),
            skills_changed=bool(re.search(r"^diff --git a/\S*skills/hkj-", patch, re.M)),
            extra_context=[c for c in seen["context"]
                           if setup != "skills" or not c.startswith("skill ")],
            looked_outside=looked_outside(seen["inputs"], seen["everything"], scratch, out, env),
        )
    except (Stopped, RunSpoiled):
        if STOPPING.is_set():
            return None
        raise
    except Exception:  # a cell that breaks is recorded as an error, and the run goes on
        if STOPPING.is_set():
            return None
        record["error"] = "the runner failed: " + traceback.format_exc().strip().splitlines()[-1]
        (cell / "runner-error.txt").write_text(traceback.format_exc())
    finally:
        kill_strays(scratch)
        remove_tree(scratch)
    return None if STOPPING.is_set() else record


def fetch_sha256(url: str) -> str:
    try:
        with urllib.request.urlopen(url, timeout=30) as response:
            return hashlib.sha256(response.read()).hexdigest()
    except OSError as e:
        return f"unreachable: {e}"


def claude_cost(raw: str) -> float | None:
    for e in reversed(json_events(raw)):
        if e.get("type") == "result":
            return e.get("total_cost_usd")
    return None


# The signals that stop a run: a hang-up too, so that a run whose terminal closes ends its agents
# rather than leaving them working with every permission.
STOP_SIGNALS = tuple(getattr(signal, name) for name in ("SIGINT", "SIGTERM", "SIGHUP")
                     if hasattr(signal, name))


def interrupt(signum, frame) -> None:
    # A second signal would cut short the clean-up of the first, so later ones are ignored.
    for stop_signal in STOP_SIGNALS:
        signal.signal(stop_signal, signal.SIG_IGN)
    raise KeyboardInterrupt


def parse_pairs(pairs: list[str], flag: str) -> dict:
    found = {}
    for pair in pairs:
        agent, sep, value = pair.partition("=")
        if not sep or agent not in AGENTS or not value:
            sys.exit(f"{flag} takes AGENT=VALUE, with AGENT one of {', '.join(AGENTS)}: {pair}")
        found[agent] = value
    return found


def java_version(java: str = "java") -> str:
    try:
        out = subprocess.run([java, "-version"], capture_output=True, text=True)
    except OSError:
        return "not found"
    return (out.stderr.splitlines() or ["?"])[0]


def build_java() -> str:
    """The JDK that ./gradlew runs: the one in JAVA_HOME when that is set."""
    java_home = os.environ.get("JAVA_HOME")
    return java_version(str(Path(java_home) / "bin" / "java") if java_home else "java")


def say(text: str) -> None:
    """Prints, even once the terminal has gone, as after a hang-up."""
    try:
        print(text, flush=True)
    except OSError:
        pass


def cmd_run(args) -> int:
    # A run started in the background begins with SIGINT ignored, so each is set here; but a
    # run started with nohup keeps its choice to outlive the terminal.
    for stop_signal in STOP_SIGNALS:
        if stop_signal == getattr(signal, "SIGHUP", None) and \
                signal.getsignal(stop_signal) == signal.SIG_IGN:
            continue
        signal.signal(stop_signal, interrupt)
    try:
        return run_matrix(args)
    except KeyboardInterrupt:
        stop_everything()
        say("\nStopped. Run the same command again to resume.")
        return 130
    except RunSpoiled as e:
        stop_everything()
        say(f"\nStopped: {e}")
        return 1


def run_block(cells: list[tuple], jobs: int, work) -> None:
    """Runs cells on up to `jobs` threads, never two cells of one task at once, and spreads the
    cells running together across the agents."""
    pending, busy, failures = list(cells), set(), []
    per_agent = Counter()
    ready = threading.Condition()

    def worker() -> None:
        while True:
            with ready:
                while True:
                    if STOPPING.is_set() or not pending:
                        return
                    free = [c for c in pending if c[0] not in busy]
                    if free:
                        # The agent with the fewest cells running, so no one account takes them all.
                        key = min(free, key=lambda c: per_agent[c[1]])
                        pending.remove(key)
                        busy.add(key[0])
                        per_agent[key[1]] += 1
                        break
                    ready.wait()
            try:
                work(key)
            except BaseException as e:  # handed to the caller, which stops the run
                failures.append(e)
                stop_everything()
            finally:
                with ready:
                    busy.discard(key[0])
                    per_agent[key[1]] -= 1
                    ready.notify_all()

    threads = [threading.Thread(target=worker, daemon=True)
               for _ in range(max(1, min(jobs, len(cells))))]
    for thread in threads:
        thread.start()
    try:
        for thread in threads:
            while thread.is_alive():
                thread.join(0.5)  # in slices, so that a stop signal reaches this thread
    except KeyboardInterrupt:
        stop_everything()
        say("\nStopping: ending the agents and removing their scratch directories, which can take"
            " a minute.")
        with ready:
            ready.notify_all()
        for thread in threads:
            thread.join(60)
        raise
    if failures:
        raise failures[0]


def repo_commit() -> str:
    try:
        return subprocess.run(["git", "rev-parse", "--short=12", "HEAD"], cwd=REPO_DIR,
                              capture_output=True, text=True, check=True).stdout.strip()
    except (OSError, subprocess.CalledProcessError):
        return "unknown"


def run_matrix(args) -> int:
    out = Path(args.out).expanduser().resolve()
    if out == REPO_DIR or REPO_DIR in out.parents or main_checkout() in [out, *out.parents]:
        sys.exit("--out must be outside the repository")
    args.work_root, cache = scratch_dirs(args, out)
    args.skills_version = args.skills_version or args.hkj_version
    args.llms_url = args.llms_url or default_llms_url(args.hkj_version)
    copies = [c.strip().strip("/") for c in args.skills_copies.split(",") if c.strip()] \
        if args.skills_copies else []
    agents, setups = args.agents.split(","), args.setups.split(",")
    models = parse_pairs(args.model, "--model")
    extra_args = {a: shlex.split(v)
                  for a, v in parse_pairs(args.agent_args, "--agent-args").items()}
    for name in agents:
        if name not in AGENTS:
            sys.exit(f"unknown agent {name}; agents are {', '.join(AGENTS)}")
        if not shutil.which(name):
            sys.exit(f"{name} is not on the PATH")
    for name in setups:
        if name not in SETUPS:
            sys.exit(f"unknown set-up {name}; set-ups are {', '.join(SETUPS)}")
    fixed = {"hkj_version": args.hkj_version, "skills_version": args.skills_version,
             "skills_copies": copies, "llms_url": args.llms_url, "timeout": args.timeout,
             "tasks_revision": tasks_revision(), "runner_revision": runner_revision(),
             "repo_commit": repo_commit(), "gradle": GRADLE_VERSION, "java": build_java()}
    lock_dir(out, "give this run a new --out")
    lock_dir(cache, "give this run another --cache")
    results_file = out / "results.jsonl"
    records = read_records(results_file)
    for r in records:
        wanted = dict(fixed, model=models.get(r["agent"], "default"),
                      agent_args=extra_args.get(r["agent"], []))
        for setting, value in wanted.items():
            if setting in ("java", "repo_commit") or r.get(setting, value) == value:
                continue
            advice = "check out the revision the run began on" \
                if setting in ("tasks_revision", "runner_revision", "gradle") \
                else "repeat the first run's settings"
            sys.exit(f"{results_file} holds results with {setting} {r.get(setting)!r}, and this"
                     f" run has {value!r}. To resume, {advice}; for a new run, give it a new"
                     " --out.")
    errors_by_cell = Counter(cell_key(r) for r in records if "error" in r)
    done = {cell_key(r) for r in records if "error" not in r}
    given_up = {k for k, n in errors_by_cell.items() if n >= args.max_errors and k not in done}
    tasks = task_ids(args.tasks)
    cells = [(t, a, s, r) for r in range(1, args.runs + 1) for s in setups for t in tasks
             for a in agents if (t, a, s, r) not in done | given_up]
    print(f"{len(cells)} cells to run; {len(done)} done and {len(given_up)} given up after"
          f" {args.max_errors} errors, in {results_file}", flush=True)
    if not cells:
        return 0
    print("Warming the Gradle cache with a self-check of each task, outside any agent's clock",
          flush=True)
    ok, given_mistakes = selfcheck(tasks, args.hkj_version, cache, args.work_root,
                                   out / "warm-up", False)
    if not ok:
        sys.exit("a task does not pass the self-check at this release; see the logs in"
                 f" {out / 'warm-up'}")
    bundle = None
    if "skills" in setups:
        bundle = skills_bundle(args.skills_version, args.hkj_version, copies, cache,
                               args.work_root, out)
        fixed["skills_sha256"] = tree_sha256(bundle)
        given_before = {r["skills_sha256"] for r in records
                        if r["setup"] == "skills" and r.get("skills_sha256")}
        if given_before - {fixed["skills_sha256"]}:
            sys.exit(f"{results_file} holds results given other skills than those now in"
                     f" {bundle}; for a new run, give it a new --out")
    shared = {"cache": cache, "cache_files": cache_state(cache), "work_root": args.work_root,
              "bundle": bundle, "bundle_sha256": fixed.get("skills_sha256")}
    lock, finished = threading.Lock(), [0]

    def one(key: tuple) -> None:
        if STOPPING.is_set():
            return
        record = run_cell(key, args, out, cache, bundle, models, extra_args, given_mistakes,
                          fixed, shared)
        with lock:
            if record is None or STOPPING.is_set():
                return
            append_record(results_file, record)
            finished[0] += 1
            if "error" in record:
                state, note = "error", f": {record['error']}"
            else:
                state = "pass" if record.get("passes") else "fail"
                note = f" ({record.get('minutes', '?')} min" \
                       f"{', timed out' if record.get('timed_out') else ''})"
            print(f"[{finished[0]}/{len(cells)}] {state} {' '.join(map(str, key))}{note}",
                  flush=True)

    # Cells run in blocks of one run and one set-up, so no cell runs beside a cell of another
    # set-up, and the set-ups take turns through the day. Within a block, no two cells of one task
    # run at once, so no cell meets a sibling's work or server on its own task.
    blocks = defaultdict(list)
    for key in cells:
        blocks[(key[3], key[2])].append(key)
    for block in blocks.values():
        run_block(block, args.jobs, one)
    final = read_records(results_file)
    judged = {cell_key(r) for r in final if "error" not in r}
    tries = Counter(cell_key(r) for r in final if "error" in r and cell_key(r) not in judged)
    print(f"Results: {results_file}. Report: python3 {sys.argv[0]} report {out}")
    retry = [k for k, n in tries.items() if n < args.max_errors]
    if retry:
        print(f"{len(retry)} cells ended in an error outside the task, and the report leaves them"
              " out. Run the same command again to try them again, until each has been tried"
              f" {args.max_errors} times.")
    if len(tries) > len(retry):
        print(f"{len(tries) - len(retry)} cells have reached {args.max_errors} errors, and are"
              " not tried again.")
    return 0


def append_record(results_file: Path, record: dict) -> None:
    """Adds a record as a line of its own, even after a hand edit that left the last line open."""
    with open(results_file, "ab+") as f:
        if f.seek(0, os.SEEK_END):
            f.seek(-1, os.SEEK_END)
            if f.read(1) != b"\n":
                f.write(b"\n")
        f.write((json.dumps(record) + "\n").encode())


def cmd_selfcheck(args) -> int:
    out = Path(args.out).expanduser().resolve()
    work_root, cache = scratch_dirs(args, out)
    lock_dir(cache, "give this self-check another --cache")
    ok, _ = selfcheck(task_ids(args.tasks), args.hkj_version, cache, work_root,
                      out / "selfcheck", args.verbose)
    return 0 if ok else 1


# Settings outside any home that a CLI reads, and that would reach every cell.
SYSTEM_SETTINGS = ("/etc/claude-code", "/Library/Application Support/ClaudeCode", "/etc/codex",
                   "/etc/gemini-cli", "/Library/Application Support/GeminiCli")


def cmd_doctor(args) -> int:
    problems = []

    def problem(text: str) -> None:
        problems.append(text)
        print(f"  {text}")

    java = java_version()
    print(f"java: {java}")
    if f'"{JAVA_RELEASE}' not in java:
        problem(f"HKJ {DEFAULT_HKJ_VERSION} needs JDK {JAVA_RELEASE}: its preview class files load"
                " on that release only")
    java_home = os.environ.get("JAVA_HOME")
    print(f"JAVA_HOME: {java_home or 'not set'}")
    if java_home:
        home_java = java_version(str(Path(java_home) / "bin" / "java"))
        if f'"{JAVA_RELEASE}' not in home_java:
            problem(f"./gradlew runs the JDK in JAVA_HOME, which is {home_java}; point JAVA_HOME"
                    f" at JDK {JAVA_RELEASE}")
    print(f"git: {shutil.which('git') or 'not found'}")
    if not shutil.which("git"):
        problem("every cell runs git; install it")
    for place in SYSTEM_SETTINGS:
        if Path(place).exists():
            print(f"  note: {place} exists, and a CLI reads the settings in it in every cell")
    work_root = Path(args.work_root).expanduser().resolve()
    check_agent_dir(work_root, "--work-root")
    work_root.mkdir(parents=True, exist_ok=True)
    print(f"scratch directories under: {work_root}")
    for agent in args.agents.split(","):
        version, login = agent_version(agent), auth_source(agent, args.auth_from_home)
        print(f"{agent}: {version}; login: {login or 'none found'}")
        if version == "not installed":
            problem(f"{agent} is not on the PATH; the README's Running it says how to install it")
        if not login:
            problem(unused_login(agent) or f"set {' or '.join(AUTH_VARS[agent])}")
        if not args.ping or version == "not installed":
            continue
        log = Path(args.out).expanduser().resolve() / "doctor" / f"{agent}.log"
        log.parent.mkdir(parents=True, exist_ok=True)
        scratch = Path(tempfile.mkdtemp(prefix="hkj-eval-doctor-", dir=work_root))
        try:
            workspace = scratch / "ws"
            workspace.mkdir()
            env = agent_env(scratch, scratch / "gradle-home", None, agent, args.auth_from_home)
            cmd = agent_command(agent, "Reply with the single word: ready", workspace, None, [])
            rc, timed_out = run_logged(cmd, workspace, env, log, 300)
            seen = transcript(agent, log.read_text(errors="replace"), scratch / "home")
        finally:
            kill_strays(scratch)
            remove_tree(scratch)
        # An answer the runner can read: the CLI finished, in a format the runner knows, and named
        # its model. A failed call can still echo the prompt, so the word itself proves nothing.
        answered = seen["finished"] and bool(seen["models"])
        print(f"  ping: exit {rc}{', timed out' if timed_out else ''},"
              f" {'answered, model ' + ', '.join(seen['models']) if answered else 'no answer'}")
        if not answered:
            problem(f"{agent} gave no answer the runner can read; see {log}")
    return 1 if problems else 0


# ------------------------------------------------------------------------------------------------
# Report


def wilson(passed: int, total: int) -> tuple[float, float]:
    """The 95% Wilson interval of a pass rate, treating runs as independent."""
    if not total:
        return 0.0, 0.0
    z, p = 1.96, passed / total
    centre = (p + z * z / (2 * total)) / (1 + z * z / total)
    half = z * math.sqrt(p * (1 - p) / total + z * z / (4 * total * total)) / (1 + z * z / total)
    return max(0.0, centre - half), min(1.0, centre + half)


def rate(rows: list[dict]) -> str:
    if not rows:
        return "-"
    passed = sum(1 for r in rows if r.get("passes"))
    low, high = wilson(passed, len(rows))
    return f"{passed}/{len(rows)} ({round(low * 100)} to {round(high * 100)}%)"


def task_rates(rows: list[dict]) -> dict:
    by_task = defaultdict(list)
    for r in rows:
        by_task[r["task"]].append(1.0 if r.get("passes") else 0.0)
    return {t: sum(v) / len(v) for t, v in by_task.items()}


# Two-sided 95% quantiles of Student's t, by degrees of freedom.
T95 = {1: 12.71, 2: 4.30, 3: 3.18, 4: 2.78, 5: 2.57, 6: 2.45, 7: 2.36, 8: 2.31, 9: 2.26,
       10: 2.23, 12: 2.18, 15: 2.13, 20: 2.09, 30: 2.04}


def t95(df: int) -> float:
    return T95.get(df) or T95[max(k for k in T95 if k <= df)] if df >= 1 else float("inf")


def difference(before: list[dict], after: list[dict]) -> str:
    """The change in pass rate from one group of runs to another, paired by task, with a 95%
    interval from the spread of the per-task changes, since runs of one task are not
    independent."""
    a, b = task_rates(before), task_rates(after)
    tasks = sorted(set(a) & set(b))
    if not tasks:
        return "-"
    changes = [b[t] - a[t] for t in tasks]
    mean = sum(changes) / len(changes)
    if len(changes) < 2:
        return f"{mean * 100:+.1f} (one task, no interval)"
    sd = math.sqrt(sum((c - mean) ** 2 for c in changes) / (len(changes) - 1))
    if sd < 1e-9:
        return f"{mean * 100:+.1f} (every task alike)"
    half = t95(len(changes) - 1) * sd / math.sqrt(len(changes))
    return f"{mean * 100:+.1f} ({(mean - half) * 100:+.1f} to {(mean + half) * 100:+.1f})"


def shared_tasks(before: list[dict], after: list[dict]) -> tuple[list[dict], list[dict]]:
    """The runs of the tasks both groups hold, which is what `difference` compares."""
    tasks = {r["task"] for r in before} & {r["task"] for r in after}
    return [r for r in before if r["task"] in tasks], [r for r in after if r["task"] in tasks]


def pick(rows, agent=None, setup=None, task=None) -> list[dict]:
    return [r for r in rows if (agent is None or r["agent"] == agent)
            and (setup is None or r["setup"] == setup) and (task is None or r["task"] == task)]


def passes(rows) -> str:
    return f"{sum(1 for r in rows if r.get('passes'))}/{len(rows)}" if rows else "-"


def table(header, rows) -> list[str]:
    return ["| " + " | ".join(map(str, header)) + " |", "|" + "---|" * len(header),
            *("| " + " | ".join(map(str, row)) + " |" for row in rows)]


def cmd_report(args) -> int:
    path = Path(args.dir).expanduser() / "results.jsonl"
    if not path.is_file():
        sys.exit(f"no results in {path}")
    everything = read_records(path)
    results = [r for r in everything if "error" not in r]
    judged = {cell_key(r) for r in results}
    errors = [r for r in everything if "error" in r and cell_key(r) not in judged]
    name = Path(args.dir).expanduser().resolve().name
    agents = [a for a in AGENTS if any(r["agent"] == a for r in everything)]
    setups = [s for s in SETUPS if any(r["setup"] == s for r in everything)]
    columns = [(a, s) for a in agents for s in setups]
    lines = []
    if results:
        lines += [f"## Agents by set-up: {name}", "",
                  "Runs whose result passes every hidden test and meets the task's rules, out of"
                  " all runs, with the 95% interval of the pass rate as if the runs were"
                  " independent.", ""]
        lines += table(["Agent", *setups],
                       [[a, *(rate(pick(results, a, s)) for s in setups)] for a in agents])
        flagged = [r for r in results if r.get("looked_outside")]
        if flagged:
            clean = [r for r in results if not r.get("looked_outside")]
            lines += ["", f"Without the {len(flagged)} runs that looked outside their workspace:",
                      ""]
            lines += table(["Agent", *setups],
                           [[a, *(rate(pick(clean, a, s)) for s in setups)] for a in agents])
        if len(setups) > 1 and "none" in setups:
            others = [s for s in setups if s != "none"]
            lines += ["", "## Set-up against none", "",
                      "The change in pass rate from `none`, in points, averaged over tasks, with a"
                      " 95% interval from the spread of the per-task changes. An interval that"
                      " includes 0 is inconclusive, not evidence of no change.", ""]
            lines += table(["Agent", *others],
                           [[a, *(difference(pick(results, a, "none"), pick(results, a, s))
                                  for s in others)] for a in agents])
        if args.against:
            lines += against(args, results, agents, setups)
        lines += ["", "## Tasks", "",
                  "Passes out of runs, and how many compiled with the hidden tests in place.", ""]

        def task_cell(rows):
            compiled = sum(1 for r in rows if r.get("compiles"))
            return f"{passes(rows)} ({compiled} compile)" if rows else "-"

        lines += table(["Task", "Agent", *setups],
                       [[t, a, *(task_cell(pick(results, a, s, t)) for s in setups)]
                        for t in sorted({r["task"] for r in results}) for a in agents])
        rules = Counter(f"{r['task']}: {p}" for r in results for p in r.get("rule_problems", []))
        if rules:
            lines += ["", "Rules not met, counted whether or not the tests passed:", ""]
            lines += [f"- {problem} ({n} runs)" for problem, n in rules.most_common(args.top)]
        for key, title, note in (
                ("mistakes_left", "Mistakes left in the result",
                 "Runs showing each kind of mistake, in the hidden tests' build or in a hidden test"
                 " that fails the way the mistake makes it."),
                ("mistakes_seen", "Mistakes made on the way",
                 "Runs showing each kind of mistake in the output of the agent's own commands,"
                 " even when it fixed them later. Compare it within one agent: each CLI shows its"
                 " commands' output differently.")):
            lines += ["", f"## {title}", "", note, ""]
            lines += mistake_lines(results, key, agents, setups, args.top)
        lines += ["", "## Use of the set-up", ""]
        lines += table(["Agent", "Set-up", "Runs", "Fetched HKJ's docs", "Read llms.txt",
                        "Read a skill", "Changed the skills", "Had other context", "Timed out",
                        "Stopped on an error", "Looked outside its workspace"],
                       [[a, s, len(pick(results, a, s)), *use_counts(pick(results, a, s), a)]
                        for a, s in columns if pick(results, a, s)])
    elif args.against:
        before = Path(args.against).expanduser()
        if not (before / "results.jsonl").is_file():
            sys.exit(f"no results in {before / 'results.jsonl'}")
        lines += ["", f"## Against {before.resolve().name}", "",
                  f"{name} holds no judged results to compare with it."]
    if errors:
        tries = Counter(cell_key(r) for r in errors)
        lines += ["", "## Cells left out", "",
                  f"{plural(len(tries), 'cell')} ended in an error outside the task, in"
                  f" {plural(len(errors), 'try', 'tries')}. No result counts them. By agent and"
                  " set-up:", ""]
        lines += table(["Agent", *setups],
                       [[a, *(len({cell_key(r) for r in pick(errors, a, s)}) for s in setups)]
                        for a in agents])
        lines += [""] + [f"- {reason} ({n} tries)" for reason, n in
                         Counter(re.sub(r"exit -?\d+", "exit n", r["error"])
                                 for r in errors).most_common(5)]
    lines += ["", "## Versions", ""] + version_lines(everything, agents, setups)
    print("\n".join(lines))
    return 0


USE_KEYS = ("docs_fetched", "llms_read", "skills_read", "skills_changed", "extra_context")


def use_counts(rows, agent: str) -> list:
    """Counts of each use of the set-up. Only Claude Code reports the context it starts with, so
    the others show a dash there rather than a count that could pass for a check."""
    counts = [sum(1 for r in rows if r.get(k)) for k in USE_KEYS]
    if agent != "claude":
        counts[USE_KEYS.index("extra_context")] = "-"
    return [*counts,
            sum(1 for r in rows if r.get("timed_out")),
            sum(1 for r in rows if r.get("finished") is False and not r.get("timed_out")),
            sum(1 for r in rows if r.get("looked_outside"))]


def mistake_lines(results, key, agents, setups, top) -> list[str]:
    by_kind, details = defaultdict(Counter), Counter()
    for r in results:
        for kind in {m["kind"] for m in r.get(key, [])}:
            by_kind[kind][(r["agent"], r["setup"])] += 1
        for detail in {(m["kind"], m["detail"]) for m in r.get(key, [])}:
            details[detail] += 1
    if not by_kind:
        return ["None."]
    lines = table(["Mistake", "Agent", *setups],
                  [[kind, a, *(f"{by_kind[kind][(a, s)]} of {len(pick(results, a, s))}"
                               for s in setups)]
                   for kind in sorted(by_kind) for a in agents])
    lines += ["", "Most common:", ""]
    lines += [f"- {kind}: `{detail}` ({n} runs)" for (kind, detail), n in details.most_common(top)]
    return lines


def plural(n: int, one: str, many: str | None = None) -> str:
    return f"{n} {one if n == 1 else many or one + 's'}"


def recorded(rows, key) -> str:
    values = sorted({str(r[key]) if not isinstance(r[key], list) else ", ".join(r[key]) or "none"
                     for r in rows if r.get(key) is not None})
    return ", ".join(values) if values else "not recorded"


def short_hashes(rows, key) -> str:
    return ", ".join(sorted({r[key][:12] for r in rows if r.get(key)})) or "not recorded"


def version_lines(results, agents, setups) -> list[str]:
    lines = []
    for agent in agents:
        rows = [r for r in results if r["agent"] == agent]
        reported = sorted({m for r in rows for m in r.get("models_reported", [])})
        extra = sorted({" ".join(r.get("agent_args", [])) for r in rows} - {""})
        lines.append(f"- {agent}: {recorded(rows, 'agent_version')}; model asked for"
                     f" {recorded(rows, 'model')}, reported {', '.join(reported) or 'none'}"
                     + (f"; arguments {', '.join(extra)}" if extra else ""))
    lines.append(f"- Higher-Kinded-J: {recorded(results, 'hkj_version')}")
    if "skills" in setups:
        skills = [r for r in results if r["setup"] == "skills"]
        copies = recorded(skills, "skills_copies")
        lines.append(f"- skills from plugin {recorded(skills, 'skills_version')}"
                     + (f", also in {copies}" if copies not in ("none", "not recorded") else "")
                     + f", SHA-256 {short_hashes(skills, 'skills_sha256')}")
    if "llms" in setups:
        llms = [r for r in results if r["setup"] == "llms"]
        lines.append(f"- llms.txt: {recorded(llms, 'llms_url')}, SHA-256"
                     f" {short_hashes(llms, 'llms_sha256')}")
    for label, key in (("tasks revision", "tasks_revision"),
                       ("runner revision", "runner_revision"), ("repository commit", "repo_commit"),
                       ("time limit in minutes", "timeout"), ("Gradle", "gradle"),
                       ("Java", "java")):
        lines.append(f"- {label}: {recorded(results, key)}")
    started = sorted(r["started"] for r in results if r.get("started"))
    if started:
        lines.append(f"- Runs from {started[0]} to {started[-1]}")
    costs = [r["cost_usd"] for r in results if r.get("cost_usd") is not None]
    if costs:
        lines.append(f"- Claude Code's reported cost, cells left out included:"
                     f" {sum(costs):.2f} USD")
    return lines


def against(args, results, agents, setups) -> list[str]:
    """The report's comparison with an earlier run: pass rates, mistakes and the use of the
    set-up before and after, for each agent and set-up, and what else differs between the runs."""
    before_path = Path(args.against).expanduser() / "results.jsonl"
    if not before_path.is_file():
        sys.exit(f"no results in {before_path}")
    before = [r for r in read_records(before_path) if "error" not in r]
    old = Path(args.against).expanduser().resolve().name
    new = Path(args.dir).expanduser().resolve().name
    columns = [(a, s) for a in agents for s in setups]
    if not before:
        return ["", f"## Against {old}", "", f"{old} holds no judged results to compare with."]
    lines = ["", f"## Against {old}", "",
             f"The change in pass rate from {old} to {new}, in points, averaged over the tasks both"
             " runs hold, with a 95% interval from the spread of the per-task changes, then the"
             " passes in each on those tasks. An interval that includes 0 is inconclusive, not"
             " evidence of no change. Read the set-up the change was made to; `none` is the"
             " control, so a shift there is drift.", ""]

    def compared(a, s):
        old_rows, new_rows = shared_tasks(pick(before, a, s), pick(results, a, s))
        return f"{difference(old_rows, new_rows)}; {passes(old_rows)} to {passes(new_rows)}"

    lines += table(["Agent", *setups], [[a, *(compared(a, s) for s in setups)] for a in agents])
    kinds = sorted({m["kind"] for r in before + results for m in r.get("mistakes_left", [])})
    lines += ["", f"Runs showing each kind of mistake left in the result, in {old} then {new}:",
              ""]

    def share(rows, test) -> str:
        return f"{sum(1 for r in rows if test(r))} of {len(rows)}" if rows else "-"

    def showing(kind):
        return lambda r: any(m["kind"] == kind for m in r.get("mistakes_left", []))

    lines += table(["Mistake", "Agent", *setups], [[kind, a, *(
        f"{share(pick(before, a, s), showing(kind))} to {share(pick(results, a, s), showing(kind))}"
        for s in setups)] for kind in kinds for a in agents]) if kinds else ["None."]
    lines += ["", f"Use of the set-up, in {old} then {new}:", ""]
    lines += table(["Agent", "Set-up", "Read llms.txt", "Read a skill", "Fetched HKJ's docs"], [[
        a, s, *(f"{share(pick(before, a, s), lambda r, k=k: r.get(k))} to"
                f" {share(pick(results, a, s), lambda r, k=k: r.get(k))}"
                for k in ("llms_read", "skills_read", "docs_fetched"))] for a, s in columns])
    lines += ["", f"Passes by task, in {old} then {new}:", ""]
    lines += table(["Task", "Agent", *setups], [[t, a, *(
        f"{passes(pick(before, a, s, t))} to {passes(pick(results, a, s, t))}"
        for s in setups)] for t in sorted({r["task"] for r in before + results}) for a in agents])
    differs = []
    for label, key in (("tasks revision", "tasks_revision"),
                       ("runner revision", "runner_revision"), ("HKJ release", "hkj_version"),
                       ("skills release", "skills_version"), ("skills folders", "skills_copies"),
                       ("skills SHA-256", "skills_sha256"), ("llms.txt", "llms_url"),
                       ("llms.txt SHA-256", "llms_sha256"), ("model asked for", "model"),
                       ("models reported", "models_reported"), ("agent versions", "agent_version"),
                       ("agent arguments", "agent_args"), ("time limit", "timeout"),
                       ("Gradle", "gradle"), ("Java", "java")):
        old_value, new_value = recorded(before, key), recorded(results, key)
        if old_value != new_value:
            if key.endswith("sha256"):
                old_value, new_value = short_hashes(before, key), short_hashes(results, key)
            differs.append(f"- {label}: {old_value} then {new_value}")
    cells_old = {(r["task"], r["agent"], r["setup"]) for r in before}
    cells_new = {(r["task"], r["agent"], r["setup"]) for r in results}
    if cells_old != cells_new:
        differs.append(f"- cells: {len(cells_old - cells_new)} only in {old},"
                       f" {len(cells_new - cells_old)} only in {new}")
    if differs:
        lines += ["", "The two runs also differ in:", ""] + differs
    return lines


# ------------------------------------------------------------------------------------------------


class DefaultsShown(argparse.ArgumentDefaultsHelpFormatter):
    """Shows a default only where there is one worth reading."""

    def _get_help_string(self, action):
        if action.default in (None, False, []) or not action.help:
            return action.help
        return super()._get_help_string(action)


def main() -> int:
    if sys.version_info < (3, 11):
        sys.exit("run.py needs Python 3.11 or later")
    parser = argparse.ArgumentParser(description=__doc__,
                                     formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="command", required=True)
    defaults = DefaultsShown
    cache_dir = os.path.join(os.environ.get("XDG_CACHE_HOME", "~/.cache"), "hkj-agent-eval")
    work_root_help = "where each scratch directory goes, outside the repository and your home"
    tasks_help = "all, or task ids or numbers, comma-separated"
    cache_help = "the shared Gradle cache; by default hkj-eval-gradle-cache under --work-root"

    doctor = sub.add_parser("doctor", help="versions, logins, and whether each agent answers",
                            formatter_class=defaults)
    doctor.add_argument("--agents", default=",".join(AGENTS), help="agents, comma-separated")
    doctor.add_argument("--ping", action="store_true", help="send each agent a one-line prompt")
    doctor.add_argument("--auth-from-home", action="store_true",
                        help="use each agent's login from your home directory")
    doctor.add_argument("--out", default=cache_dir, help="where the ping logs go")
    doctor.add_argument("--work-root", default=tempfile.gettempdir(), help=work_root_help)
    doctor.set_defaults(func=cmd_doctor)

    selfcheck_p = sub.add_parser("selfcheck", help="each task fails as given, passes when solved",
                                 formatter_class=defaults)
    selfcheck_p.add_argument("--tasks", default="all", help=tasks_help)
    selfcheck_p.add_argument("--hkj-version", default=DEFAULT_HKJ_VERSION,
                             help="the release each task targets")
    selfcheck_p.add_argument("--verbose", action="store_true",
                             help="print each check's problems and logs, not only a failure's")
    selfcheck_p.add_argument("--out", default=cache_dir, help="where the logs go")
    selfcheck_p.add_argument("--work-root", default=tempfile.gettempdir(), help=work_root_help)
    selfcheck_p.add_argument("--cache", help=cache_help)
    selfcheck_p.set_defaults(func=cmd_selfcheck)

    run = sub.add_parser("run", help="run the matrix of tasks, agents, set-ups and runs",
                         formatter_class=defaults)
    run.add_argument("--out", required=True,
                     help="results directory, outside the repository; the same one resumes a run")
    run.add_argument("--work-root", default=tempfile.gettempdir(), help=work_root_help)
    run.add_argument("--cache", help=cache_help)
    run.add_argument("--agents", default=",".join(AGENTS), help="agents, comma-separated")
    run.add_argument("--setups", default=",".join(SETUPS), help="set-ups, comma-separated")
    run.add_argument("--tasks", default="all", help=tasks_help)
    run.add_argument("--runs", type=int, default=3, help="runs of each task, agent and set-up")
    run.add_argument("--jobs", type=int, default=1, help="cells run at once")
    run.add_argument("--timeout", type=int, default=30, help="minutes an agent may take")
    run.add_argument("--max-errors", type=int, default=3,
                     help="errors outside the task after which a cell is not tried again")
    run.add_argument("--hkj-version", default=DEFAULT_HKJ_VERSION,
                     help="the release each task targets")
    run.add_argument("--skills-version", help="the plugin release whose skills the skills set-up"
                     " installs, when not --hkj-version")
    run.add_argument("--skills-copies", metavar="FOLDERS",
                     help="more folders, comma-separated, that get a copy of the skills in the"
                     " skills set-up, such as .agents/skills,.gemini/skills")
    run.add_argument("--llms-url", help="the llms.txt the llms set-up names; by default the target"
                     " release's own, or /latest/llms.txt for a snapshot")
    run.add_argument("--model", action="append", default=[], metavar="AGENT=MODEL",
                     help="the model an agent runs on; repeat for each agent")
    run.add_argument("--agent-args", action="append", default=[], metavar="AGENT=ARGS",
                     help="more arguments for an agent's command line, such as a reasoning"
                     " effort; repeat for each agent")
    run.add_argument("--auth-from-home", action="store_true",
                     help="copy each agent's login from your home into the cell's home")
    run.set_defaults(func=cmd_run)

    report = sub.add_parser("report", help="results as Markdown tables", formatter_class=defaults)
    report.add_argument("dir", help="a run's --out")
    report.add_argument("--against", help="an earlier run's --out, to compare with")
    report.add_argument("--top", type=int, default=15, help="most common mistakes to list")
    report.set_defaults(func=cmd_report)

    args = parser.parse_args()
    return args.func(args)


if __name__ == "__main__":
    sys.exit(main())
