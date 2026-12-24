// 离线单测：ELF 符号定位（内存镜像 + 磁盘文件），不依赖设备。
// 用宿主 g++/clang++ 编译运行；构建脚本在 NDK 下也做一次 ARM64 编译校验。

#include "../module/src/main/cpp/elf_symbol_lookup.h"

#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <utility>
#include <vector>

namespace {

int checks;

void check(bool ok, const char* name) {
    if (!ok) {
        std::fprintf(stderr, "FAIL: %s\n", name);
        std::exit(1);
    }
    ++checks;
}

// 与运行时一致的特征词：类名长度前缀 + 方法名长度前缀。
const char* const kPublishTokens[] = {"15InputDispatcher", "18publishMotionEvent"};
constexpr size_t kPublishTokenCount = 2;

// 四台真机导出的真实形态。
const char* kTarget =
        "_ZNK7android15inputdispatcher15InputDispatcher18publishMotionEventERNS0_10ConnectionE"
        "RNS0_13DispatchEntryE";
const char* kPublisherDecoy =
        "_ZNK7android15inputdispatcher14InputPublisher18publishMotionEventERNS0_10ConnectionE";
const char* kOverloadDecoy =
        "_ZNK7android15inputdispatcher15InputDispatcher18publishMotionEventEv";

struct Image {
    std::vector<uint8_t> bytes;
    explicit Image(size_t size) : bytes(size, 0) {}
    template <typename T> void put(size_t offset, const T& value) {
        std::memcpy(bytes.data() + offset, &value, sizeof(T));
    }
    void write(size_t offset, const void* data, size_t size) {
        std::memcpy(bytes.data() + offset, data, size);
    }
};

bool read_memory(void* context, uintptr_t address, void* out, size_t size) {
    const auto* image = static_cast<const Image*>(context);
    if (address > image->bytes.size() || size > image->bytes.size() - address) return false;
    std::memcpy(out, image->bytes.data() + address, size);
    return true;
}

mistep::elf::Header header(uint16_t phnum, uint64_t phoff) {
    mistep::elf::Header value{};
    const char ident[8] = {'\x7f', 'E', 'L', 'F', 2, 1, 1, 0};
    std::memcpy(value.ident, ident, sizeof(ident));
    value.type = mistep::elf::kTypeDyn;
    value.machine = 183;  // AArch64
    value.version = 1;
    value.phoff = phoff;
    value.ehsize = sizeof(mistep::elf::Header);
    value.phentsize = sizeof(mistep::elf::Segment);
    value.phnum = phnum;
    value.shentsize = sizeof(mistep::elf::Section);
    return value;
}

mistep::elf::Segment load(uint64_t vaddr, uint64_t offset, uint64_t size, uint32_t flags) {
    mistep::elf::Segment segment{};
    segment.type = mistep::elf::kSegmentLoad;
    segment.flags = flags;
    segment.offset = offset;
    segment.vaddr = vaddr;
    segment.filesz = size;
    segment.memsz = size;
    segment.align = 0x1000;
    return segment;
}

struct SymbolSpec {
    const char* name;
    uint64_t value;
    uint16_t section;
};

struct Layout {
    bool gnuHash = false;
    bool legacyHash = false;
    size_t paddingAfterSymbols = 0;  // 模拟 .dynsym 与 .dynstr 之间夹着的其它节
};

struct Built {
    size_t symbolCount = 0;
    size_t symtabOffset = 0;
    size_t strtabOffset = 0;
    Image image;
    explicit Built(size_t size) : image(size) {}
};

/** 构造带 3 个程序头、可选 GNU_HASH/legacy HASH 的内存镜像。 */
Built build(const std::vector<SymbolSpec>& symbols, const Layout& layout) {
    const size_t phoff = sizeof(mistep::elf::Header);
    const size_t phnum = 3;
    const size_t dynamicOffset = 0x200;
    const size_t gnuHashOffset = 0x280;
    const size_t symtabOffset = 0x300;
    const size_t symbolCount = 1 + symbols.size();
    const size_t strtabOffset = symtabOffset + 24 * symbolCount + layout.paddingAfterSymbols;
    Built built(strtabOffset + 0x300);
    Image& image = built.image;
    image.put(0, header(static_cast<uint16_t>(phnum), phoff));
    image.put(phoff, load(0, 0, image.bytes.size(), 6));
    image.put(phoff + sizeof(mistep::elf::Segment), load(0x200000, 0x200000, 0x1000, 5));
    mistep::elf::Segment dynamic = load(dynamicOffset, dynamicOffset, 0x60, 6);
    dynamic.type = mistep::elf::kSegmentDynamic;
    image.put(phoff + 2 * sizeof(mistep::elf::Segment), dynamic);

    // 名字表：0 号是空串，随后依次写入每个符号名。
    size_t nameCursor = 1;
    std::vector<uint32_t> nameOffsets;
    for (const auto& symbol : symbols) {
        nameOffsets.push_back(static_cast<uint32_t>(nameCursor));
        const size_t length = std::strlen(symbol.name) + 1;
        image.write(strtabOffset + nameCursor, symbol.name, length);
        nameCursor += length;
    }
    for (size_t i = 0; i < symbols.size(); ++i) {
        mistep::elf::Symbol symbol{};
        symbol.name = nameOffsets[i];
        symbol.info = static_cast<uint8_t>((1 << 4) | mistep::elf::kSymbolFunc);
        symbol.shndx = symbols[i].section;
        symbol.value = symbols[i].value;
        image.put(symtabOffset + (i + 1) * sizeof(mistep::elf::Symbol), symbol);
    }

    // GNU_HASH：一个桶、一条链；最后一项低位置 1 表示链尾。
    if (layout.gnuHash) {
        uint32_t gnuHeader[4] = {1, 1, 1, 0};  // nbuckets=1 symoffset=1 bloom_size=1 bloom_shift=0
        image.write(gnuHashOffset, gnuHeader, sizeof(gnuHeader));
        uint64_t bloom = 0;
        image.put(gnuHashOffset + sizeof(gnuHeader), bloom);
        uint32_t bucket = 1;
        image.put(gnuHashOffset + sizeof(gnuHeader) + sizeof(bloom), bucket);
        const size_t chainsAt = gnuHashOffset + sizeof(gnuHeader) + sizeof(bloom) + sizeof(uint32_t);
        for (size_t i = 0; i + 1 < symbolCount; ++i) {
            uint32_t value = i + 2 == symbolCount ? 1u : 0u;
            image.put(chainsAt + i * sizeof(uint32_t), value);
        }
    }

    mistep::elf::Dynamic entries[6]{};
    size_t entry = 0;
    entries[entry].tag = mistep::elf::kTagSymtab;
    entries[entry++].value = static_cast<int64_t>(symtabOffset);
    entries[entry].tag = mistep::elf::kTagStrtab;
    entries[entry++].value = static_cast<int64_t>(strtabOffset);
    entries[entry].tag = mistep::elf::kTagStrsz;
    entries[entry++].value = static_cast<int64_t>(nameCursor);
    if (layout.gnuHash) {
        entries[entry].tag = mistep::elf::kTagGnuHash;
        entries[entry++].value = static_cast<int64_t>(gnuHashOffset);
    }
    if (layout.legacyHash) {
        entries[entry].tag = mistep::elf::kTagHash;
        entries[entry++].value = static_cast<int64_t>(symtabOffset);
    }
    image.write(dynamicOffset, entries, sizeof(entries));

    built.symbolCount = symbolCount;
    built.symtabOffset = symtabOffset;
    built.strtabOffset = strtabOffset;
    return built;
}

bool lookup(Built& built, uint64_t& value, size_t* execCountOut = nullptr) {
    mistep::elf::Reader reader{&read_memory, &built.image};
    mistep::elf::Range exec[8];
    size_t execCount = 0;
    mistep::elf::Table table{};
    if (!mistep::elf::image_table(reader, 0, reinterpret_cast<const mistep::elf::Segment*>(
            built.image.bytes.data() + sizeof(mistep::elf::Header)), 3, table, exec, 8, execCount))
        return false;
    if (execCountOut) *execCountOut = execCount;
    return mistep::elf::find_unique(reader, table, kPublishTokens, kPublishTokenCount,
            exec, execCount, value);
}

/** GNU_HASH + .dynsym/.dynstr 之间夹着填充节：必须精确计数并命中。 */
void testGnuHashPaddedLayout() {
    Layout layout;
    layout.gnuHash = true;
    layout.paddingAfterSymbols = 8;  // 间距不是 24 的整数倍
    Built built = build({{kTarget, 0x200010, 1}, {kPublisherDecoy, 0x200020, 1}}, layout);
    check((built.strtabOffset - built.symtabOffset) % 24 != 0,
            "padded layout breaks the symbol-spacing assumption");
    mistep::elf::Reader reader{&read_memory, &built.image};
    mistep::elf::Range exec[8];
    size_t execCount = 0;
    mistep::elf::Table table{};
    check(mistep::elf::image_table(reader, 0, reinterpret_cast<const mistep::elf::Segment*>(
            built.image.bytes.data() + sizeof(mistep::elf::Header)), 3, table, exec, 8, execCount),
            "GNU hash resolves the exact symbol count");
    check(table.count == built.symbolCount, "symbol count comes from DT_GNU_HASH, not table spacing");
    uint64_t value = 0;
    check(mistep::elf::find_unique(reader, table, kPublishTokens, kPublishTokenCount,
            exec, execCount, value), "padded GNU-hash image resolves the publish symbol");
    check(value == 0x200010, "padded GNU-hash image resolves the expected address");
    check(!mistep::elf::find_unique(reader, table, kPublishTokens, kPublishTokenCount,
            exec, execCount, value) || value != 0x200020,
            "InputPublisher decoy is not selected");
}

/** 没有哈希表且两表不连续：宁可失败，也不能越界扫描非符号节。 */
void testPaddedWithoutHashRejected() {
    Layout layout;
    layout.paddingAfterSymbols = 8;
    Built built = build({{kTarget, 0x200010, 1}}, layout);
    mistep::elf::Reader reader{&read_memory, &built.image};
    mistep::elf::Range exec[8];
    size_t execCount = 0;
    mistep::elf::Table table{};
    check(!mistep::elf::image_table(reader, 0, reinterpret_cast<const mistep::elf::Segment*>(
            built.image.bytes.data() + sizeof(mistep::elf::Header)), 3, table, exec, 8, execCount),
            "padded table without hash is refused instead of scanned out of bounds");
}

/** 紧凑布局（间距恰为整数倍）仍然可用，保持旧路径兼容。 */
void testCompactLayoutStillWorks() {
    Built built = build({{kTarget, 0x200010, 1}, {kPublisherDecoy, 0x200020, 1}}, Layout{});
    uint64_t value = 0;
    check(lookup(built, value), "compact image resolves through the spacing fallback");
    check(value == 0x200010, "compact image resolves the expected address");
}

/** 两个已定义重载：地址不唯一，必须放弃。 */
void testAmbiguity() {
    Layout layout;
    layout.gnuHash = true;
    Built built = build({{kTarget, 0x200010, 1}, {kOverloadDecoy, 0x200040, 1}}, layout);
    uint64_t value = 0;
    check(!lookup(built, value), "two defined overloads stay unresolved");
}

/** 未定义符号与段外地址不得遮挡唯一命中。 */
void testUndefinedAndNonExec() {
    Layout layout;
    layout.gnuHash = true;
    Built undefined = build({{kTarget, 0x200010, 1}, {kOverloadDecoy, 0x200050, 0}}, layout);
    uint64_t value = 0;
    check(lookup(undefined, value) && value == 0x200010,
            "undefined duplicate does not shadow the defined symbol");
    Built outside = build({{kTarget, 0x200010, 1}, {kOverloadDecoy, 0x900000, 1}}, layout);
    check(lookup(outside, value) && value == 0x200010,
            "symbol outside executable segments is ignored");
}

void testBadHeader() {
    Image image(0x100);
    image.bytes[0] = 'M';  // 非 ELF
    mistep::elf::Reader reader{&read_memory, &image};
    mistep::elf::Header elf{};
    check(!mistep::elf::parse_header(reader, 0, elf), "non-ELF image rejected");
}

// ---- 磁盘文件路径：节头表里的 .symtab/.strtab ----

struct File {
    FILE* handle = nullptr;
    long size = 0;
};

bool read_disk(void* context, uintptr_t address, void* out, size_t size) {
    auto* file = static_cast<File*>(context);
    if (file->handle == nullptr || address > static_cast<uintptr_t>(file->size)) return false;
    if (size > static_cast<size_t>(file->size) - static_cast<size_t>(address)) return false;
    if (std::fseek(file->handle, static_cast<long>(address), SEEK_SET) != 0) return false;
    return std::fread(out, 1, size, file->handle) == size;
}

void testFileTable() {
    const size_t phoff = sizeof(mistep::elf::Header);
    const size_t symbols = 0x400;
    const size_t names = 0x400 + 24 * 2;
    const size_t shoff = 0x800;
    Image image(shoff + 3 * sizeof(mistep::elf::Section));
    mistep::elf::Header elf = header(1, phoff);
    elf.shoff = shoff;
    elf.shnum = 2;
    image.put(0, elf);
    image.put(phoff, load(0x200000, 0x200000, 0x1000, 5));

    const size_t targetName = 1;
    std::memcpy(image.bytes.data() + names + targetName, kTarget, std::strlen(kTarget) + 1);
    mistep::elf::Symbol symbol{};
    symbol.name = static_cast<uint32_t>(targetName);
    symbol.info = static_cast<uint8_t>((1 << 4) | mistep::elf::kSymbolFunc);
    symbol.shndx = 1;
    symbol.value = 0x200080;
    image.put(symbols + sizeof(mistep::elf::Symbol), symbol);

    mistep::elf::Section symtab{};
    symtab.type = mistep::elf::kSectionSymtab;
    symtab.offset = symbols;
    symtab.size = 2 * sizeof(mistep::elf::Symbol);
    symtab.entsize = sizeof(mistep::elf::Symbol);
    symtab.link = 1;
    image.put(shoff, symtab);
    mistep::elf::Section strtab{};
    strtab.type = 3;  // SHT_STRTAB
    strtab.offset = names;
    strtab.size = std::strlen(kTarget) + 2;
    image.put(shoff + sizeof(mistep::elf::Section), strtab);

    const char* path = "native-symbol-test.elf";
    FILE* out = std::fopen(path, "wb");
    check(out != nullptr, "temporary ELF created");
    std::fwrite(image.bytes.data(), 1, image.bytes.size(), out);
    std::fclose(out);

    File file;
    file.handle = std::fopen(path, "rb");
    check(file.handle != nullptr, "temporary ELF reopened");
    std::fseek(file.handle, 0, SEEK_END);
    file.size = std::ftell(file.handle);
    mistep::elf::Reader reader{&read_disk, &file};
    mistep::elf::Header parsed{};
    check(mistep::elf::parse_header(reader, 0, parsed), "file header parsed");
    mistep::elf::Range exec[8];
    size_t execCount = 0;
    mistep::elf::Table table{};
    check(mistep::elf::file_table(reader, parsed, table, exec, 8, execCount), "file .symtab resolved");
    check(execCount == 1, "file executable segment");
    uint64_t value = 0;
    check(mistep::elf::find_unique(reader, table, kPublishTokens, kPublishTokenCount, exec, execCount, value),
            "file symbol resolved");
    check(value == 0x200080, "file symbol address");
    std::fclose(file.handle);
    std::remove(path);
}

}  // namespace

int main() {
    testGnuHashPaddedLayout();
    testPaddedWithoutHashRejected();
    testCompactLayoutStillWorks();
    testAmbiguity();
    testUndefinedAndNonExec();
    testBadHeader();
    testFileTable();
    std::printf("NativeElfSymbols: %d checks passed\n", checks);
    return 0;
}
