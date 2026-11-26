# LAME A/B harness (4.0 vs 4.1beta1)

Dev reference tool, not app code. Reproduces `docs/lame-4.1beta1-findings-2026-11-27.md`.
Needs `cc`, `ffmpeg`, Python 3 with numpy.

`enc.c` encodes a raw s16le PCM file with the exact call order of `lame_jni.cpp`
(`lame_init` -> in/out samplerate -> num_channels -> brate -> quality 5 -> `lame_init_params`,
1152 frames per call, `lame_encode_buffer` for mono, `lame_encode_buffer_interleaved` for stereo).

Build one `enc` per LAME tree. Tree A = the 4.0 sources at the last commit before the swap
(`git show <sha>:app/src/main/cpp/lame/...`), tree B = the working tree:

    SRC="bitstream encoder fft gain_analysis id3tag lame newmdct presets psymodel quantize quantize_pvt reservoir set_get tables takehiro util vbrquantize VbrTag version"
    build() { D=$1; cc -O2 -w -I $D/libmp3lame -I $D/include -DHAVE_CONFIG_H -o enc$2 \
              $(for f in $SRC; do echo $D/libmp3lame/$f.c; done) enc.c -lm; }
    build /path/to/lame-4.0/app/src/main/cpp/lame A
    build /path/to/streamy/app/src/main/cpp/lame       B

Run:

    python3 quality.py encA encB 64 96 128 192

It generates a 6 s speech-like mono signal, encodes it with both, decodes with ffmpeg, aligns each
output to the input by cross-correlating a loud 1 s slice, and prints plain and A-weighted SNR.
A lossless passthrough control must score > 70 dB at delay 0 or the script refuses to print
encoder numbers.

Why earlier drafts of this measurement were wrong (kept as a warning): a periodic test tone
defeats lag search (any whole number of periods correlates equally); feeding stereo 1152 *shorts*
per call encodes half the duration; a 2 s analysis window on a 1.5 s stream scores -18 dB on a
clean encode. Read the control line before any table.
