#pragma once

#include "elf_symbol_lookup.h"
#include "raw_dispatch_policy.h"

namespace mistep {

inline constexpr EventLayout kApi33CtorLayout{0x30, 0x34, false};

struct Api33CtorProfile {
    const char* name;
    elf::BuildId dispatcher_id;
    elf::BuildId vendor_id;
    uint64_t ctor_rva;
    uint32_t prologue[16];

    bool matches(const elf::BuildId& vendor, uint64_t symbol, const uint32_t (&code)[16]) const {
        return symbol == ctor_rva && std::memcmp(vendor_id, vendor, sizeof(vendor_id)) == 0
                && std::memcmp(prologue, code, sizeof(prologue)) == 0;
    }
};

// 普通构造器清零 +0x8c，两份固件的厂商映射实现都据此跳过坐标重写。
// 同时校验两个库的 Build ID，避免签名和发送之间使用不同矩阵。
inline constexpr Api33CtorProfile kApi33CtorProfiles[] = {
    {"xaga-miui14-a13",
     {0xc7,0x9a,0xe9,0x6b,0x15,0xc0,0xb9,0x82,0x41,0x38,0xc2,0x64,0xa4,0xd0,0x54,0x22},
     {0x3e,0xd3,0x6c,0xdf,0xf8,0x02,0x8f,0x51,0xd5,0x70,0xa3,0xb7,0x0d,0xb0,0xeb,0x6c},
     0xb0010, {0xfc1d0fe8,0xa9017bfd,0x910043fd,0xa9024ff4,0x1e204008,0xaa0403f4,
         0xaa0003f3,0xb0000068,0xf9470908,0x5280002a,0xb86a0109,0x34ffffe9,
         0xb9000269,0x91007260,0xf9400028,0xf9000668}},
    {"thyme-os1-a13",
     {0x87,0xfc,0x4e,0xa5,0x27,0x93,0x4e,0x3a,0x6f,0x8a,0x1c,0x1d,0xa9,0x33,0xb0,0x81},
     {0x01,0xb3,0x79,0xc6,0xec,0x8d,0xcc,0xdb,0x8c,0x2f,0x3f,0x60,0x25,0x12,0x02,0x7f},
     0xacd98, {0xd503233f,0xfc1b0fe8,0xa9017bfd,0x910043fd,0xa9025ff8,0xa90357f6,
         0xa9044ff4,0xf0000078,0x1e204008,0xaa0403f4,0xaa0303f5,0x2a0203f6,
         0xaa0103f7,0xaa0003f3,0xf945af18,0x52800020}},
};

inline const Api33CtorProfile* api33_ctor_profile(int sdk, const elf::BuildId& dispatcher) {
    if (sdk != 33) return nullptr;
    for (const auto& profile : kApi33CtorProfiles) {
        if (std::memcmp(profile.dispatcher_id, dispatcher, sizeof(dispatcher)) == 0) return &profile;
    }
    return nullptr;
}

// 此时系统尚未取得队列项所有权。签名和发送都使用此矩阵，同一项重试无需恢复或再次缩放。
inline bool prepare_api33_raw(void* entry, const Zoom& zoom) {
    if (!(zoom.scale > 0.f && zoom.scale < 1.f) || entry == nullptr
            || read<uint8_t>(entry, 0x8c) != 0
            || !eligible_motion_entry(entry, kApi33CtorLayout)) return false;
    const auto local = read<Transform>(entry, 0x1c);
    const auto raw = read<Transform>(entry, 0x44);
    Transform corrected;
    if (!corrected_raw(zoom, local, raw, corrected)) return false;
    std::memcpy(static_cast<uint8_t*>(entry) + 0x44, &corrected, sizeof(corrected));
    return true;
}

}  // namespace mistep
