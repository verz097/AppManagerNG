// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.settings;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.net.Uri;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

@RunWith(RobolectricTestRunner.class)
public class PrefsFileManagerSystemRootTest {
    @Test
    public void onlyFileSystemRootCountsAsSystemRoot() {
        assertTrue(Prefs.FileManager.isSystemRoot(Uri.parse("file:///")));
        assertFalse(Prefs.FileManager.isSystemRoot(Uri.parse("file:///storage/emulated/0/Download")));
        assertFalse(Prefs.FileManager.isSystemRoot(Uri.parse("file:///system")));
        assertFalse(Prefs.FileManager.isSystemRoot(Uri.parse("content://com.android.externalstorage.documents/root")));
        assertFalse(Prefs.FileManager.isSystemRoot(null));
    }
}
