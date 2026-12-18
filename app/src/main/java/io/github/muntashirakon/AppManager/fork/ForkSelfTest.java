// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.fork;

import android.content.Context;

import androidx.annotation.NonNull;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

import io.github.muntashirakon.AppManager.BuildConfig;
import io.github.muntashirakon.AppManager.compat.ProcessCompat;
import io.github.muntashirakon.AppManager.utils.AppPref;
import io.github.muntashirakon.AppManager.utils.ThreadUtils;

/**
 * Test-build only smoke runner. After each fork version is installed it launches the main
 * screens through the privileged shell (root/Shizuku/ADB, no adb from Linux needed), watches the
 * filtered logcat for crashes of our package, and writes a report into the granted log folder.
 */
public final class ForkSelfTest {
    private static final String[] ACTIVITIES = {
            ".main.MainActivity",
            ".settings.SettingsActivity",
            ".misc.LabsActivity",
            ".fm.FmActivity",
            ".debloat.DebloaterActivity",
            ".logcat.LogViewerActivity",
            ".misc.HelpActivity",
    };

    private static volatile boolean sRunning;

    private ForkSelfTest() {
    }

    public static void runOnceAfterUpdate(@NonNull Context context) {
        if (!BuildConfig.FORK_HIGHLIGHT || sRunning) return;
        String version = BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")";
        String last = String.valueOf(AppPref.get(AppPref.PrefKey.PREF_FORK_SELFTEST_VERSION_STR));
        if (version.equals(last)) return;
        // Mark first so a crash inside the runner cannot make it repeat forever.
        AppPref.set(AppPref.PrefKey.PREF_FORK_SELFTEST_VERSION_STR, version);
        sRunning = true;
        ThreadUtils.postOnBackgroundThread(() -> {
            StringBuilder report = new StringBuilder("Fork self-test ")
                    .append(version).append('\n');
            int crashes = 0;
            for (String activity : ACTIVITIES) {
                String component = BuildConfig.APPLICATION_ID + "/" + activity;
                runShell("am start -n " + component, 2500);
                sleep(900);
                String log = ForkLogDumper.dumpToString(context);
                int crashAt = log.lastIndexOf("FATAL EXCEPTION");
                if (crashAt >= 0 && log.substring(crashAt).contains(BuildConfig.APPLICATION_ID)) {
                    crashes++;
                    report.append("\nCRASH on ").append(activity).append('\n');
                    report.append(log.substring(crashAt, Math.min(log.length(), crashAt + 2000)));
                } else {
                    report.append("OK   ").append(activity).append('\n');
                }
                runShell("input keyevent 4", 1000);
                sleep(250);
            }
            report.append("\nCrashes: ").append(crashes).append('\n');
            ForkLogDumper.writeReport("selftest", report.toString());
            sRunning = false;
        });
    }

    private static void runShell(String command, long timeoutMillis) {
        Process process = null;
        try {
            process = ProcessCompat.exec(command.split(" "));
            if (!process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)) process.destroy();
        } catch (Throwable ignored) {
            if (process != null) process.destroy();
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }
}
