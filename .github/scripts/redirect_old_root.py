"""Turn the copy of the book left at the site root into redirects to ``/latest/``.

The deprecated ``deploy-mdbook.yml``, since removed, wrote the book to the root
of higher-kinded-j.github.io. None of the pages of such a copy names a
``/latest/`` page as canonical, so search engines index them beside
``/latest/`` and quote what they said when it was written. This script
replaces each of those pages that has a page at the same path under
``/latest/`` with a redirect to it, and deletes the rest of that build. It
keeps the root files in ``KEPT``, ``latest/`` and the version directories,
such as ``v0.6.0/``.

Each redirect is the book's own redirect page, ``hkj-book/theme/redirect.hbs``,
pointed at the page's canonical URL: an immediate meta refresh, which Google
treats as a permanent redirect, a canonical link, and a line of script
that carries a ``#fragment`` across. Where the ``/latest/`` page is itself one
of the book's redirects (``[output.html.redirect]`` in ``book.toml``), the
redirect points at the page that one reaches, so a reader makes one hop.
``print.html`` and ``toc.html``, which ``postprocess_seo.py`` never makes
canonical, are deleted with the rest, and the site's ``404.html`` sends their
URLs on. The book's redirects are relative, as ``book.toml`` writes them; the
script refuses any other, and a symbolic link among the files it would change,
before it changes anything.

Running it again changes nothing while ``/latest/`` and ``redirect.hbs`` stay
as they are.

Run from the repository root, on a checkout of higher-kinded-j.github.io::

    python .github/scripts/redirect_old_root.py --repo-dir SITE_DIR [--dry-run]

Configured via environment variables:

* ``HKJ_CANONICAL_BASE``: canonical base URL, as for ``postprocess_seo.py``
  (default ``https://higher-kinded-j.github.io/latest/``)
* ``HKJ_REDIRECT_TEMPLATE``: the redirect page
  (default ``hkj-book/theme/redirect.hbs``)
"""

import argparse
import os
import posixpath
import re

import postprocess_seo

# The IndexNow key: 8 to 128 letters, digits and dashes.
INDEXNOW_KEY_RE = re.compile(r"[A-Za-z0-9-]{8,128}")


def indexnow_key() -> str:
    """The site's IndexNow key, from ``indexnow-key.txt`` beside this script: the
    file's text, less any trailing newlines."""
    path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "indexnow-key.txt")
    if not os.path.isfile(path):
        raise SystemExit(f"Error: {path} does not exist")
    with open(path, encoding="utf-8", newline="") as fh:
        key = fh.read().rstrip("\n")
    if not INDEXNOW_KEY_RE.fullmatch(key):
        raise SystemExit(f"Error: {path} does not hold an IndexNow key")
    return key


# The deploy serves the key from the root as {key}.txt, so KEPT names that file;
# the deploy and indexnow_ping.py read the key from here too.
INDEXNOW_KEY = indexnow_key()


# The root files deploy-mdbook-versioned.yml writes, and those git and GitHub
# Pages keep there. A file the deploy starts writing to the root belongs here
# too, or a later run deletes it.
KEPT = frozenset(
    {
        ".git",
        ".nojekyll",
        "CNAME",
        "404.html",
        "announcement.json",
        "googleccde36dfc0d61673.html",
        "index.html",
        "llms-full.txt",
        "llms.txt",
        "preview.png",
        "robots.txt",
        "versions.json",
        INDEXNOW_KEY + ".txt",
    }
)

# A version directory, as deploy-mdbook-versioned.yml names them: v0.6.0 and so on.
VERSION_DIR_RE = re.compile(r"v\d")

# The meta refresh of the book's redirect page, redirect.hbs.
REFRESH_RE = re.compile(
    r'<meta\s+http-equiv="refresh"\s+content="0;\s*URL=([^"]+)"', re.IGNORECASE
)
ANY_REFRESH_RE = re.compile(r'http-equiv\s*=\s*"?refresh', re.IGNORECASE)
SCHEME_RE = re.compile(r"[A-Za-z][A-Za-z0-9+.-]*:")

# The redirect page puts its URL in an attribute and in a script string, so it
# takes only characters that need escaping in neither.
SAFE_URL_RE = re.compile(r"[A-Za-z0-9._~:/#-]+")

PLACEHOLDER = "{{url}}"


def is_kept(site_dir: str, name: str) -> bool:
    """Whether a root entry is one this script leaves alone."""
    if name in KEPT:
        return True
    is_dir = os.path.isdir(os.path.join(site_dir, name))
    return is_dir and (name == "latest" or VERSION_DIR_RE.match(name) is not None)


def book_redirect(path: str) -> str | None:
    """The target of one of the book's redirect pages, or None for any other page."""
    with open(path, encoding="utf-8", errors="replace") as fh:
        content = fh.read()
    match = REFRESH_RE.search(content)
    if match:
        return match.group(1)
    if ANY_REFRESH_RE.search(content):
        raise SystemExit(f"Error: {path} has a refresh this script cannot read")
    return None


def resolve(latest_dir: str, rel: str) -> tuple[str, str]:
    """Follow the book's redirects from ``rel``; return the page reached and any fragment."""
    seen = set()
    fragment = ""
    while (target := book_redirect(os.path.join(latest_dir, rel))) is not None:
        seen.add(rel)
        page, _, anchor = target.partition("#")
        if page.startswith("/") or SCHEME_RE.match(page):
            raise SystemExit(
                f"Error: latest/{rel} redirects to {target}, which is not relative"
            )
        if page.endswith("/"):
            page += "index.html"
        rel = posixpath.normpath(posixpath.join(posixpath.dirname(rel), page))
        if rel == ".." or rel.startswith("../"):
            raise SystemExit(f"Error: a book redirect leads out of latest/, to {target}")
        if anchor:
            fragment = "#" + anchor
        if rel in seen:
            raise SystemExit(f"Error: the book's redirects loop at latest/{rel}")
        if not os.path.isfile(os.path.join(latest_dir, rel)):
            raise SystemExit(
                f"Error: a book redirect leads to latest/{rel}, which does not exist"
            )
    return rel, fragment


def render(template: str, url: str) -> str:
    """The redirect page for ``url``."""
    if not SAFE_URL_RE.fullmatch(url):
        raise SystemExit(f"Error: {url} has a character the redirect page cannot carry")
    return template.replace(PLACEHOLDER, url)


def plan(site_dir: str, base_url: str) -> tuple[dict[str, str], list[str], int]:
    """Each old page to redirect, with its URL; each other file to delete; and how many
    of the redirects pass through one of the book's own."""
    latest_dir = os.path.join(site_dir, "latest")
    if not os.path.isdir(latest_dir):
        raise SystemExit(f"Error: '{site_dir}' has no latest/ directory")

    redirects: dict[str, str] = {}
    removals: list[str] = []
    through = 0
    for name in sorted(os.listdir(site_dir)):
        if is_kept(site_dir, name):
            continue
        for path in files_under(os.path.join(site_dir, name)):
            rel = os.path.relpath(path, site_dir).replace(os.path.sep, "/")
            redirectable = (
                rel.endswith(".html")
                and posixpath.basename(rel) not in postprocess_seo.EXCLUDED_FILES
                and os.path.isfile(os.path.join(latest_dir, rel))
            )
            if redirectable:
                page, fragment = resolve(latest_dir, rel)
                url = postprocess_seo.page_url(
                    base_url, latest_dir, os.path.join(latest_dir, page)
                )
                redirects[rel] = url + fragment
                through += page != rel
            else:
                removals.append(rel)
    return redirects, removals, through


def files_under(top: str) -> list[str]:
    """``top``, if it is a file, or every file below it; refuses a symbolic link."""
    if os.path.islink(top):
        raise SystemExit(f"Error: {top} is a symbolic link; resolve it by hand")
    if not os.path.isdir(top):
        return [top]
    paths = []
    for root, dirs, files in os.walk(top):
        for name in dirs + files:
            if os.path.islink(os.path.join(root, name)):
                raise SystemExit(
                    f"Error: {os.path.join(root, name)} is a symbolic link; resolve it by hand"
                )
        paths.extend(os.path.join(root, name) for name in files)
    return sorted(paths)


def remove_empty_dirs(site_dir: str) -> None:
    """Delete the directories the removals left empty, outside what is kept."""
    for name in os.listdir(site_dir):
        top = os.path.join(site_dir, name)
        if is_kept(site_dir, name) or not os.path.isdir(top):
            continue
        for root, _, _ in os.walk(top, topdown=False):
            if not os.listdir(root):
                os.rmdir(root)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument(
        "--repo-dir", required=True, help="a checkout of higher-kinded-j.github.io"
    )
    parser.add_argument(
        "--dry-run",
        action="store_true",
        help="report what would change, and change nothing",
    )
    args = parser.parse_args()

    base_url = os.environ.get(
        "HKJ_CANONICAL_BASE", "https://higher-kinded-j.github.io/latest/"
    )
    if not base_url.endswith("/"):
        base_url += "/"
    template_path = os.environ.get(
        "HKJ_REDIRECT_TEMPLATE", "hkj-book/theme/redirect.hbs"
    )
    if not os.path.isfile(template_path):
        raise SystemExit(f"Error: redirect page '{template_path}' does not exist")
    with open(template_path, encoding="utf-8") as fh:
        template = fh.read()
    if PLACEHOLDER not in template or template.replace(PLACEHOLDER, "").count("{{"):
        raise SystemExit(
            f"Error: {template_path} must hold {PLACEHOLDER} and no other placeholder"
        )

    # Everything that can fail runs before the first change.
    redirects, removals, through = plan(args.repo_dir, base_url)
    pages = {rel: render(template, url).encode("utf-8") for rel, url in redirects.items()}

    rewritten = 0
    for rel, url in redirects.items():
        path = os.path.join(args.repo_dir, rel)
        with open(path, "rb") as fh:
            current = fh.read()
        if current != pages[rel]:
            print(f"REDIRECT {rel} -> {url}")
            rewritten += 1
            if not args.dry_run:
                with open(path, "wb") as fh:
                    fh.write(pages[rel])
    for rel in removals:
        print(f"REMOVE {rel}")
        if not args.dry_run:
            os.remove(os.path.join(args.repo_dir, rel))
    if not args.dry_run:
        remove_empty_dirs(args.repo_dir)

    changed, removed = ("would change", "would go") if args.dry_run else ("changed", "went")
    print()
    print(
        f"{len(redirects)} old pages redirect to {base_url}, "
        f"{through} through a book redirect."
    )
    print(f"{rewritten} of those pages {changed}; {len(removals)} other files {removed}.")


if __name__ == "__main__":
    main()
