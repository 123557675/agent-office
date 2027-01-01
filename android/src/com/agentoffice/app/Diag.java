package com.agentoffice.app;

/**
 * Tiny logging facade so core classes (OfficeService) stay free of Android imports
 * and can still be exercised by the JVM unit tests. Callers must never pass raw
 * bridge payloads, API keys or config values into these methods.
 */
final class Diag {
    static final int INFO = 1;
    static final int WARN = 2;
    static final int ERROR = 3;

    interface Sink {
        void log(int level, String tag, String msg, Throwable t);
    }

    private static volatile Sink sink;

    private Diag() {}

    static void install(Sink s) {
        sink = s;
    }

    static void i(String tag, String msg) {
        log(INFO, tag, msg, null);
    }

    static void w(String tag, String msg) {
        log(WARN, tag, msg, null);
    }

    static void w(String tag, String msg, Throwable t) {
        log(WARN, tag, msg, t);
    }

    static void e(String tag, String msg, Throwable t) {
        log(ERROR, tag, msg, t);
    }

    private static void log(int level, String tag, String msg, Throwable t) {
        Sink s = sink;
        if (s == null) return;
        try {
            s.log(level, tag, msg, t);
        } catch (Throwable ignored) {
        }
    }
}
