#include "elf_symbol_lookup.h"
#include "raw_dispatch_api33.h"
#include "raw_dispatch_policy.h"

#include <android/api-level.h>
#include <android/log.h>
#include <atomic>
#include <fcntl.h>
#include <jni.h>
#include <link.h>
#include <pthread.h>
#include <sys/stat.h>
#include <unistd.h>

namespace {
using Hook = int (*)(void*, void*, void**);
using OnLoaded = void (*)(const char*, void*);
struct NativeAPIEntries {
    uint32_t version;
    Hook hook_func;
    int (*unhook_func)(void*);
};

Hook hook_function;
mistep::Publish original_publish;
// arm64 的 shared_ptr 按值参数通过调用方的临时对象地址传递。
using DispatchEntryCtor = void (*)(void*, void*, int32_t, const void*, const void*, float);
DispatchEntryCtor original_api33_ctor;
std::atomic<bool> installed{false};
std::atomic<int> diagnostic_count{0};
std::atomic<int> rotation_diagnostic_count{0};
std::atomic<const mistep::EventLayout*> active_layout{nullptr};
std::atomic<int> top_diagnostic_count{0};
pthread_mutex_t config_lock = PTHREAD_MUTEX_INITIALIZER;
mistep::Zoom active_zoom;
mistep::TopInput active_top;

/** 已加载镜像读取器：地址为运行时地址，只允许落在已映射的 PT_LOAD 内。 */
bool read_loaded(void* context, uintptr_t address, void* out, size_t size) {
    const auto* info = static_cast<const dl_phdr_info*>(context);
    for (ElfW(Half) i = 0; i < info->dlpi_phnum; ++i) {
        const auto& segment = info->dlpi_phdr[i];
        if (segment.p_type != PT_LOAD) continue;
        const uintptr_t begin = info->dlpi_addr + segment.p_vaddr;
        if (address < begin || address - begin > segment.p_memsz
                || size > segment.p_memsz - (address - begin)) continue;
        std::memcpy(out, reinterpret_cast<const void*>(address), size);
        return true;
    }
    return false;
}

struct FileSource {
    int descriptor = -1;
    off_t size = 0;
};

/** 磁盘文件读取器：地址为文件偏移，越过文件长度即失败。 */
bool read_file(void* context, uintptr_t address, void* out, size_t size) {
    auto* source = static_cast<FileSource*>(context);
    if (source->descriptor < 0 || address > static_cast<uintptr_t>(source->size)) return false;
    if (size > static_cast<size_t>(source->size) - static_cast<size_t>(address)) return false;
    auto* target = static_cast<uint8_t*>(out);
    for (size_t done = 0; done < size;) {
        const ssize_t count = pread(source->descriptor, target + done, size - done,
                static_cast<off_t>(address + done));
        if (count <= 0) return false;
        done += static_cast<size_t>(count);
    }
    return true;
}

// 只匹配 android::inputdispatcher::InputDispatcher::publishMotionEvent 的 mangled 名：
// 类名（15InputDispatcher，排除同前缀的 InputPublisher）+ 方法长度前缀（18publishMotionEvent）。
const char* const kPublishTokens[] = {"15InputDispatcher", "18publishMotionEvent"};
constexpr size_t kPublishTokenCount = sizeof(kPublishTokens) / sizeof(kPublishTokens[0]);
const char* const kApi34PublishTokens[] = {
    "_ZNK7android15inputdispatcher15InputDispatcher18publishMotionEventERNS0_10ConnectionERNS0_13DispatchEntryE"
};
constexpr const char* kInputFlingerPath = "/system/lib64/libinputflinger.so";
constexpr const char* kMiInputFlingerPath = "/system_ext/lib64/libmiinputflinger.so";
const char* const kOrdinaryDispatchEntryCtor[] = {
    "_ZN7android15inputdispatcher13DispatchEntryC1ENSt3__110shared_ptrINS0_10EventEntryEEEiRKNS_2ui9TransformES9_f"
};

/**
 * 动态符号定位：先读已加载镜像的 .dynsym，再退回磁盘 .symtab/.dynsym。
 * 命中不唯一（重载/别名）时返回 false，由调用方保持纯透传。
 */
bool resolve_dynamic_publish(const dl_phdr_info* info, void** address, bool api34) {
    static_assert(sizeof(ElfW(Phdr)) == sizeof(mistep::elf::Segment),
            "program header layout must match the ELF view");
    const auto* phdrs = reinterpret_cast<const mistep::elf::Segment*>(info->dlpi_phdr);
    mistep::elf::Range exec[8];
    size_t exec_count = 0;
    mistep::elf::Header header{};
    mistep::elf::Table table{};
    const char* const* tokens = api34 ? kApi34PublishTokens : kPublishTokens;
    const size_t token_count = api34 ? 1 : kPublishTokenCount;
    mistep::elf::Reader image{&read_loaded, const_cast<dl_phdr_info*>(info)};
    if (mistep::elf::parse_header(image, info->dlpi_addr, header)
            && mistep::elf::image_table(image, info->dlpi_addr, phdrs, info->dlpi_phnum,
                    table, exec, 8, exec_count)) {
        uint64_t value = 0;
        if (mistep::elf::find_unique(image, table, tokens, token_count,
                exec, exec_count, value)) {
            *address = reinterpret_cast<void*>(info->dlpi_addr + value);
            __android_log_print(ANDROID_LOG_INFO, "MiStepRawInput",
                    "dynamic-symbol=.dynsym profile=dynamic-symbol address=%p", *address);
            return true;
        }
    }
    FileSource file;
    file.descriptor = open(kInputFlingerPath, O_RDONLY | O_CLOEXEC);
    if (file.descriptor < 0) return false;
    bool resolved = false;
    struct stat status {};
    if (fstat(file.descriptor, &status) == 0 && status.st_size > 0) {
        file.size = status.st_size;
        mistep::elf::Reader disk{&read_file, &file};
        if (mistep::elf::parse_header(disk, 0, header)
                && mistep::elf::file_table(disk, header, table, exec, 8, exec_count)) {
            uint64_t value = 0;
            if (mistep::elf::find_unique(disk, table, tokens, token_count,
                    exec, exec_count, value)) {
                *address = reinterpret_cast<void*>(info->dlpi_addr + value);
                __android_log_print(ANDROID_LOG_INFO, "MiStepRawInput",
                        "dynamic-symbol=.symtab profile=dynamic-symbol address=%p", *address);
                resolved = true;
            }
        }
    }
    close(file.descriptor);
    return resolved;
}

int replacement_publish(void* dispatcher, void* connection, void* entry) {
    const auto* layout = active_layout.load(std::memory_order_acquire);
    if (layout == nullptr) return original_publish(dispatcher, connection, entry);
    pthread_mutex_lock(&config_lock);
    const mistep::Zoom zoom = active_zoom;
    const mistep::TopInput top = active_top;
    pthread_mutex_unlock(&config_lock);
    bool remapped = false;
    bool top_remapped = false;
    const auto local = entry == nullptr ? mistep::Transform{} : mistep::read<mistep::Transform>(entry, 0x1c);
    const int result = mistep::publish(original_publish, dispatcher, connection, entry,
            zoom, *layout, &remapped, top, &top_remapped);
    if (top_remapped && top_diagnostic_count.fetch_add(1, std::memory_order_relaxed) < 6) {
        __android_log_print(ANDROID_LOG_INFO, "MiStepRawInput",
                "signed top raw inverse uid=%d scale=%f result=%d", top.uid, top.scale, result);
    }
    if (remapped && !top_remapped && diagnostic_count.fetch_add(1, std::memory_order_relaxed) < 6) {
        __android_log_print(ANDROID_LOG_INFO, "MiStepRawInput",
                "signed raw inverse display=0 scale=%f y=%f x=%f result=%d",
                zoom.scale, zoom.offset_y, zoom.offset_x, result);
    }
    if (remapped && !top_remapped && std::fabs(local.m[0]) < .01f
            && rotation_diagnostic_count.fetch_add(1, std::memory_order_relaxed) < 8) {
        __android_log_print(ANDROID_LOG_INFO, "MiStepRawInput",
                "fixed raw axes basis=%f,%f,%f,%f display=%d bounds=%dx%d",
                local.m[0],local.m[1],local.m[3],local.m[4],
                zoom.display_rotation,zoom.width,zoom.height);
    }
    return result;
}

void install_publish(void* address, const char* profile, const mistep::EventLayout* layout) {
    // Hook 安装后原函数可能马上被调用，先发布布局。
    active_layout.store(layout, std::memory_order_release);
    const int result = hook_function(address, reinterpret_cast<void*>(replacement_publish),
            reinterpret_cast<void**>(&original_publish));
    const bool ready = result == 0 && original_publish != nullptr;
    if (!ready) active_layout.store(nullptr, std::memory_order_release);
    installed.store(ready, std::memory_order_release);
    __android_log_print(ANDROID_LOG_INFO, "MiStepRawInput",
            "publish hook installed=%d result=%d profile=%s layout=%s top_uid_layout=%d",
            ready, result, profile, layout->has_target_uid ? "api35+" : "api34",
            ready && layout->has_target_uid);
}

void replacement_api33_ctor(void* entry, void* event, int32_t flags,
        const void* local, const void* raw, float global_scale) {
    original_api33_ctor(entry, event, flags, local, raw, global_scale);
    pthread_mutex_lock(&config_lock);
    const mistep::Zoom zoom = active_zoom;
    pthread_mutex_unlock(&config_lock);
    if (mistep::prepare_api33_raw(entry, zoom)
            && diagnostic_count.fetch_add(1, std::memory_order_relaxed) < 6) {
        __android_log_print(ANDROID_LOG_INFO, "MiStepRawInput",
                "api33 dispatch raw inverse display=0 scale=%f y=%f x=%f",
                zoom.scale, zoom.offset_y, zoom.offset_x);
    }
}

bool vendor_build_id(mistep::elf::BuildId& id) {
    FileSource file;
    file.descriptor = open(kMiInputFlingerPath, O_RDONLY | O_CLOEXEC);
    if (file.descriptor < 0) return false;
    struct stat status{};
    bool found = false;
    if (fstat(file.descriptor, &status) == 0 && S_ISREG(status.st_mode) && status.st_size > 0) {
        file.size = status.st_size;
        found = mistep::elf::file_build_id({&read_file, &file}, id);
    }
    close(file.descriptor);
    return found;
}

bool install_api33_ctor(const dl_phdr_info* info, int sdk) {
    mistep::elf::Reader image{&read_loaded, const_cast<dl_phdr_info*>(info)};
    mistep::elf::BuildId dispatcher{};
    bool have_id = false;
    for (ElfW(Half) i = 0; i < info->dlpi_phnum; ++i) {
        const auto& segment = info->dlpi_phdr[i];
        if (segment.p_type == PT_NOTE && segment.p_align == 4
                && mistep::elf::read_build_id_note(image, info->dlpi_addr + segment.p_vaddr,
                        segment.p_filesz, dispatcher)) {
            have_id = true;
            break;
        }
    }
    if (!have_id) return false;
    const auto* profile = mistep::api33_ctor_profile(sdk, dispatcher);
    if (profile == nullptr) return false;
    mistep::elf::BuildId vendor{};
    if (!vendor_build_id(vendor)) return false;
    const auto* phdrs = reinterpret_cast<const mistep::elf::Segment*>(info->dlpi_phdr);
    mistep::elf::Range exec[8];
    mistep::elf::Table table{};
    size_t exec_count = 0;
    uint64_t symbol = 0;
    uint32_t code[16]{};
    if (!mistep::elf::image_table(image, info->dlpi_addr, phdrs, info->dlpi_phnum,
                table, exec, 8, exec_count)
            || !mistep::elf::find_unique(image, table, kOrdinaryDispatchEntryCtor, 1,
                exec, exec_count, symbol, true)
            || !image.at(info->dlpi_addr + symbol, code)
            || !profile->matches(vendor, symbol, code)) return false;

    auto* address = reinterpret_cast<void*>(info->dlpi_addr + symbol);
    const int result = hook_function(address, reinterpret_cast<void*>(replacement_api33_ctor),
            reinterpret_cast<void**>(&original_api33_ctor));
    const bool ready = result == 0 && original_api33_ctor != nullptr;
    if (ready) active_layout.store(&mistep::kApi33CtorLayout, std::memory_order_release);
    installed.store(ready, std::memory_order_release);
    __android_log_print(ANDROID_LOG_INFO, "MiStepRawInput",
            "dispatch constructor hook installed=%d result=%d profile=%s layout=api33 top_uid_layout=0",
            ready, result, profile->name);
    return ready;
}

int find_and_hook(dl_phdr_info* info, size_t, void*) {
    if (info->dlpi_name == nullptr
            || std::strcmp(info->dlpi_name, "/system/lib64/libinputflinger.so") != 0) return 0;
    const int sdk = android_get_device_api_level();
    if (sdk == 33) {
        if (!install_api33_ctor(info, sdk))
            __android_log_print(ANDROID_LOG_WARN, "MiStepRawInput",
                    "api33 dispatch constructor unavailable; passthrough only");
        return 1;
    }
    const auto* layout = mistep::event_layout(sdk);
    if (layout == nullptr) return 1;
    struct Profile {
        uintptr_t rva;
        const char* name;
        const mistep::EventLayout* layout;
        uint32_t prologue[16];
    };
    constexpr Profile profiles[] = {{0xb2370,"xaga-os1-a14",&mistep::kApi34Layout,{
        0xfc1a0fe8,0xa900fbfd,0xf9000ffc,0xa90267fa,
        0xa9035ff8,0xa90457f6,0xa9054ff4,0x910023fd,
        0xd12603ff,0xd53bd058,0xaa0203f3,0xf9401708,
        0xaa0103f5,0xaa0003f6,0x9103e3e0,0x2a1f03e1
    }},{0x153e30,"xaga-os2-938f55e1",&mistep::kApi35Layout,{
        0xfc1a0fe8,0xa900fbfd,0xf9000ffc,0xa90267fa,
        0xa9035ff8,0xa90457f6,0xa9054ff4,0x910023fd,
        0xd12643ff,0xd53bd057,0xaa0203f4,0xf94016e8,
        0xaa0103f3,0xaa0003f6,0x910423e0,0x2a1f03e1
    }},{0x420434,"17PM-d5287b73",&mistep::kApi35Layout,{
        0xd503233f, 0xfc1a0fe8, 0xa9017bfd, 0xa90267fc,
        0xa9035ff8, 0xa90457f6, 0xa9054ff4, 0x910043fd,
        0xd12603ff, 0xf90003ff, 0xaa0203f4, 0xaa0103f3,
        0xf9400455, 0xaa0003f6, 0x910283e0, 0x2a1f03e1
    }},{0x431a70,"xaga-34df4cf5",&mistep::kApi35Layout,{
        0xd503245f,0xfc1a0fe8,0xa900fbfd,0xf9000ffc,
        0xa90267fa,0xa9035ff8,0xa90457f6,0xa9054ff4,
        0x910023fd,0xd126c3ff,0xf90003ff,0xd53bd058,
        0xf9401708,0xaa0203f4,0xaa0103f3,0xaa0003f6
    }},{0x21fc00,"xaga-os3-1ed8762e",&mistep::kApi35Layout,{
        0xfc1a0fe8,0xa900fbfd,0xf9000ffc,0xa90267fa,
        0xa9035ff8,0xa90457f6,0xa9054ff4,0x910023fd,
        0xd12643ff,0xd53bd057,0xaa0203f4,0xf94016e8,
        0xaa0103f3,0xaa0003f6,0x910423e0,0x2a1f03e1
    }}};
    for (const auto& profile : profiles) {
        if (profile.layout != layout) continue;
        const auto rva = profile.rva;
        bool executable = false;
        for (ElfW(Half) i = 0; i < info->dlpi_phnum; ++i) {
            const auto& segment = info->dlpi_phdr[i];
            if (segment.p_type == PT_LOAD && (segment.p_flags & PF_X)
                    && rva >= segment.p_vaddr
                    && rva + sizeof(profile.prologue) <= segment.p_vaddr + segment.p_memsz)
                executable = true;
        }
        if (!executable) continue;
        auto* address = reinterpret_cast<void*>(info->dlpi_addr + rva);
        if (std::memcmp(address, profile.prologue, sizeof(profile.prologue)) != 0) continue;
        install_publish(address, profile.name, layout);
        return 1;
    }
    // 其它固件按符号定位同一发布函数，布局仍由系统 API 选择。
    void* dynamic_address = nullptr;
    if (resolve_dynamic_publish(info, &dynamic_address, layout == &mistep::kApi34Layout)) {
        install_publish(dynamic_address, "dynamic-symbol", layout);
        return 1;
    }
    __android_log_print(ANDROID_LOG_WARN, "MiStepRawInput",
            "publish profile mismatch; passthrough only");
    return 1;
}

void on_loaded(const char* name, void*) {
    if (!installed.load(std::memory_order_acquire) && name != nullptr
            && std::strstr(name, "libinputflinger.so") != nullptr)
        dl_iterate_phdr(find_and_hook, nullptr);
}
}  // namespace

extern "C" __attribute__((visibility("default"), used))
OnLoaded native_init(const NativeAPIEntries* api) {
    const uid_t uid = getuid();
    if (api == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, "MiStepRawInput", "native_init api=null uid=%d", uid);
        return nullptr;
    }
    __android_log_print(ANDROID_LOG_INFO, "MiStepRawInput",
            "native_init entered uid=%d api_version=%u hook=%d", uid, api->version,
            api->hook_func != nullptr);
    if (uid != 1000 || api->hook_func == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, "MiStepRawInput",
                "native_init rejected uid=%d hook=%d", uid, api->hook_func != nullptr);
        return nullptr;
    }
    hook_function = api->hook_func;
    const int found = dl_iterate_phdr(find_and_hook, nullptr);
    if (!installed.load(std::memory_order_acquire) && found == 0) {
        __android_log_print(ANDROID_LOG_INFO, "MiStepRawInput",
                "native_init waiting for libinputflinger load");
    }
    return on_loaded;
}

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM*, void*) {
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_jiusis_mistep_NativeRawInputBridge_updateNative(JNIEnv*, jclass,
        jfloat scale, jfloat offset_y, jfloat offset_x, jint width, jint height, jint rotation) {
    pthread_mutex_lock(&config_lock);
    active_zoom = {scale, offset_y, offset_x, width, height, rotation};
    if (!(scale > 0 && scale < 1)) active_top = {};
    pthread_mutex_unlock(&config_lock);
    return installed.load(std::memory_order_acquire) ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_jiusis_mistep_NativeRawInputBridge_updateTopNative(JNIEnv*, jclass,
        jint uid, jfloat scale, jfloat left, jfloat top) {
    const auto* layout = active_layout.load(std::memory_order_acquire);
    const bool supports_top = installed.load(std::memory_order_acquire)
            && layout != nullptr && layout->has_target_uid;
    pthread_mutex_lock(&config_lock);
    active_top = supports_top
            && active_zoom.scale > 0 && active_zoom.scale < 1
            && uid >= 10000 && std::isfinite(scale) && scale > 0 && scale < 1
            && std::isfinite(left) && std::isfinite(top) && left>=0 && top>=0
            ? mistep::TopInput{uid, scale, left, top} : mistep::TopInput{};
    pthread_mutex_unlock(&config_lock);
    return supports_top ? JNI_TRUE : JNI_FALSE;
}
