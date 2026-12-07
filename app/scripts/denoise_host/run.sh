#!/usr/bin/env bash
# Host test for cpp/denoise against the vendored cpp/rnnoise. No NDK needed.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
cpp="$here/../../src/main/cpp"
out="$(mktemp -d)"
trap 'rm -rf -- "$out"' EXIT
cc=${CC:-cc}          # unquoted on purpose: CC may carry flags (see the ASan line below)
# Run under ASan/UBSan too; the FIFO under/overflow bounds are only proven by
#   CC='cc -fsanitize=address,undefined -fno-omit-frame-pointer' ./run.sh
$cc -O2 -std=c11 -D_DEFAULT_SOURCE -w \
  -I"$cpp/denoise" -I"$cpp/rnnoise/include" -I"$cpp/rnnoise/src" \
  "$here/host_test.c" "$cpp/denoise/streamy_denoise.c" \
  "$cpp"/rnnoise/src/{denoise,rnn,pitch,kiss_fft,celt_lpc,nnet,nnet_default,parse_lpcnet_weights,rnnoise_tables,rnnoise_data}.c \
  -lm -o "$out/host_test"
# Host x86 takes vec_avx.h, which never includes os_support.h: the host cannot prove the
# NEON/scalar include chain compiles. Only :app:assembleDebug does that.
"$out/host_test"
