#!/usr/bin/env bash
# ruff check and mypy over scripts/ (or the paths given), with the root ruff.toml and mypy.ini.
# M1-206: ruff and mypy run at exactly the version the hash lock scripts/requirements-lint.txt pins. An installed tool that matches runs as
# installed; one that differs (a cached container image, a stale pip install) runs through `uv tool run --from tool==pin tool` instead, with the
# locked types-PyYAML stubs for mypy. Without uv a mismatch fails with the install command: pip install --require-hashes -r scripts/requirements-lint.txt
# Usage: scripts/lint_python.sh [path ...]   (LINT_PY_REQUIREMENTS overrides the lock file and LINT_PY_UV the uv command, "" for none; the tests only)
set -uo pipefail
cd "$(dirname "$0")/.." || exit 1

REQ="${LINT_PY_REQUIREMENTS:-scripts/requirements-lint.txt}"
UV="${LINT_PY_UV-uv}"
[ -r "$REQ" ] || { echo "lint_python: cannot read $REQ" >&2; exit 1; }
[ "$#" -gt 0 ] || set -- scripts

# lock_pin NAME: the pinned version of NAME in the lock (a lock line is `ruff==X.Y.Z \`, the hashes follow), or nothing.
lock_pin() { sed -nE 's/^'"$1"'==([^ \\]+).*/\1/p' "$REQ" | head -1; }

# The command that runs each tool, as arrays: the installed tool, or its uv run at the pin. Only a plain version reaches uv.
ruff_cmd=(ruff)
mypy_cmd=(mypy)
bad=0
for tool in ruff mypy; do
  want=$(lock_pin "$tool")
  have=$("$tool" --version 2>/dev/null | awk '{print $2}')
  [ -n "$want" ] && [ "$have" = "$want" ] && continue
  if [ -n "$want" ] && [[ "$want" =~ ^[0-9][0-9A-Za-z.]*$ ]] && [ -n "$UV" ] && command -v "$UV" >/dev/null 2>&1; then
    cmd=("$UV" tool run --from "$tool==$want")
    if [ "$tool" = mypy ]; then
      stubs=$(lock_pin types-pyyaml)
      [ -z "$stubs" ] || { [[ "$stubs" =~ ^[0-9][0-9A-Za-z.]*$ ]] && cmd+=(--with "types-pyyaml==$stubs"); }
    fi
    cmd+=("$tool")
    if [ "$tool" = ruff ]; then ruff_cmd=("${cmd[@]}"); else mypy_cmd=("${cmd[@]}"); fi
    continue
  fi
  echo "lint_python: $tool is '${have:-not installed}', requirements-lint.txt pins '${want:-nothing}'." >&2
  echo "             run: pip install --require-hashes -r scripts/requirements-lint.txt" >&2
  bad=1
done
[ "$bad" = 0 ] || exit 1

fail=0
"${ruff_cmd[@]}" check --config ruff.toml --no-cache --output-format concise "$@" || fail=1
"${mypy_cmd[@]}" --config-file mypy.ini "$@" || fail=1
exit "$fail"
