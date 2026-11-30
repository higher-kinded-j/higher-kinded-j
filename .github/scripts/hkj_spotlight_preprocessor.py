#!/usr/bin/env python3
"""The home page's band, echoed from the release page that holds it.

The band of cards that says what a version brings is written once, on its
page in the release history: ``release-history/unreleased.md`` while ``main``
carries headlines for the next release, and ``release-history/vX_Y_Z.md`` once
that release is cut. A page that wants the band, the home page, holds a marker
line instead::

    <!-- hkj-spotlight -->

This file does three jobs, so that each reads the band the same way:

* As an mdBook preprocessor (``book.toml``), it replaces each marker line with
  the band from ``unreleased.md`` when that page has one, and otherwise from
  the newest release page that has one. Links are rewritten for the page that
  holds the marker, and the band's head gains a link to the page it came from.
  A page with no marker passes through unchanged, so the re-deploy of an old
  tag, which builds that tag's pages with this file, is untouched.
* ``expand_markers`` gives ``generate_llms_files.py`` the same text for the
  Markdown copy of each page.
* ``--check`` holds every band to "The Home Page Band" in docs/STYLE-GUIDE.md:
  one lead card, at most ``MAX_POOL`` others, a chip and a linked title on
  each, the eyebrow its page calls for, and hand-written bands only on release
  pages. Book Checks and ``hkj-book/check.sh`` run it.

Keep the marker and the ``hkj-spotlight`` class names: a re-deploy of a tag
built with them runs the current copy of this file and the current theme.
"""

import json
import os
import posixpath
import re
import sys

# The cards a band may hold besides its lead. The theme's spotlight.js shows
# two at a time, so six is three turns of "Show two more".
MAX_POOL = 6

RELEASE_DIR = "release-history"
UNRELEASED = RELEASE_DIR + "/unreleased.md"
HOME = "home.md"

MARKER_RE = re.compile(r"^[ \t]*<!--\s*hkj-spotlight\b[^\n]*?-->[ \t]*$", re.MULTILINE)
SECTION_RE = re.compile(
    r"^<section\s+class=\"hkj-spotlight\b[^\n]*>\n.*?^</section>[ \t]*$",
    re.MULTILINE | re.DOTALL,
)
RELEASE_PAGE_RE = re.compile(r"^v(\d+)_(\d+)(?:_(\d+))?\.md$")
CARD_OPEN_RE = re.compile(r"^<div\s+class=\"hkj-spotlight-card\b([^\"]*)\">", re.MULTILINE)
HEAD_RE = re.compile(r"<div\s+class=\"hkj-spotlight-head\">(.*?)</div>", re.DOTALL)
EYEBROW_RE = re.compile(r"<p\s+class=\"hkj-spotlight-eyebrow\"[^>]*>(.*?)</p>", re.DOTALL)
CHIP_RE = re.compile(r"<span\s+class=\"hkj-spotlight-chip\">[^<]+</span>")
TITLE_RE = re.compile(r"^\*\*\[[^\n]+\]\([^)\s]+\)\*\*$", re.MULTILINE)
UNRELEASED_TITLE_RE = re.compile(r"^# Unreleased: (\d+\.\d+\.\d+)\s*$", re.MULTILINE)

MD_LINK_RE = re.compile(r"(\]\()([^)\s]+)")
HTML_URL_RE = re.compile(r"(\b(?:href|src)=\")([^\"]*)")
SCHEME_RE = re.compile(r"^[A-Za-z][A-Za-z0-9+.-]*:")


# --- finding the band ---------------------------------------------------------

def band_of(text):
    """The first band section in a page's Markdown, or None."""
    found = SECTION_RE.search(text)
    return found.group(0) if found else None


def release_version(name):
    """``v0_6_0.md`` -> (0, 6, 0) and "0.6.0"; None for any other name."""
    found = RELEASE_PAGE_RE.match(name)
    if not found:
        return None
    parts = [found.group(1), found.group(2)] + ([found.group(3)] if found.group(3) else [])
    return tuple(int(p) for p in parts) + (0,) * (3 - len(parts)), ".".join(parts)


def _read(path):
    with open(path, encoding="utf-8") as handle:
        return handle.read()


def band_source(src_dir):
    """The page whose band the marker echoes, as (path under src, band, label),
    or None: ``unreleased.md`` when it holds a band, otherwise the newest
    release page that does. The label names the page in the head link.
    """
    unreleased = os.path.join(src_dir, UNRELEASED)
    if os.path.isfile(unreleased):
        band = band_of(_read(unreleased))
        if band:
            return UNRELEASED, band, "All changes so far"
    release_dir = os.path.join(src_dir, RELEASE_DIR)
    if not os.path.isdir(release_dir):
        return None
    versions = []
    for name in os.listdir(release_dir):
        version = release_version(name)
        if version:
            versions.append((version[0], name, version[1]))
    for _, name, label in sorted(versions, reverse=True):
        band = band_of(_read(os.path.join(release_dir, name)))
        if band:
            return RELEASE_DIR + "/" + name, band, "All changes in " + label
    return None


# --- moving the band to another page ------------------------------------------

def rebase_url(url, from_page, to_page):
    """A relative link written on `from_page`, rewritten to reach the same place
    from `to_page`. Both are paths under the book's src. A URL with a scheme,
    a root-relative path and an empty link stay as they are.
    """
    if not url or url.startswith("/") or SCHEME_RE.match(url):
        return url
    path, hashmark, fragment = url.partition("#")
    if path:
        target = posixpath.normpath(posixpath.join(posixpath.dirname(from_page), path))
    else:
        target = from_page
    rebased = posixpath.relpath(target, posixpath.dirname(to_page) or ".")
    return rebased + hashmark + fragment


def _rebase_line(line, from_page, to_page):
    """Rebase the Markdown links and the href and src attributes on one line,
    leaving code spans alone."""
    pieces = re.split(r"(`[^`]*`)", line)
    for i in range(0, len(pieces), 2):
        piece = MD_LINK_RE.sub(lambda m: m.group(1) + rebase_url(m.group(2), from_page, to_page), pieces[i])
        pieces[i] = HTML_URL_RE.sub(lambda m: m.group(1) + rebase_url(m.group(2), from_page, to_page), piece)
    return "".join(pieces)


def rebase_links(text, from_page, to_page):
    """Every link in `text` outside fenced code, rebased from `from_page` to `to_page`."""
    if from_page == to_page:
        return text
    out = []
    fence = None
    for line in text.split("\n"):
        stripped = line.lstrip()
        opener = re.match(r"(`{3,}|~{3,})", stripped)
        if fence:
            if opener and opener.group(1)[0] == fence[0] and len(opener.group(1)) >= len(fence):
                fence = None
            out.append(line)
        elif opener:
            fence = opener.group(1)
            out.append(line)
        else:
            out.append(_rebase_line(line, from_page, to_page))
    return "\n".join(out)


def with_head_link(band, label, link):
    """The band with a Markdown link to `link` after its eyebrow, as the home
    page shows it. A band whose head already links somewhere is left alone."""
    head = HEAD_RE.search(band)
    if not head or "](" in head.group(1) or "<a " in head.group(1):
        return band
    eyebrow = EYEBROW_RE.search(band, head.start(), head.end())
    if not eyebrow:
        return band
    return band[: eyebrow.end()] + "\n\n[{0}]({1})\n".format(label, link) + band[eyebrow.end():]


def echoed_band(page, src_dir):
    """The band as `page` shows it in place of a marker, or None."""
    source = band_source(src_dir)
    if source is None:
        return None
    source_page, band, label = source
    band = rebase_links(band, source_page, page)
    return with_head_link(band, label, rebase_url(posixpath.basename(source_page), source_page, page))


def expand_markers(text, page, src_dir):
    """`text`, the Markdown of `page`, with each marker line replaced by the band.
    A page without a marker, or a book with no band, comes back unchanged."""
    if not MARKER_RE.search(text):
        return text
    band = echoed_band(page, src_dir)
    if band is None:
        return text
    return MARKER_RE.sub(lambda _: band, text)


# --- the mdBook preprocessor --------------------------------------------------

def _walk(items, src_dir):
    for item in items:
        chapter = item.get("Chapter") if isinstance(item, dict) else None
        if chapter is None:
            continue
        content = chapter.get("content")
        path = chapter.get("path")
        if content and path:
            chapter["content"] = expand_markers(content, path.replace(os.sep, "/"), src_dir)
        _walk(chapter.get("sub_items") or [], src_dir)


def preprocess():
    if hasattr(sys.stdin, "reconfigure"):
        sys.stdin.reconfigure(encoding="utf-8")
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8")
    context, book = json.load(sys.stdin)
    try:
        src = context.get("config", {}).get("book", {}).get("src", "src")
        _walk(book.get("sections", []), os.path.join(context.get("root", "."), src))
    except Exception as exc:  # a band that cannot be echoed must not break the build
        sys.stderr.write("hkj-spotlight: skipped ({0})\n".format(exc))
    json.dump(book, sys.stdout)


# --- the check ----------------------------------------------------------------

def _cards(band):
    """Each card of a band as (is lead, its text up to the next card or the end)."""
    opens = list(CARD_OPEN_RE.finditer(band))
    cards = []
    for i, found in enumerate(opens):
        end = opens[i + 1].start() if i + 1 < len(opens) else len(band)
        cards.append(("hkj-spotlight-lead" in found.group(1).split(), band[found.start():end]))
    return cards


def check_band(page, text):
    """The ways the band on a release page breaks the style guide's rules."""
    problems = []
    if len(SECTION_RE.findall(text)) > 1:
        problems.append("holds more than one band")
    band = band_of(text)
    cards = _cards(band)
    leads = sum(1 for lead, _ in cards if lead)
    if leads != 1:
        problems.append("has {0} lead cards; a band has one".format(leads))
    pool = len(cards) - leads
    if pool > MAX_POOL:
        problems.append(
            "has {0} cards besides its lead; the most is {1}, so drop the weakest".format(pool, MAX_POOL)
        )
    for index, (_, card) in enumerate(cards, start=1):
        if not CHIP_RE.search(card):
            problems.append("has no chip on card {0}".format(index))
        if not TITLE_RE.search(card):
            problems.append("has no title on card {0}: a bold link on a line of its own".format(index))

    head = HEAD_RE.search(band)
    eyebrow = EYEBROW_RE.search(band)
    if not head or not eyebrow:
        problems.append("has no head with an eyebrow")
        return problems
    if "](" in head.group(1) or "<a " in head.group(1):
        problems.append("links from its head; only the home page's echo does")
    snapshot = "hkj-spotlight-snapshot" in band.split(">", 1)[0]
    words = eyebrow.group(1).strip()
    if page == UNRELEASED:
        title = UNRELEASED_TITLE_RE.search(text)
        wanted = "Coming in " + title.group(1) if title else None
        if not snapshot:
            problems.append("lacks the hkj-spotlight-snapshot class an unreleased band carries")
    else:
        version = release_version(posixpath.basename(page))
        wanted = "New in " + version[1] if version else None
        if snapshot:
            problems.append("carries hkj-spotlight-snapshot, which only the unreleased band takes")
    if wanted and words != wanted:
        problems.append('says "{0}" in its eyebrow, where "{1}" belongs'.format(words, wanted))
    return problems


def check(src_dir):
    """Every page under `src_dir` against the band's rules, as a list of lines."""
    problems = []
    for root, _dirs, files in os.walk(src_dir):
        for name in sorted(files):
            if not name.endswith(".md"):
                continue
            page = posixpath.relpath(os.path.join(root, name).replace(os.sep, "/"), src_dir.replace(os.sep, "/"))
            text = _read(os.path.join(root, name))
            is_release_page = page == UNRELEASED or (
                posixpath.dirname(page) == RELEASE_DIR and release_version(name) is not None
            )
            if band_of(text):
                if is_release_page:
                    problems += ["{0}: the band {1}".format(page, p) for p in check_band(page, text)]
                else:
                    problems.append(
                        "{0}: holds a band of its own; write it on its release page and put "
                        "<!-- hkj-spotlight --> here".format(page)
                    )
    home = os.path.join(src_dir, HOME)
    if os.path.isfile(home):
        markers = len(MARKER_RE.findall(_read(home)))
        if markers != 1:
            problems.append("{0}: has {1} <!-- hkj-spotlight --> markers; it needs one".format(HOME, markers))
        elif band_source(src_dir) is None:
            problems.append("{0}: its marker finds no band on any release page".format(HOME))
    return problems


def self_test():
    """Pin link rebasing and the head link against hand-worked cases."""
    cases = [
        ("../optics/lenses.md#composing", "optics/lenses.md#composing"),
        ("upgrading.md", "release-history/upgrading.md"),
        ("#mapping", "release-history/unreleased.md#mapping"),
        ("https://example.org/a.md", "https://example.org/a.md"),
        ("/latest/home.html", "/latest/home.html"),
        ("../images/card.png", "images/card.png"),
    ]
    failures = []
    for url, wanted in cases:
        got = rebase_url(url, UNRELEASED, HOME)
        if got != wanted:
            failures.append("rebase_url({0!r}) gave {1!r}, not {2!r}".format(url, got, wanted))
    back = rebase_url("optics/lenses.md", HOME, UNRELEASED)
    if back != "../optics/lenses.md":
        failures.append("rebasing back to a release page gave {0!r}".format(back))
    line = 'See [x](../a.md), `[y](../b.md)` and <img src="../c.png">'
    got = _rebase_line(line, UNRELEASED, HOME)
    wanted = 'See [x](a.md), `[y](../b.md)` and <img src="c.png">'
    if got != wanted:
        failures.append("_rebase_line gave {0!r}".format(got))
    fenced = "```java\nfoo[i](../x)\n```\n[a](../b.md)"
    if rebase_links(fenced, UNRELEASED, HOME) != "```java\nfoo[i](../x)\n```\n[a](b.md)":
        failures.append("rebase_links rewrote inside a fence")
    band = '<section class="hkj-spotlight">\n<div class="hkj-spotlight-head">\n<p class="hkj-spotlight-eyebrow">New in 1.0.0</p>\n</div>\n</section>'
    headed = with_head_link(band, "All changes in 1.0.0", "release-history/v1_0_0.md")
    if "</p>\n\n[All changes in 1.0.0](release-history/v1_0_0.md)\n\n</div>" not in headed:
        failures.append("with_head_link gave {0!r}".format(headed))
    if with_head_link(headed, "x", "y") != headed:
        failures.append("with_head_link added a second link")
    return failures


def run_check():
    repo_root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
    src_dir = os.path.join(repo_root, "hkj-book", "src")
    failures = self_test()
    if failures:
        for failure in failures:
            print("hkj-spotlight self-test: " + failure)
        return 1
    problems = check(src_dir)
    for problem in problems:
        print(problem)
    if problems:
        print("\nSee \"The Home Page Band\" in docs/STYLE-GUIDE.md.")
        return 1
    source = band_source(src_dir)
    print("Spotlight band: echoed from {0}.".format(source[0] if source else "nowhere"))
    return 0


def main():
    if len(sys.argv) > 1 and sys.argv[1] == "supports":
        sys.exit(0)
    if len(sys.argv) > 1 and sys.argv[1] == "--check":
        sys.exit(run_check())
    preprocess()


if __name__ == "__main__":
    main()
