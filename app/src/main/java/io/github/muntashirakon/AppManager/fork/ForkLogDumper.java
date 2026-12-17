// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.fork;

import android.content.Context;
import android.os.Environment;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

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
        return write("crash", report + "\n\n---- logcat (tail) ----\n" + readLogcat());
    }

    @Nullable
    public static File dumpLogcat(@NonNull Context context) {
        return write("logcat", readLogcat());
    }

    private static String readLogcat() {
        StringBuilder out = new StringBuilder();
        Process process = null;
        try {
            // dumpAndExit=true adds logcat -d, so the dump terminates by itself.
            process = io.github.muntashirakon.AppManager.compat.ProcessCompat.exec(
                    LogcatHelper.getLogcatArgs(LogcatHelper.LOG_ID_DEFAULT, true));
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()), 8192)) {
                String line;
                int lines = 0;
                while ((line = reader.readLine()) != null && lines++ < 4000) {
                    out.append(line).append('\n');
                }
            }
        } catch (Throwable e) {
            out.append("Could not read logcat: ").append(e).append('\n');
        } finally {
            if (process != null) process.destroy();
        }
        return out.toString();
    }

    @Nullable
    private static File write(@NonNull String prefix, @NonNull String text) {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.getDefault()).format(new Date());
        File dir = new File(Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS), DIR);
        if (!dir.exists() && !dir.mkdirs()) return null;
        File file = new File(dir, prefix + "-" + stamp + ".txt");
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.getBytes("UTF-8"));
            return file;
        } catch (Throwable e) {
            Log.e(TAG, "Unable to write " + file, e);
            return null;
        }
    }
}
