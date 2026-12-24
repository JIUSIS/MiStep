package com.jiusis.mistep;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.concurrent.Executor;

/** Adapts the committed-listener signature used by the framework at runtime. */
final class MiStepTransactionCommit {
    private MiStepTransactionCommit() {}

    /** 读取 SurfaceControl.Transaction 事务标识：Android 14+ 优先 getId()，Android 13 回退至非零 mNativeObject。 */
    static long transactionId(Object transaction) {
        if (transaction == null) return 0L;
        try {
            Method getId = transaction.getClass().getMethod("getId");
            Object id = getId.invoke(transaction);
            if (id instanceof Number) {
                long value = ((Number) id).longValue();
                if (value != 0L) return value;
            }
        } catch (NoSuchMethodException absent) {
            // Android 13 (API 33) 尚未提供 Transaction.getId()，改读原生 mNativeObject。
        } catch (ReflectiveOperationException ignored) { }
        for (Class<?> c = transaction.getClass(); c != null; c = c.getSuperclass()) {
            try {
                java.lang.reflect.Field nativePtr = c.getDeclaredField("mNativeObject");
                nativePtr.setAccessible(true);
                long ptr = nativePtr.getLong(transaction);
                if (ptr != 0L) return ptr;
            } catch (NoSuchFieldException ignored) {
            } catch (ReflectiveOperationException ignored) { break; }
        }
        return 0L;
    }

    static void add(Object transaction, Executor executor, Runnable completion) {
        if (transaction == null || executor == null || completion == null)
            throw new IllegalArgumentException("transaction commit listener");

        Method runnableMethod = null;
        Method interfaceMethod = null;
        Class<?> listenerType = null;
        for (Method method : transaction.getClass().getMethods()) {
            if (!"addTransactionCommittedListener".equals(method.getName())) continue;
            Class<?>[] parameters = method.getParameterTypes();
            if (parameters.length != 2 || !parameters[0].isInstance(executor)) continue;
            if (parameters[1] == Runnable.class) {
                runnableMethod = method;
            } else if (isCommitListener(parameters[1])) {
                interfaceMethod = method;
                listenerType = parameters[1];
            }
        }

        if (runnableMethod != null) {
            invoke(runnableMethod, transaction, executor, completion);
            return;
        }
        if (interfaceMethod == null)
            throw new IllegalStateException("no compatible addTransactionCommittedListener signature");

        Class<?> callbackType = listenerType;
        Object listener = Proxy.newProxyInstance(callbackType.getClassLoader(),
                new Class<?>[] { callbackType }, (proxy, method, args) -> {
                    if ("onTransactionCommitted".equals(method.getName())
                            && method.getParameterCount() == 0) {
                        completion.run();
                        return null;
                    }
                    if ("toString".equals(method.getName())) return "MiStepTransactionCommit";
                    if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
                    if ("equals".equals(method.getName()))
                        return args != null && args.length == 1 && proxy == args[0];
                    return null;
                });
        invoke(interfaceMethod, transaction, executor, listener);
    }

    private static boolean isCommitListener(Class<?> type) {
        if (!type.isInterface()) return false;
        for (Method method : type.getMethods()) {
            if (Modifier.isAbstract(method.getModifiers())
                    && "onTransactionCommitted".equals(method.getName())
                    && method.getParameterCount() == 0
                    && method.getReturnType() == void.class) return true;
        }
        return false;
    }

    private static void invoke(Method method, Object receiver, Object executor, Object listener) {
        try {
            method.invoke(receiver, executor, listener);
        } catch (InvocationTargetException error) {
            Throwable cause = error.getCause();
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw new IllegalStateException("transaction commit listener failed", cause);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("transaction commit listener unavailable", error);
        }
    }
}
