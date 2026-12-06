package com.anemia.qsvolume;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.SeekBar;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class QSVolumeHook implements IXposedHookLoadPackage {

    private static final String TAG = "QSVolumeCPH2015: ";
    private static final String VOLUME_ROW_TAG = "qsvolume_media_row_v2";
    private static final String VOLUME_SEEK_TAG = "qsvolume_media_seekbar_v2";
    private static final String VOLUME_ICON_TAG = "qsvolume_media_icon_v2";

    private static final String ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION";
    private static final String EXTRA_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE";
    private static final String EXTRA_STREAM_VALUE = "android.media.EXTRA_VOLUME_STREAM_VALUE";

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!"com.android.systemui".equals(lpparam.packageName)) {
            return;
        }

        try {
            final Class<?> qsContainerClass = XposedHelpers.findClass(
                    "com.android.systemui.qs.QSContainerImpl", lpparam.classLoader
            );

            XposedHelpers.findAndHookMethod(qsContainerClass, "onFinishInflate", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    injectSlider((ViewGroup) param.thisObject);
                }
            });

            XposedBridge.hookAllMethods(qsContainerClass, "onLayout", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    positionRowAndScroller((ViewGroup) param.thisObject);
                }
            });

            XposedBridge.hookAllMethods(qsContainerClass, "setExpansion", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args.length > 0 && param.args[0] instanceof Float) {
                        updateVisibility((ViewGroup) param.thisObject, (Float) param.args[0]);
                    }
                }
            });

            XposedBridge.hookAllMethods(qsContainerClass, "updateExpansion", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        float exp = XposedHelpers.getFloatField(param.thisObject, "mQsExpansion");
                        updateVisibility((ViewGroup) param.thisObject, exp);
                    } catch (Throwable ignored) {
                    }
                }
            });

        } catch (Throwable t) {
            XposedBridge.log(TAG + "Hook init failed: " + t);
        }
    }

    private void injectSlider(final ViewGroup qsContainer) {
        if (qsContainer == null || qsContainer.findViewWithTag(VOLUME_ROW_TAG) != null) {
            return;
        }

        final Context context = qsContainer.getContext();
        final float density = context.getResources().getDisplayMetrics().density;

        int qsBottomId = context.getResources().getIdentifier("qs_bottom", "id", "com.android.systemui");
        int qsBrightnessId = context.getResources().getIdentifier("qs_brightness", "id", "com.android.systemui");
        int sliderId = context.getResources().getIdentifier("slider", "id", "com.android.systemui");

        View qsBottomView = qsBottomId != 0 ? qsContainer.findViewById(qsBottomId) : null;
        if (!(qsBottomView instanceof FrameLayout)) {
            XposedBridge.log(TAG + "qs_bottom not found or not FrameLayout");
            return;
        }

        final FrameLayout qsBottom = (FrameLayout) qsBottomView;
        qsBottom.setClipChildren(false);
        qsBottom.setClipToPadding(false);

        final AudioManager audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audioManager == null) {
            return;
        }

        final int rowHeightPx = dp(density, 40);   // 80px on 320dpi (matches brightness_slider [940..1020])
        final int gapPx = dp(density, 4);         // 8px gap below qs_brightness
        final int sideMarginPx = dp(density, 17);  // 34px left/right (matches brightness_slider [34..686])
        final int iconSizePx = dp(density, 16);    // 32px icon
        final int iconMarginPx = dp(density, 14);  // 28px inset inside pill

        // Pill background matching ColorOS rounded slider container
        final FrameLayout rowWrapper = new FrameLayout(context);
        rowWrapper.setTag(VOLUME_ROW_TAG);
        rowWrapper.setClipChildren(false);
        rowWrapper.setClipToPadding(false);

        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setShape(GradientDrawable.RECTANGLE);
        pillBg.setCornerRadius(rowHeightPx / 2f);
        pillBg.setColor(Color.parseColor("#26FFFFFF"));
        rowWrapper.setBackground(pillBg);

        FrameLayout.LayoutParams wrapperLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, rowHeightPx
        );
        wrapperLp.gravity = Gravity.TOP;
        wrapperLp.leftMargin = sideMarginPx;
        wrapperLp.rightMargin = sideMarginPx;
        wrapperLp.topMargin = dp(density, 62); // Adjusted dynamically to qsBrightness.getBottom() + gapPx

        final int maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        final int curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);

        final SeekBar volumeSeekBar = new SeekBar(context);
        volumeSeekBar.setTag(VOLUME_SEEK_TAG);
        volumeSeekBar.setMax(maxVol);
        volumeSeekBar.setProgress(curVol);
        volumeSeekBar.setContentDescription("Media volume");
        volumeSeekBar.setSplitTrack(false);

        // Clone drawables from brightness SeekBar without altering brightness_slider itself
        View brightnessContainer = qsBrightnessId != 0 ? qsContainer.findViewById(qsBrightnessId) : null;
        View origSlider = (brightnessContainer != null && sliderId != 0)
                ? brightnessContainer.findViewById(sliderId) : null;
        if (origSlider instanceof SeekBar) {
            SeekBar bSeek = (SeekBar) origSlider;
            Drawable pd = bSeek.getProgressDrawable();
            Drawable td = bSeek.getThumb();
            if (pd != null && pd.getConstantState() != null) {
                volumeSeekBar.setProgressDrawable(pd.getConstantState().newDrawable().mutate());
            }
            if (td != null && td.getConstantState() != null) {
                volumeSeekBar.setThumb(td.getConstantState().newDrawable().mutate());
            }
        }

        int trackPadH = dp(density, 22);
        volumeSeekBar.setPadding(trackPadH, 0, trackPadH, 0);

        FrameLayout.LayoutParams seekLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        );
        seekLp.gravity = Gravity.CENTER_VERTICAL;
        rowWrapper.addView(volumeSeekBar, seekLp);

        final ImageView volIcon = new ImageView(context);
        volIcon.setTag(VOLUME_ICON_TAG);
        volIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        volIcon.setClickable(false);
        volIcon.setFocusable(false);
        updateIcon(volIcon, curVol);

        FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(iconSizePx, iconSizePx);
        iconLp.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
        iconLp.leftMargin = iconMarginPx;
        rowWrapper.addView(volIcon, iconLp);

        volumeSeekBar.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                    if (v.getParent() != null) {
                        v.getParent().requestDisallowInterceptTouchEvent(true);
                    }
                }
                return false;
            }
        });

        volumeSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                updateIcon(volIcon, progress);
                if (fromUser) {
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                if (seekBar.getParent() != null) {
                    seekBar.getParent().requestDisallowInterceptTouchEvent(true);
                }
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        final Handler mainHandler = new Handler(Looper.getMainLooper());
        final BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                if (ACTION_VOLUME_CHANGED.equals(intent.getAction())) {
                    int stream = intent.getIntExtra(EXTRA_STREAM_TYPE, -1);
                    if (stream == AudioManager.STREAM_MUSIC) {
                        final int vol = intent.getIntExtra(EXTRA_STREAM_VALUE, -1);
                        if (vol >= 0) {
                            mainHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (volumeSeekBar.getProgress() != vol) {
                                        volumeSeekBar.setProgress(vol);
                                    }
                                    updateIcon(volIcon, vol);
                                }
                            });
                        }
                    }
                }
            }
        };

        rowWrapper.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            private boolean registered = false;

            @Override
            public void onViewAttachedToWindow(View v) {
                if (!registered) {
                    try {
                        context.registerReceiver(receiver, new IntentFilter(ACTION_VOLUME_CHANGED));
                        registered = true;
                        int latest = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
                        volumeSeekBar.setProgress(latest);
                        updateIcon(volIcon, latest);
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "registerReceiver error: " + t);
                    }
                }
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                if (registered) {
                    try {
                        context.unregisterReceiver(receiver);
                        registered = false;
                    } catch (Throwable ignored) {
                    }
                }
            }
        });

        qsBottom.addView(rowWrapper, wrapperLp);
        positionRowAndScroller(qsContainer);

        qsContainer.post(new Runnable() {
            @Override
            public void run() {
                positionRowAndScroller(qsContainer);
                XposedBridge.log(TAG + "v2 Injected! maxVol=" + maxVol);
            }
        });
    }

    private void positionRowAndScroller(ViewGroup qsContainer) {
        if (qsContainer == null) return;
        View row = qsContainer.findViewWithTag(VOLUME_ROW_TAG);
        if (row == null) return;

        Context context = qsContainer.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        int gapPx = dp(density, 4);
        int rowHeightPx = dp(density, 40);

        int qsBrightnessId = context.getResources().getIdentifier("qs_brightness", "id", "com.android.systemui");
        View qsBrightness = qsBrightnessId != 0 ? qsContainer.findViewById(qsBrightnessId) : null;

        if (qsBrightness != null && qsBrightness.getBottom() > 0 && row.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) row.getLayoutParams();
            int targetTop = qsBrightness.getBottom() + gapPx;
            if (lp.topMargin != targetTop) {
                lp.topMargin = targetTop;
                row.setLayoutParams(lp);
            }
        }

        // Push notification scroller down slightly when row is visible so it doesn't collide
        View parent = (View) qsContainer.getParent();
        if (parent instanceof ViewGroup) {
            ViewGroup grandParent = (ViewGroup) parent.getParent();
            if (grandParent != null) {
                int scrollerId = context.getResources().getIdentifier("notification_stack_scroller", "id", "com.android.systemui");
                View scroller = scrollerId != 0 ? grandParent.findViewById(scrollerId) : null;
                if (scroller != null) {
                    float targetShift = (row.getVisibility() == View.VISIBLE) ? (rowHeightPx + gapPx) : 0f;
                    if (Math.abs(scroller.getTranslationY() - targetShift) > 0.5f) {
                        scroller.setTranslationY(targetShift);
                    }
                }
            }
        }
    }

    private void updateVisibility(ViewGroup qsContainer, float expansion) {
        if (qsContainer == null) return;
        View row = qsContainer.findViewWithTag(VOLUME_ROW_TAG);
        if (row == null) return;

        if (expansion <= 0.25f) {
            if (row.getVisibility() != View.GONE) {
                row.setVisibility(View.GONE);
            }
        } else {
            if (row.getVisibility() != View.VISIBLE) {
                row.setVisibility(View.VISIBLE);
                AudioManager am = (AudioManager) qsContainer.getContext().getSystemService(Context.AUDIO_SERVICE);
                View seek = qsContainer.findViewWithTag(VOLUME_SEEK_TAG);
                View icon = qsContainer.findViewWithTag(VOLUME_ICON_TAG);
                if (am != null && seek instanceof SeekBar) {
                    int vol = am.getStreamVolume(AudioManager.STREAM_MUSIC);
                    ((SeekBar) seek).setProgress(vol);
                    if (icon instanceof ImageView) {
                        updateIcon((ImageView) icon, vol);
                    }
                }
            }
            float alpha = Math.min(1f, Math.max(0f, (expansion - 0.25f) / 0.55f));
            row.setAlpha(alpha);
        }
        positionRowAndScroller(qsContainer);
    }

    private void updateIcon(ImageView icon, int vol) {
        icon.setImageResource(vol <= 0
                ? android.R.drawable.ic_lock_silent_mode
                : android.R.drawable.ic_lock_silent_mode_off);
        icon.setColorFilter(Color.parseColor("#666666"));
    }

    private int dp(float density, int dpValue) {
        return Math.round(dpValue * density);
    }
}
