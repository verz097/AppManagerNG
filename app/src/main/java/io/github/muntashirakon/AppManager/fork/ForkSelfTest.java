// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.fork;

import android.content.Context;

import androidx.annotation.NonNull;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.muntashirakon.AppManager.BuildConfig;
import io.github.muntashirakon.AppManager.compat.ProcessCompat;
import io.github.muntashirakon.AppManager.utils.AppPref;
import io.github.muntashirakon.AppManager.utils.ThreadUtils;

/**
 * Test-build only runner. Once per installed version it opens the main screens through the
 * privileged shell (root/Shizuku/ADB — no adb from Linux), taps safe UI controls found in a
 * uiautomator dump, watches filtered logcat for FATAL EXCEPTION of our package and writes a
 * report into the granted log folder.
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
    private static final String[] SAFE_TEXTS = {
            "Дерево папок", "Folder tree", "Две панели", "Two panes",
            "Свойства", "Properties", "Предметы", "Items", "Папка", "Folder",
            "О приложении", "About", "Настройки", "Settings", "Деблоатер", "Debloater",
            "Лента изменений приложений", "Лаборатория", "Lab", "Обновить", "Refresh",
            "Рекомендации по режиму", "Просмотр логов", "Поиск", "Search",
    };
    private static final String[] SKIP_TEXTS = {
            "удалить", "delete", "замороз", "freeze", "размороз", "unfreeze",
            "очистить", "clear", "сброс", "reset", "установить", "install",
            "разрешить", "allow", "запретить", "deny", "изменить", "change",
    };

    private static final Pattern NODE = Pattern.compile("<node\\s[^>]*/?>");
    private static final Pattern ATTR = Pattern.compile("([a-z-]+)=\"([^\"]*)\"");

    private static volatile boolean sRunning;

    private ForkSelfTest() {
    }

    public static void runOnceAfterUpdate(@NonNull Context context) {
        if (!BuildConfig.FORK_HIGHLIGHT || sRunning) return;
        String version = BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ")";
        String last = String.valueOf(AppPref.get(AppPref.PrefKey.PREF_FORK_SELFTEST_VERSION_STR));
        if (version.equals(last)) return;
        AppPref.set(AppPref.PrefKey.PREF_FORK_SELFTEST_VERSION_STR, version);
        sRunning = true;
        ThreadUtils.postOnBackgroundThread(() -> {
            StringBuilder report = new StringBuilder("Fork self-test ")
                    .append(version).append('\n');
            int crashes = 0;
            int interactions = 0;
            for (String activity : ACTIVITIES) {
                String component = BuildConfig.APPLICATION_ID + "/" + activity;
                runShell("am start -n " + component, 2500);
                sleep(900);
                String log = ForkLogDumper.dumpToString(context);
                int found = crashCount(log);
                if (found > 0) {
                    crashes += found;
                    report.append("\nCRASH on ").append(activity).append('\n');
                    int at = log.lastIndexOf("FATAL EXCEPTION");
                    report.append(log, at, Math.min(log.length(), at + 2000));
                } else {
                    report.append("OK   ").append(activity).append('\n');
                }
                // Exercise safe controls and the overflow menu on this screen.
                interactions += interact(context, report);
                runShell("input keyevent 4", 1000);
                sleep(250);
            }
            report.append("\nCrashes: ").append(crashes)
                    .append(", interactions: ").append(interactions).append('\n');
            ForkLogDumper.writeReport(context, "selftest", report.toString());
            sRunning = false;
        });
    }

    private static int interact(@NonNull Context context, @NonNull StringBuilder report) {
        int taps = 0;
        File dump = new File(context.getCacheDir(), "fork-uiautomator.xml");
        String xml = dumpUi(dump);
        if (xml == null) {
            report.append("  UI dump unavailable\n");
            return 0;
        }
        for (String wanted : SAFE_TEXTS) {
            UiNode node = findNode(xml, wanted);
            if (node == null) continue;
            taps++;
            tap(node);
            sleep(500);
            String logAfter = ForkLogDumper.dumpToString(context);
            if (crashCount(logAfter) > 0) {
                report.append("  CRASH after tap: ").append(wanted).append('\n');
            }
            // A popup/dialog can appear; dump it and tap one safe item, then go back.
            String popup = dumpUi(dump);
            if (popup != null) {
                for (String candidate : SAFE_TEXTS) {
                    if (candidate.equalsIgnoreCase(wanted)) continue;
                    UiNode item = findNode(popup, candidate);
                    if (item == null || dangerous(candidate)) continue;
                    tap(item);
                    taps++;
                    sleep(350);
                    break;
                }
            }
            runShell("input keyevent 4", 800);
        }
        // Overflow menu: tap the top-right corner, then a safe item from the menu.
        String size = runShellCapture("wm size", 1500);
        Matcher m = Pattern.compile("(\\d+)x(\\d+)").matcher(size);
        if (m.find()) {
            int w = Integer.parseInt(m.group(1));
            runShell("input tap " + (w - 45) + " 145", 800);
            taps++;
            sleep(450);
            String menu = dumpUi(dump);
            if (menu != null) {
                for (String candidate : SAFE_TEXTS) {
                    UiNode item = findNode(menu, candidate);
                    if (item == null || dangerous(candidate)) continue;
                    tap(item);
                    taps++;
                    sleep(350);
                    break;
                }
            }
            runShell("input keyevent 4", 800);
        }
        return taps;
    }

    private static boolean dangerous(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        for (String skip : SKIP_TEXTS) if (lower.contains(skip)) return true;
        return false;
    }

    private static UiNode findNode(String xml, String text) {
        Matcher nodes = NODE.matcher(xml);
        while (nodes.find()) {
            String tag = nodes.group();
            String nodeText = attr(tag, "text");
            if (nodeText.isEmpty() || dangerous(nodeText)) continue;
            String lower = nodeText.toLowerCase(Locale.ROOT);
            String wanted = text.toLowerCase(Locale.ROOT);
            if (!lower.contains(wanted) && !wanted.contains(lower)) continue;
            String bounds = attr(tag, "bounds");
            Matcher b = Pattern.compile("\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]").matcher(bounds);
            if (!b.matches()) continue;
            if (!"true".equals(attr(tag, "clickable"))) continue;
            int x1 = Integer.parseInt(b.group(1)), y1 = Integer.parseInt(b.group(2));
            int x2 = Integer.parseInt(b.group(3)), y2 = Integer.parseInt(b.group(4));
            if (x2 <= x1 || y2 <= y1) continue;
            return new UiNode((x1 + x2) / 2, (y1 + y2) / 2);
        }
        return null;
    }

    private static String attr(String tag, String name) {
        Matcher m = ATTR.matcher(tag);
        while (m.find()) if (name.equals(m.group(1))) return m.group(2);
        return "";
    }

    private static void tap(UiNode node) {
        runShell("input tap " + node.x + " " + node.y, 800);
    }

    private static String dumpUi(File out) {
        runShell("uiautomator dump " + out.getAbsolutePath(), 2500);
        if (!out.exists()) return null;
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(out), "UTF-8"))) {
            String line;
            while ((line = reader.readLine()) != null) sb.append(line);
        } catch (Throwable ignored) {
            return null;
        }
        return sb.toString();
    }

    private static int crashCount(@NonNull String log) {
        int count = 0;
        int from = 0;
        while ((from = log.indexOf("FATAL EXCEPTION", from)) >= 0) {
            int end = Math.min(log.length(), from + 1200);
            if (log.substring(from, end).contains(BuildConfig.APPLICATION_ID)) count++;
            from += 15;
        }
        return count;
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

    @NonNull
    private static String runShellCapture(String command, long timeoutMillis) {
        StringBuilder out = new StringBuilder();
        Process process = null;
        try {
            process = ProcessCompat.exec(command.split(" "));
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()), 2048)) {
                String line;
                while ((line = reader.readLine()) != null) out.append(line).append('\n');
            }
            if (!process.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)) process.destroy();
        } catch (Throwable ignored) {
            if (process != null) process.destroy();
        }
        return out.toString();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
    }

    private static final class UiNode {
        final int x;
        final int y;

        UiNode(int x, int y) {
            this.x = x;
            this.y = y;
        }
    }
}
