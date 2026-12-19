// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.muntashirakon.AppManager.filters;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import io.github.muntashirakon.AppManager.filters.options.AppTypeOption;

@RunWith(RobolectricTestRunner.class)
public class AppTypeOptionTest {
    private static FilterableAppInfo app(boolean system) {
        PackageInfo info = new PackageInfo();
        info.packageName = system ? "android" : "com.example.user";
        info.applicationInfo = new ApplicationInfo();
        info.applicationInfo.flags = system ? ApplicationInfo.FLAG_SYSTEM : 0;
        return new FilterableAppInfo(info, null);
    }

    @Test
    public void userAndSystemTogetherIsNotAnImpossibleAnd() {
        int both = AppTypeOption.APP_TYPE_USER | AppTypeOption.APP_TYPE_SYSTEM;
        assertTrue(AppTypeOption.withFlagsCheck(app(false), both));
        assertTrue(AppTypeOption.withFlagsCheck(app(true), both));
    }

    @Test
    public void aSingleTypeStillNarrowsTheList() {
        assertTrue(AppTypeOption.withFlagsCheck(app(false), AppTypeOption.APP_TYPE_USER));
        assertFalse(AppTypeOption.withFlagsCheck(app(true), AppTypeOption.APP_TYPE_USER));
        assertTrue(AppTypeOption.withFlagsCheck(app(true), AppTypeOption.APP_TYPE_SYSTEM));
        assertFalse(AppTypeOption.withFlagsCheck(app(false), AppTypeOption.APP_TYPE_SYSTEM));
    }
}
