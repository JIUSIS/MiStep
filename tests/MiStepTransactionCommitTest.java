package com.jiusis.mistep;

import java.util.concurrent.Executor;

public final class MiStepTransactionCommitTest {
    public interface LegacyListener {
        void onTransactionCommitted();
    }

    public static final class LegacyTransaction {
        Executor executor;
        LegacyListener listener;

        public LegacyTransaction addTransactionCommittedListener(Executor executor, LegacyListener listener) {
            this.executor = executor;
            this.listener = listener;
            return this;
        }

        void commit() { executor.execute(listener::onTransactionCommitted); }
    }

    public static final class RunnableTransaction {
        Executor executor;
        Runnable listener;

        public RunnableTransaction addTransactionCommittedListener(Executor executor, Runnable listener) {
            this.executor = executor;
            this.listener = listener;
            return this;
        }

        void commit() { executor.execute(listener); }
    }

    public static final class UnsupportedTransaction {}

    public static void main(String[] args) {
        int[] calls = { 0 };
        int[] dispatches = { 0 };
        Executor executor = action -> {
            dispatches[0]++;
            action.run();
        };

        LegacyTransaction legacy = new LegacyTransaction();
        MiStepTransactionCommit.add(legacy, executor, () -> calls[0]++);
        check(calls[0] == 0, "legacy listener ran before commit");
        legacy.commit();
        check(calls[0] == 1 && dispatches[0] == 1, "legacy interface listener did not dispatch");

        RunnableTransaction modern = new RunnableTransaction();
        MiStepTransactionCommit.add(modern, executor, () -> calls[0]++);
        check(calls[0] == 1, "Runnable listener ran before commit");
        modern.commit();
        check(calls[0] == 2 && dispatches[0] == 2, "Runnable listener did not dispatch");

        boolean rejected = false;
        try {
            MiStepTransactionCommit.add(new UnsupportedTransaction(), executor, () -> calls[0]++);
        } catch (IllegalStateException expected) {
            rejected = expected.getMessage().contains("no compatible");
        }
        check(rejected && calls[0] == 2, "unsupported signature was not rejected safely");
        System.out.println("MiStepTransactionCommit 5");
    }

    private static void check(boolean accepted, String message) {
        if (!accepted) throw new AssertionError(message);
    }
}
