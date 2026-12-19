// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.fm;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.collection.ArrayMap;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import io.github.muntashirakon.AppManager.R;
import io.github.muntashirakon.AppManager.settings.Ops;
import io.github.muntashirakon.AppManager.logs.Log;
import io.github.muntashirakon.AppManager.utils.StorageUtils;
import io.github.muntashirakon.AppManager.utils.ContextUtils;
import io.github.muntashirakon.AppManager.utils.ThreadUtils;
import io.github.muntashirakon.io.Path;
import io.github.muntashirakon.util.AdapterUtils;
import io.github.muntashirakon.io.Paths;

/**
 * Twig-style main-pane tree browsing: every storage source is a root that expands in place,
 * folders and files of an expanded branch are shown inline connected by guide lines
 * (│ ├ └), the last tapped folder is the current directory (pill-highlighted) and branches
 * stay open while other branches are explored. Rows carry type icons, child counts or file
 * sizes, modification dates and Twig-style check marks for batch actions.
 */
public class FmTreeAdapter extends RecyclerView.Adapter<FmTreeAdapter.Holder> {
    public interface Listener {
        void onFolderSelected(@NonNull Uri uri, @NonNull Path path);
        void onFileSelected(@NonNull Path path);
        void onFileLongPress(@NonNull Path path);
        /** Tap on the branch dot: show a compact info popup anchored to the dot. */
        void onNodeInfo(@NonNull NodeInfo info, @NonNull View anchor);
        /** Long press on a tree row: X-plore-style context menu. */
        void onNodeContextMenu(@NonNull Path path, @NonNull View anchor);
    }

    /** Compact data for the dot popup: a recursively expanded tree with total counts. */
    public static final class NodeInfo {
        @NonNull public final Path path;
        @NonNull public final String name;
        public final boolean directory;
        public final int folders;
        public final int files;
        public final long size;
        public final long modified;
        @NonNull public final String treeText;

        private static final int MAX_DEPTH = 6;
        private static final int MAX_ENTRIES = 300;

        NodeInfo(@NonNull Node node) {
            path = node.path;
            name = node.name;
            directory = node.isDir;
            final int[] counts = new int[2]; // recursive folders, files
            final boolean[] truncated = new boolean[1];
            modified = node.lastModified;
            long sizeValue = -1;
            try {
                sizeValue = node.path.length();
            } catch (Exception ignored) {
                // unreadable entry: size stays unknown
            }
            size = sizeValue;
            StringBuilder text = new StringBuilder(name).append(directory ? "/" : "");
            if (directory) {
                appendTree(node.path, "", 0, text, counts, truncated);
                if (truncated[0]) text.append("\n… (дальше не показано)");
            }
            treeText = text.toString();
            folders = counts[0];
            files = counts[1];
        }

        private static void appendTree(@NonNull Path dir, @NonNull String prefix, int depth,
                                       @NonNull StringBuilder out, @NonNull int[] counts,
                                       @NonNull boolean[] truncated) {
            List<EntryInfo> entries = listEntriesUncached(dir);
            for (int i = 0; i < entries.size(); i++) {
                if (counts[0] + counts[1] >= MAX_ENTRIES) {
                    truncated[0] = true;
                    return;
                }
                EntryInfo info = entries.get(i);
                Path child = info.path;
                boolean last = i == entries.size() - 1;
                String name = info.name;
                boolean isDir = info.directory;
                if (isDir) counts[0]++; else counts[1]++;
                out.append('\n').append(prefix).append(last ? "└─ " : "├─ ").append(name)
                        .append(isDir ? "/" : "");
                if (isDir && depth < MAX_DEPTH) {
                    appendTree(child, prefix + (last ? "   " : "│  "), depth + 1,
                            out, counts, truncated);
                }
            }
        }
    }

    private static final String TAG = "FmTreeAdapter";
    private static final int MAX_GUIDES = 8;
    private static final SimpleDateFormat DATE_FORMAT =
            new SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.getDefault());


    /** Immutable view of a row, so DiffUtil compares state captured before nodes are mutated. */
    private static final class NodeSnapshot {
        @NonNull final String key;
        final boolean expanded;
        final boolean loaded;
        final boolean current;
        final int childFolders;
        final int childFiles;
        @NonNull final String guides;
        final long lastModified;

        NodeSnapshot(@NonNull Node node) {
            this.key = node.path.getUri().toString() + "|" + node.depth + "|" + node.name;
            this.expanded = node.expanded;
            this.loaded = node.loaded;
            this.current = node.current;
            this.childFolders = node.childFolders;
            this.childFiles = node.childFiles;
            this.guides = node.guides;
            this.lastModified = node.lastModified;
        }
    }

    private static final class TreeDiffCallback extends DiffUtil.Callback {
        @NonNull private final List<NodeSnapshot> mOld;
        @NonNull private final List<NodeSnapshot> mNew;

        TreeDiffCallback(@NonNull List<NodeSnapshot> oldList, @NonNull List<NodeSnapshot> newList) {
            mOld = oldList;
            mNew = newList;
        }

        @Override public int getOldListSize() { return mOld.size(); }
        @Override public int getNewListSize() { return mNew.size(); }

        @Override
        public boolean areItemsTheSame(int oldItemPosition, int newItemPosition) {
            return mOld.get(oldItemPosition).key.equals(mNew.get(newItemPosition).key);
        }

        @Override
        public boolean areContentsTheSame(int oldItemPosition, int newItemPosition) {
            NodeSnapshot a = mOld.get(oldItemPosition);
            NodeSnapshot b = mNew.get(newItemPosition);
            return a.expanded == b.expanded && a.loaded == b.loaded && a.current == b.current
                    && a.childFolders == b.childFolders && a.childFiles == b.childFiles
                    && a.guides.equals(b.guides) && a.lastModified == b.lastModified;
        }

        @Nullable
        @Override public Object getChangePayload(int oldItemPosition, int newItemPosition) {
            return AdapterUtils.STUB;
        }
    }

    private static final class Node {
        @NonNull final Path path;
        @NonNull final String name;
        final int depth;
        final boolean isDir;
        final boolean isLast;
        @NonNull final String guides;
        final long lastModified;
        boolean expanded;
        boolean loaded;
        boolean current;
        int childFolders = -1;
        int childFiles = -1;
        @NonNull final List<Node> children = new ArrayList<>();

        Node(@NonNull Path path, @NonNull String name, int depth, boolean isDir, boolean isLast,
             @NonNull String guides, long lastModified) {
            this.path = path;
            this.name = name;
            this.depth = depth;
            this.isDir = isDir;
            this.isLast = isLast;
            this.guides = guides;
            this.lastModified = lastModified;
        }
    }

    private long lastModifiedOf(@NonNull Path path) {
        EntryInfo info = mEntryMeta.get(path.getUri().toString());
        if (info != null) return info.lastModified;
        try {
            return path.lastModified();
        } catch (Exception e) {
            return 0;
        }
    }

    @NonNull
    private Node makeNode(@Nullable Node parent, @NonNull Path path, boolean isLast) {
        EntryInfo info = mEntryMeta.get(path.getUri().toString());
        boolean isDir;
        long lastModified = 0;
        if (info != null) {
            isDir = info.directory;
            lastModified = info.lastModified;
        } else {
            try {
                isDir = path.isDirectory();
            } catch (Exception e) {
                isDir = false;
            }
        }
        String guides;
        if (parent == null) {
            guides = "";
        } else if (parent.depth == 0) {
            guides = isLast ? "└" : "├";
        } else {
            // The parent's last connector describes how *this* branch hangs off its own
            // parent; keep it, then add the segment for the current level. Without this the
            // │ from one level is dropped on entry to the next, so the vertical line breaks
            // after every row instead of continuing down the branch.
            guides = parent.guides + (isLast ? "└" : "├");
        }
        int depth = parent == null ? 0 : parent.depth + 1;
        String name = info != null ? info.name : displayName(path);
        return new Node(path, name, depth, isDir, isLast, guides, lastModified);
    }


    @NonNull private final List<Node> mNodes = new ArrayList<>();
    @Nullable private final Listener mListener;
    @Nullable private Node mCurrentNode;
    @NonNull private final Map<String, Path> mChecked = new LinkedHashMap<>();
    // A single directory can be listed several times while building/revealing the tree. Keep one
    // listing per URI for the lifetime of this adapter (cleared whenever the tree is rebuilt).
    @NonNull private final Map<String, List<Path>> mDirectoryCache = new ConcurrentHashMap<>();
    @NonNull private final Map<String, EntryInfo> mEntryMeta = new ConcurrentHashMap<>();
    // Remember manual expand/collapse of tree rows across launches. Keys are path URIs.
    private static final String TREE_STATE_PREFS = "fm_tree_state";
    private static final String KEY_EXPANDED = "expanded_uris";
    private static final String KEY_COLLAPSED = "collapsed_uris";
    @Nullable private volatile Context mContext;
    @NonNull private final Map<String, Boolean> mSavedExpansion = new ConcurrentHashMap<>();
    // Insertion order, used to keep the persisted set bounded (most recently touched first).
    @NonNull private final List<String> mExpansionOrder = Collections.synchronizedList(new ArrayList<>());
    private static final int MAX_SAVED_EXPANSION = 200;
    // Guards against loadInitial/revealCurrent posts racing each other and blanking the tree:
    // only the newest loadInitial may publish, reveals arriving mid-load are deferred, and a
    // failed/empty rebuild never replaces an already populated tree with an empty one.
    private int mLoadGeneration;
    private boolean mInitialLoading;
    @Nullable private Path mPendingCurrent;

    public FmTreeAdapter(@Nullable Listener listener) {
        mListener = listener;
    }

    @NonNull
    private static List<NodeSnapshot> snapshot(@NonNull List<Node> nodes) {
        List<NodeSnapshot> out = new ArrayList<>(nodes.size());
        for (Node node : nodes) out.add(new NodeSnapshot(node));
        return out;
    }

    private void loadSavedExpansion(@NonNull Context context) {
        mContext = context.getApplicationContext();
        mSavedExpansion.clear();
        mExpansionOrder.clear();
        SharedPreferences prefs = mContext.getSharedPreferences(TREE_STATE_PREFS, Context.MODE_PRIVATE);
        for (String uri : prefs.getStringSet(KEY_EXPANDED, Collections.emptySet())) {
            mSavedExpansion.put(uri, Boolean.TRUE);
            mExpansionOrder.add(uri);
        }
        for (String uri : prefs.getStringSet(KEY_COLLAPSED, Collections.emptySet())) {
            mSavedExpansion.put(uri, Boolean.FALSE);
            mExpansionOrder.add(uri);
        }
    }

    private void rememberExpansion(@NonNull String uri, boolean expanded) {
        mSavedExpansion.put(uri, expanded);
        mExpansionOrder.remove(uri);
        mExpansionOrder.add(uri);
    }

    private void restoreExpansion(@NonNull List<Node> nodes) {
        for (Node node : nodes) {
            Boolean expanded = mSavedExpansion.get(node.path.getUri().toString());
            if (expanded != null) {
                node.expanded = expanded;
                if (expanded && (!node.loaded || node.children.isEmpty())) {
                    loadChildren(node);
                }
            }
            restoreExpansion(node.children);
        }
    }

    private void saveExpansion() {
        if (mContext == null) return;
        final List<String> keys;
        synchronized (mExpansionOrder) {
            int from = Math.max(0, mExpansionOrder.size() - MAX_SAVED_EXPANSION);
            keys = new ArrayList<>(mExpansionOrder.subList(from, mExpansionOrder.size()));
            if (from > 0) mExpansionOrder.subList(0, from).clear();
        }
        Set<String> keep = new HashSet<>(keys);
        mSavedExpansion.keySet().retainAll(keep);
        Set<String> expanded = new HashSet<>();
        Set<String> collapsed = new HashSet<>();
        for (String key : keys) {
            if (Boolean.TRUE.equals(mSavedExpansion.get(key))) expanded.add(key);
            else collapsed.add(key);
        }
        mContext.getSharedPreferences(TREE_STATE_PREFS, Context.MODE_PRIVATE).edit()
                .putStringSet(KEY_EXPANDED, expanded)
                .putStringSet(KEY_COLLAPSED, collapsed)
                .apply();
    }

    /** Dispatches only the rows whose state actually changed instead of redrawing the whole tree. */
    private void publishNodes(@NonNull List<NodeSnapshot> oldState, @NonNull List<Node> newNodes) {
        DiffUtil.calculateDiff(new TreeDiffCallback(oldState, snapshot(newNodes))).dispatchUpdatesTo(this);
    }

    private void notifyCheckedChanged(@NonNull Set<String> changedKeys) {
        for (int i = 0; i < mNodes.size(); i++) {
            if (changedKeys.contains(mNodes.get(i).path.getUri().toString())) {
                notifyItemChanged(i, AdapterUtils.STUB);
            }
        }
    }

    @NonNull
    public List<Path> getCheckedPaths() {
        return new ArrayList<>(mChecked.values());
    }

    public void setCheckedSole(@NonNull Path path) {
        Set<String> changed = new HashSet<>(mChecked.keySet());
        String key = path.getUri().toString();
        changed.add(key);
        mChecked.clear();
        mChecked.put(key, path);
        notifyCheckedChanged(changed);
    }

    public void clearChecked() {
        if (mChecked.isEmpty()) return;
        Set<String> changed = new HashSet<>(mChecked.keySet());
        mChecked.clear();
        notifyCheckedChanged(changed);
    }

    public void loadInitial(@NonNull Context context, @NonNull Path current) {
        final int generation = ++mLoadGeneration;
        mInitialLoading = true;
        loadSavedExpansion(context);
        synchronized (mDirectoryCache) {
            mDirectoryCache.clear();
        }
        synchronized (mEntryMeta) {
            mEntryMeta.clear();
        }
        ThreadUtils.postOnBackgroundThread(() -> {
            List<Node> built = new ArrayList<>();
            List<Node> rootNodes = new ArrayList<>();
            Node currentNode = null;
            List<RootEntry> roots = collectRoots(context, current);
            // "/" contains every path, so it must not steal the expansion from the concrete
            // volume that actually holds the current folder. Expand only the most specific root.
            RootEntry bestRoot = null;
            for (RootEntry rootEntry : roots) {
                if (!contains(rootEntry.path, current)) continue;
                if (bestRoot == null || pathLength(rootEntry.path) > pathLength(bestRoot.path)) {
                    bestRoot = rootEntry;
                }
            }
            for (RootEntry rootEntry : roots) {
                // One unreadable root (e.g. an SD volume) must not abort the whole tree.
                try {
                    Node rootNode = new Node(rootEntry.path, rootEntry.label, 0, true,
                            rootEntry.isLast, "", lastModifiedOf(rootEntry.path));
                    if (rootEntry == bestRoot || rootEntry.path.equals(current)) {
                        List<Path> chain = new ArrayList<>();
                        for (Path p = current; p != null; p = p.getParent()) {
                            chain.add(p);
                            if (p.equals(rootEntry.path)) break;
                        }
                        Collections.reverse(chain);
                        buildChildren(rootNode, chain, 1);
                        rootNode.expanded = true;
                        rootNode.loaded = true;
                        currentNode = findCurrent(rootNode);
                    }
                    rootNodes.add(rootNode);
                } catch (Exception e) {
                    Log.w(TAG, "Could not build tree root " + rootEntry.label, e);
                }
            }
            if (built.isEmpty()) {
                // Never publish a completely blank tree: fall back to the current folder's root.
                try {
                    Path root = volumeRoot(current);
                    Node rootNode = new Node(root, displayName(root), 0, true, true, "",
                            lastModifiedOf(root));
                    if (contains(root, current)) {
                        List<Path> chain = new ArrayList<>();
                        for (Path p = current; p != null; p = p.getParent()) {
                            chain.add(p);
                            if (p.equals(root)) break;
                        }
                        Collections.reverse(chain);
                        buildChildren(rootNode, chain, 1);
                        rootNode.expanded = true;
                        rootNode.loaded = true;
                        currentNode = findCurrent(rootNode);
                    }
                    rootNodes.add(rootNode);
                } catch (Exception e) {
                    Log.w(TAG, "Could not build fallback tree root", e);
                }
            }
            // Apply saved expand/collapse before flattening: an expanded folder must contribute
            // its children to the published list.
            restoreExpansion(rootNodes);
            for (Node rootNode : rootNodes) flatten(rootNode, built);
            final Node found = currentNode;
            ThreadUtils.postOnMainThread(() -> {
                if (generation != mLoadGeneration) return; // superseded by a newer load
                mInitialLoading = false;
                boolean populated = !mNodes.isEmpty();
                List<NodeSnapshot> oldState = snapshot(mNodes);
                if (!built.isEmpty() || !populated) {
                    synchronized (mNodes) {
                        mNodes.clear();
                        mNodes.addAll(built);
                    }
                    mCurrentNode = found;
                    publishNodes(oldState, built);
                } else {
                    publishNodes(oldState, new ArrayList<>(mNodes));
                }
                Path pending = mPendingCurrent;
                mPendingCurrent = null;
                if (pending != null) {
                    revealCurrent(pending);
                }
            });
        });
    }

    /** Marks the given folder current, expanding ancestors and scrolling it into view. */
    public void revealCurrent(@NonNull Path current) {
        if (mContext == null) loadSavedExpansion(ContextUtils.getContext());
        if (mInitialLoading || mNodes.isEmpty()) {
            // loadInitial has not published yet (or failed): defer instead of posting an
            // empty rebuild that would race the load and blank the tree.
            mPendingCurrent = current;
            return;
        }
        Node target = findByPath(current);
        if (target != null) {
            markCurrent(target);
            return;
        }
        final int generation = mLoadGeneration;
        ThreadUtils.postOnBackgroundThread(() -> {
            synchronized (mDirectoryCache) {
                mDirectoryCache.clear();
            }
            List<Node> snapshot;
            synchronized (mNodes) {
                snapshot = new ArrayList<>(mNodes);
            }
            Node best = null;
            for (Node node : snapshot) {
                if (node.depth == 0 && node.isDir && contains(node.path, current)
                        && (best == null || pathLength(node.path) > pathLength(best.path))) {
                    best = node;
                }
            }
            if (best != null) {
                expandChain(best, current);
                saveExpansion();
            }
            List<Node> rebuilt = new ArrayList<>();
            for (Node node : snapshot) {
                if (node.depth == 0) flatten(node, rebuilt);
            }
            ThreadUtils.postOnMainThread(() -> {
                if (generation != mLoadGeneration || rebuilt.isEmpty()) return;
                List<NodeSnapshot> oldState = snapshot(mNodes);
                if (mCurrentNode != null) mCurrentNode.current = false;
                synchronized (mNodes) {
                    mNodes.clear();
                    mNodes.addAll(rebuilt);
                }
                mCurrentNode = findByPath(current);
                if (mCurrentNode != null) mCurrentNode.current = true;
                publishNodes(oldState, rebuilt);
            });
        });
    }

    private void expandChain(@NonNull Node node, @NonNull Path current) {
        if (!node.isDir || !contains(node.path, current)) return;
        // A folder the user explicitly collapsed stays collapsed, even if it is on the chain
        // to the current folder. Otherwise re-entering FM would undo their choice.
        if (Boolean.FALSE.equals(mSavedExpansion.get(node.path.getUri().toString()))) return;
        node.expanded = true;
        rememberExpansion(node.path.getUri().toString(), true);
        if (!node.loaded) loadChildren(node);
        for (Node child : node.children) {
            expandChain(child, current);
        }
    }

    @Nullable
    private Node findCurrent(@NonNull Node node) {
        if (node.current) return node;
        for (Node child : node.children) {
            Node found = findCurrent(child);
            if (found != null) return found;
        }
        return null;
    }

    @Nullable
    private Node findByPath(@NonNull Path target) {
        for (Node node : mNodes) {
            if (node.path.equals(target)) return node;
        }
        return null;
    }

    private void markCurrent(@NonNull Node target) {
        int index = mNodes.indexOf(target);
        if (mCurrentNode != null && mCurrentNode != target) {
            mCurrentNode.current = false;
            int prev = mNodes.indexOf(mCurrentNode);
            if (prev >= 0) notifyItemChanged(prev);
        }
        target.current = true;
        mCurrentNode = target;
        if (index >= 0) notifyItemChanged(index);
    }

    private void buildChildren(@NonNull Node parent, @NonNull List<Path> chain, int depth) {
        parent.children.clear();
        List<Path> entries = listEntries(parent.path);
        int folders = 0;
        int files = 0;
        for (int i = 0; i < entries.size(); i++) {
            Path child = entries.get(i);
            boolean last = i == entries.size() - 1;
            Node node = makeNode(parent, child, last);
            if (node.isDir) folders++; else files++;
            boolean onChain = depth < chain.size() && chain.get(depth).equals(child);
            node.current = onChain && depth == chain.size() - 1;
            parent.children.add(node);
            if (onChain && node.isDir) {
                node.expanded = true;
                node.loaded = true;
                buildChildren(node, chain, depth + 1);
            }
        }
        parent.childFolders = folders;
        parent.childFiles = files;
    }

    private void loadChildren(@NonNull Node parent) {
        parent.children.clear();
        List<Path> entries = listEntries(parent.path);
        int folders = 0;
        int files = 0;
        for (int i = 0; i < entries.size(); i++) {
            Node node = makeNode(parent, entries.get(i), i == entries.size() - 1);
            if (node.isDir) folders++; else files++;
            parent.children.add(node);
        }
        parent.childFolders = folders;
        parent.childFiles = files;
        parent.loaded = true;
    }

    private void flatten(@NonNull Node node, @NonNull List<Node> out) {
        out.add(node);
        if (node.expanded) {
            for (Node child : node.children) {
                flatten(child, out);
            }
        }
    }

    private void toggle(@NonNull Node node, int position) {
        if (!node.loaded) {
            node.loaded = true;
            node.expanded = true;
            rememberExpansion(node.path.getUri().toString(), true);
            saveExpansion();
            notifyItemChanged(position);
            ThreadUtils.postOnBackgroundThread(() -> {
                List<Node> kids = new ArrayList<>();
                List<Path> entries = listEntries(node.path);
                int folders = 0;
                int files = 0;
                for (int i = 0; i < entries.size(); i++) {
                    Node kid = makeNode(node, entries.get(i), i == entries.size() - 1);
                    if (kid.isDir) folders++; else files++;
                    kids.add(kid);
                }
                final int folderCount = folders;
                final int fileCount = files;
                ThreadUtils.postOnMainThread(() -> {
                    if (!node.expanded) return;
                    node.children.clear();
                    node.children.addAll(kids);
                    node.childFolders = folderCount;
                    node.childFiles = fileCount;
                    int at = mNodes.indexOf(node);
                    if (at < 0) return;
                    mNodes.addAll(at + 1, kids);
                    if (!kids.isEmpty()) notifyItemRangeInserted(at + 1, kids.size());
                    notifyItemChanged(at);
                });
            });
            return;
        }
        if (node.expanded) {
            node.expanded = false;
            rememberExpansion(node.path.getUri().toString(), false);
            saveExpansion();
            int end = position + 1;
            while (end < mNodes.size() && mNodes.get(end).depth > node.depth) end++;
            int removed = end - position - 1;
            mNodes.subList(position + 1, end).clear();
            if (removed > 0) notifyItemRangeRemoved(position + 1, removed);
            notifyItemChanged(position);
        } else {
            node.expanded = true;
            rememberExpansion(node.path.getUri().toString(), true);
            saveExpansion();
            int at = position + 1;
            mNodes.addAll(at, node.children);
            if (!node.children.isEmpty()) notifyItemRangeInserted(at, node.children.size());
            notifyItemChanged(position);
        }
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_fm_tree_node, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        Node node = mNodes.get(position);
        boolean leaf = !node.isDir || (node.loaded && node.children.isEmpty());
        // Guide lines are drawn as real vertical/horizontal strokes that fill the full row
        // height (see GuideDrawable), not as centred glyphs which break between rows.
        int guideLen = node.guides.length();
        for (int i = 0; i < MAX_GUIDES; i++) {
            ImageView guide = holder.guides[i];
            if (i < guideLen) {
                char kind = node.guides.charAt(i);
                boolean ownBranch = i == guideLen - 1;
                guide.setVisibility(View.VISIBLE);
                Drawable old = guide.getDrawable();
                if (!(old instanceof GuideDrawable) || ((GuideDrawable) old).kind != kind
                        || ((GuideDrawable) old).ownBranch != ownBranch) {
                    guide.setImageDrawable(new GuideDrawable(kind, holder.guideColor, ownBranch));
                }
                if (ownBranch) {
                    guide.setTag("fork_node_info");
                    guide.setOnClickListener(v -> {
                        if (mListener != null) mListener.onNodeInfo(new NodeInfo(node), v);
                    });
                } else {
                    guide.setTag(null);
                    guide.setOnClickListener(null);
                }
            } else {
                guide.setVisibility(View.GONE);
                guide.setOnClickListener(null);
            }
        }
        holder.chevronView.setText(leaf ? "" : (node.expanded ? "▾" : "▸"));
        bindIcon(holder, node);
        holder.textView.setText(node.name);
        holder.textView.setTypeface(node.current ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        int color = MaterialColors.getColor(holder.textView,
                node.current ? com.google.android.material.R.attr.colorOnPrimaryContainer
                        : com.google.android.material.R.attr.colorOnSurface);
        holder.textView.setTextColor(color);
        holder.chevronView.setTextColor(Color.parseColor("#2196F3"));
        holder.itemView.setBackgroundColor(node.current
                ? MaterialColors.getColor(holder.itemView,
                        com.google.android.material.R.attr.colorPrimaryContainer)
                : Color.TRANSPARENT);
        // Meta line: child counts for loaded folders, file size for files.
        holder.metaView.setText(metaText(holder.itemView.getContext(), node));
        holder.dateView.setText(node.lastModified > 0
                ? DATE_FORMAT.format(new Date(node.lastModified)) : "");
        // In narrow (dual-pane portrait) widths the date column starves the name; drop it there.
        int rowWidth = holder.itemView.getWidth();
        int narrowThreshold = Math.round(500 * holder.itemView.getResources().getDisplayMetrics().density);
        holder.dateView.setVisibility(rowWidth > 0 && rowWidth < narrowThreshold ? View.GONE : View.VISIBLE);
        boolean checked = mChecked.containsKey(node.path.getUri().toString());
        holder.checkView.setText(checked ? "☑" : "☐");
        holder.checkView.setTextColor(MaterialColors.getColor(holder.checkView,
                checked ? androidx.appcompat.R.attr.colorPrimary
                        : com.google.android.material.R.attr.colorOnSurfaceVariant));
        holder.checkView.setOnClickListener(v -> {
            int at = holder.getBindingAdapterPosition();
            if (at < 0) return;
            String key = node.path.getUri().toString();
            if (mChecked.containsKey(key)) mChecked.remove(key);
            else mChecked.put(key, node.path);
            notifyItemChanged(at);
        });
        holder.chevronView.setOnClickListener(v -> {
            int at = holder.getBindingAdapterPosition();
            if (at >= 0 && !leaf) toggle(node, at);
        });
        holder.itemView.setOnClickListener(v -> {
            if (mListener == null) return;
            if (node.isDir) {
                mListener.onFolderSelected(node.path.getUri(), node.path);
                markCurrent(node);
                int at = holder.getBindingAdapterPosition();
                if (at >= 0 && !leaf && !node.expanded) toggle(node, at);
            } else {
                mListener.onFileSelected(node.path);
            }
        });
        holder.itemView.setOnLongClickListener(v -> {
            if (mListener != null) mListener.onNodeContextMenu(node.path, v);
            return true;
        });
    }

    @NonNull private final java.util.Map<String, android.graphics.drawable.Drawable> mApkIcons =
            new java.util.LinkedHashMap<>();

    @Nullable
    private android.graphics.drawable.Drawable apkIconFor(@NonNull Holder holder, @NonNull Node node) {
        String key = node.path.getUri().toString();
        if (mApkIcons.containsKey(key)) return mApkIcons.get(key);
        android.graphics.drawable.Drawable drawable = null;
        try {
            String filePath = node.path.getFilePath();
            if (filePath != null) {
                android.content.pm.PackageManager pm = holder.itemView.getContext().getPackageManager();
                android.content.pm.PackageInfo info = pm.getPackageArchiveInfo(filePath, 0);
                if (info != null && info.applicationInfo != null) {
                    info.applicationInfo.sourceDir = filePath;
                    info.applicationInfo.publicSourceDir = filePath;
                    drawable = info.applicationInfo.loadIcon(pm);
                }
            }
        } catch (Exception ignored) {
            drawable = null;
        }
        if (drawable != null && mApkIcons.size() < 64) {
            mApkIcons.put(key, drawable);
        }
        return drawable;
    }

    private void bindIcon(@NonNull Holder holder, @NonNull Node node) {
        int res;
        int tint;
        if (node.isDir) {
            res = R.drawable.ic_folder;
            tint = Color.parseColor("#FFB300");
        } else {
            String name = node.name.toLowerCase(java.util.Locale.ROOT);
            if (name.endsWith(".zip") || name.endsWith(".7z") || name.endsWith(".rar")
                    || name.endsWith(".tar") || name.endsWith(".gz") || name.endsWith(".xz")
                    || name.endsWith(".bz2") || name.endsWith(".zst")
                    || name.endsWith(".tgz") || name.endsWith(".txz")) {
                res = R.drawable.ic_archive;
                tint = Color.parseColor("#FB8C00");
            } else if (name.endsWith(".jpg") || name.endsWith(".jpeg") || name.endsWith(".png")
                    || name.endsWith(".gif") || name.endsWith(".webp") || name.endsWith(".bmp")
                    || name.endsWith(".svg")) {
                res = R.drawable.ic_image;
                tint = Color.parseColor("#42A5F5");
            } else {
                res = R.drawable.ic_description;
                tint = Color.parseColor("#90CAF9");
            }
        }
        if (!node.isDir && node.name.toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) {
            android.graphics.drawable.Drawable apkIcon = apkIconFor(holder, node);
            if (apkIcon != null) {
                holder.iconView.setImageDrawable(apkIcon);
                holder.iconView.setColorFilter(null);
                return;
            }
        }
        holder.iconView.setImageResource(res);
        holder.iconView.setColorFilter(tint);
    }

    @NonNull
    private String metaText(@NonNull Context context, @NonNull Node node) {
        if (node.isDir) {
            if (node.childFolders < 0) return "";
            StringBuilder sb = new StringBuilder();
            if (node.childFolders > 0) {
                sb.append(context.getResources().getQuantityString(
                        R.plurals.folder_count, node.childFolders, node.childFolders));
            }
            if (node.childFiles > 0) {
                if (sb.length() > 0) sb.append(" · ");
                sb.append(context.getResources().getQuantityString(
                        R.plurals.file_count, node.childFiles, node.childFiles));
            }
            return sb.toString();
        }
        try {
            long len = node.path.length();
            return len >= 0 ? android.text.format.Formatter.formatShortFileSize(context, len) : "";
        } catch (Exception e) {
            return "";
        }
    }

    @Override
    public int getItemCount() {
        return mNodes.size();
    }

    class Holder extends RecyclerView.ViewHolder {
        final TextView textView;
        final TextView chevronView;
        final TextView metaView;
        final TextView dateView;
        final TextView checkView;
        final ImageView iconView;
        final ImageView[] guides = new ImageView[MAX_GUIDES];
        final int guideColor;

        Holder(@NonNull View itemView) {
            super(itemView);
            textView = itemView.findViewById(R.id.fm_tree_name);
            chevronView = itemView.findViewById(R.id.fm_tree_chevron);
            metaView = itemView.findViewById(R.id.fm_tree_meta);
            dateView = itemView.findViewById(R.id.fm_tree_date);
            checkView = itemView.findViewById(R.id.fm_tree_check);
            iconView = itemView.findViewById(R.id.fm_tree_icon);
            LinearLayout guideContainer = itemView.findViewById(R.id.fm_tree_guides);
            guideColor = MaterialColors.getColor(itemView,
                    com.google.android.material.R.attr.colorOnSurfaceVariant, Color.GRAY);
            for (int i = 0; i < MAX_GUIDES; i++) {
                ImageView guide = new ImageView(itemView.getContext());
                guide.setLayoutParams(new LinearLayout.LayoutParams(
                        Math.round(16 * itemView.getResources().getDisplayMetrics().density),
                        ViewGroup.LayoutParams.MATCH_PARENT));
                guide.setVisibility(View.GONE);
                guideContainer.addView(guide);
                guides[i] = guide;
            }
        }
    }

    private static final class RootEntry {
        @NonNull final Path path;
        @NonNull final String label;
        final boolean isLast;

        RootEntry(@NonNull Path path, @NonNull String label, boolean isLast) {
            this.path = path;
            this.label = label;
            this.isLast = isLast;
        }
    }

    @NonNull
    private static List<RootEntry> collectRoots(@NonNull Context ctx, @NonNull Path current) {
        List<RootEntry> roots = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        // With root/Shizuku/ADB the whole filesystem is reachable: expose / as a tree root so
        // /data, /system and other closed partitions can be browsed like any other source.
        if (Ops.hasRoot() || Ops.isShizuku() || Ops.isAdb()) {
            roots.add(new RootEntry(Paths.get("/"), ctx.getString(R.string.fm_system_root), true));
            seen.add("/");
        }
        try {
            ArrayMap<String, Uri> locations = StorageUtils.getAllStorageLocations(ctx);
            for (int i = 0; i < locations.size(); i++) {
                Uri uri = locations.valueAt(i);
                if (uri == null || !seen.add(uri.toString())) continue;
                try {
                    roots.add(new RootEntry(Paths.get(uri), String.valueOf(locations.keyAt(i)), true));
                } catch (Exception ignored) {
                    // unreadable location: skip it, other roots still show
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Could not list storage locations for tree", e);
        }
        try {
            File trashDir = FmTrash.primaryTrashDir();
            if (trashDir.isDirectory() && seen.add(trashDir.getAbsolutePath())) {
                roots.add(new RootEntry(Paths.get(trashDir), ctx.getString(R.string.fm_trash), true));
            }
        } catch (Exception ignored) {
            // trash root is optional
        }
        if (roots.isEmpty()) {
            Path root = volumeRoot(current);
            roots.add(new RootEntry(root, displayName(root), true));
        }
        for (int i = 0; i < roots.size(); i++) {
            RootEntry r = roots.get(i);
            roots.set(i, new RootEntry(r.path, r.label, i == roots.size() - 1));
        }
        return roots;
    }

    private static int pathLength(@NonNull Path path) {
        String filePath = path.getFilePath();
        return filePath != null ? filePath.length() : path.getUri().toString().length();
    }

    private static boolean contains(@NonNull Path root, @NonNull Path current) {
        String rootPath = root.getFilePath();
        String currentPath = current.getFilePath();
        if (rootPath != null && currentPath != null) {
            if ("/".equals(rootPath)) return currentPath.startsWith("/");
            return currentPath.equals(rootPath) || currentPath.startsWith(rootPath + "/");
        }
        String rootUri = root.getUri().toString();
        String currentUri = current.getUri().toString();
        return currentUri.equals(rootUri) || currentUri.startsWith(rootUri);
    }

    private static final class EntryInfo {
        @NonNull final Path path;
        final boolean directory;
        @NonNull final String name;
        final long lastModified;

        EntryInfo(@NonNull Path path) {
            this.path = path;
            boolean dir = false;
            long lm = 0;
            try {
                dir = path.isDirectory();
            } catch (Exception ignored) {
            }
            try {
                lm = path.lastModified();
            } catch (Exception ignored) {
                // date stays blank for unreadable entries
            }
            this.directory = dir;
            this.name = displayName(path);
            this.lastModified = lm;
        }
    }

    @NonNull
    private static List<EntryInfo> listEntriesUncached(@NonNull Path dir) {
        List<EntryInfo> out = new ArrayList<>();
        Path[] children;
        try {
            children = dir.listFiles();
        } catch (Exception e) {
            // Unreadable folder (revoked SAF grant, unmounted SD): treat as empty, keep going.
            return out;
        }
        if (children == null) return out;
        // isDirectory() and displayName() can both mean an IPC/stat call. Compute them once per
        // entry instead of once per comparison in the sort below.
        List<EntryInfo> infos = new ArrayList<>(children.length);
        for (Path child : children) {
            if (child != null) infos.add(new EntryInfo(child));
        }
        infos.sort((a, b) -> {
            if (a.directory != b.directory) return a.directory ? -1 : 1;
            return a.name.compareToIgnoreCase(b.name);
        });
        out.addAll(infos);
        return out;
    }

    @NonNull
    private List<Path> listEntries(@NonNull Path dir) {
        String key = dir.getUri().toString();
        List<Path> cached = mDirectoryCache.get(key);
        if (cached != null) return cached;
        List<EntryInfo> infos = listEntriesUncached(dir);
        List<Path> entries = new ArrayList<>(infos.size());
        for (EntryInfo info : infos) {
            mEntryMeta.put(info.path.getUri().toString(), info);
            entries.add(info.path);
        }
        mDirectoryCache.put(key, entries);
        return entries;
    }

    @NonNull
    private static Path volumeRoot(@NonNull Path current) {
        Path root = current;
        Path parent;
        while ((parent = root.getParent()) != null) {
            String parentPath = parent.getFilePath();
            if ("/storage/emulated".equals(parentPath) || "/storage".equals(parentPath)) {
                break;
            }
            root = parent;
        }
        return root;
    }

    /**
     * X-plore-style guide column: a continuous vertical stroke through the full row height,
     * a small node dot where this row branches off, an elbow to the chevron, and a rounded
     * bend for the last child instead of a sharp └ corner.
     */
    private static final class GuideDrawable extends Drawable {
        final char kind;
        final boolean ownBranch;
        private final Paint paint;

        GuideDrawable(char kind, int color, boolean ownBranch) {
            this.kind = kind;
            this.ownBranch = ownBranch;
            paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            int w = getBounds().width();
            int h = getBounds().height();
            float x = w / 2f;
            float half = h / 2f;
            float stroke = Math.max(1f, w / 16f);
            paint.setStrokeWidth(stroke);
            boolean last = kind == '└';
            // The vertical line of an ancestor level runs through this row; for the last
            // child it stops at its dot and bends into the row instead.
            if (!ownBranch || !last) {
                canvas.drawLine(x, 0, x, h, paint);
            } else {
                canvas.drawLine(x, 0, x, half, paint);
            }
            if (ownBranch) {
                float dot = Math.max(2.5f, w / 5f);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(x, half, dot, paint);
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawLine(x + dot, half, w, half, paint);
                if (last) {
                    // Rounded bend: from the end of the vertical stroke curve down into the
                    // horizontal branch, the way X-plore closes the last sibling's line.
                    android.graphics.Path path = new android.graphics.Path();
                    path.moveTo(x, half);
                    path.quadTo(x, h - stroke, x + dot, h - stroke);
                    canvas.drawPath(path, paint);
                }
            }
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
        }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }

    @NonNull
    private static String displayName(@NonNull Path path) {
        String name = path.getName();
        if (name != null && !name.isEmpty()) return name;
        String filePath = path.getFilePath();
        return filePath == null || filePath.isEmpty() ? "/" : filePath;
    }
}
