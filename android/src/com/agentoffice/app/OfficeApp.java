package com.agentoffice.app;

import android.app.Application;
import android.os.Process;
import android.util.Log;

/**
 * Minimal Application shell: installs the log sink before any Activity starts and
 * records uncaught exceptions in logcat (tag OfficeCrash). Never logs bridge payloads.
 */
public class OfficeApp extends Application {
    private static final String TAG = "OfficeStartup";

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            Diag.install((level, tag, msg, t) -> {
                try {
                    if (level == Diag.ERROR) Log.e(tag, msg, t);
                    else if (level == Diag.WARN) Log.w(tag, msg, t);
                    else Log.i(tag, msg);
                } catch (Throwable ignored) {
                }
            });
            Log.i(TAG, "application onCreate sdk=" + android.os.Build.VERSION.SDK_INT);
            final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
            Thread.setDefaultUncaughtExceptionHandler((thread, throwable) -> {
                try {
                    Log.e("OfficeCrash", "uncaught on thread "
                            + (thread == null ? "?" : thread.getName()), throwable);
                } catch (Throwable ignored) {
                }
                if (previous != null) {
                    previous.uncaughtException(thread, throwable);
                } else {
                    Process.killProcess(Process.myPid());
                    System.exit(10);
                }
            });
        } catch (Throwable ignored) {
        }
    }
}
