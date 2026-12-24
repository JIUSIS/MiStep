package com.jiusis.mistep;

import java.util.ArrayList;
import java.util.List;

/** 内容暂存架：有界淘汰、去重、删除、清空与编码往返。 */
public final class MiStepContentShelfTest {
    private static int checks;

    private static void check(boolean value, String name) {
        if (!value) throw new AssertionError(name);
        checks++;
    }

    private static MiStepContentShelf.Entry text(String value) {
        return new MiStepContentShelf.Entry("text", value);
    }

    public static void main(String[] args) throws Exception {
        List<MiStepContentShelf.Entry> shelf = new ArrayList<>();
        shelf = MiStepContentShelf.add(shelf, text("第一条"));
        shelf = MiStepContentShelf.add(shelf, text("第二条"));
        check(shelf.size() == 2 && shelf.get(0).value().equals("第二条"),
                "newest entry comes first");
        check(shelf.get(1).value().equals("第一条"), "older entry follows");

        // 去重：同 kind + value 只保留一条并提到最前。
        shelf = MiStepContentShelf.add(shelf, text("第一条"));
        check(shelf.size() == 2 && shelf.get(0).value().equals("第一条"),
                "duplicate entry is promoted instead of duplicated");
        check(shelf.get(1).value().equals("第二条"), "the rest keeps its order");

        // 不同类型同值不算重复。
        shelf = MiStepContentShelf.add(shelf, new MiStepContentShelf.Entry("image", "第一条"));
        check(shelf.size() == 3, "same value under another kind is a distinct entry");

        // 空值拒绝。
        shelf = MiStepContentShelf.add(shelf, text(""));
        shelf = MiStepContentShelf.add(shelf, null);
        check(shelf.size() == 3, "empty or null entries are ignored");

        // 有界淘汰：超过上限只保留最新 MAX 条。
        List<MiStepContentShelf.Entry> full = new ArrayList<>();
        for (int i = 0; i < MiStepContentShelf.MAX + 5; i++) full = MiStepContentShelf.add(full, text("t" + i));
        check(full.size() == MiStepContentShelf.MAX, "shelf is bounded by MAX");
        check(full.get(0).value().equals("t" + (MiStepContentShelf.MAX + 4)), "newest survives");
        check(!full.get(full.size() - 1).value().equals("t0"), "oldest entries are evicted");

        // 删除与清空。
        List<MiStepContentShelf.Entry> removed = MiStepContentShelf.remove(shelf, 0);
        check(removed.size() == 2
                && !removed.contains(new MiStepContentShelf.Entry("image", "第一条")),
                "remove drops exactly the requested index");
        check(MiStepContentShelf.remove(shelf, 99).size() == 3, "out-of-range index keeps the shelf");
        check(MiStepContentShelf.clear().isEmpty(), "clear empties the shelf");

        // 编码往返：换行、竖线与 emoji 都不能破坏格式。
        List<MiStepContentShelf.Entry> tricky = new ArrayList<>();
        tricky = MiStepContentShelf.add(tricky, text("第一行\n第二行|带竖线😀"));
        tricky = MiStepContentShelf.add(tricky, new MiStepContentShelf.Entry("file",
                "content://com.jiusis.mistep.drag/abc"));
        String encoded = MiStepContentShelf.encodeAll(tricky);
        check(encoded.split("\n").length == 2, "each entry occupies exactly one line");
        List<MiStepContentShelf.Entry> decoded = MiStepContentShelf.decodeAll(encoded);
        check(decoded.equals(tricky), "encoded shelf round-trips exactly");
        check(MiStepContentShelf.decodeAll("").isEmpty(), "empty text decodes to an empty shelf");
        check(MiStepContentShelf.decodeAll(null).isEmpty(), "null text decodes to an empty shelf");
        check(MiStepContentShelf.decodeAll("broken-line\n" + encoded).size() == 2,
                "malformed lines are skipped without losing the rest");

        // 编码必须与输入无关地稳定（顺序、内容一致）。
        check(MiStepContentShelf.encodeAll(tricky).equals(MiStepContentShelf.encodeAll(decoded)),
                "encode is stable for equal shelves");

        byte[] source = new byte[24_010];
        new java.util.Random(34).nextBytes(source);
        var copy = new java.io.ByteArrayOutputStream();
        long bytes = MiStepContentShelf.copyBounded(new java.io.ByteArrayInputStream(source),
                copy, source.length);
        check(bytes == source.length && java.util.Arrays.equals(copy.toByteArray(), source),
                "archiving bytes keeps the original file across buffer boundaries");
        copy.reset();
        try {
            MiStepContentShelf.copyBounded(new java.io.ByteArrayInputStream(source), copy, 10_000);
            throw new AssertionError("oversized shelf copy accepted");
        } catch (java.io.IOException expected) {
            check(copy.size() <= 10_000, "oversized copy never exceeds its quota");
        }
        try {
            MiStepContentShelf.copyBounded(new java.io.ByteArrayInputStream(new byte[0]), copy, 64);
            throw new AssertionError("empty shelf copy accepted");
        } catch (java.io.IOException expected) {
            check(true, "unreadable zero-byte file cannot be archived");
        }
        System.out.println("MiStepContentShelf: " + checks + " checks passed");
    }
}
