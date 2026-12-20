package com.ririv.infinity.webviewhost

/** Web delivery is independent of the native composer's measured frame stream. */
sealed interface HostImeWebDelivery {
    data object Measured : HostImeWebDelivery
    data object NativeOnly : HostImeWebDelivery
    data class Start(
        val targetBottomPx: Int,
        val durationMs: Long,
        val startedAtMs: Long,
        val samples: List<Float>,
    ) : HostImeWebDelivery
}

/** Samples the interpolator for this particular IME transition, not a device-wide default. */
internal fun timedImeTransition(
    targetBottomPx: Int,
    durationMs: Long,
    startedAtMs: Long,
    interpolate: (Float) -> Float,
): HostImeWebDelivery.Start? {
    // 手势没有固定时长；不能用一次定时动画代替用户正在控制的进度。
    if (durationMs <= 0) return null
    // 把归一化时间等分为 64 段，两端都取样。传的是已缓动的进度，不是高度，
    // 也不要求屏幕实际绘制 65 帧。网页按本段时长在相邻样本间线性插值。
    val samples = (0..64).map { interpolate(it / 64f) }
    if (samples.first() != 0f || samples.last() != 1f || samples.any { it !in 0f..1f }) return null
    return HostImeWebDelivery.Start(targetBottomPx, durationMs, startedAtMs, samples)
}
