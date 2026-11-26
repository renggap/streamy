/* Encode a raw s16le PCM file with the app's exact LAME call order and write the MP3.
 * argv: rate br ch in.pcm out.mp3   (ch = 1 or 2, interleaved input)
 * Feeds 1152 FRAMES per call in both channel modes (unlike my earlier sweep, which fed
 * stereo 1152 shorts = 576 frames and so encoded half the duration). */
#include <stdio.h>
#include <stdlib.h>
#include <lame.h>
int main(int argc, char** argv) {
    int rate = atoi(argv[1]), br = atoi(argv[2]), ch = atoi(argv[3]);
    lame_t g = lame_init();
    lame_set_in_samplerate(g, rate); lame_set_num_channels(g, ch);
    lame_set_out_samplerate(g, rate); lame_set_brate(g, br); lame_set_quality(g, 5);
    if (lame_init_params(g) < 0) { fprintf(stderr, "init_params failed\n"); return 2; }
    FILE* in = fopen(argv[4], "rb"); FILE* f = fopen(argv[5], "wb");
    if (!in || !f) { perror("open"); return 3; }
    short pcm[1152 * 2]; int cap = 1152 * 2 * 5 / 4 + 7200; unsigned char* out = malloc(cap);
    size_t n;
    while ((n = fread(pcm, sizeof(short), 1152 * ch, in)) > 0) {
        int frames = (int)n / ch;
        int w = ch == 1 ? lame_encode_buffer(g, pcm, pcm, frames, out, cap)
                        : lame_encode_buffer_interleaved(g, pcm, frames, out, cap);
        if (w < 0) { fprintf(stderr, "encode failed: %d\n", w); return 4; }
        if (w > 0) fwrite(out, 1, w, f);
    }
    int w = lame_encode_flush(g, out, 7200);
    if (w > 0) fwrite(out, 1, w, f);
    printf("delay=%d padding=%d frames_in_done\n", lame_get_encoder_delay(g), lame_get_encoder_padding(g));
    fclose(in); fclose(f); lame_close(g);
    return 0;
}
