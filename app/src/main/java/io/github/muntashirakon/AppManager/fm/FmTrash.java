// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.fm;

import android.os.Environment;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import io.github.muntashirakon.AppManager.logs.Log;
import io.github.muntashirakon.io.Path;
import io.github.muntashirakon.io.Paths;

/**
 * Recycle bin for physical files: deleting a file moves it into a {@code .AppManagerNGTrash}
 * folder on the same volume and records its original location in a small JSON manifest there,
 * so it can be restored exactly or purged for good. Virtual (SAF/VFS) paths and anything whose
 * volume cannot be determined fall back to a plain delete.
 */
public final class FmTrash {
    public static final String TRASH_DIR_NAME = ".AppManagerNGTrash";
    private static final String MANIFEST_NAME = ".appmanagerng-trash.json";
    private static final Object LOCK = new Object();

    public static final int RESULT_FAILED = 0;
    public static final int RESULT_TRASHED = 1;
    public static final int RESULT_DELETED = 2;

    private FmTrash() {
    }

    @WorkerThread
    public static boolean canTrash(@NonNull Path path) {
        String filePath = path.getFilePath();
        return !path.isVirtual() && filePath != null && volumeRootFor(filePath) != null
                && !isInTrash(path) && !TRASH_DIR_NAME.equals(path.getName());
    }

    @WorkerThread
    public static int trashOrDelete(@NonNull Path path) {
        if (canTrash(path) && trash(path)) {
            return RESULT_TRASHED;
        }
        return path.delete() ? RESULT_DELETED : RESULT_FAILED;
    }

    @WorkerThread
    public static boolean trash(@NonNull Path source) {
        String filePath = source.getFilePath();
        String volumeRoot = filePath == null ? null : volumeRootFor(filePath);
        if (volumeRoot == null) return false;
        synchronized (LOCK) {
            try {
                Path trashDir = Paths.get(new File(volumeRoot, TRASH_DIR_NAME));
                trashDir.mkdirs();
                String baseName = System.currentTimeMillis() + "_" + source.getName();
                String trashName = baseName;
                int suffix = 1;
                while (new File(volumeRoot, TRASH_DIR_NAME + "/" + trashName).exists()) {
                    trashName = baseName + "_" + suffix++;
                }
                Path dest = Paths.get(new File(volumeRoot, TRASH_DIR_NAME + "/" + trashName));
                if (!source.moveTo(dest, false)) return false;
                appendManifest(trashDir, trashName, filePath);
                return true;
            } catch (Exception e) {
                Log.w("FmTrash", "Could not trash " + filePath, e);
                return false;
            }
        }
    }

    @WorkerThread
    public static boolean restore(@NonNull Path trashItem) {
        synchronized (LOCK) {
            try {
                Path trashDir = trashItem.getParent();
                if (trashDir == null) return false;
                JSONArray manifest = readManifest(trashDir);
                String original = null;
                int foundIndex = -1;
                for (int i = 0; i < manifest.length(); i++) {
                    JSONObject entry = manifest.optJSONObject(i);
                    if (entry != null && trashItem.getName().equals(entry.optString("trash"))) {
                        original = entry.optString("original");
                        foundIndex = i;
                        break;
                    }
                }
                if (original == null || original.isEmpty()) return false;
                Path dest = Paths.get(original);
                Path parent = dest.getParent();
                if (parent != null) parent.mkdirs();
                if (!trashItem.moveTo(dest, false)) return false;
                manifest.remove(foundIndex);
                writeManifest(trashDir, manifest);
                return true;
            } catch (Exception e) {
                Log.w("FmTrash", "Could not restore " + trashItem.getName(), e);
                return false;
            }
        }
    }

    @WorkerThread
    public static int emptyTrash(@NonNull Path trashDir) {
        synchronized (LOCK) {
            int removed = 0;
            Path[] children = trashDir.listFiles();
            if (children != null) {
                for (Path child : children) {
                    if (MANIFEST_NAME.equals(child.getName())) continue;
                    if (child.delete()) removed++;
                }
            }
            try {
                writeManifest(trashDir, new JSONArray());
            } catch (Exception e) {
                Log.w("FmTrash", "Could not clear trash manifest", e);
            }
            return removed;
        }
    }

    /**
     * Why deleting this path is dangerous, as a string resource, or 0 when there is nothing
     * special to warn about. Shown in the delete confirmation for system partitions and
     * system/app data locations so a root-mode delete there is never a silent accident.
     */
    @androidx.annotation.StringRes
    public static int systemWarningRes(@NonNull Path path) {
        String filePath = path.getFilePath();
        if (filePath == null) return 0;
        String normalized = filePath.startsWith("/") ? filePath : "/" + filePath;
        if (isUnder(normalized, "/system") || isUnder(normalized, "/vendor")
                || isUnder(normalized, "/product") || isUnder(normalized, "/system_ext")
                || isUnder(normalized, "/odm") || isUnder(normalized, "/apex")
                || isUnder(normalized, "/dev") || isUnder(normalized, "/proc")
                || isUnder(normalized, "/sys")) {
            return io.github.muntashirakon.AppManager.R.string.fm_delete_system_partition;
        }
        if (isUnder(normalized, "/data/system") || isUnder(normalized, "/data/misc")
                || isUnder(normalized, "/data/data") || isUnder(normalized, "/data/user")
                || isUnder(normalized, "/data/media")) {
            return io.github.muntashirakon.AppManager.R.string.fm_delete_system_data;
        }
        if (normalized.contains("/Android/data/") || normalized.contains("/Android/obb/")
                || normalized.contains("/android/data/") || normalized.contains("/android/obb/")) {
            return io.github.muntashirakon.AppManager.R.string.fm_delete_android_data;
        }
        return 0;
    }

    private static boolean isUnder(@NonNull String path, @NonNull String prefix) {
        return path.equals(prefix) || path.startsWith(prefix + "/");
    }

    public static boolean isInTrash(@NonNull Path path) {
        Path parent = path.getParent();
        return parent != null && TRASH_DIR_NAME.equals(parent.getName());
    }

    public static boolean isTrashPathString(@Nullable String filePath) {
        return filePath != null && filePath.contains("/" + TRASH_DIR_NAME + "/");
    }

    @NonNull
    public static File primaryTrashDir() {
        return new File(Environment.getExternalStorageDirectory(), TRASH_DIR_NAME);
    }

    @Nullable
    private static String volumeRootFor(@NonNull String filePath) {
        // Environment.getExternalStorageDirs() is gone from newer SDK stubs; derive the volume
        // root from the path shape instead (/storage/emulated/<user>/... or /storage/<volume>/...),
        // plus the primary external storage dir for the common case.
        List<String> candidates = new ArrayList<>();
        try {
            candidates.add(Environment.getExternalStorageDirectory().getAbsolutePath());
        } catch (Exception ignored) {
            // fall through to the shape-based roots below
        }
        String[] parts = filePath.split("/");
        // parts[0] is empty (leading slash): /storage/emulated/0/... -> index 3, /storage/<vol>/... -> index 2
        if (parts.length > 3 && "storage".equals(parts[1]) && "emulated".equals(parts[2])) {
            candidates.add("/storage/emulated/" + parts[3]);
        } else if (parts.length > 2 && "storage".equals(parts[1])
                && !"emulated".equals(parts[2]) && !"self".equals(parts[2])) {
            candidates.add("/storage/" + parts[2]);
        }
        String best = null;
        for (String root : candidates) {
            if ((filePath.equals(root) || filePath.startsWith(root + "/"))
                    && (best == null || root.length() > best.length())) {
                best = root;
            }
        }
        return best;
    }

    @NonNull
    private static JSONArray readManifest(@NonNull Path trashDir) {
        try {
            String filePath = trashDir.getFilePath();
            if (filePath == null) return new JSONArray();
            File manifestFile = new File(filePath, MANIFEST_NAME);
            if (!manifestFile.isFile()) return new JSONArray();
            byte[] bytes = Files.readAllBytes(manifestFile.toPath());
            return new JSONArray(new String(bytes, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private static void appendManifest(@NonNull Path trashDir, @NonNull String trashName,
                                       @NonNull String original) throws Exception {
        JSONArray manifest = readManifest(trashDir);
        JSONObject entry = new JSONObject();
        entry.put("trash", trashName);
        entry.put("original", original);
        manifest.put(entry);
        writeManifest(trashDir, manifest);
    }

    private static void writeManifest(@NonNull Path trashDir, @NonNull JSONArray manifest) throws IOException {
        String filePath = trashDir.getFilePath();
        if (filePath == null) throw new IOException("Trash dir has no file path");
        File manifestFile = new File(filePath, MANIFEST_NAME);
        try (FileOutputStream out = new FileOutputStream(manifestFile)) {
            out.write(manifest.toString().getBytes(StandardCharsets.UTF_8));
        }
    }

    @NonNull
    public static List<String> manifestOriginals(@NonNull Path trashDir) {
        List<String> out = new ArrayList<>();
        JSONArray manifest = readManifest(trashDir);
        for (int i = 0; i < manifest.length(); i++) {
            JSONObject entry = manifest.optJSONObject(i);
            if (entry != null) out.add(entry.optString("original"));
        }
        return out;
    }
}
