# Vendored RNNoise (Xiph.Org) — provenance

- Upstream: https://github.com/xiph/rnnoise (mirror of https://gitlab.xiph.org/xiph/rnnoise)
- Tag: `v0.2` (commit `904a876dce1f9ab8860c0a5000ed151f9f6eef58`), BSD-3-Clause, see `COPYING`.
- Model: `rnnoise_data-0b50c45.tar.gz` from https://media.xiph.org/rnnoise/models/
  (the file `model_version` at that tag pins `0b50c45`; `download_model.sh` fetches it at
  build time upstream, so it is vendored here verbatim as `src/rnnoise_data.c` + `.h`).
  Tarball sha256 `4ac81c5c0884ec4bd5907026aaae16209b7b76cd9d7f71af582094a2f98f4b43`.
  Source tarball sha256 `e4a17eb1493b7551f9f7781d2acc67b8847d6ed7c4b64db0fd62c017021ae1ec`.

## What is here

Only the library sources `Makefile.am` lists in `RNNOISE_SOURCES` plus the headers they
include: `src/*.{c,h}`, `src/x86/x86_arch_macros.h` (pulled in unconditionally by `vec.h`),
and the public header `include/rnnoise.h`. Not vendored: x86 RTCD dispatch (`src/x86/*.c`,
`nnet_sse4_1.c`, `nnet_avx2.c`), training code, docs, autotools. `parse_lpcnet_weights.c`
is a library source (`rnn_parse_weights`); its own `main()` is inside `#if 0`.
Android's ABIs all take a SIMD path from `vec.h` (`__SSE2__` on x86_64, `__ARM_NEON` on
armeabi-v7a and arm64-v8a).

**One header is missing upstream and supplied by Streamy.** Both `vec.h` (scalar branch)
and `vec_neon.h` do `#include "os_support.h"`, which is not in the rnnoise tree (it is
absent from upstream `Makefile.am`): upstream finds Opus's `celt/os_support.h` through the
pkg-config `DEPS_CFLAGS` of a sibling checkout. Of it, the vendored sources use
only `OPUS_CLEAR` (`OPUS_INLINE`, `RNN_COPY`/`MOVE`/`CLEAR` come from `common.h`,
`opus_alloc`/`opus_free` from `kiss_fft.h`). So `../denoise/os_support.h` defines just that.
This bit for real: the host build (x86, `vec_avx.h`) never includes it, the first
`:app:assembleDebug` failed with `'os_support.h' file not found` on both ARM ABIs, and an
earlier version of this README wrongly said the header was never reached.

**Unmodified.** Streamy's glue lives in `../denoise/`.

## Gotchas

- Input floats are in full int16 scale (±32768). A ±1 normalised signal is ~90 dB under
  the `E < 0.04` silence gate in `rnn_compute_frame_features`, so the network is skipped
  and the output equals the input. Silent no-op, not an error.
- Fixed 48 kHz, 480-sample frames, mono. See `../denoise/streamy_denoise.c`.
- `pitch.c` references `celt_rsqrt_norm` only under `FIXED_POINT`; the float build never
  needs it.
- **Size: the model is 5.5 MB of `.rodata`, so `libstreamy_denoise.so` is 5.6 MB per ABI
  after stripping** (5.74 MB raw, 5.61 MB `llvm-strip`ped: the weights are payload, not debug
  info). The debug APK carries three ABIs and went 10.7 MB -> 28 MB; a phone installs one
  ABI, so the app grows by ~5.6 MB. The model stores every weight matrix twice, `_int8`
  and `_float`, and both are needed: `compute_linear` prefers `float_weights` when present
  and only falls back to int8, and `compute_conv2d` dereferences `conv->float_weights`
  with no NULL check, so the float twins cannot be dropped without changing inference or
  crashing. That is upstream's design, not a vendoring mistake.

## Host check

`app/scripts/denoise_host/run.sh` compiles `../denoise/streamy_denoise.c` against these
sources on the host and asserts count conservation, resampler flatness, real noise
reduction at 44.1 kHz and stereo isolation.
