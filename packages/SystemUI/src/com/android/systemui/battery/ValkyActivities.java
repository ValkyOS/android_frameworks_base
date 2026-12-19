/* SPDX-License-Identifier: Apache-2.0 */
package com.android.systemui.battery;

import android.app.Notification;
import android.os.SystemClock;
import android.service.notification.StatusBarNotification;
import android.util.ArrayMap;
import android.util.ArraySet;

/** Main thread only. Retain just time and user, never labels, actions or notification objects. */
public final class ValkyActivities {
    static final int NONE = 0, CHARGE = 1, MUSIC = 2, TIMER = 3, WATCH = 4, RECORD = 5;
    private static final ArrayMap<String, Time> TIMES = new ArrayMap<>();
    private static final ArraySet<Runnable> LISTENERS = new ArraySet<>();

    static final class Time {
        final int kind, user;
        final long base;
        final boolean paused;

        Time(int kind, int user, long base, boolean paused) {
            this.kind = kind;
            this.user = user;
            this.base = base;
            this.paused = paused;
        }

        long seconds(long now) {
            long ms = paused ? base : kind == TIMER ? base - now : now - base;
            return Math.max(0, ms / 1000);
        }
    }

    static void listen(Runnable r) { LISTENERS.add(r); }
    static void detach(Runnable r) { LISTENERS.remove(r); }

    private static void changed() {
        for (int i = LISTENERS.size() - 1; i >= 0; i--) LISTENERS.valueAt(i).run();
    }

    public static void reset() {
        TIMES.clear();
        changed();
    }

    public static void remove(StatusBarNotification sbn) {
        if (TIMES.remove(sbn.getKey()) != null) changed();
    }

    public static void post(StatusBarNotification sbn) {
        boolean clock = "com.android.deskclock".equals(sbn.getPackageName());
        if (!clock && !"com.android.systemui".equals(sbn.getPackageName())) return;
        Time time = null;
        try {
            time = parse(sbn.getNotification(), sbn.getUserId(), clock);
        } catch (RuntimeException ignored) {
            // Incomplete or unrecognized metric. Never break normal notification delivery.
        }
        if (time == null) remove(sbn);
        else {
            TIMES.put(sbn.getKey(), time);
            changed();
        }
    }

    private static Time parse(Notification n, int user, boolean clock) {
        if ((n.flags & Notification.FLAG_ONGOING_EVENT) == 0 || n.extras == null) return null;
        long now = SystemClock.elapsedRealtime();
        long wall = System.currentTimeMillis();
        if (!clock) {
            if (!"screen_record".equals(n.getChannelId())
                    || !n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER)) return null;
            return new Time(RECORD, user, n.when > 0 ? now + (n.when - wall) : now, false);
        }
        Notification.MetricStyle style = new Notification.MetricStyle();
        style.restoreFromExtras(n.extras);
        for (Notification.Metric m : style.getMetrics()) {
            if (!(m.getValue() instanceof Notification.Metric.TimeDifference d)) continue;
            int kind = d.isTimer() ? TIMER : WATCH;
            if (d.getPausedDuration() != null) {
                return new Time(kind, user, d.getPausedDuration().toMillis(), true);
            }
            Long base = d.getZeroElapsedRealtime();
            if (base == null && d.getZeroTime() != null) {
                base = now + (d.getZeroTime().toEpochMilli() - wall);
            }
            if (base != null) return new Time(kind, user, base, false);
        }
        return null;
    }

    static Time find(int user, int kind, long now) {
        Time best = null;
        for (int i = 0; i < TIMES.size(); i++) {
            Time t = TIMES.valueAt(i);
            if (t.user != user || t.kind != kind) continue;
            if (!t.paused && kind == TIMER && t.base <= now) continue;
            if (best == null || (best.paused && !t.paused)
                    || (best.paused == t.paused && t.base < best.base)) best = t;
        }
        return best;
    }

    // The charging flash always ends after four seconds. A paused clock yields to live work.
    static int pick(boolean charging, boolean music, Time timer, Time watch, Time rec, int first) {
        if (charging) return CHARGE;
        if (first == 1 && timer != null && !timer.paused) return TIMER;
        if (first == 2 && watch != null && !watch.paused) return WATCH;
        if (first == 3 && music) return MUSIC;
        if (rec != null) return RECORD;
        if (timer != null && !timer.paused) return TIMER;
        if (watch != null && !watch.paused) return WATCH;
        if (music) return MUSIC;
        if (watch != null && first == 2) return WATCH;
        return timer != null ? TIMER : watch != null ? WATCH : NONE;
    }
}
