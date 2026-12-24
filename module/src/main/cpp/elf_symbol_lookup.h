#pragma once

// 纯 C++（不含 Android/内核头）的 ELF64 小端符号定位。
// 运行时用于 libinputflinger.so 的 .dynsym / .symtab，离线单测用同一套代码读内存镜像。
// 只做最小必要校验：ELF 标识、节/段边界、符号类型与可执行段范围。

#include <cstddef>
#include <cstdint>
#include <cstring>

namespace mistep {
namespace elf {

constexpr uint8_t kClass64 = 2;
constexpr uint8_t kDataLsb = 1;
constexpr uint16_t kTypeDyn = 3;
constexpr uint16_t kSectionSymtab = 2;
constexpr uint16_t kSectionDynsym = 11;
constexpr uint32_t kSegmentLoad = 1;
constexpr uint32_t kSegmentDynamic = 2;
constexpr uint32_t kSegmentNote = 4;
constexpr uint32_t kSegmentExec = 1;
constexpr uint16_t kMachineAarch64 = 183;
constexpr int64_t kTagHash = 4;
constexpr int64_t kTagStrtab = 5;
constexpr int64_t kTagSymtab = 6;
constexpr int64_t kTagStrsz = 10;
constexpr int64_t kTagGnuHash = 0x6ffffef5;
constexpr uint8_t kSymbolFunc = 2;
constexpr uint16_t kSectionUndef = 0;
/** 单次扫描的符号上限，避免异常节大小导致长时间循环。 */
constexpr size_t kMaxSymbols = 262144;
constexpr size_t kMaxNameBytes = 512;

struct Header {
    uint8_t ident[16];
    uint16_t type, machine;
    uint32_t version;
    uint64_t entry, phoff, shoff;
    uint32_t flags;
    uint16_t ehsize, phentsize, phnum, shentsize, shnum, shstrndx;
};

struct Segment {
    uint32_t type, flags;
    uint64_t offset, vaddr, paddr, filesz, memsz, align;
};

struct Section {
    uint32_t name, type;
    uint64_t flags, addr, offset, size;
    uint32_t link, info;
    uint64_t addralign, entsize;
};

struct Symbol {
    uint32_t name;
    uint8_t info, other;
    uint16_t shndx;
    uint64_t value, size;
};

struct Dynamic {
    int64_t tag, value;
};

static_assert(sizeof(Header) == 64, "ELF64 header layout");
static_assert(sizeof(Segment) == 56, "ELF64 program header layout");
static_assert(sizeof(Section) == 64, "ELF64 section header layout");
static_assert(sizeof(Symbol) == 24, "ELF64 symbol layout");
static_assert(sizeof(Dynamic) == 16, "ELF64 dynamic entry layout");

/** 可执行地址区间（链接时虚拟地址空间）。 */
struct Range {
    uint64_t begin = 0, end = 0;
    bool contains(uint64_t value) const { return value >= begin && value < end; }
};

/** 符号表位置。symtab/strtab 使用“读取空间”地址：内存镜像=运行时地址，磁盘文件=文件偏移。 */
struct Table {
    uintptr_t symtab = 0, strtab = 0;
    size_t count = 0, strsz = 0;
    bool valid() const { return symtab != 0 && strtab != 0 && count != 0 && strsz != 0; }
};

/** 读取器：把 address 空间的 size 字节读入 out；越界必须返回 false。 */
struct Reader {
    bool (*read)(void* context, uintptr_t address, void* out, size_t size);
    void* context;
    bool get(uintptr_t address, void* out, size_t size) const {
        return read != nullptr && read(context, address, out, size);
    }
    template <typename T>
    bool at(uintptr_t address, T& value) const {
        return get(address, &value, sizeof(T));
    }
};

inline bool parse_header(const Reader& reader, uintptr_t origin, Header& header) {
    if (!reader.at(origin, header)) return false;
    if (std::memcmp(header.ident, "\x7f" "ELF", 4) != 0) return false;
    if (header.ident[4] != kClass64 || header.ident[5] != kDataLsb) return false;
    if (header.phentsize != sizeof(Segment) || header.phnum == 0) return false;
    return true;
}

using BuildId = uint8_t[16];

inline bool read_build_id_note(const Reader& reader, uintptr_t address, size_t size, BuildId& id) {
    if (size > 4096 || address > UINTPTR_MAX - size) return false;
    for (size_t offset = 0; size - offset >= 12;) {
        uint32_t note[3]{};
        if (!reader.at(address + offset, note)) return false;
        offset += sizeof(note);
        if (note[0] > size - offset || note[1] > size - offset) return false;
        const size_t name = (static_cast<size_t>(note[0]) + 3u) & ~size_t{3};
        const size_t desc = (static_cast<size_t>(note[1]) + 3u) & ~size_t{3};
        if (name + desc > size - offset) return false;
        if (note[0] == 4 && note[1] == sizeof(id) && note[2] == 3) {
            char owner[4]{};
            if (!reader.at(address + offset, owner)) return false;
            if (std::memcmp(owner, "GNU", 4) == 0)
                return reader.at(address + offset + name, id);
        }
        offset += name + desc;
    }
    return false;
}

inline bool file_build_id(const Reader& reader, BuildId& id) {
    Header header{};
    if (!parse_header(reader, 0, header) || header.type != kTypeDyn
            || header.machine != kMachineAarch64 || header.phnum > 128
            || header.phoff > UINTPTR_MAX - header.phnum * sizeof(Segment)) return false;
    for (size_t i = 0; i < header.phnum; ++i) {
        Segment segment{};
        if (!reader.at(header.phoff + i * sizeof(segment), segment)) return false;
        if (segment.type == kSegmentNote && segment.align == 4
                && read_build_id_note(reader, segment.offset, segment.filesz, id)) return true;
    }
    return false;
}

/**
 * 用 DT_GNU_HASH 精确计算符号个数：取所有桶链尾（低位置 1）的最大下标 + 1。
 * 真实的 Android 库只带 GNU_HASH，且 .dynsym 与 .dynstr 之间常夹着别的节，
 * 因此这里必须按哈希表精确计数，不能用表间距推断。
 */
inline bool gnu_hash_count(const Reader& reader, uintptr_t address, size_t& count) {
    // 头四字：nbuckets、symoffset、bloom_size、bloom_shift。
    uint32_t header[4] = {0, 0, 0, 0};
    if (!reader.get(address, header, sizeof(header))) return false;
    const uint32_t buckets = header[0], symoffset = header[1], bloom = header[2];
    if (buckets == 0 || buckets > kMaxSymbols || bloom > kMaxSymbols) return false;
    const uintptr_t bucketsAt = address + sizeof(header) + static_cast<uintptr_t>(bloom) * sizeof(uint64_t);
    const uintptr_t chainsAt = bucketsAt + static_cast<uintptr_t>(buckets) * sizeof(uint32_t);
    size_t last = 0;
    bool any = false;
    for (uint32_t i = 0; i < buckets; ++i) {
        uint32_t start = 0;
        if (!reader.get(bucketsAt + static_cast<uintptr_t>(i) * sizeof(uint32_t), &start, sizeof(start)))
            return false;
        if (start < symoffset) continue;
        uint32_t index = start;
        for (;;) {
            uint32_t value = 0;
            if (!reader.get(chainsAt + static_cast<uintptr_t>(index - symoffset) * sizeof(uint32_t),
                    &value, sizeof(value))) return false;
            any = true;
            if ((value & 1u) != 0) break;
            if (++index >= kMaxSymbols) return false;
        }
        if (index > last) last = index;
    }
    if (!any) return false;
    count = last + 1;
    return true;
}

/**
 * 已加载镜像：用程序头里的 PT_DYNAMIC 找 .dynsym/.dynstr。
 * phdrs 直接取 dl_iterate_phdr 提供的内存表，避免再用文件偏移换算。
 * 符号个数优先取 DT_HASH 的 nchain，其次按 DT_GNU_HASH 精确计数；
 * 只有两表恰好首尾相接（间距为符号表项整数倍）时才用间距推断，避免越界扫描其它节。
 */
inline bool image_table(const Reader& reader, uintptr_t base, const Segment* phdrs, size_t phnum,
        Table& table, Range* exec, size_t execCapacity, size_t& execCount) {
    execCount = 0;
    uint64_t symtab = 0, strtab = 0, strsz = 0, hash = 0, gnuHash = 0;
    uint64_t loadEnd = 0;
    bool dynamicSeen = false;
    for (size_t i = 0; i < phnum; ++i) {
        const Segment& segment = phdrs[i];
        if (segment.type == kSegmentLoad) {
            if ((segment.flags & kSegmentExec) != 0 && execCount < execCapacity) {
                exec[execCount].begin = segment.vaddr;
                exec[execCount].end = segment.vaddr + segment.memsz;
                ++execCount;
            }
            if (segment.vaddr == 0) loadEnd = segment.vaddr + segment.memsz;
        } else if (segment.type == kSegmentDynamic) {
            dynamicSeen = true;
            for (size_t entry = 0; entry < segment.memsz / sizeof(Dynamic); ++entry) {
                Dynamic dynamic{};
                if (!reader.at(base + segment.vaddr + entry * sizeof(Dynamic), dynamic)) break;
                if (dynamic.tag == 0) break;
                if (dynamic.tag == kTagSymtab) symtab = static_cast<uint64_t>(dynamic.value);
                else if (dynamic.tag == kTagStrtab) strtab = static_cast<uint64_t>(dynamic.value);
                else if (dynamic.tag == kTagStrsz) strsz = static_cast<uint64_t>(dynamic.value);
                else if (dynamic.tag == kTagHash) hash = static_cast<uint64_t>(dynamic.value);
                else if (dynamic.tag == kTagGnuHash) gnuHash = static_cast<uint64_t>(dynamic.value);
            }
        }
    }
    if (!dynamicSeen || symtab == 0 || strtab == 0) return false;

    size_t count = 0;
    if (hash != 0) {
        uint32_t words[2] = {0, 0};
        if (reader.get(base + hash, words, sizeof(words)) && words[1] != 0) count = words[1];
    }
    if (count == 0 && gnuHash != 0)
        gnu_hash_count(reader, static_cast<uintptr_t>(base + gnuHash), count);
    // 仅在两表首尾相接时用间距推断；否则宁可失败交给磁盘节头表的精确大小。
    if (count == 0 && strtab > symtab && (strtab - symtab) % sizeof(Symbol) == 0)
        count = static_cast<size_t>((strtab - symtab) / sizeof(Symbol));
    if (loadEnd > symtab) {
        const size_t available = static_cast<size_t>((loadEnd - symtab) / sizeof(Symbol));
        if (count > available) count = available;
    }
    if (count == 0 || count > kMaxSymbols) return false;

    table.symtab = static_cast<uintptr_t>(base + symtab);
    table.strtab = static_cast<uintptr_t>(base + strtab);
    table.count = count;
    table.strsz = strsz != 0 ? static_cast<size_t>(strsz) : static_cast<size_t>(strtab - symtab);
    return table.valid();
}

/** 磁盘文件：从节头表取 .symtab（优先）或 .dynsym，符号值仍是链接时虚拟地址。 */
inline bool file_table(const Reader& reader, const Header& header, Table& table,
        Range* exec, size_t execCapacity, size_t& execCount) {
    execCount = 0;
    if (header.shoff == 0 || header.shnum == 0 || header.shentsize != sizeof(Section)) return false;
    if (header.shnum > 4096) return false;
    for (uint16_t i = 0; i < header.phnum; ++i) {
        Segment segment{};
        if (!reader.at(header.phoff + static_cast<uintptr_t>(i) * sizeof(Segment), segment)) return false;
        if (segment.type != kSegmentLoad || (segment.flags & kSegmentExec) == 0) continue;
        if (execCount >= execCapacity) break;
        exec[execCount].begin = segment.vaddr;
        exec[execCount].end = segment.vaddr + segment.memsz;
        ++execCount;
    }
    Section chosen{};
    Section chosenStrings{};
    bool found = false;
    for (uint16_t pass = 0; pass < 2 && !found; ++pass) {
        const uint16_t wanted = pass == 0 ? kSectionSymtab : kSectionDynsym;
        for (uint16_t i = 0; i < header.shnum; ++i) {
            Section section{};
            if (!reader.at(header.shoff + static_cast<uintptr_t>(i) * sizeof(Section), section)) return false;
            if (section.type != wanted) continue;
            if (section.entsize != sizeof(Symbol) || section.size < sizeof(Symbol)) continue;
            if (section.link >= header.shnum) continue;
            Section strings{};
            if (!reader.at(header.shoff + static_cast<uintptr_t>(section.link) * sizeof(Section), strings)) continue;
            if (strings.type == 0 || strings.size == 0) continue;
            chosen = section;
            chosenStrings = strings;
            found = true;
            break;
        }
    }
    if (!found) return false;
    const size_t count = static_cast<size_t>(chosen.size / sizeof(Symbol));
    if (count == 0 || count > kMaxSymbols) return false;
    table.symtab = static_cast<uintptr_t>(chosen.offset);
    table.strtab = static_cast<uintptr_t>(chosenStrings.offset);
    table.count = count;
    table.strsz = static_cast<size_t>(chosenStrings.size);
    return table.valid();
}

inline bool name_contains(const char* name, const char* const* needles, size_t needleCount) {
    if (name == nullptr || needleCount == 0) return false;
    for (size_t i = 0; i < needleCount; ++i) {
        if (needles[i] == nullptr || std::strstr(name, needles[i]) == nullptr) return false;
    }
    return true;
}

/**
 * 在符号表中查找唯一命中的函数。
 * 只接受：函数类型、已定义、位于可执行段内；多个不同地址命中视为重载歧义并拒绝。
 */
inline bool find_unique(const Reader& reader, const Table& table,
        const char* const* needles, size_t needleCount,
        const Range* exec, size_t execCount, uint64_t& address, bool exactName = false) {
    if (!table.valid() || execCount == 0) return false;
    bool matched = false;
    for (size_t index = 0; index < table.count; ++index) {
        Symbol symbol{};
        if (!reader.at(table.symtab + index * sizeof(Symbol), symbol)) return false;
        if (symbol.shndx == kSectionUndef || symbol.value == 0) continue;
        if ((symbol.info & 0xf) != kSymbolFunc) continue;
        if (symbol.name >= table.strsz) continue;
        bool executable = false;
        for (size_t i = 0; i < execCount; ++i)
            if (exec[i].contains(symbol.value)) { executable = true; break; }
        if (!executable) continue;
        char name[kMaxNameBytes];
        size_t length = 0;
        for (; length + 1 < sizeof(name); ++length) {
            char value = 0;
            if (!reader.get(table.strtab + symbol.name + length, &value, 1)) break;
            name[length] = value;
            if (value == '\0') break;
        }
        name[length] = '\0';
        if (exactName) {
            if (needleCount != 1 || needles[0] == nullptr || std::strcmp(name, needles[0]) != 0)
                continue;
        } else if (!name_contains(name, needles, needleCount)) continue;
        if (!matched) {
            matched = true;
            address = symbol.value;
        } else if (address != symbol.value) {
            return false;  // 重载/别名歧义：保持纯透传，不猜。
        }
    }
    return matched;
}

}  // namespace elf
}  // namespace mistep
