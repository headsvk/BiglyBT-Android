#!/usr/bin/env bash
# GitHub Actions storage and run-time check for this repo.
# Usage: actions-usage.sh [owner/repo]   (default: $GITHUB_REPOSITORY, else
# headsvk/BiglyBT-Android). Needs `gh` signed in, or GH_TOKEN with actions:read.
#
# The repo is public, so runner minutes are free. What can still run out:
#  - cache storage: 10 GB per repo; past that GitHub evicts the least recently
#    used entries, so builds lose their Gradle cache and slow down
#  - artifact storage (retention is set per upload in build.yml)
#  - run time: the jobs have timeout-minutes (build 60, emulator 45)
# Prints a summary (also to $GITHUB_STEP_SUMMARY in CI) and exits 1 when a
# limit below is crossed, so a scheduled run fails and GitHub emails the owner.
set -euo pipefail

REPO="${1:-${GITHUB_REPOSITORY:-headsvk/BiglyBT-Android}}"
CACHE_WARN_MB=8000        # of the 10 GB per-repo cache limit
ARTIFACT_WARN_MB=2000     # live (unexpired) artifacts
BUILD_WARN_MIN=40         # build job, timeout 60
EMULATOR_WARN_MIN=30      # emulator job, timeout 45

problems=()
out() { echo "$*"; if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then echo "$*" >> "$GITHUB_STEP_SUMMARY"; fi; }

# Caches
read -r cache_mb cache_n < <(gh api "repos/$REPO/actions/cache/usage" \
  --jq '"\(.active_caches_size_in_bytes / 1048576 | floor) \(.active_caches_count)"')
out "### Actions usage for $REPO"
out "- Caches: ${cache_mb} MB in ${cache_n} entries (limit 10240 MB, warn at ${CACHE_WARN_MB})"
if [ "$cache_mb" -ge "$CACHE_WARN_MB" ]; then problems+=("cache ${cache_mb} MB >= ${CACHE_WARN_MB} MB"); fi

# Artifacts (unexpired), all pages
read -r art_mb art_n < <(gh api --paginate "repos/$REPO/actions/artifacts?per_page=100" \
  --jq '.artifacts[] | select(.expired | not) | .size_in_bytes' \
  | awk '{s+=$1; n++} END {printf "%d %d\n", s/1048576, n}')
out "- Artifacts: ${art_mb} MB in ${art_n} unexpired (warn at ${ARTIFACT_WARN_MB})"
if [ "$art_mb" -ge "$ARTIFACT_WARN_MB" ]; then problems+=("artifacts ${art_mb} MB >= ${ARTIFACT_WARN_MB} MB"); fi

# Job durations of the latest finished Build run
run_id=$(gh api "repos/$REPO/actions/workflows/build.yml/runs?status=completed&per_page=1" \
  --jq '.workflow_runs[0].id // empty')
if [ -n "$run_id" ]; then
  out "- Latest finished Build run $run_id:"
  while IFS=$'\t' read -r name concl mins; do
    out "  - $name: ${mins} min ($concl)"
    case "$name" in
      build) if [ "$mins" -ge "$BUILD_WARN_MIN" ]; then problems+=("build job ${mins} min >= ${BUILD_WARN_MIN}"); fi ;;
      emulator) if [ "$mins" -ge "$EMULATOR_WARN_MIN" ]; then problems+=("emulator job ${mins} min >= ${EMULATOR_WARN_MIN}"); fi ;;
    esac
  done < <(gh api "repos/$REPO/actions/runs/$run_id/jobs" --jq '.jobs[]
    | select(.started_at and .completed_at)
    | [.name, (.conclusion // "?"),
       (((.completed_at | fromdateiso8601) - (.started_at | fromdateiso8601)) / 60 | floor)]
    | @tsv')
fi

if [ ${#problems[@]} -gt 0 ]; then
  out ""
  out "**Over a limit:**"
  for p in "${problems[@]}"; do out "- $p"; done
  out "Caches: delete stale ones with \`gh cache delete <key>\` or \`gh cache list --sort last_accessed_at --order asc\`."
  exit 1
fi
out "- All within limits."
