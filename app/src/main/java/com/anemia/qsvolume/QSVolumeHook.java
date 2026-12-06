package com.anemia.qsvolume;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.RelativeLayout;
import android.widget.SeekBar;

import java.lang.reflect.Constructor;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

public class QSVolumeHook implements IXposedHookLoadPackage {

    private static final String TAG = "QSVolumeCPH2015: ";
    private static final String SYSUI_PKG = "com.android.systemui";
    private static final String VOLUME_ROW_TAG = "qsvolume_native_row_v3";
    private static final String VOLUME_SEEK_TAG = "qsvolume_native_seek_v3";
    private static final String VOLUME_ICON_TAG = "qsvolume_native_icon_v3";

    private static final String ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION";
    private static final String ACTION_STREAM_MUTE_CHANGED = "android.media.STREAM_MUTE_CHANGED_ACTION";
    private static final String EXTRA_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE";

    private static final String[] BRIGHTNESS_LAYOUT_CANDIDATES = new String[] {
            "quick_settings_brightness_dialog",
            "oppo_qs_brightness",
            "color_qs_brightness",
            "qs_brightness_dialog",
            "qs_brightness_slider",
            "status_bar_qs_brightness"
    };

    private static final String[] ICON_VOL_ON_CANDIDATES = new String[] {
            "ic_volume_media",
            "ic_audio_vol",
            "oppo_ic_volume_media"
    };

    private static final String[] ICON_VOL_MUTE_CANDIDATES = new String[] {
            "ic_volume_media_mute",
            "ic_audio_vol_mute",
            "oppo_ic_volume_media_mute"
    };

    private int origBottomHeightPx = -1;
    private int origBrightnessTopPx = -1;
    private int origBrightnessHeightPx = -1;
    private int extraHeightPx = 0;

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
                    injectNativeVolumeRow((ViewGroup) param.thisObject);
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
            XposedBridge.log(TAG + "Hook init failed: " + t);
        }
    }

    private void injectNativeVolumeRow(final ViewGroup qsContainer) {
        if (qsContainer == null || qsContainer.findViewWithTag(VOLUME_ROW_TAG) != null) {
            return;
        }

        final Context context = qsContainer.getContext();
        final Resources res = context.getResources();
        final float density = res.getDisplayMetrics().density;

        int qsBottomId = res.getIdentifier("qs_bottom", "id", SYSUI_PKG);
        int qsBrightnessId = res.getIdentifier("qs_brightness", "id", SYSUI_PKG);
        int sliderId = res.getIdentifier("slider", "id", SYSUI_PKG);
        int brightnessIconId = res.getIdentifier("brightness_icon", "id", SYSUI_PKG);

        View qsBottomView = qsBottomId != 0 ? qsContainer.findViewById(qsBottomId) : null;
        View qsBrightnessView = qsBrightnessId != 0 ? qsContainer.findViewById(qsBrightnessId) : null;
        if (!(qsBottomView instanceof FrameLayout) || qsBrightnessView == null) {
            XposedBridge.log(TAG + "Missing qs_bottom or qs_brightness");
            return;
        }

        final FrameLayout qsBottom = (FrameLayout) qsBottomView;
        final AudioManager audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audioManager == null) {
            return;
        }

        int defaultBottomH = dp(density, 61);      // 122px
        int defaultBrightTop = dp(density, 21);    // 42px
        int defaultBrightH = dp(density, 40);      // 80px
        int gapPx = dp(density, 6);                // 12px

        ViewGroup.LayoutParams bBottomLp = qsBottom.getLayoutParams();
        if (origBottomHeightPx <= 0) {
            origBottomHeightPx = (bBottomLp != null && bBottomLp.height > 0) ? bBottomLp.height : defaultBottomH;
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

        if (brightLp instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams flp = (FrameLayout.LayoutParams) brightLp;
            flp.gravity = Gravity.TOP;
            flp.topMargin = origBrightnessTopPx;
            flp.height = origBrightnessHeightPx;
            qsBrightnessView.setLayoutParams(flp);
        }

        View origSliderView = sliderId != 0 ? qsBrightnessView.findViewById(sliderId) : null;
        View origIconView = brightnessIconId != 0 ? qsBrightnessView.findViewById(brightnessIconId) : null;
        XposedBridge.log(TAG + "Classes: qsBottom=" + qsBottom.getClass().getName()
                + " qsBright=" + qsBrightnessView.getClass().getName()
                + " origSlider=" + (origSliderView != null ? origSliderView.getClass().getName() : "null"));

        ClonedRow cloned = tryInflateNativeBrightnessLayout(context, res, qsBottom, origIconView);
        if (cloned == null) {
            cloned = buildFallbackMatchingRow(context, density, origSliderView, origIconView);
        }

        final View volumeRow = cloned.root;
        final SeekBar volumeSeekBar = cloned.seekBar;
        final ImageView volumeIcon = cloned.iconView;
        final boolean clonedFromXml = cloned.fromXml;

        volumeRow.setTag(VOLUME_ROW_TAG);
        volumeSeekBar.setTag(VOLUME_SEEK_TAG);
        if (volumeIcon != null) {
            volumeIcon.setTag(VOLUME_ICON_TAG);
        }

        final int maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        final int initVol = getEffectiveMediaVolume(audioManager);

        volumeSeekBar.setMax(maxVol);
        volumeSeekBar.setProgress(initVol);
        volumeSeekBar.setContentDescription("Media volume");
        updateVolumeIcon(context, res, volumeIcon, initVol);

        final boolean[] isUserDragging = new boolean[] { false };
        final int[] lastAppliedVol = new int[] { initVol };

        volumeSeekBar.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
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
                updateVolumeIcon(context, res, volumeIcon, progress);
                if (fromUser && progress != lastAppliedVol[0]) {
                    lastAppliedVol[0] = progress;
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, progress, 0);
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
                int actual = getEffectiveMediaVolume(audioManager);
                lastAppliedVol[0] = actual;
                if (seekBar.getProgress() != actual) {
                    seekBar.setProgress(actual);
                }
                updateVolumeIcon(context, res, volumeIcon, actual);
            }
        });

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
                        mainHandler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (!isUserDragging[0]) {
                                    lastAppliedVol[0] = newVol;
                                    if (volumeSeekBar.getProgress() != newVol) {
                                        volumeSeekBar.setProgress(newVol);
                                    }
                                    updateVolumeIcon(context, res, volumeIcon, newVol);
                                }
                            }
                        });
                    }
                }
            }
        };

        volumeRow.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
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
                        lastAppliedVol[0] = latest;
                        volumeSeekBar.setProgress(latest);
                        updateVolumeIcon(context, res, volumeIcon, latest);
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "registerReceiver error: " + t);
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

        FrameLayout.LayoutParams rowLp;
        if (volumeRow.getLayoutParams() instanceof FrameLayout.LayoutParams) {
            rowLp = (FrameLayout.LayoutParams) volumeRow.getLayoutParams();
            rowLp.width = ViewGroup.LayoutParams.MATCH_PARENT;
            rowLp.height = origBrightnessHeightPx;
        } else {
            rowLp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, origBrightnessHeightPx
            );
        }
        rowLp.gravity = Gravity.TOP;
        rowLp.topMargin = origBrightnessTopPx + origBrightnessHeightPx + gapPx;

        qsBottom.addView(volumeRow, rowLp);
        ensureBottomHeight(qsContainer);

        XposedBridge.log(TAG + "v3 Injected! fromXml=" + clonedFromXml
                + " maxVol=" + maxVol
                + " origBottomH=" + origBottomHeightPx
                + " extraH=" + extraHeightPx);
    }

    private ClonedRow tryInflateNativeBrightnessLayout(
            Context context, Resources res, ViewGroup parent, View origIconView) {
        int sliderId = res.getIdentifier("slider", "id", SYSUI_PKG);
        int iconId = res.getIdentifier("brightness_icon", "id", SYSUI_PKG);
        int autoId = res.getIdentifier("brightness_auto_icon", "id", SYSUI_PKG);
        int sliderContainerId = res.getIdentifier("slider_container", "id", SYSUI_PKG);

        for (String layoutName : BRIGHTNESS_LAYOUT_CANDIDATES) {
            int layoutId = res.getIdentifier(layoutName, "layout", SYSUI_PKG);
            if (layoutId == 0) continue;

            try {
                View inflated = LayoutInflater.from(context).inflate(layoutId, parent, false);
                View slider = sliderId != 0 ? inflated.findViewById(sliderId) : findFirstSeekBar(inflated);
                if (!(slider instanceof SeekBar)) {
                    continue;
                }

                ImageView icon = (iconId != 0 && inflated.findViewById(iconId) instanceof ImageView)
                        ? (ImageView) inflated.findViewById(iconId) : null;
                View autoBtn = autoId != 0 ? inflated.findViewById(autoId) : null;
                View sliderContainer = sliderContainerId != 0 ? inflated.findViewById(sliderContainerId) : null;

                if (autoBtn != null) {
                    autoBtn.setVisibility(View.GONE);
                }
                if (sliderContainer != null && sliderContainer.getLayoutParams() instanceof RelativeLayout.LayoutParams) {
                    RelativeLayout.LayoutParams scLp = (RelativeLayout.LayoutParams) sliderContainer.getLayoutParams();
                    scLp.removeRule(RelativeLayout.START_OF);
                    scLp.removeRule(RelativeLayout.LEFT_OF);
                    scLp.width = ViewGroup.LayoutParams.MATCH_PARENT;
                    scLp.setMarginEnd(0);
                    sliderContainer.setLayoutParams(scLp);
                }

                if (icon != null && origIconView instanceof ImageView) {
                    ColorStateList tint = ((ImageView) origIconView).getImageTintList();
                    if (tint != null) {
                        icon.setImageTintList(tint);
                    }
                }

                clearIdsRecursively(inflated);

                XposedBridge.log(TAG + "Cloned native XML layout: " + layoutName);
                return new ClonedRow(inflated, (SeekBar) slider, icon, true);
            } catch (Throwable t) {
                XposedBridge.log(TAG + "Failed inflating " + layoutName + ": " + t);
            }
        }
        return null;
    }

    private ClonedRow buildFallbackMatchingRow(
            Context context, float density, View origSliderView, View origIconView) {
        int sideMarginPx = dp(density, 17);
        int seekInsetPx = dp(density, 9);
        int iconSizePx = dp(density, 15);
        int iconStartPx = dp(density, 28);

        RelativeLayout row = new RelativeLayout(context);
        row.setPadding(sideMarginPx, 0, sideMarginPx, 0);

        SeekBar seekBar = instantiateMatchingSeekBar(context, origSliderView);
        if (origSliderView instanceof SeekBar) {
            SeekBar bSeek = (SeekBar) origSliderView;
            copyDrawableState(bSeek.getProgressDrawable(), seekBar, true);
            copyDrawableState(bSeek.getThumb(), seekBar, false);
            if (bSeek.getBackground() != null && bSeek.getBackground().getConstantState() != null) {
                seekBar.setBackground(bSeek.getBackground().getConstantState().newDrawable().mutate());
            }
            seekBar.setPadding(
                    bSeek.getPaddingLeft(), bSeek.getPaddingTop(),
                    bSeek.getPaddingRight(), bSeek.getPaddingBottom()
            );
            seekBar.setSplitTrack(bSeek.getSplitTrack());
        }

        RelativeLayout.LayoutParams seekLp = new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        );
        seekLp.setMargins(seekInsetPx, 0, seekInsetPx, 0);
        row.addView(seekBar, seekLp);

        ImageView icon = new ImageView(context);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        icon.setClickable(false);
        icon.setFocusable(false);
        if (origIconView instanceof ImageView) {
            ColorStateList tint = ((ImageView) origIconView).getImageTintList();
            if (tint != null) {
                icon.setImageTintList(tint);
            }
        }
        RelativeLayout.LayoutParams iconLp = new RelativeLayout.LayoutParams(iconSizePx, iconSizePx);
        iconLp.addRule(RelativeLayout.CENTER_VERTICAL);
        iconLp.leftMargin = iconStartPx;
        row.addView(icon, iconLp);

        return new ClonedRow(row, seekBar, icon, false);
    }

    private SeekBar instantiateMatchingSeekBar(Context context, View origSliderView) {
        if (origSliderView instanceof SeekBar) {
            try {
                Constructor<?> ctor = origSliderView.getClass().getConstructor(Context.class);
                Object instance = ctor.newInstance(context);
                if (instance instanceof SeekBar) {
                    return (SeekBar) instance;
                }
            } catch (Throwable ignored) {
            }
        }
        return new SeekBar(context);
    }

    private void copyDrawableState(Drawable src, SeekBar target, boolean isProgress) {
        if (src != null && src.getConstantState() != null) {
            Drawable copy = src.getConstantState().newDrawable().mutate();
            if (isProgress) {
                target.setProgressDrawable(copy);
            } else {
                target.setThumb(copy);
            }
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
                XposedBridge.log(TAG + "setMeasuredDimension error: " + t);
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
                if (am != null && seek instanceof SeekBar) {
                    int vol = getEffectiveMediaVolume(am);
                    ((SeekBar) seek).setProgress(vol);
                    if (icon instanceof ImageView) {
                        updateVolumeIcon(qsContainer.getContext(), qsContainer.getResources(), (ImageView) icon, vol);
                    }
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

    private void updateVolumeIcon(Context context, Resources res, ImageView icon, int vol) {
        if (icon == null) return;
        String[] candidates = (vol <= 0) ? ICON_VOL_MUTE_CANDIDATES : ICON_VOL_ON_CANDIDATES;
        int found = 0;
        for (String name : candidates) {
            int id = res.getIdentifier(name, "drawable", SYSUI_PKG);
            if (id != 0) {
                found = id;
                break;
            }
        }
        if (found != 0) {
            icon.setImageResource(found);
        } else {
            icon.setImageResource(vol <= 0
                    ? android.R.drawable.ic_lock_silent_mode
                    : android.R.drawable.ic_lock_silent_mode_off);
            if (icon.getImageTintList() == null) {
                icon.setColorFilter(Color.parseColor("#666666"));
            }
        }
    }

    private void clearIdsRecursively(View v) {
        v.setId(View.NO_ID);
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                clearIdsRecursively(vg.getChildAt(i));
            }
        }
    }

    private SeekBar findFirstSeekBar(View v) {
        if (v instanceof SeekBar) return (SeekBar) v;
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                SeekBar found = findFirstSeekBar(vg.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private void disallowInterceptUpwards(View v, boolean disallow) {
        ViewGroup parent = (v.getParent() instanceof ViewGroup) ? (ViewGroup) v.getParent() : null;
        int depth = 0;
        while (parent != null && depth < 5) {
            parent.requestDisallowInterceptTouchEvent(disallow);
            parent = (parent.getParent() instanceof ViewGroup) ? (ViewGroup) parent.getParent() : null;
            depth++;
        }
    }

    private int dp(float density, int dpValue) {
        return Math.round(dpValue * density);
    }

    private static final class ClonedRow {
        final View root;
        final SeekBar seekBar;
        final ImageView iconView;
        final boolean fromXml;

        ClonedRow(View root, SeekBar seekBar, ImageView iconView, boolean fromXml) {
            this.root = root;
            this.seekBar = seekBar;
            this.iconView = iconView;
            this.fromXml = fromXml;
        }
    }
}
