#!/usr/bin/env bash
# Runs the book checks of CI's "Book Checks" workflow, in the same order, from anywhere. Unlike CI,
# which stops at the first failing check, every check runs here; as in CI, the readability check
# always runs, and a count that rises above the baseline fails it. Last comes the repository's British
# spelling check, which CI runs in its Java workflow rather than Book Checks, since it reads prose
# everywhere, not only the book. The Gradle gate (./gradlew :hkj-examples:test :hkj-examples:bookVerify) is separate.
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.." || exit 1

status=0
node .github/scripts/book-heading-html-check.cjs || status=1
node .github/scripts/book-anchor-check.cjs || status=1
node .github/scripts/announcement-check.cjs || status=1
python3 .github/scripts/hkj_spotlight_preprocessor.py --check || status=1
node .github/scripts/book-diagram-check.cjs || status=1

mermaid_check=.github/scripts/mermaid-check
if .github/scripts/fetch_mermaid.sh; then
  installed="$mermaid_check/node_modules/.package-lock.json"
  if [ ! -f "$installed" ] || [ "$mermaid_check/package-lock.json" -nt "$installed" ]; then
    (cd "$mermaid_check" && npm ci --no-audit --no-fund) || status=1
  fi
  if [ -f "$installed" ]; then
    node "$mermaid_check/check.cjs" || status=1
  else
    status=1
  fi
else
  status=1
fi

python3 .github/scripts/chapter_footers.py --all --check || status=1
node .github/scripts/book-readability-check.cjs --strict || status=1
node .github/scripts/british-spelling-check.cjs || status=1
exit "$status"
