// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.fork;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.nio.charset.StandardCharsets;

import io.github.muntashirakon.AppManager.logcat.helper.LogcatHelper;
import io.github.muntashirakon.AppManager.logs.Log;

/** Test-build helper: writes crash reports and logcat dumps where Linux can read them. */
public final class ForkLogDumper {
    private static final String TAG = "ForkLogDumper";
    private static final String DIR = "AppManagerNG-logs";

    private ForkLogDumper() {
    }

    @Nullable
    public static File dumpCrash(@NonNull Context context, @NonNull String report) {
        // Write the stack trace FIRST: reading logcat during a crash can hang in the
        // privileged shell, and the process is killed a moment later — that would leave no file.
        File file = write(context, "crash", report);
        return file;
    }

    @Nullable
    public static File dumpLogcat(@NonNull Context context) {
        return write(context, "logcat", readLogcat(context));
    }

    public static String dumpToString(@NonNull Context context) {
        return readLogcat(context);
    }

    private static String readLogcat(@NonNull Context context) {
        StringBuilder out = new StringBuilder();
        Process process = null;
        java.util.Set<String> pids = ownPids(context);
        String pkg = io.github.muntashirakon.AppManager.BuildConfig.APPLICATION_ID;
        try {
            // dumpAndExit=true adds logcat -d, so the dump terminates by itself.
            process = io.github.muntashirakon.AppManager.compat.ProcessCompat.exec(
                    LogcatHelper.getLogcatArgs(LogcatHelper.LOG_ID_DEFAULT, true));
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()), 8192)) {
                String line;
                int kept = 0;
                while ((line = reader.readLine()) != null && kept < 4000) {
                    if (!isOurLine(line, pkg, pids)) continue;
                    out.append(line).append('\n');
                    kept++;
                }
            }
        } catch (Throwable e) {
            out.append("Could not read logcat: ").append(e).append('\n');
        } finally {
            if (process != null) process.destroy();
        }
        return out.toString();
    }

    @NonNull
    private static java.util.Set<String> ownPids(@NonNull Context context) {
        java.util.Set<String> pids = new java.util.HashSet<>();
        pids.add(String.valueOf(android.os.Process.myPid()));
        try {
            android.app.ActivityManager manager = (android.app.ActivityManager)
                    context.getSystemService(Context.ACTIVITY_SERVICE);
            if (manager != null) {
                for (android.app.ActivityManager.RunningAppProcessInfo info
                        : manager.getRunningAppProcesses()) {
                    if (info.processName.startsWith(
                            io.github.muntashirakon.AppManager.BuildConfig.APPLICATION_ID)) {
                        pids.add(String.valueOf(info.pid));
                    }
                }
            }
        } catch (Throwable ignored) {
            // The current process is always in the set; that is enough for most dumps.
        }
        return pids;
    }

    private static boolean isOurLine(@NonNull String line, @NonNull String pkg,
                                     @NonNull java.util.Set<String> pids) {
        String lower = line.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains(pkg.toLowerCase(java.util.Locale.ROOT))) return true;
        // threadtime: "MM-DD HH:MM:SS.mmm PID TID LEVEL TAG: message"
        String[] parts = line.split("\\s+");
        return parts.length > 2 && pids.contains(parts[2]);
    }

    /** Remove previously dumped logs when the marker created by the agent is present. */
    public static void clearIfRequested(@NonNull Context context) {
        try {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), DIR);
            File marker = new File(dir, "CLEAR_NOW");
            if (!marker.exists()) return;
            File[] files = dir.listFiles();
            if (files != null) {
                for (File file : files) {
                    if (file.getName().endsWith(".txt")) file.delete();
                }
            }
            marker.delete();
        } catch (Throwable ignored) {
            // Best effort only.
        }
    }

    @Nullable
    public static File writeReport(@NonNull Context context, @NonNull String prefix, @NonNull String text) {
        return write(context, prefix, text);
    }

    @Nullable
    private static File write(@NonNull Context context, @NonNull String prefix, @NonNull String text) {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.getDefault()).format(new Date());
        String name = prefix + "-" + stamp + ".txt";
        File dir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), DIR);
        File file = new File(dir, name);
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // A raw FileOutputStream into public Download is not indexed by MediaStore on
            // Android 10+: the file exists but SAF (and the launcher's granted folder) cannot
            // see it. Insert through MediaStore with an explicit relative path instead.
            ContentValues values = new ContentValues();
            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
            values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/" + DIR);
            ContentResolver resolver = context.getContentResolver();
            Uri uri = null;
            try {
                uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) return null;
                try (OutputStream out = resolver.openOutputStream(uri)) {
                    if (out == null) return null;
                    out.write(bytes);
                }
                return file;
            } catch (Throwable e) {
                Log.e(TAG, "Unable to write " + uri, e);
                if (uri != null) {
                    try {
                        resolver.delete(uri, null, null);
                    } catch (Throwable ignored) {
                    }
                }
                return null;
            }
        }
        if (!dir.exists() && !dir.mkdirs()) return null;
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(bytes);
            return file;
        } catch (Throwable e) {
            Log.e(TAG, "Unable to write " + file, e);
            return null;
        }
    }
}
