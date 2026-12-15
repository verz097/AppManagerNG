// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.fm.dialogs;

import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.os.BundleCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.color.MaterialColors;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.github.muntashirakon.AppManager.R;
import io.github.muntashirakon.AppManager.logs.Log;
import io.github.muntashirakon.AppManager.utils.ThreadUtils;
import io.github.muntashirakon.dialog.CapsuleBottomSheetDialogFragment;
import io.github.muntashirakon.dialog.DialogTitleBuilder;
import io.github.muntashirakon.io.Path;
import io.github.muntashirakon.io.Paths;

/**
 * Folder tree of the current storage volume: ancestors of the folder being viewed start
 * expanded and the current folder is highlighted, other branches expand lazily (folders only)
 * as the user taps their chevron. Tapping a folder name navigates the file manager there.
 */
public class FmTreeDialogFragment extends CapsuleBottomSheetDialogFragment {
    public static final String TAG = FmTreeDialogFragment.class.getSimpleName();

    private static final String ARG_URI = "uri";

    public interface OnPathSelectedListener {
        void onPathSelected(@NonNull Uri uri);
    }

    @NonNull
    public static FmTreeDialogFragment getInstance(@NonNull Uri uri) {
        FmTreeDialogFragment fragment = new FmTreeDialogFragment();
        Bundle args = new Bundle();
        args.putParcelable(ARG_URI, uri);
        fragment.setArguments(args);
        return fragment;
    }

    @Nullable private OnPathSelectedListener mListener;
    private TreeAdapter mAdapter;

    public void setOnPathSelectedListener(@Nullable OnPathSelectedListener listener) {
        mListener = listener;
    }

    @NonNull
    @Override
    public View initRootView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.dialog_fm_tree, container, false);
    }

    @Override
    public void onBodyInitialized(@NonNull View view, @Nullable Bundle savedInstanceState) {
        setHeader(new DialogTitleBuilder(requireContext())
                .setTitle(R.string.fm_tree_view)
                .build());
        Uri uri = BundleCompat.getParcelable(requireArguments(), ARG_URI, Uri.class);
        RecyclerView list = view.findViewById(R.id.fm_tree_list);
        list.setLayoutManager(new LinearLayoutManager(requireContext()));
        mAdapter = new TreeAdapter(uri);
        list.setAdapter(mAdapter);
        if (uri != null) {
            mAdapter.loadInitial(Paths.get(uri));
        }
    }

    private static final class Node {
        @NonNull final Path path;
        @NonNull final String name;
        final int depth;
        boolean expanded;
        boolean loaded;
        @NonNull final List<Node> children = new ArrayList<>();
        final boolean current;

        Node(@NonNull Path path, @NonNull String name, int depth, boolean current) {
            this.path = path;
            this.name = name;
            this.depth = depth;
            this.current = current;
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
        private static List<RootEntry> collectRoots(@Nullable android.content.Context ctx,
                                                        @NonNull Path current) {
            List<RootEntry> roots = new ArrayList<>();
            java.util.Set<String> seen = new java.util.HashSet<>();
            if (ctx != null) {
                try {
                    androidx.collection.ArrayMap<String, Uri> locations =
                            io.github.muntashirakon.AppManager.utils.StorageUtils.getAllStorageLocations(ctx);
                    for (int i = 0; i < locations.size(); i++) {
                        Uri uri = locations.valueAt(i);
                        if (uri == null) continue;
                        String key = uri.toString();
                        if (!seen.add(key)) continue;
                        try {
                            roots.add(new RootEntry(Paths.get(uri), String.valueOf(locations.keyAt(i))));
                        } catch (Exception ignored) {
                            // unreadable location: skip it, other roots still show
                        }
                    }
                } catch (Exception e) {
                    Log.w(TAG, "Could not list storage locations for tree", e);
                }
                // Trash root (primary volume), Twig-style, when it exists
                try {
                    java.io.File trashDir = io.github.muntashirakon.AppManager.fm.FmTrash.primaryTrashDir();
                    if (trashDir.isDirectory() && seen.add(trashDir.getAbsolutePath())) {
                        roots.add(new RootEntry(Paths.get(trashDir),
                                ctx.getString(R.string.fm_trash)));
                    }
                } catch (Exception ignored) {
                    // trash root is optional
                }
            }
            if (roots.isEmpty()) {
                roots.add(new RootEntry(volumeRoot(current), displayName(volumeRoot(current))));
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

        private void flatten(@NonNull Node node, @NonNull List<Node> out) {
            out.add(node);
            if (node.expanded) {
                for (Node child : node.children) {
                    flatten(child, out);
                }
            }
        }


    private final class TreeAdapter extends RecyclerView.Adapter<TreeAdapter.Holder> {
        @NonNull private final List<Node> mNodes = new ArrayList<>();
        @Nullable private final Uri mInitialUri;

        TreeAdapter(@Nullable Uri initialUri) {
            mInitialUri = initialUri;
        }

        void loadInitial(@NonNull Path current) {
            android.content.Context ctx = getContext();
            ThreadUtils.postOnBackgroundThread(() -> {
                List<Node> built = new ArrayList<>();
                try {
                    // One tree, every source (Twig-style): all storage locations are roots,
                    // the branch containing the viewed folder starts expanded, the rest
                    // expand lazily on their chevron.
                    for (RootEntry rootEntry : collectRoots(ctx, current)) {
                        Path root = rootEntry.path;
                        Node rootNode = new Node(root, rootEntry.label, 0, root.equals(current));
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
                        }
                        flatten(rootNode, built);
                    }
                } catch (Exception e) {
                    Log.w(TAG, "Could not build folder tree", e);
                }
                ThreadUtils.postOnMainThread(() -> {
                    mNodes.clear();
                    mNodes.addAll(built);
                    notifyDataSetChanged();
                });
            });
        }

        private void buildChildren(@NonNull Node parent, @NonNull List<Path> chain, int depth) {
            parent.children.clear();
            for (Path child : listFolders(parent.path)) {
                boolean onChain = depth < chain.size() && chain.get(depth).equals(child);
                Node node = new Node(child, displayName(child), depth, onChain && depth == chain.size() - 1);
                parent.children.add(node);
                if (onChain) {
                    node.expanded = true;
                    node.loaded = true;
                    buildChildren(node, chain, depth + 1);
                }
            }
        }

        private void toggle(@NonNull Node node, int position) {
            if (!node.loaded) {
                node.loaded = true;
                node.expanded = true;
                ThreadUtils.postOnBackgroundThread(() -> {
                    List<Node> kids = new ArrayList<>();
                    for (Path child : listFolders(node.path)) {
                        kids.add(new Node(child, displayName(child), node.depth + 1, false));
                    }
                    ThreadUtils.postOnMainThread(() -> {
                        if (!node.expanded) return;
                        node.children.clear();
                        node.children.addAll(kids);
                        int insertedAt = position + 1;
                        mNodes.addAll(insertedAt, kids);
                        notifyItemRangeInserted(insertedAt, kids.size());
                        notifyItemChanged(position);
                    });
                });
                notifyItemChanged(position);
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
                int insertedAt = position + 1;
                mNodes.addAll(insertedAt, node.children);
                if (!node.children.isEmpty()) notifyItemRangeInserted(insertedAt, node.children.size());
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
            boolean leaf = node.loaded && node.children.isEmpty();
            holder.chevronView.setText(leaf ? "" : (node.expanded ? "▾" : "▸"));
            holder.textView.setText(node.name);
            holder.itemView.setPaddingRelative(
                    node.depth * Math.round(20 * holder.itemView.getResources().getDisplayMetrics().density),
                    0, 0, 0);
            holder.textView.setTypeface(node.current ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            int color = MaterialColors.getColor(holder.textView,
                    node.current ? androidx.appcompat.R.attr.colorPrimary
                            : com.google.android.material.R.attr.colorOnSurface);
            holder.textView.setTextColor(color);
            holder.textView.setBackgroundColor(node.current
                    ? MaterialColors.getColor(holder.textView,
                            com.google.android.material.R.attr.colorPrimaryContainer)
                    : android.graphics.Color.TRANSPARENT);
            holder.chevronView.setTextColor(color);
            holder.chevronView.setOnClickListener(v -> {
                if (!leaf) toggle(node, holder.getBindingAdapterPosition());
            });
            holder.itemView.setOnClickListener(v -> {
                if (mListener != null) {
                    mListener.onPathSelected(node.path.getUri());
                }
                dismiss();
            });
        }

        @Override
        public int getItemCount() {
            synchronized (mNodes) {
                return mNodes.size();
            }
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
    }

    @NonNull
    private static List<Path> listFolders(@NonNull Path dir) {
        List<Path> out = new ArrayList<>();
        Path[] children = dir.listFiles();
        if (children == null) return out;
        for (Path child : children) {
            try {
                if (child.isDirectory()) out.add(child);
            } catch (Exception ignored) {
                // unreadable entries are skipped, as in the main list
            }
        }
        out.sort((a, b) -> displayName(a).compareToIgnoreCase(displayName(b)));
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
