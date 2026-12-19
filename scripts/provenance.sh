#!/usr/bin/env bash
# Where a published version comes from (AGPL-3.0): the repository, the commit, the branch and the
# workflow run that built it. Used by the release workflows, for the notes of the release and the
# SOURCE.txt file joined to it.
#
#   scripts/provenance.sh markdown <tag> <commit> [branch]   → the block of the release notes
#   scripts/provenance.sh text <tag> <commit> [branch]       → SOURCE.txt
#
# Reads GITHUB_SERVER_URL, GITHUB_REPOSITORY and GITHUB_RUN_ID (set by GitHub Actions).
set -euo pipefail

format=${1:?markdown or text}
tag=${2:?tag}
commit=${3:?commit}
branch=${4:-}

server=${GITHUB_SERVER_URL:-https://github.com}
repo_name=${GITHUB_REPOSITORY:-IbraxTheKing/ThermoBox}
repo="$server/$repo_name"
run="$repo/actions/runs/${GITHUB_RUN_ID:-}"
short=${commit:0:12}
official="https://github.com/IbraxTheKing/ThermoBox"

case "$format" in
  markdown)
    echo "<!-- provenance -->"
    echo "### D'où vient cette version"
    echo
    echo "| | |"
    echo "|---|---|"
    echo "| Dépôt | [$repo_name]($repo)$( [ "$repo" != "$official" ] && echo " (fork de [IbraxTheKing/ThermoBox]($official))" ) |"
    echo "| Commit | [\`$short\`]($repo/tree/$commit) |"
    [ -n "$branch" ] && echo "| Branche | [\`$branch\`]($repo/tree/$branch) |"
    echo "| Sources de cette version | [$tag.zip]($repo/archive/$commit.zip) · [$tag.tar.gz]($repo/archive/$commit.tar.gz) |"
    [ -n "${GITHUB_RUN_ID:-}" ] && echo "| Construite par | [GitHub Actions, run ${GITHUB_RUN_ID}]($run) |"
    echo "| Licence | [AGPL-3.0]($repo/blob/$commit/LICENSE) |"
    echo
    echo "Les fichiers de cette version sont construits à partir de ce commit, sans autre modification."
    echo "Un serveur qui la fait tourner donne l'adresse de ses sources dans \`GET /api/v2/server/source\`."
    ;;
  text)
    echo "ThermoBox $tag"
    echo
    echo "Repository : $repo"
    echo "Commit     : $commit"
    [ -n "$branch" ] && echo "Branch     : $branch"
    echo "Sources    : $repo/archive/$commit.zip"
    [ -n "${GITHUB_RUN_ID:-}" ] && echo "Built by   : $run"
    echo "License    : GNU Affero General Public License v3.0 (AGPL-3.0), see LICENSE in the sources"
    ;;
  *) echo "markdown or text" >&2; exit 2 ;;
esac
