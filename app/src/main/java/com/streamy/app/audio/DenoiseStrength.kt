package com.streamy.app.audio

/**
 * Noise suppression attenuation limit passed to DeepFilterNet (`setAttenuationLimit`).
 * Capping attenuation preserves a subtle natural room floor for live speech instead of
 * hard-gating background noise. Persisted by name in `streamy_mic` prefs.
 */
enum class DenoiseStrength(val attenuationLimitDb: Float) {
    MILD(15f),
    BALANCED(25f),
    STRONG(40f),
    MAXIMUM(100f);

    companion object {
        /** Parse a stored value; null/blank/unrecognized -> [BALANCED] (the default). */
        fun parse(s: String?): DenoiseStrength =
            runCatching { valueOf(s.orEmpty().trim().uppercase()) }.getOrDefault(BALANCED)
    }
}
