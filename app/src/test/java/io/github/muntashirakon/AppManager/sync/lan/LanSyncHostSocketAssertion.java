// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.sync.lan;

import static org.junit.Assert.assertNull;

import java.lang.reflect.Field;
import java.net.ServerSocket;

/**
 * The host binds its listening socket with SO_REUSEADDR, so after stop() another test can grab
 * the same port and a plain "connect must be refused" check flakes. Assert the host no longer
 * owns a listening socket instead.
 */
public final class LanSyncHostSocketAssertion {
    private LanSyncHostSocketAssertion() {
    }

    public static void assertNotListening(LanSyncHost host) throws Exception {
        Field field = LanSyncHost.class.getDeclaredField("mServer");
        field.setAccessible(true);
        ServerSocket server = (ServerSocket) field.get(host);
        assertNull("The host still owns its listening socket", server);
    }
}
