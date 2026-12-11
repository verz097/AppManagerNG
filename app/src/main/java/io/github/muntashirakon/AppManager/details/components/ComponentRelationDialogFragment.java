// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.details.components;

import android.app.Dialog;
import android.content.Context;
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

import java.util.ArrayList;
import java.util.Collections;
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
        mTreeView.setOnNodeClickListener(node -> {
            if (viewModel.isExternalApk() || node.item == null) return;
            RuleType type = ruleTypeFor(node.property);
            String status = node.blocked ? ComponentRule.COMPONENT_TO_BE_DEFAULTED
                    : Prefs.Blocking.getDefaultBlockingMethod();
            viewModel.updateRulesForComponent(node.item, type, status);
            // The rows reload asynchronously; rebuild from whatever the tabs hold now, so the badge in the tree
            // follows the component state the user just changed.
            reload(viewModel);
        });

        reload(viewModel);
        return new MaterialAlertDialogBuilder(context)
                .setTitle(R.string.component_relations)
                .setView(view)
                .setNegativeButton(R.string.close, null)
                .create();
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
                    context.getString(R.string.component_relations_root));
            ThreadUtils.postOnMainThread(() -> {
                if (isAdded()) showNodes(nodes);
            });
        });
    }

    private void showNodes(@NonNull List<ComponentRelationGraph.Node> nodes) {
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
