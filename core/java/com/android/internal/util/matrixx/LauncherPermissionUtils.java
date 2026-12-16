/*
 * SPDX-FileCopyrightText: MatrixxRevived
 * SPDX-License-Identifier: Apache-2.0
 *
 * Permission exemptions for the system launcher and GMS (recents, task and input
 * access). Split out of LauncherPermissionUtils when the props spoofing was removed.
 */

package com.android.internal.util.matrixx;

import android.app.ActivityThread;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.res.Resources;
import android.os.Binder;
import android.os.UserHandle;

import com.android.internal.R;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public final class LauncherPermissionUtils {
    private static final String PACKAGE_GMS = "com.google.android.gms";

    private static Set<String> sLauncherPkgs;
    private static Set<String> sExemptedUidPkgs;

    private LauncherPermissionUtils() {}

    private static String[] getStringArrayResSafely(int resId) {
        try {
            String[] arr = Resources.getSystem().getStringArray(resId);
            return arr != null ? arr : new String[0];
        } catch (Resources.NotFoundException e) {
            return new String[0];
        }
    }

    public static boolean isPackageGoogle(String pkg) {
        return pkg != null && pkg.toLowerCase().contains("google");
    }

    private static synchronized Set<String> getLauncherPkgs() {
        if (sLauncherPkgs == null || sLauncherPkgs.isEmpty()) {
            sLauncherPkgs = new HashSet<>(
                    Arrays.asList(getStringArrayResSafely(R.array.config_launcherPackages)));
        }
        return sLauncherPkgs;
    }

    private static synchronized Set<String> getExemptedUidPkgs() {
        if (sExemptedUidPkgs == null || sExemptedUidPkgs.isEmpty()) {
            sExemptedUidPkgs = new HashSet<>();
            sExemptedUidPkgs.add(PACKAGE_GMS);
            sExemptedUidPkgs.addAll(getLauncherPkgs());
        }
        return sExemptedUidPkgs;
    }

    public static boolean isSystemLauncher(int callingUid) {
        try {
            return getLauncherPkgs().contains(
                    ActivityThread.getPackageManager().getNameForUid(callingUid));
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean shouldBypassTaskPermission(int callingUid) {
        for (String pkg : getExemptedUidPkgs()) {
            try {
                ApplicationInfo appInfo = ActivityThread.getPackageManager()
                        .getApplicationInfo(pkg, 0, UserHandle.getUserId(callingUid));
                if (appInfo != null && appInfo.uid == callingUid) {
                    return true;
                }
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    public static boolean shouldBypassManageActivityTaskPermission(Context context) {
        final int callingUid = Binder.getCallingUid();
        return isSystemLauncher(callingUid)
                || isPackageGoogle(context.getPackageManager().getNameForUid(callingUid));
    }

    public static boolean shouldBypassMonitorInputPermission(Context context) {
        final int callingUid = Binder.getCallingUid();
        return shouldBypassTaskPermission(callingUid)
                || isPackageGoogle(context.getPackageManager().getNameForUid(callingUid));
    }

    public static boolean shouldBypassBroadcastReceiverValidation(String packageName) {
        return Arrays.asList(getStringArrayResSafely(
                R.array.config_broadcastReceiverValidationBypassPackages)).contains(packageName);
    }
}
