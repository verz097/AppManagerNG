// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.details.components;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.DialogFragment;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModelProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import androidx.lifecycle.Observer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.List;

import io.github.muntashirakon.AppManager.R;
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

        AppDetailsViewModel viewModel = new ViewModelProvider(requireActivity()).get(AppDetailsViewModel.class);
        mViewModel = viewModel;
        int[] allProperties = {AppDetailsFragment.ACTIVITIES, AppDetailsFragment.SERVICES,
                AppDetailsFragment.RECEIVERS, AppDetailsFragment.PROVIDERS};
        for (int property : allProperties) {
            Observer<List<AppDetailsItem<?>>> observer = values -> {
                if (mPendingToggleProperties.remove(property)) reload(viewModel);
            };
            mTabObservers.put(property, observer);
            viewModel.get(property).observeForever(observer);
        }
        mTreeView.setOnNodeClickListener(node -> {
            if (viewModel.isExternalApk()) return;
            if (node.kind == ComponentRelationGraph.KIND_GROUP) {
                onGroupClick(context, viewModel, node);
                return;
            }
            if (node.item == null) return;
            // A tap must not freeze on the spot: offer re-rooting into the tapped component's own relations,
            // or toggling it after an explicit confirmation.
            String[] actions = {
                    context.getString(R.string.component_relations_show_relations),
                    context.getString(node.blocked ? R.string.unfreeze : R.string.freeze)};
            new MaterialAlertDialogBuilder(context)
                    .setTitle(node.title)
                    .setItems(actions, (dialog, which) -> {
                        if (which == 0) {
                            mComponentName = node.item.name;
                            mProperty = node.property;
                            reload(viewModel);
                        } else {
                            confirmToggle(context, viewModel, node);
                        }
                    })
                    .setNegativeButton(R.string.close, null)
                    .show();
        });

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

private void onGroupClick(@NonNull Context context, @NonNull AppDetailsViewModel viewModel,
                              @NonNull ComponentRelationGraph.Node group) {
        int groupIndex = mNodes.indexOf(group);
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
        List<Boolean> freezeActions = new ArrayList<>();
        if (blockedCount < members.size()) {
            actions.add(context.getString(R.string.component_relations_freeze_all,
                    members.size() - blockedCount));
            freezeActions.add(Boolean.TRUE);
        }
        if (blockedCount > 0) {
            actions.add(context.getString(R.string.component_relations_unfreeze_all, blockedCount));
            freezeActions.add(Boolean.FALSE);
        }
        new MaterialAlertDialogBuilder(context)
                .setTitle(group.title)
                .setItems(actions.toArray(new String[0]), (dialog, which) ->
                        confirmToggleAll(context, viewModel, members, freezeActions.get(which)))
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
                .putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.component_relations))
                .putExtra(Intent.EXTRA_TEXT, text.toString());
        context.startActivity(Intent.createChooser(intent,
                context.getString(R.string.component_relations)));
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
        AppDetailsComponentItem root = null;
        for (AppDetailsItem<?> item : snapshot(viewModel, mProperty)) {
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
        if (mTreeView == null || mEmptyView == null) return;
        mTreeView.setNodes(nodes);
        mEmptyView.setVisibility(nodes.size() > 1 ? View.GONE : View.VISIBLE);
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
