package com.android.internal.os;

import android.annotation.IntDef;
import android.annotation.Nullable;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.GosPackageState;
import android.ext.settings.app.AswUseExecSpawning;
import android.os.Parcel;
import android.os.Parcelable;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.ArrayList;
import java.util.HexFormat;


public class ZygoteExtraArgs implements Parcelable {
    private long selinuxFlags;
    private int flags = Flag.USE_ZYGOTE_SPAWNING;
    @Nullable private byte[] nativeAppLaunchCommand;

    public static final String ARG_PREFIX = "--gos-extra-args=";
    // checked by isSimpleForkCommand() in core/jni/com_android_internal_os_ZygoteCommandBuffer.cpp
    public static final String ARG_COMPLEX_COMMAND_MARKER = "--is-complex-zygote-command";

    public static final ZygoteExtraArgs DEFAULT = new ZygoteExtraArgs();

    private ZygoteExtraArgs() {}

    // keep in sync with ExtraArgsFlag in core/jni/com_android_internal_os_Zygote.cpp
    public interface Flag {
        int USE_ZYGOTE_SPAWNING = 1 << 3;
        int MANUALLY_RUN_ZYGOTE_PRELOAD = 1 << 5;
        // set for exec-spawned replacements of app zygote and WebView zygote children, which don't
        // inherit NO_NEW_PRIVS from a child zygote
        int SET_NO_NEW_PRIVS = 1 << 6;

        @IntDef(flag = true, value = {
                USE_ZYGOTE_SPAWNING,
                MANUALLY_RUN_ZYGOTE_PRELOAD,
                SET_NO_NEW_PRIVS,
        })
        @Retention(RetentionPolicy.SOURCE)
        @interface Enum {}
    }

    public static ZygoteExtraArgs create(Context ctx, int userId, ApplicationInfo appInfo,
                                         GosPackageState ps,
                                         boolean isIsolatedProcess,
                                         int zygotePolicyFlags) {
        var res = new ZygoteExtraArgs();
        res.setFlag(Flag.USE_ZYGOTE_SPAWNING,
                !AswUseExecSpawning.isEnabledFor(ctx, userId, appInfo, ps, false));
        return res;
    }

    public static ZygoteExtraArgs createForWebviewZygote() {
        return DEFAULT;
    }

    public static ZygoteExtraArgs createForWebviewProcess(Context ctx, int userId,
                                                          ApplicationInfo callerAppInfo, GosPackageState callerPs) {
        var res = new ZygoteExtraArgs();
        res.setFlag(Flag.USE_ZYGOTE_SPAWNING, !AswUseExecSpawning.isEnabledFor(ctx, userId, callerAppInfo, callerPs, false));
        res.setFlag(Flag.SET_NO_NEW_PRIVS, res.shouldUseExecSpawning());
        return res;
    }


    public boolean hasFlag(@Flag.Enum int flag) {
        return (this.flags & flag) == flag;
    }

    public void setFlag(int flag, boolean value) {
        if (value) {
            this.flags |= flag;
        } else {
            this.flags &= ~flag;
        }
    }

    public long getSelinuxFlags() {
        // The existing eqe SELinux interfaces remain in use, including on user builds.
        return 0L;
    }

    @Nullable
    public byte[] getNativeAppLaunchCommand() {
        return nativeAppLaunchCommand;
    }

    public void setNativeAppLaunchCommand(byte[] value) {
        nativeAppLaunchCommand = value;
    }

    public boolean shouldUseExecSpawning() {
        return !hasFlag(Flag.USE_ZYGOTE_SPAWNING);
    }

    static ZygoteExtraArgs parse(String argValue) {
        byte[] serialized = HexFormat.of().parseHex(argValue);
        Parcel p = Parcel.obtain();
        try {
            p.unmarshall(serialized, 0, serialized.length);
            p.setDataPosition(0);
            return new ZygoteExtraArgs(p);
        } finally {
            p.recycle();
        }
    }

    public void toZygoteArgList(ArrayList<String> argsForZygote) {
        if (shouldUseExecSpawning()) {
            argsForZygote.add(ARG_COMPLEX_COMMAND_MARKER);
        }
        byte[] serialized;
        Parcel p = Parcel.obtain();
        try {
            writeToParcel(p, 0);
            serialized = p.marshall();
        } finally {
            p.recycle();
        }
        argsForZygote.add(ARG_PREFIX + HexFormat.of().formatHex(serialized));
    }

    // this field is intentionally not serialized, it's stored here only for passing its value
    // throughout the system_server codepath
    private ApplicationInfo preloadAppInfo;

    public void setPreloadAppInfo(ApplicationInfo appInfo) {
        preloadAppInfo = appInfo;
    }

    public ApplicationInfo getPreloadAppInfo() {
        return preloadAppInfo;
    }

    // keep in sync with ExtraArgs struct in core/jni/com_android_internal_os_Zygote.cpp
    private static final int IDX_SELINUX_FLAGS = 0;
    private static final int IDX_FLAGS = 1;
    private static final int ARR_LEN = 2;

    public long[] makeJniLongArray() {
        long[] res = new long[ARR_LEN];
        res[IDX_SELINUX_FLAGS] = getSelinuxFlags();
        res[IDX_FLAGS] = flags;
        return res;
    }

    @Override
    public void writeToParcel(Parcel p, int parcelFlags) {
        p.writeLong(this.selinuxFlags);
        p.writeInt(this.flags);
        p.writeByteArray(this.nativeAppLaunchCommand);
    }

    ZygoteExtraArgs(Parcel p) {
        selinuxFlags = p.readLong();
        flags = p.readInt();
        nativeAppLaunchCommand = p.createByteArray();
    }

    public static final Parcelable.Creator<ZygoteExtraArgs> CREATOR = new Creator<>() {
        @Override
        public ZygoteExtraArgs createFromParcel(Parcel p) {
            return new ZygoteExtraArgs(p);
        }

        @Override
        public ZygoteExtraArgs[] newArray(int size) {
            return new ZygoteExtraArgs[size];
        }
    };

    @Override
    public int describeContents() {
        return 0;
    }
}
