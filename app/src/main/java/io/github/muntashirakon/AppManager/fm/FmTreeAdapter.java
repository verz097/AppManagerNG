// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.fm;

import android.content.Context;
import android.graphics.Typeface;
import android.net.Uri;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.collection.ArrayMap;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import io.github.muntashirakon.AppManager.R;
import io.github.muntashirakon.AppManager.logs.Log;
import io.github.muntashirakon.AppManager.utils.StorageUtils;
import io.github.muntashirakon.AppManager.utils.ThreadUtils;
import io.github.muntashirakon.io.Path;
import io.github.muntashirakon.io.Paths;

/**
 * Twig-style main-pane tree browsing: every storage source is a root that expands in place,
 * folders and files of an expanded branch are shown inline, and the last tapped folder is the
 * current directory (highlighted). Branches stay open while other branches are explored.
 * Row tap on a folder makes it current (and expands it); the chevron pins/unpins a branch;
 * tapping a file opens it; long-pressing a file asks for its properties.
 */
public class FmTreeAdapter extends RecyclerView.Adapter<FmTreeAdapter.Holder> {
    public interface Listener {
        void onFolderSelected(@NonNull Uri uri, @NonNull Path path);
        void onFileSelected(@NonNull Path path);
        void onFileLongPress(@NonNull Path path);
    }

    private static final String TAG = "FmTreeAdapter";

    private static final class Node {
        @NonNull final Path path;
        @NonNull final String name;
        final int depth;
        final boolean isDir;
        boolean expanded;
        boolean loaded;
        boolean current;
        @NonNull final List<Node> children = new ArrayList<>();

        Node(@NonNull Path path, @NonNull String name, int depth, boolean isDir) {
            this.path = path;
            this.name = name;
            this.depth = depth;
            this.isDir = isDir;
        }
    }

    @NonNull private final List<Node> mNodes = new ArrayList<>();
    @Nullable private final Listener mListener;
    @Nullable private Node mCurrentNode;

    public FmTreeAdapter(@Nullable Listener listener) {
        mListener = listener;
    }

    public void loadInitial(@NonNull Context context, @NonNull Path current) {
        ThreadUtils.postOnBackgroundThread(() -> {
            List<Node> built = new ArrayList<>();
            Node currentNode = null;
            try {
                for (RootEntry rootEntry : collectRoots(context, current)) {
                    Node rootNode = new Node(rootEntry.path, rootEntry.label, 0, true);
                    if (contains(rootEntry.path, current) || rootEntry.path.equals(current)) {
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
                    flatten(rootNode, built);
                }
            } catch (Exception e) {
                Log.w(TAG, "Could not build main folder tree", e);
            }
            final Node found = currentNode;
            ThreadUtils.postOnMainThread(() -> {
                mNodes.clear();
                mNodes.addAll(built);
                mCurrentNode = found;
                notifyDataSetChanged();
            });
        });
    }

    /** Marks the given folder current, expanding ancestors and scrolling it into view. */
    public void revealCurrent(@NonNull Path current) {
        int index = -1;
        Node target = null;
        for (int i = 0; i < mNodes.size(); i++) {
            if (mNodes.get(i).path.equals(current)) {
                index = i;
                target = mNodes.get(i);
                break;
            }
        }
        if (target == null) {
            // Ancestors may be collapsed: expand the chain from the roots and rebuild.
            ThreadUtils.postOnBackgroundThread(() -> {
                for (Node node : mNodes) {
                    if (node.isDir && contains(node.path, current)) {
                        node.expanded = true;
                        if (!node.loaded) loadChildren(node);
                    }
                }
                // Expand deeper levels along the path as well.
                expandChainTo(current);
                List<Node> rebuilt = new ArrayList<>();
                for (Node node : mNodes) {
                    if (node.depth == 0) flatten(node, rebuilt);
                }
                ThreadUtils.postOnMainThread(() -> {
                    int prev = mCurrentNode == null ? -1 : mNodes.indexOf(mCurrentNode);
                    if (mCurrentNode != null) mCurrentNode.current = false;
                    mNodes.clear();
                    mNodes.addAll(rebuilt);
                    mCurrentNode = findByPath(current);
                    if (mCurrentNode != null) mCurrentNode.current = true;
                    notifyDataSetChanged();
                    int at = mCurrentNode == null ? -1 : mNodes.indexOf(mCurrentNode);
                    if (at >= 0) notifyItemChanged(at);
                });
            });
            return;
        }
        if (mCurrentNode != null && mCurrentNode != target) {
            mCurrentNode.current = false;
            int prevIndex = mNodes.indexOf(mCurrentNode);
            if (prevIndex >= 0) notifyItemChanged(prevIndex);
        }
        target.current = true;
        mCurrentNode = target;
        notifyItemChanged(index);
    }

    private void expandChainTo(@NonNull Path current) {
        // Walk the flattened roots' children recursively while collapsed branches hide the target.
        List<Node> stack = new ArrayList<>();
        for (Node node : mNodes) {
            if (node.depth == 0) stack.add(node);
        }
        while (!stack.isEmpty()) {
            Node node = stack.remove(stack.size() - 1);
            if (!node.isDir) continue;
            if (contains(node.path, current)) {
                node.expanded = true;
                if (!node.loaded) loadChildren(node);
                stack.addAll(node.children);
            }
        }
    }

    @Nullable
    private Node findCurrent(@NonNull Node node) {
        // Current is flagged during build; this is only a fallback lookup by stored reference.
        return node.current ? node : null;
    }

    @Nullable
    private Node findByPath(@NonNull Path target) {
        for (Node node : mNodes) {
            if (node.path.equals(target)) return node;
        }
        return null;
    }

    private void buildChildren(@NonNull Node parent, @NonNull List<Path> chain, int depth) {
        parent.children.clear();
        for (Path child : listEntries(parent.path)) {
            boolean onChain = depth < chain.size() && chain.get(depth).equals(child);
            Node node = new Node(child, displayName(child), depth, child.isDirectory());
            node.current = onChain && depth == chain.size() - 1;
            parent.children.add(node);
            if (onChain && node.isDir) {
                node.expanded = true;
                node.loaded = true;
                buildChildren(node, chain, depth + 1);
            }
        }
    }

    private void loadChildren(@NonNull Node parent) {
        parent.children.clear();
        for (Path child : listEntries(parent.path)) {
            parent.children.add(new Node(child, displayName(child), parent.depth + 1, child.isDirectory()));
        }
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
            notifyItemChanged(position);
            ThreadUtils.postOnBackgroundThread(() -> {
                List<Node> kids = new ArrayList<>();
                for (Path child : listEntries(node.path)) {
                    kids.add(new Node(child, displayName(child), node.depth + 1, child.isDirectory()));
                }
                ThreadUtils.postOnMainThread(() -> {
                    if (!node.expanded) return;
                    node.children.clear();
                    node.children.addAll(kids);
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
            int end = position + 1;
            while (end < mNodes.size() && mNodes.get(end).depth > node.depth) end++;
            int removed = end - position - 1;
            mNodes.subList(position + 1, end).clear();
            if (removed > 0) notifyItemRangeRemoved(position + 1, removed);
            notifyItemChanged(position);
        } else {
            node.expanded = true;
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
        holder.chevronView.setText(leaf ? "" : (node.expanded ? "▾" : "▸"));
        holder.textView.setText(node.name);
        holder.itemView.setPaddingRelative(
                node.depth * Math.round(20 * holder.itemView.getResources().getDisplayMetrics().density),
                0, 0, 0);
        holder.textView.setTypeface(node.current ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        int color = MaterialColors.getColor(holder.textView,
                node.current ? com.google.android.material.R.attr.colorOnPrimaryContainer
                        : com.google.android.material.R.attr.colorOnSurface);
        holder.textView.setTextColor(color);
        holder.chevronView.setTextColor(color);
        holder.textView.setBackgroundColor(node.current
                ? MaterialColors.getColor(holder.textView,
                        com.google.android.material.R.attr.colorPrimaryContainer)
                : android.graphics.Color.TRANSPARENT);
        holder.chevronView.setOnClickListener(v -> {
            int at = holder.getBindingAdapterPosition();
            if (at >= 0 && !leaf) toggle(node, at);
        });
        holder.itemView.setOnClickListener(v -> {
            if (mListener == null) return;
            if (node.isDir) {
                mListener.onFolderSelected(node.path.getUri(), node.path);
                if (!leaf && !node.expanded) {
                    int at = holder.getBindingAdapterPosition();
                    if (at >= 0) toggle(node, at);
                }
            } else {
                mListener.onFileSelected(node.path);
            }
        });
        holder.itemView.setOnLongClickListener(v -> {
            if (node.isDir) {
                int at = holder.getBindingAdapterPosition();
                if (at >= 0 && !leaf) toggle(node, at);
            } else if (mListener != null) {
                mListener.onFileLongPress(node.path);
            }
            return true;
        });
    }

    @Override
    public int getItemCount() {
        return mNodes.size();
    }

    class Holder extends RecyclerView.ViewHolder {
        final TextView textView;
        final TextView chevronView;

        Holder(@NonNull View itemView) {
            super(itemView);
            textView = itemView.findViewById(R.id.fm_tree_name);
            chevronView = itemView.findViewById(R.id.fm_tree_chevron);
        }
    }

    private static final class RootEntry {
        @NonNull final Path path;
        @NonNull final String label;

        RootEntry(@NonNull Path path, @NonNull String label) {
            this.path = path;
            this.label = label;
        }
    }

    @NonNull
    private static List<RootEntry> collectRoots(@NonNull Context ctx, @NonNull Path current) {
        List<RootEntry> roots = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        try {
            ArrayMap<String, Uri> locations = StorageUtils.getAllStorageLocations(ctx);
            for (int i = 0; i < locations.size(); i++) {
                Uri uri = locations.valueAt(i);
                if (uri == null || !seen.add(uri.toString())) continue;
                try {
                    roots.add(new RootEntry(Paths.get(uri), String.valueOf(locations.keyAt(i))));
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
                roots.add(new RootEntry(Paths.get(trashDir), ctx.getString(R.string.fm_trash)));
            }
        } catch (Exception ignored) {
            // trash root is optional
        }
        if (roots.isEmpty()) {
            Path root = volumeRoot(current);
            roots.add(new RootEntry(root, displayName(root)));
        }
        return roots;
    }

    private static boolean contains(@NonNull Path root, @NonNull Path current) {
        String rootPath = root.getFilePath();
        String currentPath = current.getFilePath();
        if (rootPath != null && currentPath != null) {
            return currentPath.equals(rootPath) || currentPath.startsWith(rootPath + "/");
        }
        String rootUri = root.getUri().toString();
        String currentUri = current.getUri().toString();
        return currentUri.equals(rootUri) || currentUri.startsWith(rootUri);
    }

    @NonNull
    private static List<Path> listEntries(@NonNull Path dir) {
        List<Path> out = new ArrayList<>();
        Path[] children = dir.listFiles();
        if (children == null) return out;
        for (Path child : children) {
            out.add(child);
        }
        out.sort((a, b) -> {
            boolean ad = a.isDirectory();
            boolean bd = b.isDirectory();
            if (ad != bd) return ad ? -1 : 1;
            return displayName(a).compareToIgnoreCase(displayName(b));
        });
        return out;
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

    @NonNull
    private static String displayName(@NonNull Path path) {
        String name = path.getName();
        if (name != null && !name.isEmpty()) return name;
        String filePath = path.getFilePath();
        return filePath == null || filePath.isEmpty() ? "/" : filePath;
    }
}
