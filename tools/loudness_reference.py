"""用 pyloudnorm（BS.1770-4 参考实现）生成 LoudnessMeter 单测基准值。

信号必须能在 Java 侧用 Math.sin 精确复现，故只用正弦/静音等确定性信号。
"""
import json
import math

import numpy as np
import pyloudnorm


def sine(freq, amp, rate, seconds, channels):
    n = int(rate * seconds)
    t = np.arange(n) / rate
    x = (amp * np.sin(2.0 * math.pi * freq * t)).astype(np.float64)
    return np.repeat(x[:, None], channels, axis=1)


def silence(rate, seconds, channels):
    return np.zeros((int(rate * seconds), channels), dtype=np.float64)


def mixed(rate, seconds):
    n = int(rate * seconds)
    t = np.arange(n) / rate
    x = (0.05 * np.sin(2.0 * math.pi * 100.0 * t)
         + 0.05 * np.sin(2.0 * math.pi * 1000.0 * t)
         + 0.05 * np.sin(2.0 * math.pi * 10000.0 * t)).astype(np.float64)
    return np.repeat(x[:, None], 2, axis=1)


def stepped(rate):
    loud = sine(1000.0, 0.1, rate, 3.0, 2)
    quiet = sine(1000.0, 0.01, rate, 3.0, 2)
    return np.concatenate([loud, quiet], axis=0)


def silence_then_sine(rate):
    """1s 静音 + 4s 1kHz：验证静音段不拉低积分（含滑窗跨边界的过渡块）。"""
    return np.concatenate([silence(rate, 1.0, 2), sine(1000.0, 0.1, rate, 4.0, 2)], axis=0)


cases = {
    "stereo_sine_1k_amp0.1_48k": (sine(1000.0, 0.1, 48000, 5.0, 2), 48000),
    "mono_sine_1k_amp0.1_48k": (sine(1000.0, 0.1, 48000, 5.0, 1), 48000),
    "stereo_sine_100_amp0.1_48k": (sine(100.0, 0.1, 48000, 5.0, 2), 48000),
    "stereo_sine_10k_amp0.1_48k": (sine(10000.0, 0.1, 48000, 5.0, 2), 48000),
    "stereo_sine_1k_amp0.1_44k1": (sine(1000.0, 0.1, 44100, 5.0, 2), 44100),
    "stereo_mixed_48k": (mixed(48000, 5.0), 48000),
    "stereo_silence_48k": (silence(48000, 5.0, 2), 48000),
    "stereo_stepped_6s_48k": (stepped(48000), 48000),
    "stereo_silence1s_sine4s_48k": (silence_then_sine(48000), 48000),
}

out = {}
for name, (data, rate) in cases.items():
    meter = pyloudnorm.Meter(rate)
    try:
        integrated = float(meter.integrated_loudness(data))
    except Exception as exc:  # pragma: no cover
        integrated = str(exc)
    short = []
    try:
        block = meter.block_length
        step = meter.block_overlap_ratio  # 0.75 -> hop = block*(1-ratio)
        hop = block * (1 - meter.block_overlap_ratio)
        pos = 0.0
        while pos + block <= len(data) / rate:
            seg = data[int(pos * rate):int((pos + block) * rate)]
            short.append(float(meter.integrated_loudness(seg)))
            pos += hop
    except Exception as exc:  # pragma: no cover
        short = [str(exc)]
    out[name] = {
        "rate": rate,
        "channels": int(data.shape[1]),
        "seconds": round(len(data) / rate, 3),
        "integrated": integrated,
        "first_blocks": short[:3],
    }

print(json.dumps(out, indent=2, ensure_ascii=False))
