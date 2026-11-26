#!/usr/bin/env python3
"""A/B two libmp3lame builds on a speech-like signal. Needs numpy + ffmpeg on PATH.

    cc ... -o encA <4.0 sources> enc.c -lm      (see README.md)
    cc ... -o encB <4.1 sources> enc.c -lm
    python3 quality.py encA encB [bitrates...]

Prints SNR and A-weighted SNR of each decoded encode against the input, aligned by brute-force
cross-correlation of a loud 1 s slice (a periodic test tone defeats lag search; speech does not).
A lossless passthrough must score > 70 dB at delay 0 before any encoder number is read.
"""
import subprocess, sys, os
import numpy as np

RATE = 44100
HERE = os.path.dirname(os.path.abspath(__file__))


def speech(rate, seconds, seed=7):
    """Pitch-varying glottal pulse train through three formant resonances, plus unvoiced
    fricatives and gaps. RMS about -24 dBFS, peak -6 dBFS. Synthetic, not a voice."""
    rng = np.random.default_rng(seed)
    n = int(rate * seconds); out = np.zeros(n); t0 = 0; f0 = 120.0
    while t0 < n:
        dur = int(rate * rng.uniform(0.08, 0.26)); gap = int(rate * rng.uniform(0.0, 0.09))
        f = f0 * rng.uniform(0.85, 1.25); f0 = f
        m = min(dur, n - t0)
        if m <= 0: break
        t = np.arange(m) / rate
        if rng.random() < 0.7:
            src = np.zeros(m); ph = 0.0; drift = rng.uniform(-40, 40)
            for i in range(m):
                if ph >= 1.0: ph -= 1.0; src[i] = 1.0
                ph += (f + drift * i / m) / rate
            y = src.copy()
            for fc, q in ((rng.uniform(250, 900), 6.0), (rng.uniform(1100, 2200), 9.0), (rng.uniform(2600, 3400), 11.0)):
                r = np.exp(-np.pi * fc / (q * rate)); a1 = 2 * r * np.cos(2 * np.pi * fc / rate); a2 = -r * r
                z = np.zeros(m); y1 = y2 = 0.0
                for i in range(m):
                    v = y[i] + a1 * y1 + a2 * y2; z[i] = v; y2 = y1; y1 = v
                y = y / (np.abs(y).max() + 1e-9) * 0.6 + z / (np.abs(z).max() + 1e-9) * 0.4
        else:
            y = rng.standard_normal(m)
            y = np.convolve(y, np.ones(6) / 6, mode='same')
            y = y - np.convolve(y, np.ones(40) / 40, mode='same')
        env = np.minimum(1.0, t / 0.012) * np.exp(-t / (dur / rate) * 2.5)
        out[t0:t0 + m] += y / (np.abs(y).max() + 1e-9) * env * rng.uniform(0.5, 1.0)
        t0 += m + gap
    return out / np.abs(out).max() * 0.5


def a_weight(f):
    f = np.maximum(f, 1e-6); f2 = f * f
    ra = (12194 ** 2 * f2 ** 2) / ((f2 + 20.6 ** 2) * np.sqrt((f2 + 107.7 ** 2) * (f2 + 737.9 ** 2)) * (f2 + 12194 ** 2))
    return (10 ** (2.0 + 20 * np.log10(ra))) / 10.0          # power weighting, 0 dB at 1 kHz


def decode(path):
    raw = subprocess.run(['ffmpeg', '-v', 'error', '-i', path, '-f', 's16le', '-acodec', 'pcm_s16le',
                          '-ar', str(RATE), '-ac', '1', '-'], capture_output=True).stdout
    return np.frombuffer(raw, dtype='<i2').astype(np.float64) / 32768.0


def snr(x, r):
    g = (x * r).sum() / (r * r).sum(); e = x - g * r
    return 10 * np.log10(((g * r) ** 2).sum() / ((e ** 2).sum() + 1e-30))


def snr_aw(x, r):
    g = (x * r).sum() / (r * r).sum(); e = x - g * r
    w = a_weight(np.fft.rfftfreq(len(e), 1 / RATE))
    return 10 * np.log10((np.abs(np.fft.rfft(g * r)) ** 2 * w).sum() / ((np.abs(np.fft.rfft(e)) ** 2 * w).sum() + 1e-30))


def lag_of(a, ref):
    seg = ref[RATE * 2: RATE * 3]                     # a loud 1 s slice, well inside the signal
    return int(np.argmax(np.abs(np.correlate(a, seg, mode='valid')))) - RATE * 2


def score(path, ref):
    a = decode(path); l = lag_of(a, ref)
    n = min(len(a) - l, len(ref))                     # l >= 0: output lags input by l samples
    return snr(a[l:l + n], ref[:n]), snr_aw(a[l:l + n], ref[:n]), l


def main():
    enc_a, enc_b = sys.argv[1], sys.argv[2]
    bitrates = [int(b) for b in sys.argv[3:]] or [64, 96, 128, 192]
    ref = speech(RATE, 6.0)
    pcm = os.path.join(HERE, 'sp.pcm'); wav = os.path.join(HERE, 'sp.wav')
    (ref * 32767).astype('<i2').tofile(pcm)
    subprocess.run(['ffmpeg', '-v', 'error', '-y', '-f', 's16le', '-ar', str(RATE), '-ac', '1', '-i', pcm,
                    '-c:a', 'pcm_s16le', wav], check=True)
    ctl = score(wav, ref)
    print(f'control (lossless wav through the same path): snr={ctl[0]:.2f} dB at delay {ctl[2]}   (must be > 70 dB at 0)')
    if ctl[0] < 70 or ctl[2] != 0:
        sys.exit('pipeline broken, fix before reading any encoder number')
    print(f'{"br":>5} | {"A snr":>7} {"B snr":>7} {"delta":>6} | {"A A-wt":>7} {"B A-wt":>7} {"delta":>6} | delays')
    for br in bitrates:
        res = {}
        for tag, exe in (('A', enc_a), ('B', enc_b)):
            out = os.path.join(HERE, f'sp_{br}_{tag}.mp3')
            subprocess.run([exe, str(RATE), str(br), '1', pcm, out], check=True, capture_output=True)
            res[tag] = score(out, ref)
        print(f'{br:3d}k | {res["A"][0]:7.2f} {res["B"][0]:7.2f} {res["B"][0] - res["A"][0]:+6.2f} | '
              f'{res["A"][1]:7.2f} {res["B"][1]:7.2f} {res["B"][1] - res["A"][1]:+6.2f} | {res["A"][2]} {res["B"][2]}')


if __name__ == '__main__':
    main()
