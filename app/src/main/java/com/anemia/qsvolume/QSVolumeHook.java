package com.anemia.qsvolume;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.PorterDuff;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RelativeLayout;
import android.widget.SeekBar;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class QSVolumeHook implements IXposedHookLoadPackage {

    private static final String TAG = "QSVolumeCPH2015";
    private static final String LOG_PREFIX = "QSVolumeCPH2015: ";
    private static final String SYSUI_PKG = "com.android.systemui";
    private static final String VOLUME_ROW_TAG = "qsvolume_row_v4";
    private static final String VOLUME_SEEK_TAG = "qsvolume_seek_v4";
    private static final String VOLUME_ICON_TAG = "qsvolume_icon_v4";
    private static final String VOLUME_MUTE_TAG = "qsvolume_mute_v4";

    private static final String ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION";
    private static final String ACTION_STREAM_MUTE_CHANGED = "android.media.STREAM_MUTE_CHANGED_ACTION";
    private static final String EXTRA_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE";

    private int origBottomHeightPx = -1;
    private int origBrightnessTopPx = -1;
    private int origBrightnessHeightPx = -1;
    private int extraHeightPx = 0;
    private int lastNonZeroVolume = 5;

    private void logMsg(String msg) {
        Log.i(TAG, msg);
        XposedBridge.log(LOG_PREFIX + msg);
    }

    @Override
    public void handleLoadPackage(final XC_LoadPackage.LoadPackageParam lpparam) throws Throwable {
        if (!SYSUI_PKG.equals(lpparam.packageName)) {
            return;
        }

        try {
            final Class<?> qsContainerClass = XposedHelpers.findClass(
                    "com.android.systemui.qs.QSContainerImpl", lpparam.classLoader
            );

            XposedHelpers.findAndHookMethod(qsContainerClass, "onFinishInflate", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    injectVolumeRow((ViewGroup) param.thisObject);
                }
            });

            XposedBridge.hookAllMethods(qsContainerClass, "onMeasure", new XC_MethodHook() {
                @Override
                protected void beforeHookedMethod(MethodHookParam param) {
                    ensureBottomHeight((ViewGroup) param.thisObject);
                }

                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    ensureContainerMeasuredHeight((ViewGroup) param.thisObject);
                }
            });

            XposedBridge.hookAllMethods(qsContainerClass, "setExpansion", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args.length > 0 && param.args[0] instanceof Float) {
                        updateVisibilitySmooth((ViewGroup) param.thisObject, (Float) param.args[0]);
                    }
                }
            });

            XposedBridge.hookAllMethods(qsContainerClass, "updateExpansion", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        float exp = XposedHelpers.getFloatField(param.thisObject, "mQsExpansion");
                        updateVisibilitySmooth((ViewGroup) param.thisObject, exp);
                    } catch (Throwable ignored) {
                    }
                }
            });

        } catch (Throwable t) {
            logMsg("Hook init failed: " + t);
        }
    }

    private void injectVolumeRow(final ViewGroup qsContainer) {
        if (qsContainer == null || qsContainer.findViewWithTag(VOLUME_ROW_TAG) != null) {
            return;
        }

        final Context context = qsContainer.getContext();
        final Resources res = context.getResources();
        final float density = res.getDisplayMetrics().density;

        int qsBottomId = res.getIdentifier("qs_bottom", "id", SYSUI_PKG);
        int qsBrightnessId = res.getIdentifier("qs_brightness", "id", SYSUI_PKG);
        int sliderContainerId = res.getIdentifier("slider_container", "id", SYSUI_PKG);
        int sliderId = res.getIdentifier("slider", "id", SYSUI_PKG);

        View qsBottomView = qsBottomId != 0 ? qsContainer.findViewById(qsBottomId) : null;
        View qsBrightnessView = qsBrightnessId != 0 ? qsContainer.findViewById(qsBrightnessId) : null;
        if (!(qsBottomView instanceof FrameLayout) || qsBrightnessView == null) {
            logMsg("Missing qs_bottom or qs_brightness");
            return;
        }

        final FrameLayout qsBottom = (FrameLayout) qsBottomView;
        final AudioManager audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audioManager == null) {
            logMsg("AudioManager unavailable");
            return;
        }

        // Exact ColorOS 6 metrics verified from CPH2015 qs_open.xml (density=2.0)
        int defaultBottomH = dp(density, 61);      // 122px
        int defaultBrightTop = dp(density, 21);    // 42px (clears qs_drag_handle_view [898..906])
        int defaultBrightH = dp(density, 40);      // 80px
        int gapPx = dp(density, 6);                // 12px vertical gap between brightness & volume

        ViewGroup.LayoutParams bottomLp = qsBottom.getLayoutParams();
        if (origBottomHeightPx <= 0) {
            origBottomHeightPx = (bottomLp != null && bottomLp.height > 0) ? bottomLp.height : defaultBottomH;
        }

        ViewGroup.LayoutParams brightLp = qsBrightnessView.getLayoutParams();
        if (origBrightnessHeightPx <= 0) {
            origBrightnessHeightPx = (brightLp != null && brightLp.height > 0) ? brightLp.height : defaultBrightH;
        }
        if (origBrightnessTopPx < 0) {
            if (brightLp instanceof FrameLayout.LayoutParams && ((FrameLayout.LayoutParams) brightLp).topMargin > 0) {
                origBrightnessTopPx = ((FrameLayout.LayoutParams) brightLp).topMargin;
            } else {
                origBrightnessTopPx = defaultBrightTop;
            }
        }

        extraHeightPx = origBrightnessHeightPx + gapPx;

        // Keep qs_brightness locked at its original top position inside qs_bottom
        if (brightLp instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams flp = (FrameLayout.LayoutParams) brightLp;
            flp.gravity = Gravity.TOP;
            flp.topMargin = origBrightnessTopPx;
            flp.height = origBrightnessHeightPx;
            qsBrightnessView.setLayoutParams(flp);
        }

        // Build clean standard Android hierarchy matching qs_brightness bounds pixel-for-pixel:
        // Outer LinearLayout: [0,1032][720,1112]
        final LinearLayout outerRow = new LinearLayout(context);
        outerRow.setTag(VOLUME_ROW_TAG);
        outerRow.setOrientation(LinearLayout.HORIZONTAL);
        outerRow.setGravity(Gravity.CENTER_VERTICAL);

        // Inner RelativeLayout: [34,1032][686,1112] (matches brightness_slider [34..686])
        final RelativeLayout innerRow = new RelativeLayout(context);
        LinearLayout.LayoutParams innerLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, origBrightnessHeightPx
        );
        innerLp.setMarginStart(dp(density, 17));   // 34px
        innerLp.setMarginEnd(dp(density, 17));     // 34px
        outerRow.addView(innerRow, innerLp);

        // Right-side circular Mute/Unmute button: [588,1032][668,1112] (matches brightness_auto_icon [588..668])
        final int muteBtnId = View.generateViewId();
        final ImageButton muteButton = new ImageButton(context);
        muteButton.setId(muteBtnId);
        muteButton.setTag(VOLUME_MUTE_TAG);
        muteButton.setScaleType(ImageView.ScaleType.FIT_CENTER);
        muteButton.setClickable(true);
        muteButton.setFocusable(true);
        muteButton.setContentDescription("Toggle media mute");
        int btnPad = dp(density, 11);              // 22px padding -> 36px icon inside 80px circle
        muteButton.setPadding(btnPad, btnPad, btnPad, btnPad);

        RelativeLayout.LayoutParams muteLp = new RelativeLayout.LayoutParams(
                origBrightnessHeightPx, origBrightnessHeightPx
        );
        muteLp.addRule(RelativeLayout.ALIGN_PARENT_END);
        muteLp.addRule(RelativeLayout.CENTER_VERTICAL);
        muteLp.setMarginEnd(dp(density, 9));       // 686 - 18 = 668, 668 - 80 = 588
        innerRow.addView(muteButton, muteLp);

        // Slider container: [34,1032][572,1112] (matches slider_container [34..572])
        final FrameLayout sliderContainer = new FrameLayout(context);
        View origSliderContainer = sliderContainerId != 0 ? qsBrightnessView.findViewById(sliderContainerId) : null;
        if (origSliderContainer != null) {
            if (origSliderContainer.getBackground() != null
                    && origSliderContainer.getBackground().getConstantState() != null) {
                sliderContainer.setBackground(
                        origSliderContainer.getBackground().getConstantState().newDrawable().mutate()
                );
            }
            sliderContainer.setPadding(
                    origSliderContainer.getPaddingLeft(),
                    origSliderContainer.getPaddingTop(),
                    origSliderContainer.getPaddingRight(),
                    origSliderContainer.getPaddingBottom()
            );
        }

        RelativeLayout.LayoutParams scLp = new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        );
        scLp.addRule(RelativeLayout.START_OF, muteBtnId);
        scLp.setMarginEnd(dp(density, 8));         // 588 - 16 = 572
        innerRow.addView(sliderContainer, scLp);

        // Pure standard Android SeekBar: [52,1032][572,1112] (matches brightness slider [52..572])
        final SeekBar volumeSeekBar = new SeekBar(context);
        volumeSeekBar.setTag(VOLUME_SEEK_TAG);
        volumeSeekBar.setContentDescription("Media volume");
        volumeSeekBar.setEnabled(true);
        volumeSeekBar.setClickable(true);
        volumeSeekBar.setFocusable(true);

        View origSliderView = sliderId != 0 ? qsBrightnessView.findViewById(sliderId) : null;
        if (origSliderView instanceof SeekBar) {
            cloneNativeSeekBarStyle((SeekBar) origSliderView, volumeSeekBar);
        }

        FrameLayout.LayoutParams seekLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        );
        seekLp.setMarginStart(dp(density, 9));     // 34 + 18 = 52
        seekLp.gravity = Gravity.CENTER_VERTICAL;
        sliderContainer.addView(volumeSeekBar, seekLp);

        // Left speaker icon inside pill: [90,1057][120,1087] (30x30px, center X=105 matching brightness_icon [90..120])
        final ImageView volumeIcon = new ImageView(context);
        volumeIcon.setTag(VOLUME_ICON_TAG);
        volumeIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        volumeIcon.setClickable(false);
        volumeIcon.setFocusable(false);

        int iconSizePx = dp(density, 15);          // 30px (exact match to brightness_icon 30x30)
        RelativeLayout.LayoutParams iconLp = new RelativeLayout.LayoutParams(iconSizePx, iconSizePx);
        iconLp.addRule(RelativeLayout.CENTER_VERTICAL);
        iconLp.setMarginStart(dp(density, 28));    // 34 + 56 = 90..120 (center X = 105)
        innerRow.addView(volumeIcon, iconLp);

        // Wire live STREAM_MUSIC control
        final int maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        final int initVol = getEffectiveMediaVolume(audioManager);
        if (initVol > 0) {
            lastNonZeroVolume = initVol;
        }

        volumeSeekBar.setMax(maxVol);
        volumeSeekBar.setProgress(initVol);
        updateVolumeVisuals(context, res, volumeIcon, muteButton, initVol);

        final boolean[] isUserDragging = new boolean[] { false };
        final int[] lastAppliedVol = new int[] { initVol };

        volumeSeekBar.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    isUserDragging[0] = true;
                    disallowInterceptUpwards(v, true);
                    logMsg("SEEK_TOUCH_DOWN x=" + event.getX());
                } else if (action == MotionEvent.ACTION_MOVE) {
                    isUserDragging[0] = true;
                    disallowInterceptUpwards(v, true);
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    isUserDragging[0] = false;
                    disallowInterceptUpwards(v, false);
                }
                return false;
            }
        });

        volumeSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (progress > 0) {
                    lastNonZeroVolume = progress;
                }
                updateVolumeVisuals(context, res, volumeIcon, muteButton, progress);
                if (fromUser && progress != lastAppliedVol[0]) {
                    lastAppliedVol[0] = progress;
                    applyMediaVolume(audioManager, progress);
                    logMsg("SLIDER_SET_VOL -> " + progress + "/" + maxVol);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                isUserDragging[0] = true;
                disallowInterceptUpwards(seekBar, true);
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                isUserDragging[0] = false;
                disallowInterceptUpwards(seekBar, false);
                int target = seekBar.getProgress();
                if (target > 0) {
                    lastNonZeroVolume = target;
                }
                lastAppliedVol[0] = target;
                applyMediaVolume(audioManager, target);
                int actual = getEffectiveMediaVolume(audioManager);
                if (seekBar.getProgress() != actual) {
                    seekBar.setProgress(actual);
                }
                updateVolumeVisuals(context, res, volumeIcon, muteButton, actual);
            }
        });

        muteButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int cur = getEffectiveMediaVolume(audioManager);
                if (cur > 0) {
                    lastNonZeroVolume = cur;
                    lastAppliedVol[0] = 0;
                    applyMediaVolume(audioManager, 0);
                    volumeSeekBar.setProgress(0);
                    updateVolumeVisuals(context, res, volumeIcon, muteButton, 0);
                    logMsg("MUTE_TOGGLE -> muted (saved=" + lastNonZeroVolume + ")");
                } else {
                    int restore = (lastNonZeroVolume > 0) ? lastNonZeroVolume : Math.max(1, maxVol / 2);
                    lastAppliedVol[0] = restore;
                    applyMediaVolume(audioManager, restore);
                    volumeSeekBar.setProgress(restore);
                    updateVolumeVisuals(context, res, volumeIcon, muteButton, restore);
                    logMsg("MUTE_TOGGLE -> restored=" + restore);
                }
            }
        });

        // Two-way sync with hardware volume buttons and mute state
        final Handler mainHandler = new Handler(Looper.getMainLooper());
        final BroadcastReceiver volReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                if (isUserDragging[0]) {
                    return;
                }
                String act = intent.getAction();
                if (ACTION_VOLUME_CHANGED.equals(act) || ACTION_STREAM_MUTE_CHANGED.equals(act)) {
                    int stream = intent.getIntExtra(EXTRA_STREAM_TYPE, -1);
                    if (stream == AudioManager.STREAM_MUSIC) {
                        final int newVol = getEffectiveMediaVolume(audioManager);
                        if (newVol > 0) {
                            lastNonZeroVolume = newVol;
                        }
                        mainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (!isUserDragging[0]) {
                                    lastAppliedVol[0] = newVol;
                                    if (volumeSeekBar.getProgress() != newVol) {
                                        volumeSeekBar.setProgress(newVol);
                                    }
                                    updateVolumeVisuals(context, res, volumeIcon, muteButton, newVol);
                                }
                            }
                        });
                    }
                }
            }
        };

        outerRow.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            private boolean registered = false;

            @Override
            public void onViewAttachedToWindow(View v) {
                if (!registered) {
                    try {
                        IntentFilter filter = new IntentFilter();
                        filter.addAction(ACTION_VOLUME_CHANGED);
                        filter.addAction(ACTION_STREAM_MUTE_CHANGED);
                        context.registerReceiver(volReceiver, filter);
                        registered = true;
                        int latest = getEffectiveMediaVolume(audioManager);
                        if (latest > 0) {
                            lastNonZeroVolume = latest;
                        }
                        lastAppliedVol[0] = latest;
                        volumeSeekBar.setProgress(latest);
                        updateVolumeVisuals(context, res, volumeIcon, muteButton, latest);
                    } catch (Throwable t) {
                        logMsg("registerReceiver error: " + t);
                    }
                }
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                if (registered) {
                    try {
                        context.unregisterReceiver(volReceiver);
                        registered = false;
                    } catch (Throwable ignored) {
                    }
                }
            }
        });

        FrameLayout.LayoutParams rowLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, origBrightnessHeightPx
        );
        rowLp.gravity = Gravity.TOP;
        rowLp.topMargin = origBrightnessTopPx + origBrightnessHeightPx + gapPx;

        qsBottom.addView(outerRow, rowLp);
        ensureBottomHeight(qsContainer);

        logMsg("v4 Injected! maxVol=" + maxVol + " initVol=" + initVol
                + " origBottomH=" + origBottomHeightPx + " extraH=" + extraHeightPx);
    }

    private void cloneNativeSeekBarStyle(SeekBar src, SeekBar dst) {
        Drawable pd = src.getProgressDrawable();
        if (pd != null && pd.getConstantState() != null) {
            dst.setProgressDrawable(pd.getConstantState().newDrawable().mutate());
        }
        Drawable td = src.getThumb();
        if (td != null && td.getConstantState() != null) {
            dst.setThumb(td.getConstantState().newDrawable().mutate());
        } else {
            dst.setThumb(null);
        }
        Drawable bg = src.getBackground();
        if (bg != null && bg.getConstantState() != null) {
            dst.setBackground(bg.getConstantState().newDrawable().mutate());
        } else {
            dst.setBackground(null);
        }

        dst.setThumbOffset(src.getThumbOffset());
        dst.setSplitTrack(src.getSplitTrack());
        dst.setPadding(
                src.getPaddingLeft(), src.getPaddingTop(),
                src.getPaddingRight(), src.getPaddingBottom()
        );

        // Copy Android 9 ProgressBar internal height/width bounds so thick pill drawable isn't squished
        String[] pbFields = new String[] { "mMinHeight", "mMaxHeight", "mMinWidth", "mMaxWidth" };
        for (String field : pbFields) {
            try {
                int val = XposedHelpers.getIntField(src, field);
                XposedHelpers.setIntField(dst, field, val);
            } catch (Throwable ignored) {
            }
        }
    }

    private void applyMediaVolume(AudioManager am, int targetVol) {
        try {
            if (targetVol > 0 && am.isStreamMute(AudioManager.STREAM_MUSIC)) {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0);
            }
            am.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0);
        } catch (Throwable t) {
            logMsg("applyMediaVolume error: " + t);
        }
    }

    private void ensureBottomHeight(ViewGroup qsContainer) {
        if (qsContainer == null || extraHeightPx <= 0 || origBottomHeightPx <= 0) return;
        int qsBottomId = qsContainer.getResources().getIdentifier("qs_bottom", "id", SYSUI_PKG);
        View qsBottom = qsBottomId != 0 ? qsContainer.findViewById(qsBottomId) : null;
        if (qsBottom == null) return;

        ViewGroup.LayoutParams lp = qsBottom.getLayoutParams();
        int targetH = origBottomHeightPx + extraHeightPx;
        if (lp != null && lp.height != targetH) {
            lp.height = targetH;
            qsBottom.setLayoutParams(lp);
        }
    }

    private void ensureContainerMeasuredHeight(ViewGroup qsContainer) {
        if (qsContainer == null || extraHeightPx <= 0) return;
        if (qsContainer.findViewWithTag(VOLUME_ROW_TAG) == null) return;

        Resources res = qsContainer.getResources();
        int footerId = res.getIdentifier("qs_footer", "id", SYSUI_PKG);
        int panelId = res.getIdentifier("quick_settings_panel", "id", SYSUI_PKG);
        int bottomId = res.getIdentifier("qs_bottom", "id", SYSUI_PKG);
        int extraId = res.getIdentifier("extra_container", "id", SYSUI_PKG);

        View footer = footerId != 0 ? qsContainer.findViewById(footerId) : null;
        View panel = panelId != 0 ? qsContainer.findViewById(panelId) : null;
        View bottom = bottomId != 0 ? qsContainer.findViewById(bottomId) : null;
        View extraContainer = extraId != 0 ? qsContainer.findViewById(extraId) : null;

        if (footer == null || panel == null || bottom == null) return;
        int panelH = panel.getMeasuredHeight();
        int footerH = footer.getMeasuredHeight();
        int bottomH = bottom.getMeasuredHeight();
        if (panelH <= 0 || bottomH <= 0) return;

        int neededH = footerH + panelH + bottomH;
        int maxAllowedH = res.getDisplayMetrics().heightPixels - dp(res.getDisplayMetrics().density, 72);
        if (neededH > maxAllowedH) {
            neededH = maxAllowedH;
        }

        if (qsContainer.getMeasuredHeight() < neededH) {
            int w = qsContainer.getMeasuredWidth();
            if (extraContainer != null) {
                extraContainer.measure(
                        View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(neededH, View.MeasureSpec.EXACTLY)
                );
            }
            try {
                XposedHelpers.callMethod(qsContainer, "setMeasuredDimension", w, neededH);
            } catch (Throwable t) {
                logMsg("setMeasuredDimension error: " + t);
            }
        }
    }

    private void updateVisibilitySmooth(ViewGroup qsContainer, float expansion) {
        if (qsContainer == null) return;
        View row = qsContainer.findViewWithTag(VOLUME_ROW_TAG);
        if (row == null) return;

        if (expansion <= 0.25f) {
            if (row.getVisibility() != View.INVISIBLE) {
                row.setVisibility(View.INVISIBLE);
            }
            row.setAlpha(0f);
        } else {
            if (row.getVisibility() != View.VISIBLE) {
                row.setVisibility(View.VISIBLE);
                AudioManager am = (AudioManager) qsContainer.getContext().getSystemService(Context.AUDIO_SERVICE);
                View seek = qsContainer.findViewWithTag(VOLUME_SEEK_TAG);
                View icon = qsContainer.findViewWithTag(VOLUME_ICON_TAG);
                View mute = qsContainer.findViewWithTag(VOLUME_MUTE_TAG);
                if (am != null && seek instanceof SeekBar) {
                    int vol = getEffectiveMediaVolume(am);
                    if (vol > 0) {
                        lastNonZeroVolume = vol;
                    }
                    ((SeekBar) seek).setProgress(vol);
                    updateVolumeVisuals(
                            qsContainer.getContext(),
                            qsContainer.getResources(),
                            (icon instanceof ImageView) ? (ImageView) icon : null,
                            (mute instanceof ImageButton) ? (ImageButton) mute : null,
                            vol
                    );
                }
            }
            float alpha = Math.min(1f, Math.max(0f, (expansion - 0.25f) / 0.55f));
            row.setAlpha(alpha);
        }
    }

    private int getEffectiveMediaVolume(AudioManager am) {
        if (am.isStreamMute(AudioManager.STREAM_MUSIC)) {
            return 0;
        }
        return am.getStreamVolume(AudioManager.STREAM_MUSIC);
    }

    private int resolveAccentColor(Context context) {
        try {
            TypedValue tv = new TypedValue();
            if (context.getTheme().resolveAttribute(android.R.attr.colorAccent, tv, true) && tv.data != 0) {
                return tv.data;
            }
        } catch (Throwable ignored) {
        }
        return Color.parseColor("#10C569"); // ColorOS 6 default green accent
    }

    private void updateVolumeVisuals(Context context, Resources res, ImageView leftIcon, ImageButton muteBtn, int vol) {
        boolean muted = (vol <= 0);
        int iconOnId = res.getIdentifier("ic_volume_media", "drawable", SYSUI_PKG);
        int iconMuteId = res.getIdentifier("ic_volume_media_mute", "drawable", SYSUI_PKG);

        int activeRes = muted
                ? (iconMuteId != 0 ? iconMuteId : android.R.drawable.ic_lock_silent_mode)
                : (iconOnId != 0 ? iconOnId : android.R.drawable.ic_lock_silent_mode_off);

        if (leftIcon != null) {
            leftIcon.setImageResource(activeRes);
            leftIcon.setColorFilter(Color.parseColor("#555555"), PorterDuff.Mode.SRC_IN);
        }

        if (muteBtn != null) {
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            if (muted) {
                circle.setColor(resolveAccentColor(context));
                muteBtn.setBackground(circle);
                muteBtn.setImageResource(iconMuteId != 0 ? iconMuteId : android.R.drawable.ic_lock_silent_mode);
                muteBtn.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN);
            } else {
                circle.setColor(Color.parseColor("#24808080"));
                muteBtn.setBackground(circle);
                muteBtn.setImageResource(iconOnId != 0 ? iconOnId : android.R.drawable.ic_lock_silent_mode_off);
                muteBtn.setColorFilter(Color.parseColor("#555555"), PorterDuff.Mode.SRC_IN);
            }
        }
    }

    private void disallowInterceptUpwards(View v, boolean disallow) {
        ViewGroup parent = (v.getParent() instanceof ViewGroup) ? (ViewGroup) v.getParent() : null;
        int depth = 0;
        while (parent != null && depth < 6) {
            parent.requestDisallowInterceptTouchEvent(disallow);
            parent = (parent.getParent() instanceof ViewGroup) ? (ViewGroup) parent.getParent() : null;
            depth++;
        }
    }

    private int dp(float density, int dpValue) {
        return Math.round(dpValue * density);
    }
}
