// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.details.components;

import android.content.pm.ActivityInfo;
import android.content.pm.ComponentInfo;
import android.content.pm.ProviderInfo;
import android.content.pm.ServiceInfo;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import io.github.muntashirakon.AppManager.details.AppDetailsFragment;
import io.github.muntashirakon.AppManager.details.AppDetailsViewModel;
import io.github.muntashirakon.AppManager.details.struct.AppDetailsComponentItem;
import io.github.muntashirakon.AppManager.details.struct.AppDetailsItem;

/**
 * Turns the components of one app into a flat, drawable tree rooted at a single component. Edges are taken from the
 * data the component tabs already have: the process a component runs in, the intent actions and categories it declares,
 * and the authorities/hosts its manifest data uses. Nothing here starts or changes a component; the tree is only an
 * explanation of what would be affected when the root component is frozen or blocked.
 */
public final class ComponentRelationGraph {
    public static final int KIND_GROUP = 0;
    public static final int KIND_ACTIVITY = 1;
    public static final int KIND_SERVICE = 2;
    public static final int KIND_RECEIVER = 3;
    public static final int KIND_PROVIDER = 4;

    /** How many components one branch may show, and how many leaves the whole tree may contain.
     *  The per-group cap matches the total cap: a branch is only ever cut by the total budget, so
     *  batch freeze/unfreeze of a group always covers every member the header announces
     *  (previously capped at 40 displayed leaves, silently freezing 40 of 68). Collapsing groups
     *  and the text filter keep long trees scrollable. */
    private static final int MAX_PER_GROUP = 120;
    private static final int MAX_LEAVES = 120;

    public static final class Node {
        @NonNull public final String title;
        @NonNull public final String subtitle;
        public final int depth;
        /** Index of the node this one hangs from, or -1 for the root. */
        public final int parent;
        public final int kind;
        @AppDetailsFragment.Property public final int property;
        public final boolean blocked;
        @Nullable public final AppDetailsComponentItem item;

        Node(@NonNull String title, @NonNull String subtitle, int depth, int parent, int kind,
             @AppDetailsFragment.Property int property, boolean blocked,
             @Nullable AppDetailsComponentItem item) {
            this.title = title;
            this.subtitle = subtitle;
            this.depth = depth;
            this.parent = parent;
            this.kind = kind;
            this.property = property;
            this.blocked = blocked;
            this.item = item;
        }

        public boolean isComponent() {
            return item != null;
        }
    }

    private static final class Candidate {
        @NonNull final AppDetailsComponentItem item;
        @AppDetailsFragment.Property final int property;
        final int kind;
        @NonNull final Set<String> actions;
        @NonNull final Set<String> categories;
        @NonNull final Set<String> hosts;
        @NonNull final Set<String> schemes;
        @Nullable final String process;
        final boolean exported;
        @Nullable final String permission;
        // Split once at construction: authorities() used to re-split (regex) the root's and every
        // candidate's authority string for every comparison when building the graph.
        @NonNull final Set<String> authoritySet;

        Candidate(@NonNull AppDetailsComponentItem item, @AppDetailsFragment.Property int property,
                  @NonNull Map<String, AppDetailsViewModel.ComponentIntentDetails> details) {
            this.item = item;
            this.property = property;
            this.kind = kindOf(item, property);
            AppDetailsViewModel.ComponentIntentDetails intentDetails = lookup(details, item.name);
            actions = intentDetails == null ? Collections.emptySet() : intentDetails.actions;
            categories = intentDetails == null ? Collections.emptySet() : intentDetails.categories;
            hosts = intentDetails == null ? Collections.emptySet() : intentDetails.hosts;
            schemes = intentDetails == null ? Collections.emptySet() : intentDetails.schemes;
            process = item.item.processName;
            exported = item.item.exported;
            permission = permissionOf(item.item);
            authoritySet = splitAuthorities(authorities());
        }

        // ComponentInfo itself carries no permission; services name a required permission and
        // providers name read/write permissions.
        @Nullable
        private static String permissionOf(@NonNull ComponentInfo info) {
            if (info instanceof ServiceInfo) return ((ServiceInfo) info).permission;
            if (info instanceof ProviderInfo) {
                ProviderInfo provider = (ProviderInfo) info;
                return provider.writePermission != null ? provider.writePermission : provider.readPermission;
            }
            return null;
        }

        @NonNull String authorities() {
            if (!(item.item instanceof ProviderInfo)) return "";
            String authority = ((ProviderInfo) item.item).authority;
            return authority == null ? "" : authority;
        }
    }

    private ComponentRelationGraph() {
    }

    /**
     * Builds the tree. kindLabels holds four entries, from {@link #KIND_ACTIVITY} to {@link #KIND_PROVIDER}; the
     * relation labels are passed in so this stays a plain data transformation that can be unit-tested without a theme.
     */
    @NonNull
    public static List<Node> build(@NonNull AppDetailsComponentItem root,
                                   @AppDetailsFragment.Property int rootProperty,
                                   @NonNull List<AppDetailsItem<?>> activities,
                                   @NonNull List<AppDetailsItem<?>> services,
                                   @NonNull List<AppDetailsItem<?>> receivers,
                                   @NonNull List<AppDetailsItem<?>> providers,
                                   @NonNull Map<String, AppDetailsViewModel.ComponentIntentDetails> details,
                                   @NonNull String[] kindLabels,
                                   @NonNull String processLabel, @NonNull String actionLabel,
                                   @NonNull String categoryLabel, @NonNull String authorityLabel,
                                   @NonNull String schemeLabel,
                                   @NonNull String componentsLabel, @NonNull String blockedLabel,
                                   @NonNull String rootLabel, @NonNull String exportedLabel) {
        List<Node> nodes = new ArrayList<>();
        Candidate rootCandidate = new Candidate(root, rootProperty, details);
        nodes.add(new Node(simpleName(root.name), rootKindLabel(rootCandidate, kindLabels, rootLabel), 0, -1,
                rootCandidate.kind, rootProperty, root.isBlocked(), root));

        List<Candidate> all = new ArrayList<>();
        addCandidates(all, activities, AppDetailsFragment.ACTIVITIES, details);
        addCandidates(all, services, AppDetailsFragment.SERVICES, details);
        addCandidates(all, receivers, AppDetailsFragment.RECEIVERS, details);
        addCandidates(all, providers, AppDetailsFragment.PROVIDERS, details);

        Map<String, List<Candidate>> byProcess = new LinkedHashMap<>();
        Map<String, List<Candidate>> byAction = new LinkedHashMap<>();
        Map<String, List<Candidate>> byCategory = new LinkedHashMap<>();
        Map<String, List<Candidate>> byAuthority = new LinkedHashMap<>();
        Map<String, List<Candidate>> byScheme = new LinkedHashMap<>();
        for (Candidate candidate : all) {
            if (candidate.item == root || candidate.item.name.equals(root.name)) continue;
            if (candidate.process != null && !candidate.process.isEmpty()
                    && candidate.process.equals(rootCandidate.process)) {
                add(byProcess, candidate.process, candidate);
            }
            for (String action : intersection(rootCandidate.actions, candidate.actions)) {
                add(byAction, action, candidate);
            }
            for (String category : intersection(rootCandidate.categories, candidate.categories)) {
                add(byCategory, category, candidate);
            }
            for (String authority : sharedAuthorities(rootCandidate, candidate)) {
                add(byAuthority, authority, candidate);
            }
            for (String scheme : intersection(rootCandidate.schemes, candidate.schemes)) {
                add(byScheme, scheme, candidate);
            }
        }

        // A component can be linked for several reasons at once; count them so a leaf can show how many
        // groups it appears in instead of looking like unrelated duplicates.
        Map<String, Integer> linkCounts = new LinkedHashMap<>();
        countLinks(linkCounts, byProcess);
        countLinks(linkCounts, byAction);
        countLinks(linkCounts, byCategory);
        countLinks(linkCounts, byAuthority);
        countLinks(linkCounts, byScheme);

        addGroup(nodes, processLabel, byProcess, kindLabels, componentsLabel, blockedLabel, exportedLabel,
                linkCounts, true);
        addGroup(nodes, actionLabel, byAction, kindLabels, componentsLabel, blockedLabel, exportedLabel,
                linkCounts, false);
        addGroup(nodes, categoryLabel, byCategory, kindLabels, componentsLabel, blockedLabel, exportedLabel,
                linkCounts, false);
        addGroup(nodes, authorityLabel, byAuthority, kindLabels, componentsLabel, blockedLabel, exportedLabel,
                linkCounts, false);
        addGroup(nodes, schemeLabel, byScheme, kindLabels, componentsLabel, blockedLabel, exportedLabel,
                linkCounts, false);
        return nodes;
    }

    /**
     * Computes the rows to actually draw from a built tree: a text filter (matching leaves keep their
     * ancestor groups, so a hit is never orphaned) and/or collapsed depth-1 groups (their children are
     * hidden). An active filter overrides collapsing, so matches inside a collapsed group still show.
     * Parent indexes are remapped to the returned list; the input list is not modified.
     */
    @NonNull
    public static List<Node> visibleNodes(@NonNull List<Node> nodes, @Nullable String query,
                                          @NonNull Set<String> collapsedGroupTitles) {
        if (nodes.isEmpty()) return nodes;
        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        Set<Integer> keep = new HashSet<>();
        keep.add(0);
        if (needle.isEmpty()) {
            for (int i = 1; i < nodes.size(); i++) {
                if (!isUnderCollapsedGroup(nodes, i, collapsedGroupTitles)) keep.add(i);
            }
        } else {
            for (int i = 1; i < nodes.size(); i++) {
                Node node = nodes.get(i);
                if (node.title.toLowerCase(Locale.ROOT).contains(needle)
                        || node.subtitle.toLowerCase(Locale.ROOT).contains(needle)) {
                    keep.add(i);
                    int parent = node.parent;
                    while (parent > 0 && parent < nodes.size()) {
                        keep.add(parent);
                        parent = nodes.get(parent).parent;
                    }
                }
            }
        }
        List<Node> visible = new ArrayList<>(keep.size());
        Map<Integer, Integer> remap = new LinkedHashMap<>();
        for (int i = 0; i < nodes.size(); i++) {
            if (!keep.contains(i)) continue;
            Node node = nodes.get(i);
            int newIndex = visible.size();
            remap.put(i, newIndex);
            int newParent = node.parent >= 0 && remap.containsKey(node.parent) ? remap.get(node.parent) : -1;
            visible.add(newParent == node.parent ? node
                    : new Node(node.title, node.subtitle, node.depth, newParent, node.kind,
                            node.property, node.blocked, node.item));
        }
        return visible;
    }

    private static boolean isUnderCollapsedGroup(@NonNull List<Node> nodes, int index,
                                                 @NonNull Set<String> collapsedGroupTitles) {
        if (collapsedGroupTitles.isEmpty() || index < 1 || index >= nodes.size()) return false;
        int parent = nodes.get(index).parent;
        while (parent >= 0 && parent < nodes.size()) {
            Node ancestor = nodes.get(parent);
            if (ancestor.depth == 1 && ancestor.kind == KIND_GROUP
                    && collapsedGroupTitles.contains(ancestor.title)) {
                return true;
            }
            parent = ancestor.parent;
        }
        return false;
    }

    private static void addCandidates(@NonNull List<Candidate> out, @NonNull List<AppDetailsItem<?>> items,
                                      @AppDetailsFragment.Property int property,
                                      @NonNull Map<String, AppDetailsViewModel.ComponentIntentDetails> details) {
        for (AppDetailsItem<?> item : items) {
            if (item instanceof AppDetailsComponentItem) {
                out.add(new Candidate((AppDetailsComponentItem) item, property, details));
            }
        }
    }

    private static void add(@NonNull Map<String, List<Candidate>> target, @NonNull String key,
                            @NonNull Candidate candidate) {
        List<Candidate> list = target.get(key);
        if (list == null) {
            list = new ArrayList<>();
            target.put(key, list);
        }
        list.add(candidate);
    }

    private static void countLinks(@NonNull Map<String, Integer> counts,
                                   @NonNull Map<String, List<Candidate>> group) {
        for (List<Candidate> candidates : group.values()) {
            for (Candidate candidate : candidates) {
                Integer count = counts.get(candidate.item.name);
                counts.put(candidate.item.name, count == null ? 1 : count + 1);
            }
        }
    }

    private static void addGroup(@NonNull List<Node> nodes, @NonNull String label,
                                 @NonNull Map<String, List<Candidate>> group, @NonNull String[] kindLabels,
                                 @NonNull String componentsLabel, @NonNull String blockedLabel,
                                 @NonNull String exportedLabel,
                                 @NonNull Map<String, Integer> linkCounts, boolean isProcessGroup) {
        if (group.isEmpty()) return;
        for (Map.Entry<String, List<Candidate>> entry : group.entrySet()) {
            List<Candidate> candidates = entry.getValue();
            // Reserve one slot for the group header; never emit a header with no leaves under it.
            int room = MAX_LEAVES - nodes.size() - 1;
            if (room <= 0) return;
            int shown = Math.min(candidates.size(), Math.min(MAX_PER_GROUP, room));
            int hidden = candidates.size() - shown;
            // Reserve one slot for the "+N" truncation node below: without it, a group that exactly
            // fills the leaf budget would drop the excess with no visible marker at all.
            if (hidden > 0 && shown == room && shown > 1) {
                shown--;
                hidden++;
            }
            int parent = nodes.size();
            String subtitle = candidates.size() + " " + componentsLabel
                    + (hidden > 0 ? " · +" + hidden : "");
            nodes.add(new Node(label + ": " + entry.getKey(),
                    subtitle,
                    1, 0, KIND_GROUP, AppDetailsFragment.ACTIVITIES, false, null));
            for (int i = 0; i < shown; i++) {
                Candidate candidate = candidates.get(i);
                StringBuilder leafSubtitle = new StringBuilder(kindLabels[candidate.kind - KIND_ACTIVITY]);
                // In the process group the key (the process name) is already the group header and would
                // repeat identically on every leaf; keep it only where the key IS the relation
                // (shared action / category / authority).
                if (!isProcessGroup) leafSubtitle.append(" \u00b7 ").append(entry.getKey());
                if (candidate.exported) leafSubtitle.append(" · ").append(exportedLabel);
                if (candidate.permission != null && !candidate.permission.isEmpty()) {
                    leafSubtitle.append(" · ").append(candidate.permission);
                }
                if (candidate.item.isBlocked()) leafSubtitle.append(" · ").append(blockedLabel);
                Integer links = linkCounts.get(candidate.item.name);
                if (links != null && links > 1) leafSubtitle.append(" · ×").append(links);
                nodes.add(new Node(simpleName(candidate.item.name), leafSubtitle.toString(),
                        2, parent, candidate.kind, candidate.property,
                        candidate.item.isBlocked(), candidate.item));
            }
            // Make truncation visible instead of silently dropping the rest of a large group.
            if (hidden > 0 && nodes.size() < MAX_LEAVES) {
                nodes.add(new Node("+" + hidden, componentsLabel,
                        2, parent, KIND_GROUP, AppDetailsFragment.ACTIVITIES, false, null));
            }
        }
    }

    @NonNull
    private static Set<String> intersection(@NonNull Set<String> left, @NonNull Set<String> right) {
        if (left.isEmpty() || right.isEmpty()) return Collections.emptySet();
        Set<String> result = new LinkedHashSet<>();
        for (String value : left) {
            if (right.contains(value)) result.add(value);
        }
        return result;
    }

    @NonNull
    private static Set<String> sharedAuthorities(@NonNull Candidate root, @NonNull Candidate candidate) {
        Set<String> result = new LinkedHashSet<>();
        // ProviderInfo.authority may hold several ';'-separated authorities; both sides are pre-split
        // into sets at construction, so this is a plain set intersection over hosts/authorities.
        for (String host : candidate.hosts) {
            if (!host.isEmpty() && (root.authoritySet.contains(host) || root.hosts.contains(host))) {
                result.add(host);
            }
        }
        for (String authority : candidate.authoritySet) {
            if (root.authoritySet.contains(authority) || root.hosts.contains(authority)) {
                result.add(authority);
            }
        }
        return result;
    }

    @NonNull
    private static Set<String> splitAuthorities(@NonNull String authorities) {
        Set<String> result = new LinkedHashSet<>();
        for (String authority : authorities.split(";")) {
            String trimmed = authority.trim();
            if (!trimmed.isEmpty()) result.add(trimmed);
        }
        return result;
    }

    @Nullable
    private static AppDetailsViewModel.ComponentIntentDetails lookup(
            @NonNull Map<String, AppDetailsViewModel.ComponentIntentDetails> details, @NonNull String name) {
        AppDetailsViewModel.ComponentIntentDetails value = details.get(name);
        if (value != null) return value;
        return details.get(simpleName(name));
    }

    @NonNull
    private static String simpleName(@NonNull String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 || dot == name.length() - 1 ? name : name.substring(dot + 1);
    }

    private static int kindOf(@NonNull AppDetailsComponentItem item, int property) {
        switch (property) {
            case AppDetailsFragment.ACTIVITIES:
                return KIND_ACTIVITY;
            case AppDetailsFragment.SERVICES:
                return KIND_SERVICE;
            case AppDetailsFragment.RECEIVERS:
                return KIND_RECEIVER;
            case AppDetailsFragment.PROVIDERS:
                return KIND_PROVIDER;
            default:
                return item.item instanceof ServiceInfo ? KIND_SERVICE
                        : item.item instanceof ProviderInfo ? KIND_PROVIDER
                        : item.item instanceof ActivityInfo ? KIND_ACTIVITY : KIND_RECEIVER;
        }
    }

    @NonNull
    private static String rootKindLabel(@NonNull Candidate root, @NonNull String[] kindLabels,
                                        @NonNull String rootLabel) {
        return kindLabels[root.kind - KIND_ACTIVITY] + " · " + rootLabel;
    }
}
