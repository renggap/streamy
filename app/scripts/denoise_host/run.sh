#!/usr/bin/env bash
# Host test for cpp/denoise (DeepFilterNet rate bridge). No NDK needed.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
cpp="$here/../../src/main/cpp"
out="$(mktemp -d)"
trap 'rm -rf -- "$out"' EXIT
cc=${CC:-cc}          # unquoted on purpose: CC may carry flags (see the ASan line below)
# Run under ASan/UBSan too; the FIFO under/overflow bounds are only proven by
#   CC='cc -fsanitize=address,undefined -fno-omit-frame-pointer' ./run.sh
$cc -O2 -std=c11 -D_DEFAULT_SOURCE -Wall -Wextra \
  -I"$cpp/denoise" \
  "$here/host_test.c" "$cpp/denoise/streamy_denoise.c" \
  -lm -o "$out/host_test"
"$out/host_test"
