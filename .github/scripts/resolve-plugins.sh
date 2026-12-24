#!/usr/bin/env bash
#
# Download Gradle and resolve the build's plugins, before the CI steps that use them, and explain
# a failure to download them.
#
# Maven Central limits requests by IP address, and GitHub's runners share theirs, so a job can be
# refused for traffic that is not its own. Gradle reports a plugin it could not download as "not
# found", whatever the reason, which reads like a wrong version. This step reports the HTTP status,
# which Gradle logs only from --info, and says what to do. gradle.properties sets how long Gradle
# retries a download.
set -euo pipefail
cd "$(dirname "$0")/../.."

# The last Gradle command's output, which holds the reason for a failure.
log="$(mktemp)"
# Every command's output, so that a refusal is reported even when a later attempt succeeds.
attempts="$(mktemp)"
trap 'rm -f "${log}" "${attempts}"' EXIT

run_gradle() {
  ./gradlew "$@" 2>&1 | tee -a "${attempts}" > "${log}"
}

# The wrapper tries once to download Gradle: its own retries, in gradle-wrapper.properties, are off.
download_gradle() {
  local pause
  for pause in 10 20 0; do
    if run_gradle --version; then
      return 0
    fi
    sleep "${pause}"
  done
  return 1
}

echo "Resolving the build's plugins. Gradle's log follows only if this fails."
result=0
{ download_gradle && run_gradle help --info; } || result=$?

# Each refused request as "HTTP <status>: <address>", from Gradle's wording or the wrapper's, with
# its count. A 404 is left out: it is the usual answer of a repository that lacks a module.
refused="$(grep -oE 'HTTP (response code: )?(401|403|408|429|5[0-9]{2})( for URL)?: [^] )]+' "${attempts}" \
  | sed -E 's/response code: //; s/ for URL//' | sort | uniq -c || true)"
statuses="$(grep -oE 'HTTP [0-9]+' <<< "${refused}" | sort -u | paste -sd ',' | sed 's/,/, /g' || true)"

if (( result == 0 )); then
  if [[ -n "${refused}" ]]; then
    echo "${refused}"
    echo "::notice title=Downloads recovered::A repository refused some requests (${statuses}), and" \
      "the retries succeeded. There is nothing to do. The step's log lists them."
  fi
  echo "Every plugin is resolved."
  exit 0
fi

echo "::group::Full Gradle log"
cat "${log}"
echo
echo "::endgroup::"

# The reason again, outside the group: Gradle's failure report, or the wrapper's exception.
reason="$(sed -nE '/^(FAILURE: |Exception in thread )/,$p' "${log}")"
if [[ -z "${reason}" ]]; then
  reason="$(tail -n 40 "${log}")"
fi
echo "${reason}"

# A build script that does not compile, say, needs no more than the reason above.
download_failure='was not found in any of the following sources|Could not (resolve|GET|HEAD|download) '
download_failure+='|Downloading from .* failed|Server returned HTTP response code'
# The wrapper's own exception line only, since a build script can throw a java.net exception too.
download_failure+='|^Exception in thread "main" (java\.net\.|javax\.net\.ssl\.|java\.io\.IOException: Premature EOF)'
if grep -qE "${download_failure}" <<< "${reason}"; then
  if [[ -n "${refused}" ]]; then
    echo "Refused requests:"
    echo "${refused}"
    cause="A repository refused requests during this step (${statuses})."
  else
    cause="Usually, a repository could not be reached, cut the download short, or does not hold"
    cause+=" what was asked for."
  fi
  echo "::error title=Download failed::${cause} Unless your change adds a plugin or repository, or" \
    "alters a version, it is unlikely to be the cause: re-run the job or, if you cannot, ask a" \
    "maintainer to. The Gradle steps after this one did not run."
fi
exit "${result}"
