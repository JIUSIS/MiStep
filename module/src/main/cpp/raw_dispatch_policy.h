#pragma once

#include <cmath>
#include <cstdint>
#include <cstring>

namespace mistep {

// Layout verified against the gated 17PM and xaga libui/inputflinger binaries.
struct Transform {
    float m[9];  // Column-major affine matrix.
    uint32_t type;
};
static_assert(sizeof(Transform) == 40);

struct Zoom {
    float scale = 1;
    float offset_y = 0;
    float offset_x = 0;
    int width = 0;
    int height = 0;
    int display_rotation = -1;
};

struct TopInput {
    int uid = -1;
    float scale = 1;
    float offset_x = 0;
    float offset_y = 0;
};

struct EventLayout {
    size_t source_offset;
    size_t display_offset;
    bool has_target_uid;
};

// OS1 的 MotionEntry 少 8 字节，DispatchEntry +0x84 是动作码。
inline constexpr EventLayout kApi34Layout{0x30, 0x34, false};
inline constexpr EventLayout kApi35Layout{0x38, 0x3c, true};

inline const EventLayout* event_layout(int api_level) {
    if (api_level == 34) return &kApi34Layout;
    if (api_level >= 35) return &kApi35Layout;
    return nullptr;
}

template <typename T> inline T read(const void* address, size_t offset) {
    T value;
    std::memcpy(&value, static_cast<const uint8_t*>(address) + offset, sizeof(T));
    return value;
}

inline bool close(float a, float b) {
    return std::isfinite(a) && std::fabs(a - b) <= 0.002f * std::fmax(1.f, std::fabs(b));
}

inline bool affine(const Transform& t) {
    for (float v : t.m) if (!std::isfinite(v)) return false;
    return close(t.m[2], 0) && close(t.m[5], 0) && close(t.m[8], 1);
}

inline bool uniform_basis(const Transform& t, float scale) {
    return affine(t) && close(std::hypot(t.m[0], t.m[1]), scale)
            && close(std::hypot(t.m[3], t.m[4]), scale)
            && close(t.m[0] * t.m[3] + t.m[1] * t.m[4], 0);
}

inline bool corrected_raw(const Zoom& zoom, const Transform& local,
        const Transform& raw, Transform& out) {
    if (!std::isfinite(zoom.scale) || zoom.scale <= 0 || zoom.scale >= 1
            || !std::isfinite(zoom.offset_x) || !std::isfinite(zoom.offset_y)) return false;
    const float inverse = 1 / zoom.scale;
    if (!std::isfinite(inverse) || !uniform_basis(local, inverse)
            || !uniform_basis(raw, 1)) return false;
    Transform mapped = raw;
    mapped.m[0] *= inverse;
    mapped.m[1] *= inverse;
    mapped.m[3] *= inverse;
    mapped.m[4] *= inverse;
    mapped.m[6] = (raw.m[6] - zoom.offset_x) * inverse;
    mapped.m[7] = (raw.m[7] - zoom.offset_y) * inverse;
    // Fixed-rotation apps/IMEs run on the portrait physical display. The local
    // matrix already contains their rotation, while raw still has portrait axes.
    // Copy only that quarter-turn basis; a floating window's local translation
    // is its moving origin and must never become the absolute raw origin.
    if (zoom.display_rotation == 0 && zoom.width > 0 && zoom.height > 0
            && close(raw.m[0], 1) && close(raw.m[1], 0)
            && close(raw.m[3], 0) && close(raw.m[4], 1)) {
        const float a=local.m[0]*zoom.scale, b=local.m[1]*zoom.scale;
        const float c=local.m[3]*zoom.scale, d=local.m[4]*zoom.scale;
        int rotation=-1;
        if (close(a,1) && close(b,0) && close(c,0) && close(d,1)) rotation=0;
        if (close(a,0) && close(b,-1) && close(c,1) && close(d,0)) rotation=1;
        if (close(a,-1) && close(b,0) && close(c,0) && close(d,-1)) rotation=2;
        if (close(a,0) && close(b,1) && close(c,-1) && close(d,0)) rotation=3;
        if (rotation < 0) return false;
        const Transform p=mapped;
        if (rotation == 1) {
            mapped.m[0]=p.m[1]; mapped.m[1]=-p.m[0];
            mapped.m[3]=p.m[4]; mapped.m[4]=-p.m[3];
            mapped.m[6]=p.m[7]; mapped.m[7]=zoom.width-p.m[6];
        } else if (rotation == 2) {
            mapped.m[0]=-p.m[0]; mapped.m[1]=-p.m[1];
            mapped.m[3]=-p.m[3]; mapped.m[4]=-p.m[4];
            mapped.m[6]=zoom.width-p.m[6]; mapped.m[7]=zoom.height-p.m[7];
        } else if (rotation == 3) {
            mapped.m[0]=-p.m[1]; mapped.m[1]=p.m[0];
            mapped.m[3]=-p.m[4]; mapped.m[4]=p.m[3];
            mapped.m[6]=zoom.height-p.m[7]; mapped.m[7]=p.m[6];
        }
    }
    mapped.type = 0x80000000u;  // Transform::UNKNOWN_TYPE: let libui derive cached flags.
    if (!affine(mapped)) return false;
    out = mapped;
    return true;
}

using Publish = int (*)(void*, void*, void*);

inline bool eligible_motion_entry(const void* entry, const EventLayout& layout) {
    if (entry == nullptr) return false;
    const auto* event = read<const void*>(entry, 0x8);
    return event != nullptr && read<int32_t>(event, 0xc) == 3
            && (read<uint32_t>(event, layout.source_offset) & 2) != 0
            && read<int32_t>(event, layout.display_offset) == 0
            && (read<uint32_t>(entry, 0x18) & 8) == 0
            && read<float>(entry, 0x6c) == 1.f;
}

// The original function signs and publishes this same temporary raw matrix.
// Restore it even on a failed/retried publish; never touch the local matrix/samples.
// 已知指纹与动态符号命中的发布函数共用这里：结构自检不符（事件为空/非触摸/非主显示/
// 全局缩放非 1/矩阵非等比）时原样透传，绝不改写或崩溃。
inline int publish(Publish original, void* dispatcher, void* connection, void* entry,
        const Zoom& zoom, const EventLayout& layout, bool* remapped = nullptr,
        const TopInput& top = {}, bool* top_remapped = nullptr) {
    if (remapped) *remapped = false;
    if (top_remapped) *top_remapped = false;
    if (zoom.scale > 0 && zoom.scale < 1 && eligible_motion_entry(entry, layout)) {
        const Transform local = read<Transform>(entry, 0x1c);
        const Transform raw = read<Transform>(entry, 0x44);
        Transform corrected;
        // 只在支持 targetUid 的布局中读 +0x84。弹窗仍保留 raw 的绝对原点。
        const bool upper = layout.has_target_uid && top.uid >= 10000
                && read<int32_t>(entry, 0x84) == top.uid
                && corrected_raw({top.scale, top.offset_y, top.offset_x}, local, raw, corrected);
        if (upper || corrected_raw(zoom, local, raw, corrected)) {
            auto* target = static_cast<uint8_t*>(entry) + 0x44;
            std::memcpy(target, &corrected, sizeof(corrected));
            const int result = original(dispatcher, connection, entry);
            std::memcpy(target, &raw, sizeof(raw));
            if (remapped) *remapped = true;
            if (top_remapped) *top_remapped = upper;
            return result;
        }
    }
    return original(dispatcher, connection, entry);
}

}  // namespace mistep
