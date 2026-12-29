"""Tell the search engines that take IndexNow which pages of the site changed.

IndexNow is the protocol Bing, Yandex, Seznam, Naver and others share: one
request to ``api.indexnow.org`` names the URLs that were added, updated or
deleted, and every engine taking part hears of them. Google does not take it.

Run from the repository root, on a checkout of higher-kinded-j.github.io::

    python .github/scripts/indexnow_ping.py --repo-dir SITE_DIR (--before SHA | --all) [--dry-run]

* ``--before SHA`` names the ``/latest/`` pages that changed between SHA and
  the checkout's HEAD, as ``deploy-mdbook-versioned.yml`` does after it
  pushes. A page counts as changed when more than its change-tracking
  manifest differs. That manifest lists every page changed since the last
  release and is copied into every page, so an edit that adds a page to the
  list rewrites them all. The first deploy after a release still names nearly
  every page: each page's structured data then names the new release.
* ``--all`` names every old page at the root that ``redirect_old_root.py``
  redirects, and every page in ``latest/sitemap.xml``, as
  ``cleanup-old-docs.yml`` does: a change made outside a ``/latest/`` deploy
  reaches no engine otherwise. IndexNow asks for changed pages only, so it is
  for after a change of that kind, or a ping that failed.

A ``/latest/`` page is named only if ``latest/sitemap.xml`` lists it before the
change or after it, so a page that moves is named at its new URL and at its
old one, where its redirect now stands. ``--dry-run`` prints the URLs, and
neither waits nor sends.

The request proves it speaks for the site with a key the site serves from
its root, as ``/{key}.txt``. The key is ``indexnow-key.txt`` beside this
script; every deploy writes it to the root, and ``redirect_old_root.py``,
which reads it for both scripts, keeps that file. The key is no secret: this
repository is public. All anyone else can do with it is ask the engines to
crawl this site's pages.

Before it sends, the script waits until the site serves the key and the
first page named that still exists, for about ten minutes at most, then sends
anyway. GitHub Pages' cache ignores a query string, so the script cannot read
past it: it polls until the cache gives way. In GitHub Actions a warning, and
whatever stops the run once the key is read, is also written as an
annotation, so it shows in the run summary.

Configured via environment variables:

* ``HKJ_CANONICAL_BASE``: canonical base URL, as for ``postprocess_seo.py``
  (default ``https://higher-kinded-j.github.io/latest/``); the key is served
  from the root of its host
* ``HKJ_INDEXNOW_ENDPOINT``: where to send the list
  (default ``https://api.indexnow.org/indexnow``)
"""

import argparse
import http.client
import json
import os
import re
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET

import generate_sitemap
import redirect_old_root

# The change-tracking manifest hkj_changes_preprocessor.py copies into every page.
MANIFEST_RE = re.compile(rb'<div id="hkj-ct-manifest"[^>]*></div>')

SITEMAP_NS = "{http://www.sitemaps.org/schemas/sitemap/0.9}"

# The most URLs one request may carry.
BATCH = 10_000

WAIT_SECONDS = 600
POLL_SECONDS = 15
USER_AGENT = "hkj-docs-deploy"


def annotate(level: str, message: str) -> None:
    """Print a warning or failure; in GitHub Actions, as an annotation too."""
    if os.environ.get("GITHUB_ACTIONS") == "true":
        escaped = message.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")
        print(f"::{level} title=IndexNow::{escaped}")
    else:
        print(f"{level.capitalize()}: {message}")


def git(site_dir: str, *args: str) -> bytes:
    """The output of a git command in ``site_dir``; stops the run if it fails."""
    result = subprocess.run(["git", "-C", site_dir, *args], capture_output=True)
    if result.returncode != 0:
        detail = result.stderr.decode("utf-8", errors="replace").strip()
        raise SystemExit(f"Error: git {' '.join(args)} failed: {detail}")
    return result.stdout


def blob(site_dir: str, rev: str, path: str) -> bytes | None:
    """A file's bytes at ``rev``, or None where it does not exist."""
    result = subprocess.run(
        ["git", "-C", site_dir, "cat-file", "blob", f"{rev}:{path}"],
        capture_output=True,
    )
    return result.stdout if result.returncode == 0 else None


def sitemap_urls(content: bytes | None) -> set[str]:
    """The URLs a sitemap lists; none for a missing one."""
    if content is None:
        return set()
    root = ET.fromstring(content)
    return {
        loc.text.strip()
        for loc in root.iter(SITEMAP_NS + "loc")
        if loc.text and loc.text.strip()
    }


def require_base(listed: set[str], base_url: str) -> None:
    """Stop the run if the sitemap's URLs are not under ``base_url``."""
    if listed and not any(url.startswith(base_url) for url in listed):
        raise SystemExit(f"Error: latest/sitemap.xml lists no URL under {base_url}")


def latest_path(url: str, base_url: str) -> str:
    """The file under ``latest/`` that serves a ``/latest/`` URL."""
    rel = url[len(base_url) :]
    return "latest/" + (rel + "index.html" if rel == "" or rel.endswith("/") else rel)


def changed_pages(site_dir: str, before: str, base_url: str) -> dict[str, str | None]:
    """The ``/latest/`` pages that changed between ``before`` and HEAD: each URL, with
    the file that serves it, or None for a page deleted."""
    listed = sitemap_urls(blob(site_dir, before, "latest/sitemap.xml")) | sitemap_urls(
        blob(site_dir, "HEAD", "latest/sitemap.xml")
    )
    require_base(listed, base_url)
    diff = git(
        site_dir, "diff", "--name-status", "--no-renames", "-z", before, "HEAD", "--", "latest/"
    ).split(b"\0")
    pages: dict[str, str | None] = {}
    for status, path in zip(diff[0::2], diff[1::2]):
        path = path.decode("utf-8")
        if not path.endswith(".html"):
            continue
        if status == b"M":
            old, new = blob(site_dir, before, path), blob(site_dir, "HEAD", path)
            if old is None or new is None:
                raise SystemExit(f"Error: git cannot read both versions of {path}")
            if MANIFEST_RE.sub(b"", old) == MANIFEST_RE.sub(b"", new):
                continue
        url = base_url + generate_sitemap.location(path[len("latest/") :])
        if url in listed:
            pages[url] = None if status == b"D" else path
    return pages


def every_page(site_dir: str, base_url: str) -> dict[str, str]:
    """Every old page at the root that redirects to ``/latest/``, and every
    ``/latest/`` page: each URL, with the file that serves it."""
    sitemap = os.path.join(site_dir, "latest", "sitemap.xml")
    if not os.path.isfile(sitemap):
        raise SystemExit(f"Error: {sitemap} does not exist")
    with open(sitemap, "rb") as fh:
        listed = sitemap_urls(fh.read())
    require_base(listed, base_url)
    root_url = site_root(base_url)
    redirects, _, _ = redirect_old_root.plan(site_dir, base_url)
    pages = {root_url + generate_sitemap.location(rel): rel for rel in sorted(redirects)}
    pages.update((url, latest_path(url, base_url)) for url in sorted(listed))
    return pages


def site_root(base_url: str) -> str:
    """The root URL of the host that serves ``base_url``."""
    parts = urllib.parse.urlsplit(base_url)
    return f"{parts.scheme}://{parts.netloc}/"


def fetch(url: str) -> bytes | None:
    """The bytes the site serves at ``url``, or None if it serves none."""
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            return response.read()
    except (OSError, ValueError, http.client.HTTPException):
        return None


def wait_until_served(checks: list[tuple[str, bytes]]) -> None:
    """Wait until the site serves each URL with the bytes given, or until it is late."""
    deadline = time.monotonic() + WAIT_SECONDS
    for url, expected in checks:
        while fetch(url) != expected:
            if time.monotonic() > deadline:
                annotate("warning", f"{url} is not live yet; sending the list anyway")
                return
            time.sleep(POLL_SECONDS)
        print(f"Live: {url}")


def urls_counted(n: int) -> str:
    """``n`` URLs, in words."""
    return f"{n} URL" if n == 1 else f"{n} URLs"


def send(endpoint: str, root_url: str, key: str, urls: list[str]) -> None:
    """Send ``urls`` to IndexNow, at most ``BATCH`` to a request."""
    host = urllib.parse.urlsplit(root_url).netloc
    for start in range(0, len(urls), BATCH):
        batch = urls[start : start + BATCH]
        body = json.dumps(
            {"host": host, "key": key, "keyLocation": f"{root_url}{key}.txt", "urlList": batch}
        ).encode("utf-8")
        request = urllib.request.Request(
            endpoint,
            data=body,
            method="POST",
            headers={
                "Content-Type": "application/json; charset=utf-8",
                "User-Agent": USER_AGENT,
            },
        )
        try:
            with urllib.request.urlopen(request, timeout=60) as response:
                status = response.status
        except urllib.error.HTTPError as error:
            detail = error.read().decode("utf-8", errors="replace").strip()
            raise SystemExit(f"Error: IndexNow answered {error.code}: {detail}") from None
        except (OSError, http.client.HTTPException) as error:
            raise SystemExit(f"Error: could not reach {endpoint}: {error}") from None
        # 200 is accepted; 202 is accepted while the engine checks the key.
        if status not in (200, 202):
            raise SystemExit(f"Error: IndexNow answered {status}")
        print(f"IndexNow accepted {urls_counted(len(batch))} ({status}).")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument(
        "--repo-dir", required=True, help="a checkout of higher-kinded-j.github.io"
    )
    which = parser.add_mutually_exclusive_group(required=True)
    which.add_argument("--before", help="name the pages changed since this commit")
    which.add_argument(
        "--all", action="store_true", help="name every /latest/ page and old root redirect"
    )
    parser.add_argument(
        "--dry-run", action="store_true", help="print the URLs; send nothing"
    )
    args = parser.parse_args()

    base_url = os.environ.get(
        "HKJ_CANONICAL_BASE", "https://higher-kinded-j.github.io/latest/"
    )
    if not base_url.endswith("/"):
        base_url += "/"
    endpoint = os.environ.get("HKJ_INDEXNOW_ENDPOINT", "https://api.indexnow.org/indexnow")
    key = redirect_old_root.INDEXNOW_KEY
    root_url = site_root(base_url)

    if args.all:
        pages: dict[str, str | None] = dict(every_page(args.repo_dir, base_url))
    else:
        pages = changed_pages(args.repo_dir, args.before, base_url)
    urls = list(pages)

    for url in urls:
        print(url)
    if not urls:
        print("No page to name; nothing sent.")
        return
    if args.dry_run:
        print(f"{urls_counted(len(urls))} would go to {endpoint}.")
        return

    checks = [(f"{root_url}{key}.txt", key.encode("utf-8"))]
    served = next(((url, path) for url, path in pages.items() if path), None)
    if served is not None:
        url, path = served
        with open(os.path.join(args.repo_dir, path), "rb") as fh:
            checks.append((url, fh.read()))
    wait_until_served(checks)
    send(endpoint, root_url, key, urls)


if __name__ == "__main__":
    # The log shows each line as it is printed, through the wait too.
    sys.stdout.reconfigure(line_buffering=True)
    try:
        main()
    except SystemExit as stop:
        if isinstance(stop.code, str):
            annotate("error", stop.code.removeprefix("Error: "))
            raise SystemExit(1) from None
        raise
    except Exception as error:
        annotate("error", f"{type(error).__name__}: {error}")
        raise
