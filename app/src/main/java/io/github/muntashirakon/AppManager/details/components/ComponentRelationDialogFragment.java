// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.details.components;

import android.app.ActivityManager;
import android.app.ApplicationStartInfo;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import androidx.lifecycle.Observer;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.List;

import io.github.muntashirakon.AppManager.R;
import io.github.muntashirakon.AppManager.compat.ActivityManagerCompat;
import io.github.muntashirakon.AppManager.details.AppDetailsFragment;
import io.github.muntashirakon.AppManager.details.AppDetailsViewModel;
import io.github.muntashirakon.AppManager.details.struct.AppDetailsComponentItem;
import io.github.muntashirakon.AppManager.details.struct.AppDetailsItem;
import io.github.muntashirakon.AppManager.rules.RuleType;
import io.github.muntashirakon.AppManager.rules.struct.ComponentRule;
import io.github.muntashirakon.AppManager.settings.Prefs;
import io.github.muntashirakon.AppManager.utils.ThreadUtils;

/**
 * Shows how the selected component is linked to the other components of the same app, and lets the user freeze any of
 * the linked ones straight from the tree. The graph is built from the lists the component tabs have already loaded.
 */
public class ComponentRelationDialogFragment extends DialogFragment {
    public static final String TAG = ComponentRelationDialogFragment.class.getSimpleName();

    private static final String ARG_COMPONENT_NAME = "component";
    private static final String ARG_PROPERTY = "property";

    @Nullable private ComponentRelationTreeView mTreeView;
    @Nullable private TextView mEmptyView;
    @Nullable private Context mAppContext;
    @NonNull private List<ComponentRelationGraph.Node> mNodes = Collections.emptyList();
    @Nullable private AppDetailsViewModel mViewModel;
    // Properties whose tab is expected to reload after a freeze toggle from the tree. The toggle
    // itself is applied asynchronously by the view model (executor + load() in its finally block),
    // so rebuilding immediately after the call would repaint the old blocked state until the next
    // toggle or dialog visit. Instead, the observer below rebuilds once the tab emits fresh values.
    @NonNull private final Map<Integer, Observer<List<AppDetailsItem<?>>>> mTabObservers = new HashMap<>();
    @NonNull private final Set<Integer> mPendingToggleProperties = new HashSet<>();
    @NonNull private final Set<String> mCollapsedGroups = new HashSet<>();
    @NonNull private String mSearchQuery = "";
    // Last seen size of each tab list (ACTIVITIES/SERVICES/RECEIVERS/PROVIDERS): a change means a
    // tab finished loading (or refreshed) since the tree was built, so group counts are stale.
    @NonNull private final int[] mLastTabSizes = {-1, -1, -1, -1};
    private String mComponentName = "";
    @AppDetailsFragment.Property private int mProperty = AppDetailsFragment.ACTIVITIES;

    public static void show(@NonNull FragmentManager fragmentManager, @NonNull String componentName,
                            @AppDetailsFragment.Property int property) {
        ComponentRelationDialogFragment dialog = new ComponentRelationDialogFragment();
        Bundle args = new Bundle();
        args.putString(ARG_COMPONENT_NAME, componentName);
        args.putInt(ARG_PROPERTY, property);
        dialog.setArguments(args);
        dialog.show(fragmentManager, TAG);
    }

    @NonNull
    @Override
    public Dialog onCreateDialog(@Nullable Bundle savedInstanceState) {
        Context context = requireContext();
        mAppContext = context.getApplicationContext();
        Bundle args = requireArguments();
        String componentName = args.getString(ARG_COMPONENT_NAME);
        mProperty = args.getInt(ARG_PROPERTY, AppDetailsFragment.ACTIVITIES);
        if (componentName == null) throw new IllegalArgumentException("Missing component name");
        mComponentName = componentName;

        View view = View.inflate(context, R.layout.dialog_component_relations, null);
        mTreeView = view.findViewById(R.id.component_relations_tree);
        mEmptyView = view.findViewById(R.id.component_relations_empty);
        EditText searchView = view.findViewById(R.id.component_relations_search);
        searchView.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable editable) {
                mSearchQuery = editable == null ? "" : editable.toString();
                applyView();
            }
        });

        AppDetailsViewModel viewModel = new ViewModelProvider(requireActivity()).get(AppDetailsViewModel.class);
        mViewModel = viewModel;
        int[] allProperties = {AppDetailsFragment.ACTIVITIES, AppDetailsFragment.SERVICES,
                AppDetailsFragment.RECEIVERS, AppDetailsFragment.PROVIDERS};
        for (int property : allProperties) {
            Observer<List<AppDetailsItem<?>>> observer = values -> {
                int index = indexOfProperty(property);
                int size = values == null ? 0 : values.size();
                boolean changed = mLastTabSizes[index] != size;
                mLastTabSizes[index] = size;
                // Rebuild when a freeze toggle lands (pending) OR when a tab finishes loading after
                // the dialog opened: group membership is counted from the already-loaded tab lists,
                // so without this the same group could read 68 components on first open and 74 later.
                if (mPendingToggleProperties.remove(property) || changed) reload(viewModel);
            };
            mTabObservers.put(property, observer);
            viewModel.get(property).observeForever(observer);
        }
        mTreeView.setOnNodeClickListener(node -> {
            if (viewModel.isExternalApk()) return;
            if (node.kind == ComponentRelationGraph.KIND_GROUP) {
                // A plain tap on a group header just collapses/expands it; the batch freeze/unfreeze
                // menu lives on long-press (see setOnNodeLongClickListener below).
                if (node.depth == 1) toggleCollapsed(node.title);
                return;
            }
            if (node.item == null) return;
            // A tap must not freeze on the spot: offer re-rooting into the tapped component's own relations,
            // or toggling it after an explicit confirmation.
            List<String> actions = new ArrayList<>();
            List<Integer> codes = new ArrayList<>();
            actions.add(context.getString(R.string.component_relations_show_relations));
            codes.add(0);
            actions.add(context.getString(node.blocked ? R.string.unfreeze : R.string.freeze));
            codes.add(1);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                actions.add(context.getString(R.string.component_relations_why_launched));
                codes.add(2);
            }
            new MaterialAlertDialogBuilder(context)
                    .setTitle(node.title)
                    .setItems(actions.toArray(new String[0]), (dialog, which) -> {
                        int code = codes.get(which);
                        if (code == 0) {
                            mComponentName = node.item.name;
                            mProperty = node.property;
                            reload(viewModel);
                        } else if (code == 1) {
                            confirmToggle(context, viewModel, node);
                        } else {
                            showStartReasons(context, node);
                        }
                    })
                    .setNegativeButton(R.string.close, null)
                    .show();
        });

        mTreeView.setOnNodeLongClickListener(node -> {
            if (!isAdded() || viewModel.isExternalApk()) return false;
            if (node.kind == ComponentRelationGraph.KIND_GROUP && node.depth == 1) {
                onGroupClick(context, viewModel, node);
                return true;
            }
            return false;
        });

        // Group membership is counted from the already-loaded tab lists, and tabs load lazily:
        // without this the same group reads one number on first open and another after the user
        // visited the other tabs. Kick every tab load now; the size-change observer above rebuilds
        // the tree as each one lands.
        for (int property : allProperties) {
            viewModel.load(property);
        }
        reload(viewModel);
        return new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.component_relations)
                .setView(view)
                .setPositiveButton(R.string.share, (dialog, which) -> shareTree())
                .setNegativeButton(R.string.close, null)
                .create();
    }

    private void confirmToggle(@NonNull Context context, @NonNull AppDetailsViewModel viewModel,
                               @NonNull ComponentRelationGraph.Node node) {
        if (node.item == null) return;
        int message = node.blocked ? R.string.component_relations_unfreeze_confirm
                : R.string.component_relations_freeze_confirm;
        new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.component_relations)
                .setMessage(context.getString(message, node.item.name))
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    RuleType type = ruleTypeFor(node.property);
                    String status = node.blocked ? ComponentRule.COMPONENT_TO_BE_DEFAULTED
                            : Prefs.Blocking.getDefaultBlockingMethod();
                    // Mark this tab pending BEFORE submitting: the view model applies the rule on its
                    // executor and reloads the tab in a finally block, and the observer registered in
                    // onCreateDialog rebuilds the tree from those fresh values (blocked badge follows
                    // at once, no second tap needed).
                    mPendingToggleProperties.add(node.property);
                    viewModel.updateRulesForComponent(node.item, type, status);
                })
                .setNegativeButton(R.string.close, null)
                .show();
    }

    private void toggleCollapsed(@NonNull String groupTitle) {
        if (!mCollapsedGroups.remove(groupTitle)) mCollapsedGroups.add(groupTitle);
        applyView();
    }

private void onGroupClick(@NonNull Context context, @NonNull AppDetailsViewModel viewModel,
                              @NonNull ComponentRelationGraph.Node group) {
        int groupIndex = -1;
        for (int i = 0; i < mNodes.size(); i++) {
            ComponentRelationGraph.Node candidate = mNodes.get(i);
            if (candidate.depth == 1 && candidate.kind == ComponentRelationGraph.KIND_GROUP
                    && candidate.title.equals(group.title)) {
                groupIndex = i;
                break;
            }
        }
        if (groupIndex < 0) return;
        List<ComponentRelationGraph.Node> members = new ArrayList<>();
        for (ComponentRelationGraph.Node node : mNodes) {
            if (node.parent == groupIndex && node.item != null) members.add(node);
        }
        if (members.isEmpty()) return;
        int blockedCount = 0;
        for (ComponentRelationGraph.Node member : members) {
            if (member.blocked) blockedCount++;
        }
        List<String> actions = new ArrayList<>();
        List<Integer> codes = new ArrayList<>();
        if (blockedCount < members.size()) {
            actions.add(context.getString(R.string.component_relations_freeze_all,
                    members.size() - blockedCount));
            codes.add(1);
        }
        if (blockedCount > 0) {
            actions.add(context.getString(R.string.component_relations_unfreeze_all, blockedCount));
            codes.add(2);
        }
        new MaterialAlertDialogBuilder(context)
                .setTitle(group.title)
                .setItems(actions.toArray(new String[0]), (dialog, which) ->
                        confirmToggleAll(context, viewModel, members, codes.get(which) == 1))
                .setNegativeButton(R.string.close, null)
                .show();
    }

    private void confirmToggleAll(@NonNull Context context, @NonNull AppDetailsViewModel viewModel,
                                  @NonNull List<ComponentRelationGraph.Node> members, boolean freeze) {
        List<ComponentRelationGraph.Node> targets = new ArrayList<>();
        for (ComponentRelationGraph.Node member : members) {
            if (member.item != null && member.blocked != freeze) targets.add(member);
        }
        if (targets.isEmpty()) return;
        int message = freeze ? R.string.component_relations_freeze_all_confirm
                : R.string.component_relations_unfreeze_all_confirm;
        new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.component_relations)
                .setMessage(context.getString(message, targets.size()))
                .setPositiveButton(android.R.string.ok, (dialog, which) -> {
                    String status = freeze ? Prefs.Blocking.getDefaultBlockingMethod()
                            : ComponentRule.COMPONENT_TO_BE_DEFAULTED;
                    for (ComponentRelationGraph.Node target : targets) {
                        if (target.item == null) continue;
                        mPendingToggleProperties.add(target.property);
                        viewModel.updateRulesForComponent(target.item,
                                ruleTypeFor(target.property), status);
                    }
                })
                .setNegativeButton(R.string.close, null)
                .show();
    }

    private void showStartReasons(@NonNull Context context, @NonNull ComponentRelationGraph.Node node) {
        if (node.item == null) return;
        String processName = node.item.item.processName;
        String packageName = node.item.item.packageName;
        ThreadUtils.postOnBackgroundThread(() -> {
            String unavailable = context.getString(
                    R.string.component_relations_start_reasons_unavailable);
            String message = Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM
                    ? collectStartReasons(context, processName, packageName, unavailable)
                    : unavailable;
            ThreadUtils.postOnMainThread(() -> {
                if (!isAdded()) return;
                new MaterialAlertDialogBuilder(context)
                        .setTitle(node.title)
                        .setMessage(message)
                        .setPositiveButton(R.string.close, null)
                        .show();
            });
        });
    }

    // Android 15+ only. The public API has no package filter and, for a third-party caller, the system
    // may only hand back this app's own starts, so an empty result is reported honestly instead of
    // inventing a reason. Matching is by the component's process name (package or package:sub).
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    @NonNull
    private String collectStartReasons(@NonNull Context context, @Nullable String processName,
                                       @Nullable String packageName, @NonNull String unavailable) {
        // Privileged route first: through the root/Shizuku/ADB server process the system returns
        // other packages' starts too (same path as historical exit reasons). In no-root mode the
        // proxy falls back to a direct call and the list comes back empty or own-UID only.
        try {
            String pkg = packageName == null ? processName : packageName;
            int userId = mViewModel == null ? 0 : mViewModel.getUserId();
            List<ApplicationStartInfo> privileged = pkg == null ? Collections.emptyList()
                    : ActivityManagerCompat.getHistoricalProcessStartReasons(pkg, 200, userId);
            if (!privileged.isEmpty()) {
                String scanned = scanStartReasons(context, processName, packageName, privileged);
                if (!scanned.isEmpty()) return scanned;
            }
        } catch (Throwable ignored) {
            // fall through to the public API below
        }
        ActivityManager manager = (ActivityManager) context.getSystemService(Context.ACTIVITY_SERVICE);
        if (manager == null) return unavailable;
        List<ApplicationStartInfo> infos;
        try {
            infos = manager.getHistoricalProcessStartReasons(100);
        } catch (RuntimeException e) {
            return unavailable;
        }
        if (infos == null || infos.isEmpty()) return unavailable;
        try {
            String scanned = scanStartReasons(context, processName, packageName, infos);
            return scanned.isEmpty() ? unavailable : scanned;
        } catch (RuntimeException e) {
            return unavailable;
        }
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    @NonNull
    private String scanStartReasons(@NonNull Context context, @Nullable String processName,
                                    @Nullable String packageName,
                                    @NonNull List<ApplicationStartInfo> infos) {
        DateFormat format = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
        long nowWall = System.currentTimeMillis();
        long nowMono = SystemClock.elapsedRealtimeNanos();
        StringBuilder out = new StringBuilder();
        int shown = 0;
        for (ApplicationStartInfo info : infos) {
            String proc = info.getProcessName();
            boolean matches = proc != null && (proc.equals(processName) || proc.equals(packageName)
                    || (packageName != null && proc.startsWith(packageName + ":")));
            if (!matches && packageName != null) {
                Intent intent = info.getIntent();
                matches = intent != null && intent.getComponent() != null
                        && packageName.equals(intent.getComponent().getPackageName());
            }
            if (!matches) continue;
            if (out.length() > 0) out.append('\n');
            out.append(startReasonLabel(context, info.getReason()));
            Map<Integer, Long> timestamps = info.getStartupTimestamps();
            Long launch = timestamps == null ? null
                    : timestamps.get(ApplicationStartInfo.START_TIMESTAMP_LAUNCH);
            if (launch != null) {
                long wall = wallTimeFromStartTimestamp(launch, nowWall, nowMono);
                if (wall > 0) out.append(" \u00b7 ").append(format.format(new Date(wall)));
            }
            if (++shown >= 10) break;
        }
        return out.toString();
    }


    // START_TIMESTAMP_LAUNCH is monotonic nanoseconds since boot; wall-clock millis plus a
    // nanosecond delta produced years like 6483 in testing, so convert units explicitly and
    // sanity-check the window (also tolerates builds returning epoch-based nanos).
    private static long wallTimeFromStartTimestamp(long timestampNs, long nowWallMs, long nowMonoNs) {
        long fromMonotonic = nowWallMs - (nowMonoNs - timestampNs) / 1_000_000L;
        if (fromMonotonic > 946684800000L && fromMonotonic <= nowWallMs + 86400000L) {
            return fromMonotonic;
        }
        long fromEpoch = timestampNs / 1_000_000L;
        if (fromEpoch > 946684800000L && fromEpoch <= nowWallMs + 86400000L) {
            return fromEpoch;
        }
        return -1;
    }

    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    @NonNull
    private String startReasonLabel(@NonNull Context context, int reason) {
        switch (reason) {
            case ApplicationStartInfo.START_REASON_ALARM:
                return context.getString(R.string.component_start_reason_alarm);
            case ApplicationStartInfo.START_REASON_BACKUP:
                return context.getString(R.string.component_start_reason_backup);
            case ApplicationStartInfo.START_REASON_BOOT_COMPLETE:
                return context.getString(R.string.component_start_reason_boot_complete);
            case ApplicationStartInfo.START_REASON_BROADCAST:
                return context.getString(R.string.component_start_reason_broadcast);
            case ApplicationStartInfo.START_REASON_CONTENT_PROVIDER:
                return context.getString(R.string.component_start_reason_content_provider);
            case ApplicationStartInfo.START_REASON_JOB:
                return context.getString(R.string.component_start_reason_job);
            case ApplicationStartInfo.START_REASON_LAUNCHER:
                return context.getString(R.string.component_start_reason_launcher);
            case ApplicationStartInfo.START_REASON_LAUNCHER_RECENTS:
                return context.getString(R.string.component_start_reason_launcher_recents);
            case ApplicationStartInfo.START_REASON_PUSH:
                return context.getString(R.string.component_start_reason_push);
            case ApplicationStartInfo.START_REASON_SERVICE:
                return context.getString(R.string.component_start_reason_service);
            case ApplicationStartInfo.START_REASON_START_ACTIVITY:
                return context.getString(R.string.component_start_reason_start_activity);
            default:
                return context.getString(R.string.component_start_reason_other);
        }
    }

    private void shareTree() {
        Context context = mAppContext;
        if (context == null || mNodes.isEmpty()) return;
        StringBuilder text = new StringBuilder(context.getString(R.string.component_relations));
        for (ComponentRelationGraph.Node node : mNodes) {
            text.append('\n');
            for (int i = 0; i < node.depth; i++) text.append("  ");
            text.append(node.title).append(" — ").append(node.subtitle);
        }
        Intent intent = new Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.component_relations))
                .putExtra(Intent.EXTRA_TEXT, text.toString());
        Intent chooser = Intent.createChooser(intent,
                context.getString(R.string.component_relations));
        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(chooser);
    }

    @Override
    public void onDestroy() {
        if (mViewModel != null) {
            for (Map.Entry<Integer, Observer<List<AppDetailsItem<?>>>> entry : mTabObservers.entrySet()) {
                mViewModel.get(entry.getKey()).removeObserver(entry.getValue());
            }
        }
        mTabObservers.clear();
        mPendingToggleProperties.clear();
        super.onDestroy();
    }

    private void reload(@NonNull AppDetailsViewModel viewModel) {
        // LiveData values and the root item are read on the main thread; parsing the manifest for intent details is
        // left to the background thread because it can touch the APK on disk.
        List<AppDetailsItem<?>> activities = snapshot(viewModel, AppDetailsFragment.ACTIVITIES);
        List<AppDetailsItem<?>> services = snapshot(viewModel, AppDetailsFragment.SERVICES);
        List<AppDetailsItem<?>> receivers = snapshot(viewModel, AppDetailsFragment.RECEIVERS);
        List<AppDetailsItem<?>> providers = snapshot(viewModel, AppDetailsFragment.PROVIDERS);
        List<AppDetailsItem<?>> rootPropertyItems;
        switch (mProperty) {
            case AppDetailsFragment.SERVICES: rootPropertyItems = services; break;
            case AppDetailsFragment.RECEIVERS: rootPropertyItems = receivers; break;
            case AppDetailsFragment.PROVIDERS: rootPropertyItems = providers; break;
            case AppDetailsFragment.ACTIVITIES:
            default: rootPropertyItems = activities; break;
        }
        AppDetailsComponentItem root = null;
        for (AppDetailsItem<?> item : rootPropertyItems) {
            if (item instanceof AppDetailsComponentItem && mComponentName.equals(item.name)) {
                root = (AppDetailsComponentItem) item;
                break;
            }
        }
        if (root == null) {
            showNodes(Collections.emptyList());
            return;
        }
        Context context = mAppContext;
        if (context == null) return;
        final AppDetailsComponentItem rootItem = root;
        String[] kindLabels = {
                context.getString(R.string.component_relations_activity),
                context.getString(R.string.component_relations_service),
                context.getString(R.string.component_relations_receiver),
                context.getString(R.string.component_relations_provider)
        };
        ThreadUtils.postOnBackgroundThread(() -> {
            List<ComponentRelationGraph.Node> nodes = ComponentRelationGraph.build(rootItem, mProperty,
                    activities, services, receivers, providers, viewModel.getComponentIntentDetails(), kindLabels,
                    context.getString(R.string.component_relations_same_process),
                    context.getString(R.string.component_relations_shared_action),
                    context.getString(R.string.component_relations_shared_category),
                    context.getString(R.string.component_relations_shared_authority),
                    context.getString(R.string.component_relations_shared_scheme),
                    context.getString(R.string.component_relations_components),
                    context.getString(R.string.component_relations_blocked),
                    context.getString(R.string.component_relations_root),
                    context.getString(R.string.component_relations_exported));
            ThreadUtils.postOnMainThread(() -> {
                if (isAdded()) showNodes(nodes);
            });
        });
    }

    private void showNodes(@NonNull List<ComponentRelationGraph.Node> nodes) {
        mNodes = nodes;
        applyView();
    }

    private void applyView() {
        if (mTreeView == null || mEmptyView == null) return;
        List<ComponentRelationGraph.Node> visible = ComponentRelationGraph.visibleNodes(mNodes,
                mSearchQuery, mCollapsedGroups);
        mTreeView.setCollapsedGroups(mCollapsedGroups);
        mTreeView.setNodes(visible);
        boolean searching = !mSearchQuery.trim().isEmpty();
        mEmptyView.setText(searching ? R.string.component_relations_no_results
                : R.string.component_relations_no_links);
        mEmptyView.setVisibility(visible.size() > 1 ? View.GONE : View.VISIBLE);
    }

    private static int indexOfProperty(@AppDetailsFragment.Property int property) {
        switch (property) {
            case AppDetailsFragment.SERVICES: return 1;
            case AppDetailsFragment.RECEIVERS: return 2;
            case AppDetailsFragment.PROVIDERS: return 3;
            case AppDetailsFragment.ACTIVITIES:
            default: return 0;
        }
    }

    @NonNull
    private static List<AppDetailsItem<?>> snapshot(@NonNull AppDetailsViewModel viewModel, int property) {
        List<AppDetailsItem<?>> values = viewModel.get(property).getValue();
        return values == null ? Collections.emptyList() : new ArrayList<>(values);
    }

    @NonNull
    private static RuleType ruleTypeFor(@AppDetailsFragment.Property int property) {
        switch (property) {
            case AppDetailsFragment.SERVICES:
                return RuleType.SERVICE;
            case AppDetailsFragment.RECEIVERS:
                return RuleType.RECEIVER;
            case AppDetailsFragment.PROVIDERS:
                return RuleType.PROVIDER;
            case AppDetailsFragment.ACTIVITIES:
            default:
                return RuleType.ACTIVITY;
        }
    }
}
