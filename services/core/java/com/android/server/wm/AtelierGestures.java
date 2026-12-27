// SPDX-License-Identifier: Apache-2.0
package com.android.server.wm;

import android.app.ActivityManager;
import android.app.KeyguardManager;
import android.app.StatusBarManager;
import android.content.*;
import android.database.ContentObserver;
import android.hardware.*;
import android.hardware.camera2.*;
import android.media.AudioManager;
import android.os.*;
import android.provider.Settings;
import android.util.Log;
import android.view.*;
import com.android.internal.util.ScreenshotHelper;

/** Opt-in actions. Only the primary display accepts a three-finger swipe. */
public final class AtelierGestures implements SensorEventListener {
    private static final String TAG = "AtelierGestures";
    private static volatile AtelierGestures instance;
    private final Handler handler = new Handler(com.android.internal.os.BackgroundThread.get().getLooper());
    private final Context context;
    private final ScreenshotHelper shots;
    private final SensorManager sensors;
    private Sensor back;
    private volatile int user = -1;
    private volatile boolean three;
    private volatile boolean power;
    private int action;
    private long last;
    private String flash;
    private boolean lit;
    private boolean registered;
    private boolean awake;

    AtelierGestures(Context c) {
        context = c;
        shots = new ScreenshotHelper(c);
        sensors = c.getSystemService(SensorManager.class);
        handler.post(this::start);
    }

    private void start() {
        try {
            if (sensors != null) {
                for (Sensor s : sensors.getSensorList(Sensor.TYPE_ALL)) {
                    if ("com.motorola.sensor.tap".equals(s.getStringType())
                            && s.getType() == 65581) back = s;
                }
            }
            ContentObserver observer = new ContentObserver(handler) {
                @Override public void onChange(boolean ignored) { reload(); }
            };
            for (String key : new String[]{"three", "power", "back"}) {
                context.getContentResolver().registerContentObserver(
                        Settings.Secure.getUriFor("va135_" + key), false, observer, UserHandle.USER_ALL);
            }
            IntentFilter filter = new IntentFilter(Intent.ACTION_USER_SWITCHED);
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            filter.addAction(Intent.ACTION_SCREEN_ON);
            filter.addAction(Intent.ACTION_USER_PRESENT);
            context.registerReceiver(new BroadcastReceiver() {
                @Override public void onReceive(Context c, Intent i) { reload(); }
            }, filter, null, handler, Context.RECEIVER_NOT_EXPORTED);
            instance = this;
            reload();
        } catch (RuntimeException e) { Log.w(TAG, "Gestures unavailable", e); }
    }

    private int read(String key) {
        return Settings.Secure.getIntForUser(context.getContentResolver(), "va135_" + key, 0, user);
    }

    private void reload() {
        try {
            int next = ActivityManager.getCurrentUser();
            boolean switched = next != user;
            power = three = false;
            user = next;
            action = read("back");
            awake = context.getSystemService(PowerManager.class).isInteractive();
            boolean enable = back != null && awake && action > 0 && action <= 9
                    && !context.getSystemService(KeyguardManager.class).isKeyguardLocked();
            if (registered && (!enable || switched)) {
                sensors.unregisterListener(this);
                registered = false;
            }
            if (enable && !registered) {
                registered = sensors.registerListener(this, back, SensorManager.SENSOR_DELAY_NORMAL, handler);
                if (!registered) Log.w(TAG, "Back tap registration failed");
            }
            three = awake && read("three") == 1;
            boolean wantPower = read("power") == 1;
            if ((wantPower || action == 2) && flash == null) initFlash();
            power = wantPower && flash != null;
        } catch (RuntimeException e) { Log.w(TAG, "Gesture settings unavailable", e); }
    }

    private void initFlash() {
        CameraManager camera = context.getSystemService(CameraManager.class);
        if (camera == null) return;
        try {
            for (String id : camera.getCameraIdList()) {
                CameraCharacteristics info = camera.getCameraCharacteristics(id);
                if (Boolean.TRUE.equals(info.get(CameraCharacteristics.FLASH_INFO_AVAILABLE))
                        && Integer.valueOf(CameraCharacteristics.LENS_FACING_BACK)
                        .equals(info.get(CameraCharacteristics.LENS_FACING))) {
                    camera.registerTorchCallback(new CameraManager.TorchCallback() {
                        @Override public void onTorchModeChanged(String key, boolean enabled) {
                            if (id.equals(key)) lit = enabled;
                        }
                        @Override public void onTorchModeUnavailable(String key) {
                            if (id.equals(key)) lit = false;
                        }
                    }, handler);
                    flash = id;
                    return;
                }
            }
        } catch (CameraAccessException | RuntimeException e) { Log.w(TAG, "Flash unavailable", e); }
    }

    public static boolean powerTorch() {
        AtelierGestures g = instance;
        if (g == null || !g.power) return false;
        int owner = g.user;
        return g.handler.post(() -> {
            if (g.power && owner == ActivityManager.getCurrentUser()) g.toggle();
        });
    }

    private void toggle() {
        if (flash == null) return;
        try {
            context.getSystemService(CameraManager.class).setTorchMode(flash, !lit);
        } catch (CameraAccessException | RuntimeException e) { Log.w(TAG, "Torch busy", e); }
    }

    @Override public void onAccuracyChanged(Sensor s, int accuracy) {}

    @Override public void onSensorChanged(SensorEvent event) {
        if (!registered || event.sensor != back || event.values.length == 0) return;
        // Candidate vendor encodings (trigger or count); verify on target hardware.
        float value = event.values[0];
        if (event.timestamp < SystemClock.elapsedRealtimeNanos() - 1_000_000_000L) return;
        if (value == 1f || value == 2f) perform(action, user);
    }

    private void perform(int kind, int owner) {
        try {
            long now = SystemClock.uptimeMillis();
            if (owner != user || owner != ActivityManager.getCurrentUser() || now - last < 850
                    || !context.getSystemService(PowerManager.class).isInteractive()
                    || context.getSystemService(KeyguardManager.class).isKeyguardLocked()
                    || Settings.Secure.getIntForUser(context.getContentResolver(),
                            Settings.Secure.USER_SETUP_COMPLETE, 0, owner) == 0) return;
            last = now;
            switch (kind) {
                case 1 -> shots.takeScreenshot(WindowManager.ScreenshotSource.SCREENSHOT_KEY_OTHER,
                        handler, null);
                case 2 -> toggle();
                case 3 -> context.startActivityAsUser(
                        new Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), UserHandle.of(owner));
                case 4, 5 -> {
                    int code = kind == 4 ? KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE : KeyEvent.KEYCODE_MEDIA_NEXT;
                    AudioManager audio = context.createContextAsUser(UserHandle.of(owner), 0)
                            .getSystemService(AudioManager.class);
                    audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, code));
                    audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, code));
                }
                case 6 -> context.getSystemService(StatusBarManager.class).expandNotificationsPanel();
                case 7 -> context.getSystemService(StatusBarManager.class).expandSettingsPanel();
                case 8 -> {
                    String pkg = Settings.Secure.getStringForUser(context.getContentResolver(),
                            "va135_app", owner);
                    ComponentName component = pkg == null ? null : ComponentName.unflattenFromString(pkg);
                    if (component != null) {
                        UserHandle profile = UserHandle.of(owner);
                        android.content.pm.LauncherApps apps =
                                context.getSystemService(android.content.pm.LauncherApps.class);
                        for (android.content.pm.LauncherActivityInfo entry :
                                apps.getActivityList(component.getPackageName(), profile)) {
                            if (component.equals(entry.getComponentName())) {
                                apps.startMainActivity(component, profile, null, null);
                                break;
                            }
                        }
                    }
                }
                case 9 -> context.getSystemService(PowerManager.class).goToSleep(now);
            }
        } catch (RuntimeException e) { Log.w(TAG, "Action unavailable", e); }
    }

    // Pointer dispatcher thread: never block it on settings, services or IPC.
    private final int[] ids = new int[3];
    private final float[] x = new float[3], y = new float[3];
    private boolean tracking, rejected;
    private int swipeUser;
    private float dp;
    private long start;
    void pointer(MotionEvent e) {
        int a = e.getActionMasked();
        if (a == MotionEvent.ACTION_DOWN) {
            tracking = false;
            rejected = !three || !e.isFromSource(InputDevice.SOURCE_TOUCHSCREEN);
            return;
        }
        if (!three || rejected || e.getPointerCount() > 3 || a == MotionEvent.ACTION_CANCEL
                || a == MotionEvent.ACTION_POINTER_UP || a == MotionEvent.ACTION_UP) {
            rejected = true;
            return;
        }
        if (a == MotionEvent.ACTION_POINTER_DOWN && e.getPointerCount() == 3) {
            start = e.getEventTime();
            if (start - e.getDownTime() > 300) { rejected = true; return; }
            swipeUser = user;
            dp = context.getResources().getDisplayMetrics().density;
            for (int i = 0; i < 3; i++) {
                if (e.getToolType(i) != MotionEvent.TOOL_TYPE_FINGER) { rejected = true; return; }
                ids[i] = e.getPointerId(i);
                x[i] = e.getX(i);
                y[i] = e.getY(i);
            }
            tracking = true;
        } else if (tracking && a == MotionEvent.ACTION_MOVE) {
            if (e.getEventTime() - start > 750) { rejected = true; return; }
            boolean crossed = true;
            for (int i = 0; i < 3; i++) {
                int p = e.findPointerIndex(ids[i]);
                if (p < 0 || Math.abs(e.getX(p) - x[i]) > 60*dp || e.getY(p) < y[i] - 16*dp) {
                    rejected = true;
                    return;
                }
                crossed &= e.getY(p) - y[i] >= 88*dp;
            }
            if (crossed) {
                rejected = true;
                int owner = swipeUser;
                handler.post(() -> { if (three) perform(1, owner); });
            }
        }
    }
}
