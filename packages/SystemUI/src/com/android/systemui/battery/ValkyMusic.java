/* SPDX-License-Identifier: Apache-2.0 */
package com.android.systemui.battery;

import android.animation.ValueAnimator;
import android.app.ActivityManager;
import android.app.KeyguardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.os.UserHandle;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.android.systemui.res.R;
import com.android.systemui.statusbar.phone.SystemUIDialog;

import java.util.ArrayList;
import java.util.List;

/** One observer per unlocked phone status bar. No audio capture or external artwork requests. */
final class ValkyMusic {
    static final String KEY = "valky_atelier_music";
    private static final String TAG = "ValkyMusic";
    private static final int MINT = 0xff85ffcc;
    private final ValkyBar host;
    private final Context context;
    private final int user = ActivityManager.getCurrentUser();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread worker = new HandlerThread("ValkyMusic",
            android.os.Process.THREAD_PRIORITY_BACKGROUND);
    private final MediaSessionManager manager;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF cover = new RectF(5, -10, 25, 10);
    private final Path clip = new Path();
    private final List<MediaController> sessions = new ArrayList<>();
    private final MediaSessionManager.OnActiveSessionsChangedListener changes = this::replace;
    private volatile boolean stopped;
    private Handler background;
    private MediaController selected;
    private volatile MediaSession.Token panelToken;
    private MediaMetadata lastData;
    private Bitmap lastCover;
    private Bitmap artwork;
    private boolean playing;
    private String title;
    private String artist;
    private SystemUIDialog panel;
    private ImageView image;
    private TextView heading, subtitle;
    private ImageButton previous, toggle, next;
    private long actions;

    ValkyMusic(ValkyBar bar) {
        host = bar;
        context = bar.getContext();
        manager = context.getSystemService(MediaSessionManager.class);
        clip.addRoundRect(cover, 5, 5, Path.Direction.CW);
    }

    private boolean unlocked() {
        return !stopped && user == ActivityManager.getCurrentUser()
                && context.getSystemService(PowerManager.class).isInteractive()
                && !context.getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    boolean start() {
        if (manager == null || !unlocked()) return false;
        worker.start();
        background = new Handler(worker.getLooper());
        background.post(() -> {
            if (stopped) return;
            try {
                UserHandle handle = UserHandle.of(user);
                manager.addOnActiveSessionsChangedListener(null, handle,
                        command -> { if (!stopped) background.post(command); }, changes);
                replace(manager.getActiveSessionsForUser(null, handle));
            } catch (RuntimeException e) {
                Log.w(TAG, "Cannot observe playback", e);
            }
        });
        return true;
    }

    void stop() {
        stopped = true;
        if (panel != null) panel.dismiss();
        if (background == null) return;
        background.post(() -> {
            try {
                manager.removeOnActiveSessionsChangedListener(changes);
            } catch (RuntimeException e) {
                Log.w(TAG, "Could not detach playback observer", e);
            } finally {
                clear();
                worker.quitSafely();
            }
        });
    }

    private final Runnable refresh = this::readPlayback;
    private final MediaController.Callback callback = new MediaController.Callback() {
        @Override public void onPlaybackStateChanged(PlaybackState state) { schedule(); }
        @Override public void onMetadataChanged(MediaMetadata data) { schedule(); }
        @Override public void onSessionDestroyed() { schedule(); }
    };

    private void schedule() {
        if (!stopped && !background.hasCallbacks(refresh)) background.post(refresh);
    }

    private void clear() {
        for (MediaController c : sessions) {
            try {
                c.unregisterCallback(callback);
            } catch (RuntimeException e) {
                Log.w(TAG, "Player disconnected", e);
            }
        }
        sessions.clear();
    }

    private void replace(List<MediaController> incoming) {
        if (stopped) return;
        clear();
        if (incoming != null) {
            for (MediaController c : incoming) {
                if (UserHandle.getUserId(c.getSessionToken().getUid()) != user) continue;
                try {
                    c.registerCallback(callback, background);
                    sessions.add(c);
                } catch (RuntimeException e) {
                    Log.w(TAG, "Could not observe player", e);
                }
            }
        }
        schedule();
    }

    // Session and bitmap work stays off the SystemUI render thread.
    private void readPlayback() {
        if (stopped) return;
        MediaController paused = null;
        PlaybackState pauseState = null;
        for (MediaController c : sessions) {
            try {
                PlaybackState state = c.getPlaybackState();
                if (state == null) continue;
                if (state.getState() == PlaybackState.STATE_PLAYING) {
                    publish(c, state);
                    return;
                }
                if (state.getState() == PlaybackState.STATE_PAUSED
                        && c.getSessionToken().equals(panelToken)) {
                    paused = c;
                    pauseState = state;
                }
            } catch (RuntimeException ignored) {
                // A player can go away while the session list is being delivered.
            }
        }
        if (paused != null) {
            try {
                publish(paused, pauseState);
                return;
            } catch (RuntimeException ignored) { }
        }
        lastCover = null;
        lastData = null;
        main.post(() -> update(null, false, 0, "", "", null));
    }

    private static String label(CharSequence value) {
        if (TextUtils.isEmpty(value)) return "";
        return value.subSequence(0, Math.min(value.length(), 180)).toString()
                .replace('\n', ' ').replace('\r', ' ');
    }

    private void publish(MediaController c, PlaybackState state) {
        MediaMetadata data = c.getMetadata();
        MediaDescription desc = data == null ? null : data.getDescription();
        String name = desc == null ? "" : label(desc.getTitle());
        String by = desc == null ? "" : label(desc.getSubtitle());
        Bitmap source = desc == null ? null : desc.getIconBitmap();
        Bitmap small = lastCover;
        if (data != lastData) {
            small = null;
            if (source != null && !source.isRecycled()) {
                try {
                    int size = Math.min(source.getWidth(), source.getHeight());
                    Bitmap square = Bitmap.createBitmap(source, (source.getWidth() - size) / 2,
                            (source.getHeight() - size) / 2, size, size);
                    small = Bitmap.createScaledBitmap(square, 192, 192, true);
                } catch (RuntimeException ignored) { }
            }
            lastData = data;
            lastCover = small;
        }
        Bitmap icon = small;
        boolean active = state.getState() == PlaybackState.STATE_PLAYING;
        main.post(() -> update(c, active, state.getActions(), name, by, icon));
    }

    private void update(MediaController c, boolean active, long allowed,
            String name, String by, Bitmap icon) {
        if (stopped) return;
        boolean same = c != null && selected != null
                && c.getSessionToken().equals(selected.getSessionToken());
        if (!unlocked() || (!active && (!same || panel == null))) c = null;
        if (panel != null && (c == null || !same)) panel.dismiss();
        selected = c;
        playing = active && c != null;
        actions = allowed;
        title = name.isEmpty() ? "Valky Bar" : name;
        artist = by;
        artwork = c == null ? null : icon;
        if (panel != null && c != null && same) bind();
        host.updateCapsule();
    }

    boolean visible() { return playing; }

    String description() { return "Valky Bar · " + title; }

    void draw(Canvas canvas, float width) {
        if (artwork != null && !artwork.isRecycled()) {
            int save = canvas.save();
            canvas.clipPath(clip);
            canvas.drawBitmap(artwork, null, cover, paint);
            canvas.restoreToCount(save);
        } else {
            paint.setColor(host.accent());
            canvas.drawCircle(13, 4, 3.4f, paint);
            canvas.drawRoundRect(14, -7, 16.4f, 4, 1, 1, paint);
            canvas.drawRoundRect(14, -7, 21, -4, 1, 1, paint);
        }
        boolean animate = ValueAnimator.areAnimatorsEnabled();
        double t = animate ? SystemClock.uptimeMillis() * .009 : 0;
        for (int i = 0; i < 5; i++) {
            float h = (float) (2 + (3.4 - Math.abs(i - 2) * .75)
                    * (1 + Math.sin(t * (1 + i * .09) + i * 1.8)));
            float x = width - 24 + i * 4;
            paint.setColor(i % 2 == 0 ? host.accent() : 0xff9bdcff);
            canvas.drawRoundRect(x, -h, x + 2.4f, h, 1.2f, 1.2f, paint);
        }
        if (animate && host.isShown()) host.postInvalidateDelayed(50);
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    private TextView text(int size, int color) {
        TextView view = new TextView(context);
        view.setSingleLine();
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private ImageButton button(LinearLayout row, int direction) {
        ImageButton b = new ImageButton(context, null, android.R.attr.borderlessButtonStyle);
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        b.setPadding(dp(12), dp(12), dp(12), dp(12));
        b.setColorFilter(direction == 0 ? 0xff082d26 : 0xffe2f3fa);
        if (direction == 0) {
            GradientDrawable fill = new GradientDrawable();
            fill.setColor(host.accent());
            fill.setCornerRadius(dp(30));
            b.setBackground(fill);
        }
        b.setOnClickListener(v -> {
            if (selected == null || !unlocked()) return;
            MediaController.TransportControls transport = selected.getTransportControls();
            boolean pause = playing;
            background.post(() -> {
                if (stopped) return;
                try {
                    if (direction < 0) transport.skipToPrevious();
                    else if (direction > 0) transport.skipToNext();
                    else if (pause) transport.pause();
                    else transport.play();
                } catch (RuntimeException ignored) { schedule(); }
            });
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(54), dp(50));
        lp.setMargins(dp(6), 0, dp(6), 0);
        row.addView(b, lp);
        return b;
    }

    private void configure(ImageButton b, int icon, int label, long required) {
        b.setImageResource(icon);
        b.setContentDescription(context.getString(label));
        b.setEnabled((actions & required) != 0);
        b.setAlpha(b.isEnabled() ? 1f : .32f);
    }

    private void bind() {
        heading.setText(title);
        subtitle.setText(artist);
        subtitle.setVisibility(artist.isEmpty() ? TextView.GONE : TextView.VISIBLE);
        if (artwork != null && !artwork.isRecycled()) image.setImageBitmap(artwork);
        else image.setImageResource(android.R.drawable.ic_media_play);
        configure(previous, android.R.drawable.ic_media_previous, R.string.controls_media_button_prev,
                PlaybackState.ACTION_SKIP_TO_PREVIOUS);
        configure(next, android.R.drawable.ic_media_next, R.string.controls_media_button_next,
                PlaybackState.ACTION_SKIP_TO_NEXT);
        configure(toggle, playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                playing ? R.string.controls_media_button_pause : R.string.controls_media_button_play,
                PlaybackState.ACTION_PLAY_PAUSE | (playing ? PlaybackState.ACTION_PAUSE
                        : PlaybackState.ACTION_PLAY));
    }

    void open() {
        if (panel != null || !playing || !unlocked()) return;
        SystemUIDialog dialog = new SystemUIDialog(context);
        LinearLayout box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(20), dp(20), dp(16));
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff143933, 0xff10171e, 0xff182c41});
        bg.setCornerRadius(dp(30));
        box.setBackground(bg);
        LinearLayout info = new LinearLayout(context);
        info.setGravity(Gravity.CENTER_VERTICAL);
        image = new ImageView(context);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable mask = new GradientDrawable();
        mask.setCornerRadius(dp(13));
        mask.setColor(0xff294450);
        image.setBackground(mask);
        image.setClipToOutline(true);
        info.addView(image, dp(60), dp(60));
        LinearLayout lines = new LinearLayout(context);
        lines.setOrientation(LinearLayout.VERTICAL);
        lines.setPaddingRelative(dp(14), 0, 0, 0);
        heading = text(17, 0xffffffff);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        subtitle = text(14, 0xffb6ccd6);
        lines.addView(heading);
        lines.addView(subtitle);
        info.addView(lines, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(info, -1, -2);
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER);
        row.setPadding(0, dp(16), 0, 0);
        previous = button(row, -1);
        toggle = button(row, 0);
        next = button(row, 1);
        box.addView(row, -1, -2);
        if (host.motion()) {
            box.setScaleX(.8f);
            box.setScaleY(.6f);
            box.setPivotY(0);
            box.setAlpha(0);
            box.animate().scaleX(1).scaleY(1).alpha(1).setDuration(230).start();
        }
        dialog.setView(box);
        dialog.setCanceledOnTouchOutside(true);
        Window window = dialog.getWindow();
        window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
        window.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        WindowManager.LayoutParams attrs = window.getAttributes();
        attrs.y = host.getHeight() + dp(10);
        window.setAttributes(attrs);
        dialog.setOnDismissListener(d -> {
            if (panel != dialog) return;
            panelToken = null;
            panel = null;
            image = null;
            heading = subtitle = null;
            previous = next = toggle = null;
            if (!playing) selected = null;
        });
        panelToken = selected.getSessionToken();
        panel = dialog;
        bind();
        try {
            dialog.show();
        } catch (WindowManager.BadTokenException | WindowManager.InvalidDisplayException e) {
            panelToken = null;
            panel = null;
            Log.w(TAG, "Display changed while opening music controls", e);
        }
    }
}
