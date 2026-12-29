#!/usr/bin/env bash
# The promise of PluginEngine: the new one runs on the servers already released, and the engines
# already released run on the new server. For each release of PluginEngine/compat.txt, installs one
# on the other through the API, with a plugin (scripts/check-plugin-engine.sh).
# Needs what check-plugin-engine.sh needs, and deploy/ built.
set -euo pipefail
cd "$(dirname "$0")/.."
REPO=${GITHUB_REPOSITORY:-IbraxTheKing/ThermoBox}
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

get() { curl -fsSL --retry 5 --retry-all-errors ${GH_TOKEN:+-H "Authorization: Bearer $GH_TOKEN"} -o "$2" "https://github.com/$REPO/releases/download/$1"; }

while read -r tag; do
  case $tag in ''|'#'*) continue ;; esac
  mkdir -p "$WORK/$tag"
  # base.jar: the libraries of the server, next to it
  for f in RestServer.jar base.jar PluginEngine.jar; do get "$tag/$f" "$WORK/$tag/$f"; done
  echo "::group::this engine on the server $tag"
  SERVER_JAR=$WORK/$tag/RestServer.jar bash scripts/check-plugin-engine.sh
  echo "::endgroup::"
  echo "::group::the engine $tag on this server"
  ENGINE_JAR=$WORK/$tag/PluginEngine.jar bash scripts/check-plugin-engine.sh
  echo "::endgroup::"
  echo "$tag: OK both ways"
done < PluginEngine/compat.txt
