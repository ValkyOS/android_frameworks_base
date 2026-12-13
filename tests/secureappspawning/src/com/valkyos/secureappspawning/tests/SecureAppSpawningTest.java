/*
 * Copyright (C) 2026 The ValkyOS Project
 * SPDX-License-Identifier: Apache-2.0
 */
package com.valkyos.secureappspawning.tests;

import com.android.internal.os.ZygoteArguments;
import com.android.internal.os.ZygoteExtraArgs;

import static android.content.pm.GosPackageStateFlag.ENABLE_EXPLOIT_PROTECTION_COMPAT_MODE;
import static android.content.pm.GosPackageStateFlag.USE_EXEC_SPAWNING;
import static android.content.pm.GosPackageStateFlag.USE_EXEC_SPAWNING_NON_DEFAULT;
import static org.junit.Assert.*;

import android.content.pm.ApplicationInfo;
import android.content.pm.GosPackageState;
import android.ext.settings.app.AswUseExecSpawning;
import android.os.Parcel;

import org.junit.Test;

public class SecureAppSpawningTest {
    private static GosPackageState state(long flags) {
        return new GosPackageState(flags, 0L, null, null);
    }

    private static ApplicationInfo app(int uid) {
        ApplicationInfo app = new ApplicationInfo();
        app.uid = uid;
        return app;
    }

    private static long optIn() {
        return (1L << USE_EXEC_SPAWNING) | (1L << USE_EXEC_SPAWNING_NON_DEFAULT);
    }

    @Test
    public void defaultRemainsZygoteSpawning() {
        assertFalse(ZygoteExtraArgs.DEFAULT.shouldUseExecSpawning());
        assertFalse(AswUseExecSpawning.I.get(null, 0, app(10001), state(0)));
        assertFalse(AswUseExecSpawning.I.get(null, 0, app(10001),
                state(1L << USE_EXEC_SPAWNING)));
    }

    @Test
    public void explicitOptInAndOptOut() {
        assertTrue(AswUseExecSpawning.I.get(null, 0, app(10001), state(optIn())));
        assertFalse(AswUseExecSpawning.I.get(null, 0, app(10001),
                state(1L << USE_EXEC_SPAWNING_NON_DEFAULT)));
    }

    @Test
    public void privilegedUidsCannotBeOptedIn() {
        assertFalse(AswUseExecSpawning.I.get(null, 0, app(1000), state(optIn())));
        assertFalse(AswUseExecSpawning.I.get(null, 2, app(201000), state(optIn())));
    }

    @Test
    public void compatibilityModeWinsOverOptIn() {
        assertFalse(AswUseExecSpawning.I.get(null, 0, app(10001),
                state(optIn() | (1L << ENABLE_EXPLOIT_PROTECTION_COMPAT_MODE))));
    }

    @Test
    public void webviewInheritsOptInAndNoNewPrivileges() {
        ZygoteExtraArgs args = ZygoteExtraArgs.createForWebviewProcess(null, 0,
                app(10001), state(optIn()));
        assertTrue(args.shouldUseExecSpawning());
        assertTrue(args.hasFlag(ZygoteExtraArgs.Flag.SET_NO_NEW_PRIVS));
        assertEquals(0L, args.getSelinuxFlags());
        assertFalse(ZygoteExtraArgs.createForWebviewProcess(null, 0, app(10001),
                state(0)).shouldUseExecSpawning());
    }

    @Test
    public void execReplayClearsAbsentGroupsAndPreservesExplicitGroups() throws Exception {
        // The test APK has its own class loader. Access test-only package-private
        // parser internals through reflection, without widening production APIs.
        Class<?> bufferClass = Class.forName("com.android.internal.os.ZygoteCommandBuffer");
        var constructor = bufferClass.getDeclaredConstructor(String[].class);
        constructor.setAccessible(true);
        var parse = ZygoteArguments.class.getMethod("getInstance", bufferClass);
        var gids = ZygoteArguments.class.getDeclaredField("mGids");
        gids.setAccessible(true);
        for (String groupArg : new String[] {null, "--setgroups=3003,9997"}) {
            String[] command = groupArg == null
                    ? new String[] {"--runtime-args", "--setuid=99001", "--setgid=99001",
                            "android.app.ActivityThread"}
                    : new String[] {"--runtime-args", "--setuid=10001", "--setgid=10001",
                            groupArg, "android.app.ActivityThread"};
            try (AutoCloseable buffer = (AutoCloseable) constructor.newInstance((Object) command)) {
                ZygoteArguments original = (ZygoteArguments) parse.invoke(null, buffer);
                Parcel parcel = Parcel.obtain();
                try {
                    original.writeToParcel(parcel, 0);
                    parcel.setDataPosition(0);
                    ZygoteArguments replay = ZygoteArguments.CREATOR.createFromParcel(parcel);
                    if (groupArg == null) {
                        assertNull((int[]) gids.get(original));
                        assertArrayEquals(new int[0], (int[]) gids.get(replay));
                    } else {
                        assertArrayEquals(new int[] {3003, 9997}, (int[]) gids.get(replay));
                    }
                } finally {
                    parcel.recycle();
                }
            }
        }
    }

    @Test
    public void parcelPreservesLaunchFlagsAndNativeCommand() {
        ZygoteExtraArgs args = ZygoteExtraArgs.createForWebviewProcess(null, 0,
                app(10001), state(optIn()));
        byte[] command = {1, 2, 3};
        args.setNativeAppLaunchCommand(command);
        Parcel parcel = Parcel.obtain();
        try {
            args.writeToParcel(parcel, 0);
            parcel.setDataPosition(0);
            ZygoteExtraArgs restored = ZygoteExtraArgs.CREATOR.createFromParcel(parcel);
            assertTrue(restored.shouldUseExecSpawning());
            assertTrue(restored.hasFlag(ZygoteExtraArgs.Flag.SET_NO_NEW_PRIVS));
            assertArrayEquals(command, restored.getNativeAppLaunchCommand());
        } finally {
            parcel.recycle();
        }
    }
}
