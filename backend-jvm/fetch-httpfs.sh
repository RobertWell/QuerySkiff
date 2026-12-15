#!/bin/sh
# HEL-1020: put DuckDB's httpfs extension into the image's extension cache, and only the bytes pinned in git.
#   fetch-httpfs.sh <pom.xml> <extensions root> [source]
# The version, the platform and the sha256 come from pom.xml (duckdb.version, duckdb.platform, duckdb.httpfs.sha256). The source is
# https://extensions.duckdb.org/... by default; a test may give a local .gz file instead. Plain http, or any other
# scheme, is refused. The file is checked BEFORE it lands in place: a tampered, truncated or missing file fails
# the build and leaves nothing behind.
set -eu
pom=$1; root=$2; src=${3:-}
prop() { sed -n "s:.*<$1>\([^<]*\)</$1>.*:\1:p" "$pom" | head -n 1; }
ver=$(prop duckdb.version); plat=$(prop duckdb.platform); want=$(prop duckdb.httpfs.sha256)
echo "$ver" | grep -Eq '^[0-9]+\.[0-9]+\.[0-9]+$' || { echo "fetch-httpfs: no duckdb.version in $pom" >&2; exit 2; }
echo "$plat" | grep -Eq '^[a-z0-9_]+$' || { echo "fetch-httpfs: no duckdb.platform in $pom" >&2; exit 2; }
echo "$want" | grep -Eq '^[0-9a-f]{64}$' || { echo "fetch-httpfs: no duckdb.httpfs.sha256 in $pom" >&2; exit 2; }
[ -n "$src" ] || src="https://extensions.duckdb.org/v$ver/$plat/httpfs.duckdb_extension.gz"
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
case "$src" in
  https://*) curl -fsSL --proto '=https' --proto-redir '=https' --tlsv1.2 --retry 3 -o "$tmp/x.gz" "$src" ;;
  /*) cp "$src" "$tmp/x.gz" ;;
  *) echo "fetch-httpfs: refused source $src (https only)" >&2; exit 2 ;;
esac
gunzip -c "$tmp/x.gz" > "$tmp/httpfs.duckdb_extension"
got=$(sha256sum "$tmp/httpfs.duckdb_extension" | cut -d' ' -f1)
if [ "$got" != "$want" ]; then
  echo "fetch-httpfs: httpfs $ver $plat is $got, not the pinned $want: refusing it" >&2; exit 1
fi
dir="$root/v$ver/$plat"
mkdir -p "$dir"
mv "$tmp/httpfs.duckdb_extension" "$dir/httpfs.duckdb_extension"
echo "fetch-httpfs: httpfs $ver $plat sha256 $got (pinned) -> $dir"
