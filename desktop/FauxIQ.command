#!/bin/sh
set -eu
launcher_dir=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
exec python3 "$launcher_dir/FauxIQ.py" "$@"
