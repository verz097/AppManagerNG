// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.fm;

import static org.junit.Assert.assertEquals;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/** Regression test: tree guide lines must stay continuous across levels. */
@RunWith(RobolectricTestRunner.class)
public class FmTreeGuideLinesTest {
    private static Class<?> nodeClass() throws Exception {
        return Class.forName("io.github.muntashirakon.AppManager.fm.FmTreeAdapter$Node");
    }

    private static Object node(boolean last, String guides) throws Exception {
        Class<?> c = nodeClass();
        Constructor<?> ctor = c.getDeclaredConstructor(io.github.muntashirakon.io.Path.class,
                String.class, int.class, boolean.class, boolean.class, String.class, long.class);
        ctor.setAccessible(true);
        Object n = ctor.newInstance(io.github.muntashirakon.io.Paths.get("/tmp"), "", 1, true, last, guides, 0L);
        return n;
    }

    private static String childGuides(Object parent, boolean childIsLast) throws Exception {
        Method makeNode = FmTreeAdapter.class.getDeclaredMethod("makeNode", nodeClass(),
                io.github.muntashirakon.io.Path.class, boolean.class);
        makeNode.setAccessible(true);
        Object child = makeNode.invoke(new FmTreeAdapter(null), parent,
                io.github.muntashirakon.io.Paths.get("/tmp"), childIsLast);
        Field fGuides = nodeClass().getDeclaredField("guides");
        fGuides.setAccessible(true);
        return (String) fGuides.get(child);
    }

    @Test
    public void parentConnectorIsCarriedIntoChildGuides() throws Exception {
        // Parent is a non-last child of root (guide "├"); its own children must keep that │
        // and append their connector, otherwise the vertical line breaks every row.
        assertEquals("├├", childGuides(node(false, "├"), false));
        assertEquals("├└", childGuides(node(false, "├"), true));
        // Last parent: its children keep the parent's carried connector.
        assertEquals("└├", childGuides(node(true, "└"), false));
        assertEquals("└└", childGuides(node(true, "└"), true));
    }

    @Test
    public void deeperLevelsAccumulateAncestorConnectors() throws Exception {
        // A child at depth 2 with a continuing ancestor line "│├" must produce "│├├"/"│├└".
        assertEquals("│├├", childGuides(node(false, "│├"), false));
        assertEquals("│├└", childGuides(node(false, "│├"), true));
    }
}
