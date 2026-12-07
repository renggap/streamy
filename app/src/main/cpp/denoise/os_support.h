/* Streamy-written stand-in for Opus's celt/os_support.h.
 *
 * Upstream rnnoise's vec.h does `#include "os_support.h"` on both its NEON and its
 * scalar branches, but the header is not part of rnnoise (it is absent from Makefile.am's
 * noinst_HEADERS): upstream finds it through the pkg-config DEPS_CFLAGS of a sibling
 * Opus checkout. Opus's copy cannot be dropped in: it includes opus_defines.h (also not
 * vendored) and declares opus_alloc/opus_free as functions, where the vendored kiss_fft.h
 * defines them as macros. Of everything in Opus's os_support.h, the rnnoise sources use
 * exactly one macro: OPUS_CLEAR. So that is all this defines.
 * OPUS_INLINE comes from rnnoise's own common.h. */
#ifndef STREAMY_OS_SUPPORT_H
#define STREAMY_OS_SUPPORT_H

#include <string.h>

#define OPUS_CLEAR(dst, n) (memset((dst), 0, (n)*sizeof(*(dst))))

#endif
