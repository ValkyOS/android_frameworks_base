/*
 * Based on GrapheneOS AswUseExecSpawning. SPDX-License-Identifier: Apache-2.0
 */
package android.ext.settings.app;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.GosPackageState;
import android.content.pm.GosPackageStateFlag;

/** @hide */
public final class AswUseExecSpawning extends AppSwitch {
    public static final AswUseExecSpawning I = new AswUseExecSpawning();

    private AswUseExecSpawning() {
        gosPsFlag = GosPackageStateFlag.USE_EXEC_SPAWNING;
        gosPsFlagNonDefault = GosPackageStateFlag.USE_EXEC_SPAWNING_NON_DEFAULT;
        // Explicit opt-in only. Compatibility configuration cannot enable this by default.
    }

    public static boolean isEnabledFor(Context ctx, int userId, ApplicationInfo appInfo,
                                       GosPackageState ps, boolean isNativeProcess) {
        return I.get(ctx, userId, appInfo, ps);
    }

    @Override
    public Boolean getImmutableValue(Context ctx, int userId, ApplicationInfo appInfo,
                                     GosPackageState ps, StateInfo si) {
        if (android.os.UserHandle.getAppId(appInfo.uid) < android.os.Process.FIRST_APPLICATION_UID) {
            si.immutabilityReason = IR_IS_SYSTEM_APP;
            return Boolean.FALSE;
        }
        if (ps.hasFlag(GosPackageStateFlag.ENABLE_EXPLOIT_PROTECTION_COMPAT_MODE)) {
            si.immutabilityReason = IR_EXPLOIT_PROTECTION_COMPAT_MODE;
            return Boolean.FALSE;
        }
        return null;
    }

    @Override
    protected boolean getDefaultValueInner(Context ctx, int userId, ApplicationInfo appInfo,
                                           GosPackageState ps, StateInfo si) {
        return false;
    }
}
