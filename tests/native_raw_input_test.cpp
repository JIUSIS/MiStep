#include "../module/src/main/cpp/raw_dispatch_api33.h"
#include "../module/src/main/cpp/raw_dispatch_policy.h"

#include <cstdio>
#include <cstdlib>
#include <initializer_list>
#if defined(__ANDROID__)
#include <dlfcn.h>
#endif

namespace {
int checks;
int publish_result;
int original_calls;
mistep::Transform expected_raw;
mistep::Transform expected_local;

void check(bool success, const char* name) {
    if (!success) {
        std::fprintf(stderr, "FAIL: %s\n", name);
        std::exit(1);
    }
    ++checks;
}

mistep::Transform identity() {
    return {{1, 0, 0, 0, 1, 0, 0, 0, 1}, 0};
}

template <typename T> void write(void* data, size_t offset, const T& value) {
    std::memcpy(static_cast<uint8_t*>(data) + offset, &value, sizeof(value));
}

int original(void* dispatcher, void* connection, void* entry) {
    ++original_calls;
    check(dispatcher == reinterpret_cast<void*>(0x1234), "dispatcher preserved");
    check(connection == reinterpret_cast<void*>(0x5678), "connection preserved");
    const auto local = mistep::read<mistep::Transform>(entry, 0x1c);
    const auto raw = mistep::read<mistep::Transform>(entry, 0x44);
    check(std::memcmp(&local, &expected_local, sizeof(local)) == 0,
            "local matrix byte-identical during original publish");
    check(std::memcmp(&raw, &expected_raw, sizeof(raw)) == 0,
            "original signer and publisher see expected raw matrix");
    return publish_result;
}

void run(const mistep::Zoom& zoom, uint8_t* entry, bool remap,
        const mistep::TopInput& top = {}, bool profile = true,
        mistep::EventLayout layout = mistep::kApi35Layout) {
    uint8_t before[160];
    std::memcpy(before, entry, sizeof(before));
    expected_local = mistep::read<mistep::Transform>(entry, 0x1c);
    expected_raw = mistep::read<mistep::Transform>(entry, 0x44);
    layout.has_target_uid = layout.has_target_uid && profile;
    bool upper = layout.has_target_uid && top.uid >= 10000 && mistep::read<int32_t>(entry,0x84)==top.uid
            && mistep::uniform_basis(expected_local,1/top.scale);
    const mistep::Zoom selected = upper ? mistep::Zoom{top.scale,top.offset_y,top.offset_x} : zoom;
    if (remap) check(mistep::corrected_raw(selected, expected_local, expected_raw, expected_raw),
            "expected inverse available");
    const int before_calls = original_calls;
    bool observed = !remap;
    bool observed_top = true;
    const int result = mistep::publish(original, reinterpret_cast<void*>(0x1234),
            reinterpret_cast<void*>(0x5678), entry, zoom, layout, &observed, top, &observed_top);
    check(observed == remap, "remap decision matches actual geometry");
    check(observed_top == (upper && remap), "TOP reported only for eligible layout and geometry");
    check(result == publish_result, "original return value preserved");
    check(original_calls == before_calls + 1, "original called exactly once");
    check(std::memcmp(before, entry, sizeof(before)) == 0,
            "entire entry restored after success or retry");
}

void test_api33_profiles() {
    const auto& xaga = mistep::kApi33CtorProfiles[0];
    const auto& thyme = mistep::kApi33CtorProfiles[1];
    check(mistep::api33_ctor_profile(33, xaga.dispatcher_id) == &xaga
            && mistep::api33_ctor_profile(33, thyme.dispatcher_id) == &thyme,
            "only the inspected SDK 33 dispatchers opt in");
    for (int sdk : {32, 34, 35, 36, 37}) {
        check(mistep::api33_ctor_profile(sdk, xaga.dispatcher_id) == nullptr,
                "A13 constructor path excluded on other SDKs");
    }
    mistep::elf::BuildId unknown{};
    check(mistep::api33_ctor_profile(33, unknown) == nullptr, "unknown dispatcher stays untouched");
    check(xaga.matches(xaga.vendor_id, 0xb0010, xaga.prologue)
            && thyme.matches(thyme.vendor_id, 0xacd98, thyme.prologue),
            "known matching vendor, symbol and prologue accepted");
    check(!xaga.matches(thyme.vendor_id, 0xb0010, xaga.prologue)
            && !thyme.matches(unknown, 0xacd98, thyme.prologue)
            && !xaga.matches(xaga.vendor_id, 0xb00c0, xaga.prologue)
            && !thyme.matches(thyme.vendor_id, 0xacd98, xaga.prologue),
            "unknown or mismatched vendor, alternate constructor and prologue rejected");
    check(!mistep::kApi33CtorLayout.has_target_uid, "A13 has no TOP UID match");

    uint8_t elf_bytes[192]{};
    const auto read_fixture = [](void* context, uintptr_t at, void* out, size_t size) {
        const auto& bytes = *static_cast<decltype(elf_bytes)*>(context);
        if (at > sizeof(bytes) || size > sizeof(bytes) - at) return false;
        std::memcpy(out, bytes + at, size);
        return true;
    };
    const mistep::elf::Reader reader{read_fixture, &elf_bytes};
    mistep::elf::Header header{};
    std::memcpy(header.ident, "\x7f" "ELF", 4);
    header.ident[4] = mistep::elf::kClass64;
    header.ident[5] = mistep::elf::kDataLsb;
    header.type = mistep::elf::kTypeDyn;
    header.machine = mistep::elf::kMachineAarch64;
    header.phoff = sizeof(header);
    header.phentsize = sizeof(mistep::elf::Segment);
    header.phnum = 1;
    write(elf_bytes, 0, header);
    mistep::elf::Segment segment{};
    segment.type = mistep::elf::kSegmentNote;
    segment.offset = 120;
    segment.filesz = 56;
    segment.align = 4;
    write(elf_bytes, sizeof(header), segment);
    const uint32_t sdk_note[] = {8, 4, 1};
    write(elf_bytes, segment.offset, sdk_note);
    const uint32_t build_note[] = {4, 16, 3};
    write(elf_bytes, segment.offset + 24, build_note);
    std::memcpy(elf_bytes + segment.offset + 36, "GNU", 4);
    write(elf_bytes, segment.offset + 40, xaga.vendor_id);
    mistep::elf::BuildId id{};
    check(mistep::elf::file_build_id(reader, id)
            && std::memcmp(id, xaga.vendor_id, sizeof(id)) == 0, "GNU note follows vendor SDK note");
    segment.filesz--;
    write(elf_bytes, sizeof(header), segment);
    check(!mistep::elf::file_build_id(reader, id), "truncated GNU build ID rejected");
    segment.filesz++;
    write(elf_bytes, sizeof(header), segment);
    header.machine = 62;
    write(elf_bytes, 0, header);
    check(!mistep::elf::file_build_id(reader, id), "non-arm64 vendor rejected");
}

void test_api33_ctor() {
    alignas(8) uint8_t event[160]{};
    alignas(8) uint8_t entry[160]{};
    const mistep::Zoom zoom{.75f, 540, 210};
    const auto raw = identity();
    auto local = raw;
    local.m[0] = local.m[4] = 1 / zoom.scale;
    local.m[6] = -392;
    local.m[7] = -1337;
    write(entry, 0x1c, local);
    write(entry, 0x44, raw);
    write<float>(entry, 0x6c, 1);
    write<int32_t>(entry, 0x84, 10321); // 模拟填入与 UID 相等的动作码。
    write<const void*>(entry, 0x8, event);
    write<int32_t>(event, 0xc, 3);
    write<uint32_t>(event, 0x30, 0x1002);
    write<int32_t>(event, 0x34, 0);
    write<uint32_t>(event, 0x38, 0x101);
    write<int32_t>(event, 0x3c, 1);
    uint8_t expected[sizeof(entry)]{};
    uint8_t before_event[sizeof(event)]{};
    std::memcpy(expected, entry, sizeof(entry));
    std::memcpy(before_event, event, sizeof(event));

    check(mistep::prepare_api33_raw(entry, zoom), "eligible queue item corrected during creation");
    const auto prepared = mistep::read<mistep::Transform>(entry, 0x44);
    check(mistep::close(prepared.m[0] * (400 * zoom.scale + zoom.offset_x)
            + prepared.m[6], 400), "prepared raw X preserves main-region absolute coordinate");
    check(mistep::close(prepared.m[4] * (600 * zoom.scale + zoom.offset_y)
            + prepared.m[7], 600), "prepared raw Y preserves main-region absolute coordinate");
    write(expected, 0x44, prepared);
    check(std::memcmp(expected, entry, sizeof(entry)) == 0
            && std::memcmp(before_event, event, sizeof(event)) == 0,
            "only raw matrix changed; action, local transform and event intact");

    // 模拟发送堵塞后再尝试，队列持有构造时的一份矩阵。
    for (int result : {-11, -11, 0}) {
        const auto signed_matrix = mistep::read<mistep::Transform>(entry, 0x44);
        const auto published_matrix = mistep::read<mistep::Transform>(entry, 0x44);
        check(std::memcmp(&signed_matrix, &published_matrix, sizeof(prepared)) == 0
                && std::memcmp(&published_matrix, &prepared, sizeof(prepared)) == 0,
                "sign and publish read the same matrix on every attempt");
        if (result == -11) {
            check(!mistep::prepare_api33_raw(entry, zoom)
                    && std::memcmp(expected, entry, sizeof(entry)) == 0,
                    "already corrected entry is unchanged if replayed");
        }
    }

    const auto no_rewrite = [&]() {
        uint8_t snapshot[sizeof(entry)]{};
        std::memcpy(snapshot, entry, sizeof(entry));
        check(!mistep::prepare_api33_raw(entry, zoom)
                && std::memcmp(snapshot, entry, sizeof(entry)) == 0,
                "ineligible entry remains byte-identical");
    };
    write(entry, 0x44, raw);
    write<uint8_t>(entry, 0x8c, 1); no_rewrite();
    write<uint8_t>(entry, 0x8c, 0);
    write<uint32_t>(entry, 0x18, 8); no_rewrite();
    write<uint32_t>(entry, 0x18, 0);
    write<float>(entry, 0x6c, .8f); no_rewrite();
    write<float>(entry, 0x6c, 1);
    write<int32_t>(event, 0xc, 2); no_rewrite();
    write<int32_t>(event, 0xc, 3);
    write<uint32_t>(event, 0x30, 0x101); no_rewrite();
    write<uint32_t>(event, 0x30, 0x1002);
    write<int32_t>(event, 0x34, 1); no_rewrite();
    write<int32_t>(event, 0x34, 0);
    write<const void*>(entry, 0x8, nullptr); no_rewrite();
    write<const void*>(entry, 0x8, event);
    write(entry, 0x1c, raw); no_rewrite();
}
}  // namespace

int main() {
    alignas(8) uint8_t event[160]{};
    alignas(8) uint8_t entry[160]{};
    write<int32_t>(event, 0xc, 3);
    write<uint32_t>(event, 0x38, 0x1002);
    write<int32_t>(event, 0x3c, 0);
    write<const void*>(entry, 0x8, event);
    write<float>(entry, 0x6c, 1);
    const mistep::Zoom zoom{0.74654907f, 661, 0};
    auto local = identity();
    local.m[0] = local.m[4] = 1 / zoom.scale;
    local.m[6] = -140;  // A popup has its own local origin; raw must not inherit it.
    local.m[7] = -1900;
    const auto raw = identity();
    write(entry, 0x1c, local);
    write(entry, 0x44, raw);
    for (int result : {0, -11, -32}) {
        publish_result = result;
        run(zoom, entry, true);
    }
    for (float x_offset : {0.f, 304.f}) {
        const mistep::Zoom state{zoom.scale, zoom.offset_y, x_offset};
        mistep::Transform mapped;
        check(mistep::corrected_raw(state, local, raw, mapped), "main raw inverse exists");
        for (float y : {0.f, 100.f, 400.f, 1250.f, 2200.f, 2608.f}) {
            const float px = 600 * state.scale + state.offset_x;
            const float py = y * state.scale + state.offset_y;
            check(std::fabs(mapped.m[0] * px + mapped.m[3] * py + mapped.m[6] - 600) < .002f,
                    "left/right main raw X returns source coordinate");
            check(std::fabs(mapped.m[1] * px + mapped.m[4] * py + mapped.m[7] - y) < .002f,
                    "top/middle/bottom raw Y returns source coordinate");
        }
    }
    run({1, 0, 0}, entry, false);
    run({NAN, 0, 0}, entry, false);
    run({zoom.scale, INFINITY, 0}, entry, false);
    write(entry, 0x1c, raw);
    run(zoom, entry, false);  // Stale zoom lease, actual geometry already identity.
    auto side = identity();
    side.m[0] = side.m[4] = 4;
    write(entry, 0x1c, side);
    run(zoom, entry, false);
    write(entry, 0x1c, local);
    write<int32_t>(event, 0x3c, 1);
    run(zoom, entry, false);
    write<int32_t>(event, 0x3c, 0);
    write<uint32_t>(event, 0x38, 0x101);
    run(zoom, entry, false);
    write<uint32_t>(event, 0x38, 0x1002);
    write<int32_t>(event, 0xc, 2);
    run(zoom, entry, false);
    write<int32_t>(event, 0xc, 3);
    write<uint32_t>(entry, 0x18, 8);
    run(zoom, entry, false);
    write<uint32_t>(entry, 0x18, 0);
    write<float>(entry, 0x6c, .8f);
    run(zoom, entry, false);
    write<float>(entry, 0x6c, 1);
    mistep::Transform corrected;
    check(mistep::corrected_raw(zoom, local, raw, corrected), "first inverse available");
    write(entry, 0x44, corrected);
    run(zoom, entry, false);
    write(entry, 0x44, raw);
    auto rotated = raw;
    rotated.m[0] = rotated.m[4] = 0;
    rotated.m[1] = 1;
    rotated.m[3] = -1;
    rotated.m[6] = 2608;
    check(mistep::corrected_raw(zoom, local, rotated, corrected), "display rotation composes");
    check(std::fabs(corrected.m[3] * 100 + corrected.m[6] - 2508 / zoom.scale) < .002f,
            "raw display transform is applied before inverse zoom");

    // Same fixed-rotation window input contract for every app/IME. Moving-popup
    // origins never enter raw; raw directions and distances follow local axes.
    for (int rotation : {0,1,2,3}) for(float ox : {0.f,273.f})
    for(float origin : {-1900.f,0.f,1400.f}) {
        const mistep::Zoom state{.7471545f,622.f,ox,1080,2460,0};
        auto window=identity(); const float k=1.f/state.scale;
        if(rotation==0){ window.m[0]=k;window.m[4]=k; }
        if(rotation==1){ window.m[0]=0;window.m[1]=-k;window.m[3]=k;window.m[4]=0; }
        if(rotation==2){ window.m[0]=-k;window.m[4]=-k; }
        if(rotation==3){ window.m[0]=0;window.m[1]=k;window.m[3]=-k;window.m[4]=0; }
        window.m[6]=origin;window.m[7]=-origin;
        mistep::Transform mapped;
        check(mistep::corrected_raw(state,window,raw,mapped),"fixed rotation raw composed");
        auto aliased_raw=raw;
        check(mistep::corrected_raw(state,window,aliased_raw,aliased_raw)
                && std::memcmp(&aliased_raw,&mapped,sizeof(mapped))==0,
                "aliased raw input preserves fixed rotation");
        auto aliased_local=window;
        check(mistep::corrected_raw(state,aliased_local,raw,aliased_local)
                && std::memcmp(&aliased_local,&mapped,sizeof(mapped))==0,
                "aliased local input preserves fixed rotation");
        for(float x : {20.f,500.f,1060.f}) for(float y : {50.f,1300.f,2400.f}) {
            float px=x*state.scale+ox,py=y*state.scale+state.offset_y;
            float expected_x=rotation==0 ? x : rotation==1 ? y : rotation==2 ? 1080-x : 2460-y;
            float expected_y=rotation==0 ? y : rotation==1 ? 1080-x : rotation==2 ? 2460-y : x;
            check(std::fabs(mapped.m[0]*px+mapped.m[3]*py+mapped.m[6]-expected_x)<.003f,"absolute raw X follows fixed window");
            check(std::fabs(mapped.m[1]*px+mapped.m[4]*py+mapped.m[7]-expected_y)<.003f,"absolute raw Y follows fixed window");
        }
        write(entry,0x1c,window); write(entry,0x44,raw);
        for(int result : {0,-11,-32}){publish_result=result;run(state,entry,true);}
    }
    auto mirror=local;mirror.m[0]=-mirror.m[0];
    check(!mistep::corrected_raw({zoom.scale,622,0,1080,2460,0},mirror,raw,corrected),"mirrored unsupported input skipped");

    // TOP dialogs use logical pixels for local gestures and raw distances alike.
    const mistep::TopInput top{10321,.364424f};
    auto upper=identity();upper.m[0]=upper.m[4]=1/top.scale;
    upper.m[6]=-321;upper.m[7]=-567; // Comment/dialog local origin is not raw origin.
    write(entry,0x1c,upper);write(entry,0x44,raw);write<int32_t>(entry,0x84,top.uid);
    for(int result : {0,-11,-32}) {publish_result=result;run(zoom,entry,true,top,true);}
    run(zoom,entry,false,top,false); // No new offset read on an unverified ABI.
    write<int32_t>(entry,0x84,top.uid+1);run(zoom,entry,false,top,true);
    write<int32_t>(entry,0x84,top.uid);run(zoom,entry,false,{},true); // Returned/hidden lease.
    write<uint32_t>(entry,0x18,8);run(zoom,entry,false,top,true);
    write<uint32_t>(entry,0x18,0);write<int32_t>(event,0x3c,1);run(zoom,entry,false,top,true);
    write<int32_t>(event,0x3c,0);write(entry,0x1c,local);run(zoom,entry,true,top,true);
    mistep::Transform upper_raw;
    check(mistep::corrected_raw({top.scale,0,0},upper,raw,upper_raw),"TOP raw inverse exists");
    for(float distance : {1.f,30.f,100.f,300.f}) {
        check(mistep::close(upper_raw.m[4]*distance,upper.m[4]*distance),
                "comment drag raw and local distances agree at every tested distance");
    }
    check(upper_raw.m[6]==0&&upper_raw.m[7]==0,"comment local origin never shifts absolute raw");
    write(entry,0x1c,upper);write(entry,0x44,upper_raw);run(zoom,entry,false,top,true);
    write(entry,0x44,raw);write(entry,0x1c,raw);run(zoom,entry,false,top,true);

    const mistep::TopInput right{10321,.605f,2291,508};
    auto right_local=identity();right_local.m[0]=right_local.m[4]=1/right.scale;
    right_local.m[6]=-91;right_local.m[7]=-77;
    write(entry,0x1c,right_local);write(entry,0x44,raw);write<int32_t>(entry,0x84,right.uid);
    run(zoom,entry,true,right,true);
    check(mistep::corrected_raw({right.scale,right.offset_y,right.offset_x},right_local,raw,upper_raw),"right viewport inverse exists");
    check(std::fabs(upper_raw.m[0]*2333+upper_raw.m[6]-42/right.scale)<.001f,"right raw X subtracts physical origin");
    check(std::fabs(upper_raw.m[4]*550+upper_raw.m[7]-42/right.scale)<.001f,"right raw Y subtracts physical origin");
    write(entry,0x1c,local);run(zoom,entry,true,right,true); // Same UID main keeps its distinct native matrix.

    check(mistep::event_layout(33) == nullptr && mistep::event_layout(34) == &mistep::kApi34Layout
            && mistep::event_layout(35) == &mistep::kApi35Layout
            && mistep::event_layout(37) == &mistep::kApi35Layout, "SDK selects the verified layout");
    // OS1 的动作码可能恰好等于测试 UID。即使缩放匹配也只能使用主区的坐标。
    const auto& api34 = *mistep::event_layout(34);
    const mistep::TopInput same_scale{10321, zoom.scale, 427, 803};
    write<uint32_t>(event, 0x30, 0x1002);
    write<int32_t>(event, 0x34, 0);
    write<uint32_t>(event, 0x38, 0x101);
    write<int32_t>(event, 0x3c, 1);
    write<int32_t>(entry, 0x84, same_scale.uid);
    for (int result : {0, -11, -32}) {
        publish_result = result;
        run(zoom, entry, true, same_scale, true, api34);
    }
    write(entry, 0x1c, upper);
    run(zoom, entry, false, top, true, api34);
    write(entry, 0x1c, local);
    write<int32_t>(event, 0x34, 1);
    run(zoom, entry, false, same_scale, true, api34);
    write<int32_t>(event, 0x34, 0);
    write<uint32_t>(event, 0x30, 0x101);
    run(zoom, entry, false, same_scale, true, api34);

    test_api33_profiles();
    test_api33_ctor();

#if defined(__ANDROID__)
    void* libui = dlopen("/system/lib64/libui.so", RTLD_NOW);
    check(libui != nullptr, "real target libui opened in isolated process");
    using Set = void (*)(void*, float, float, float, float);
    using Get = float (*)(const void*);
    auto set = reinterpret_cast<Set>(dlsym(libui, "_ZN7android2ui9Transform3setEffff"));
    auto sx = reinterpret_cast<Get>(dlsym(libui, "_ZNK7android2ui9Transform4dsdxEv"));
    auto sy = reinterpret_cast<Get>(dlsym(libui, "_ZNK7android2ui9Transform4dsdyEv"));
    check(set != nullptr && sx != nullptr && sy != nullptr, "real Transform methods resolved");
    auto native_matrix = identity();
    set(&native_matrix, 2, 3, 4, 5);
    check(native_matrix.m[0] == 2 && native_matrix.m[3] == 3
            && native_matrix.m[1] == 4 && native_matrix.m[4] == 5
            && native_matrix.type == 0x80000000u, "40-byte column-major layout matches real libui");
    check(sx(&native_matrix) == 2 && sy(&native_matrix) == 5, "real libui reads expected basis");
    dlclose(libui);
#endif
    std::printf("NativeRawInput: %d checks passed; isolated process, no system hook installed\n", checks);
    return 0;
}
