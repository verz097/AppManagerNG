// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.fm;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

import io.github.muntashirakon.io.Paths;

/**
 * Scale check for the file-manager tree listing: a folder with 300+ entries must be listed and
 * sorted in one pass (directory entries first), which is what the cached-listing optimization
 * relies on. The elapsed time is logged so a gross regression is visible in CI output.
 */
@RunWith(RobolectricTestRunner.class)
public class FmTreeListingScaleTest {
    @Rule
    public final TemporaryFolder mFolder = new TemporaryFolder();

    @Test
    public void listsThreeHundredEntriesWithDirectoriesFirst() throws Exception {
        File dir = mFolder.newFolder("many");
        for (int i = 0; i < 300; i++) {
            assertTrue(new File(dir, String.format("file-%03d.txt", 299 - i)).createNewFile());
        }
        assertTrue(new File(dir, "000-dir").mkdir());

        Method listEntries = FmTreeAdapter.class.getDeclaredMethod(
                "listEntriesUncached", io.github.muntashirakon.io.Path.class);
        listEntries.setAccessible(true);
        long start = System.nanoTime();
        @SuppressWarnings("unchecked")
        List<Object> entries = (List<Object>) listEntries.invoke(null, Paths.get(dir));
        long elapsedMs = (System.nanoTime() - start) / 1_000_000L;
        System.out.println("FmTreeListingScaleTest: " + entries.size() + " entries in "
                + elapsedMs + " ms");

        assertEquals(301, entries.size());
        Class<?> infoClass = Class.forName(
                "io.github.muntashirakon.AppManager.fm.FmTreeAdapter$EntryInfo");
        Field nameField = infoClass.getDeclaredField("name");
        nameField.setAccessible(true);
        Field directoryField = infoClass.getDeclaredField("directory");
        directoryField.setAccessible(true);
        assertTrue((Boolean) directoryField.get(entries.get(0)));
        assertEquals("000-dir", nameField.get(entries.get(0)));
    }
}
