// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.details.components;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.pm.ActivityInfo;
import android.content.pm.ComponentInfo;
import android.content.pm.ProviderInfo;
import android.content.pm.ServiceInfo;

import org.junit.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.github.muntashirakon.AppManager.details.AppDetailsFragment;
import io.github.muntashirakon.AppManager.details.AppDetailsViewModel;
import io.github.muntashirakon.AppManager.details.components.ComponentRelationGraph.Node;
import io.github.muntashirakon.AppManager.details.struct.AppDetailsComponentItem;
import io.github.muntashirakon.AppManager.details.struct.AppDetailsItem;
import io.github.muntashirakon.AppManager.rules.RuleType;
import io.github.muntashirakon.AppManager.rules.struct.ComponentRule;

public class ComponentRelationGraphTest {
    private static final String[] KIND_LABELS = {"Activity", "Service", "Receiver", "Provider"};

    @Test
    public void groups_components_by_process_action_category_and_authority() {
        AppDetailsComponentItem root = component(new ActivityInfo(), "Main", "com.example:remote",
                Collections.singletonList("android.intent.action.MAIN"));
        AppDetailsComponentItem service = component(new ServiceInfo(), "SyncService", "com.example:remote",
                Collections.emptyList());
        AppDetailsComponentItem receiver = component(new ActivityInfo(), "BootReceiver", "com.example",
                Collections.singletonList("android.intent.action.MAIN"));
        ProviderInfo providerInfo = new ProviderInfo();
        providerInfo.authority = "com.example.data";
        AppDetailsComponentItem provider = component(providerInfo, "DataProvider", "com.example",
                Collections.emptyList());
        AppDetailsComponentItem unrelated = component(new ServiceInfo(), "UnrelatedService", "com.example:other",
                Collections.emptyList());

        Map<String, AppDetailsViewModel.ComponentIntentDetails> details = new HashMap<>();
        putDetails(details, root, Collections.singletonList("com.example.data"));
        putDetails(details, service, Collections.emptyList());
        putDetails(details, receiver, Collections.emptyList());
        putDetails(details, provider, Collections.emptyList());
        putDetails(details, unrelated, Collections.emptyList());

        List<Node> nodes = ComponentRelationGraph.build(root, AppDetailsFragment.ACTIVITIES,
                Collections.singletonList(root), Collections.singletonList(service),
                Collections.singletonList(receiver), Collections.singletonList(provider),
                details, KIND_LABELS, "Same process", "Shared action", "Shared category", "Shared authority",
                "components", "blocked", "root", "exported");

        assertTrue(nodes.size() > 4);
        assertEquals("Main", nodes.get(0).title);
        assertEquals(-1, nodes.get(0).parent);
        assertEquals(ComponentRelationGraph.KIND_ACTIVITY, nodes.get(0).kind);

        assertHasLeaf(nodes, "SyncService", 2, ComponentRelationGraph.KIND_SERVICE,
                AppDetailsFragment.SERVICES);
        assertHasLeaf(nodes, "BootReceiver", 2, ComponentRelationGraph.KIND_RECEIVER,
                AppDetailsFragment.RECEIVERS);
        assertHasLeaf(nodes, "DataProvider", 2, ComponentRelationGraph.KIND_PROVIDER,
                AppDetailsFragment.PROVIDERS);
        assertFalse(hasLeaf(nodes, "UnrelatedService"));
    }

    @Test
    public void root_is_not_listed_as_its_own_relation() {
        AppDetailsComponentItem root = component(new ActivityInfo(), "Main", "com.example",
                Collections.singletonList("android.intent.action.VIEW"));
        List<Node> nodes = ComponentRelationGraph.build(root, AppDetailsFragment.ACTIVITIES,
                Collections.singletonList(root), Collections.emptyList(), Collections.emptyList(),
                Collections.emptyList(), detailsOf(root), KIND_LABELS,
                "Same process", "Shared action", "Shared category", "Shared authority", "components", "blocked", "root", "exported");
        assertEquals(1, nodes.size());
    }

    @Test
    public void blocked_leaf_is_marked() {
        AppDetailsComponentItem root = component(new ActivityInfo(), "Main", "com.example",
                Collections.emptyList());
        AppDetailsComponentItem service = component(new ServiceInfo(), "SyncService", "com.example",
                Collections.emptyList());
        service.setRule(new ComponentRule("com.example", "SyncService", RuleType.SERVICE,
                ComponentRule.COMPONENT_BLOCKED_IFW));
        List<Node> nodes = ComponentRelationGraph.build(root, AppDetailsFragment.ACTIVITIES,
                Collections.singletonList(root), Collections.singletonList(service),
                Collections.emptyList(), Collections.emptyList(), detailsOf(root, service), KIND_LABELS,
                "Same process", "Shared action", "Shared category", "Shared authority", "components", "blocked", "root", "exported");
        Node leaf = findLeaf(nodes, "SyncService");
        assertTrue(leaf.blocked);
        assertTrue(leaf.subtitle.contains("blocked"));
    }

    @Test
    public void large_group_is_truncated_visibly() {
        AppDetailsComponentItem root = component(new ActivityInfo(), "Main", "com.example",
                Collections.emptyList());
        List<AppDetailsItem<?>> services = new java.util.ArrayList<>();
        services.add(root);
        // 45 services in the root's process: above MAX_PER_GROUP (40), so 5 must be reported, not dropped.
        for (int i = 0; i < 45; i++) {
            services.add(component(new ServiceInfo(), "Svc" + i, "com.example", Collections.emptyList()));
        }
        List<Node> nodes = ComponentRelationGraph.build(root, AppDetailsFragment.ACTIVITIES,
                Collections.singletonList(root), services, Collections.emptyList(),
                Collections.emptyList(), detailsOf(root), KIND_LABELS,
                "Same process", "Shared action", "Shared category", "Shared authority",
                "components", "blocked", "root", "exported");
        boolean hasMoreNode = false;
        boolean headerReportsHidden = false;
        for (Node node : nodes) {
            if ("+5".equals(node.title) && !node.isComponent()) hasMoreNode = true;
            if (node.title.startsWith("Same process") && node.subtitle.contains("+5")) {
                headerReportsHidden = true;
            }
        }
        assertTrue(hasMoreNode);
        assertTrue(headerReportsHidden);
    }

    @Test
    public void exported_and_multi_authority_leaves_are_described() {
        AppDetailsComponentItem root = component(new ActivityInfo(), "Main", "com.example",
                Collections.emptyList());
        ServiceInfo serviceInfo = new ServiceInfo();
        AppDetailsComponentItem service = component(serviceInfo, "SyncService", "com.example",
                Collections.emptyList());
        serviceInfo.exported = true;
        serviceInfo.permission = "com.example.permission.BIND";
        ProviderInfo providerInfo = new ProviderInfo();
        // Two authorities in one ProviderInfo.authority string; the root declares the second as a host.
        providerInfo.authority = "com.example.other;com.example.data";
        AppDetailsComponentItem provider = component(providerInfo, "DataProvider", "com.example.other",
                Collections.emptyList());

        Map<String, AppDetailsViewModel.ComponentIntentDetails> details = new HashMap<>();
        putDetails(details, root, Collections.singletonList("com.example.data"));
        putDetails(details, service, Collections.emptyList());
        putDetails(details, provider, Collections.emptyList());

        List<Node> nodes = ComponentRelationGraph.build(root, AppDetailsFragment.ACTIVITIES,
                Collections.singletonList(root), Collections.singletonList(service),
                Collections.emptyList(), Collections.singletonList(provider),
                details, KIND_LABELS, "Same process", "Shared action", "Shared category", "Shared authority",
                "components", "blocked", "root", "exported");
        Node leaf = findLeaf(nodes, "SyncService");
        assertTrue(leaf.subtitle.contains("exported"));
        assertTrue(leaf.subtitle.contains("com.example.permission.BIND"));
        assertTrue(hasLeaf(nodes, "DataProvider"));
    }

    private static void assertHasLeaf(List<Node> nodes, String title, int depth, int kind, int property) {
        Node leaf = findLeaf(nodes, title);
        assertEquals(title, leaf.title);
        assertEquals(depth, leaf.depth);
        assertEquals(kind, leaf.kind);
        assertEquals(property, leaf.property);
        assertTrue(leaf.parent >= 0);
    }

    private static boolean hasLeaf(List<Node> nodes, String title) {
        return findLeaf(nodes, title) != null;
    }

    private static Node findLeaf(List<Node> nodes, String title) {
        for (Node node : nodes) {
            if (node.isComponent() && title.equals(node.title)) return node;
        }
        return null;
    }

    private static AppDetailsComponentItem component(ComponentInfo info, String name, String process,
                                                     List<String> actions) {
        info.name = name;
        info.processName = process;
        info.enabled = true;
        AppDetailsComponentItem item = new AppDetailsComponentItem(info);
        item.setIntentActions(actions);
        return item;
    }

    private static Map<String, AppDetailsViewModel.ComponentIntentDetails> detailsOf(
            AppDetailsComponentItem... items) {
        Map<String, AppDetailsViewModel.ComponentIntentDetails> result = new HashMap<>();
        for (AppDetailsComponentItem item : items) putDetails(result, item, Collections.emptyList());
        return result;
    }

    private static void putDetails(Map<String, AppDetailsViewModel.ComponentIntentDetails> target,
                                   AppDetailsComponentItem item, List<String> hosts) {
        AppDetailsViewModel.ComponentIntentDetails details = new AppDetailsViewModel.ComponentIntentDetails();
        details.actions.addAll(item.getIntentActions());
        details.categories.addAll(item.getIntentCategories());
        details.hosts.addAll(hosts);
        target.put(item.name, details);
    }
}
