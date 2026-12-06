package com.anemia.qsvolume;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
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
    private static final String VOLUME_ROW_TAG = "qsvolume_media_row";
    private static final String VOLUME_SEEK_TAG = "qsvolume_media_seekbar";
    private static final String VOLUME_ICON_TAG = "qsvolume_media_icon";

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

            XposedBridge.hookAllMethods(qsContainerClass, "setExpansion", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.args.length > 0 && param.args[0] instanceof Float) {
                        updateVisibilityForExpansion((ViewGroup) param.thisObject, (Float) param.args[0]);
                    }
                }
            });

            XposedBridge.hookAllMethods(qsContainerClass, "updateExpansion", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        float exp = XposedHelpers.getFloatField(param.thisObject, "mQsExpansion");
                        updateVisibilityForExpansion((ViewGroup) param.thisObject, exp);
                    } catch (Throwable ignored) {
                    }
                }
            });

            XposedBridge.hookAllMethods(qsContainerClass, "calculateContainerHeight", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    ViewGroup container = (ViewGroup) param.thisObject;
                    View row = container.findViewWithTag(VOLUME_ROW_TAG);
                    if (row != null && row.getVisibility() == View.VISIBLE && param.getResult() instanceof Integer) {
                        int baseHeight = (Integer) param.getResult();
                        int extra = getRowTotalHeight(row);
                        int qsBottomId = container.getResources().getIdentifier("qs_bottom", "id", "com.android.systemui");
                        View qsBottom = qsBottomId != 0 ? container.findViewById(qsBottomId) : null;
                        if (qsBottom != null && qsBottom.getBottom() > baseHeight) {
                            param.setResult(baseHeight + extra);
                        }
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

        int qsBrightnessId = context.getResources().getIdentifier("qs_brightness", "id", "com.android.systemui");
        int brightnessSliderId = context.getResources().getIdentifier("brightness_slider", "id", "com.android.systemui");
        int sliderId = context.getResources().getIdentifier("slider", "id", "com.android.systemui");
        int qsBottomId = context.getResources().getIdentifier("qs_bottom", "id", "com.android.systemui");

        View brightnessContainerView = qsBrightnessId != 0 ? qsContainer.findViewById(qsBrightnessId) : null;
        if (!(brightnessContainerView instanceof LinearLayout)) {
            XposedBridge.log(TAG + "qs_brightness not found or not LinearLayout");
            return;
        }

        final LinearLayout qsBrightness = (LinearLayout) brightnessContainerView;
        final View brightnessRow = brightnessSliderId != 0 ? qsBrightness.findViewById(brightnessSliderId) : null;
        final View qsBottom = qsBottomId != 0 ? qsContainer.findViewById(qsBottomId) : null;

        final AudioManager audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audioManager == null) {
            return;
        }

        final int rowHeightPx = dp(density, 40);
        final int topGapPx = dp(density, 8);
        final int sideMarginPx = dp(density, 17);
        final int seekInsetPx = dp(density, 9);
        final int iconSizePx = dp(density, 15);
        final int iconMarginStartPx = dp(density, 28);

        qsBrightness.setOrientation(LinearLayout.VERTICAL);
        qsBrightness.setClipChildren(false);
        qsBrightness.setClipToPadding(false);

        if (brightnessRow != null) {
            ViewGroup.LayoutParams bLp = brightnessRow.getLayoutParams();
            if (bLp != null && bLp.height <= 0) {
                bLp.height = rowHeightPx;
                brightnessRow.setLayoutParams(bLp);
            }
        }

        ViewGroup.LayoutParams qsBrightLp = qsBrightness.getLayoutParams();
        if (qsBrightLp != null) {
            qsBrightLp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
            if (qsBrightLp instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams flp = (FrameLayout.LayoutParams) qsBrightLp;
                int minTop = dp(density, 21);
                if (flp.topMargin < minTop) {
                    flp.topMargin = minTop;
                }
            }
            qsBrightness.setLayoutParams(qsBrightLp);
        }

        if (qsBottom instanceof ViewGroup) {
            ViewGroup bottomGroup = (ViewGroup) qsBottom;
            bottomGroup.setClipChildren(false);
            bottomGroup.setClipToPadding(false);
            ViewGroup.LayoutParams bottomLp = bottomGroup.getLayoutParams();
            if (bottomLp != null) {
                if (bottomLp.height > 0) {
                    bottomLp.height += (rowHeightPx + topGapPx);
                } else {
                    bottomLp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                }
                bottomGroup.setLayoutParams(bottomLp);
            }
        }

        final RelativeLayout volumeRow = new RelativeLayout(context);
        volumeRow.setTag(VOLUME_ROW_TAG);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, rowHeightPx
        );
        rowLp.setMargins(sideMarginPx, topGapPx, sideMarginPx, 0);

        final int maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
        final int curVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);

        final SeekBar volumeSeekBar = new SeekBar(context);
        volumeSeekBar.setTag(VOLUME_SEEK_TAG);
        volumeSeekBar.setMax(maxVol);
        volumeSeekBar.setProgress(curVol);
        volumeSeekBar.setContentDescription("Media volume");

        View origSlider = sliderId != 0 ? qsBrightness.findViewById(sliderId) : null;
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
            volumeSeekBar.setPadding(
                    bSeek.getPaddingLeft(), bSeek.getPaddingTop(),
                    bSeek.getPaddingRight(), bSeek.getPaddingBottom()
            );
        }

        RelativeLayout.LayoutParams seekLp = new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        );
        seekLp.setMargins(seekInsetPx, 0, seekInsetPx, 0);
        volumeRow.addView(volumeSeekBar, seekLp);

        final ImageView volIcon = new ImageView(context);
        volIcon.setTag(VOLUME_ICON_TAG);
        volIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        volIcon.setClickable(false);
        volIcon.setFocusable(false);
        updateIcon(volIcon, curVol);

        RelativeLayout.LayoutParams iconLp = new RelativeLayout.LayoutParams(iconSizePx, iconSizePx);
        iconLp.addRule(RelativeLayout.CENTER_VERTICAL);
        iconLp.leftMargin = iconMarginStartPx;
        volumeRow.addView(volIcon, iconLp);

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

        volumeRow.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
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

        qsBrightness.addView(volumeRow, rowLp);

        qsContainer.post(new Runnable() {
            @Override
            public void run() {
                XposedBridge.log(TAG + "Injected! maxVol=" + maxVol
                        + " containerH=" + qsContainer.getHeight()
                        + " qsBrightH=" + qsBrightness.getHeight()
                        + " qsBottomH=" + (qsBottom != null ? qsBottom.getHeight() : -1));
            }
        });
    }

    private void updateVisibilityForExpansion(ViewGroup container, float expansion) {
        if (container == null) return;
        View row = container.findViewWithTag(VOLUME_ROW_TAG);
        if (row == null) return;

        if (expansion <= 0.25f) {
            if (row.getVisibility() != View.GONE) {
                row.setVisibility(View.GONE);
            }
        } else {
            if (row.getVisibility() != View.VISIBLE) {
                row.setVisibility(View.VISIBLE);
                syncCurrentVolume(container);
            }
            float alpha = Math.min(1f, Math.max(0f, (expansion - 0.25f) / 0.55f));
            row.setAlpha(alpha);
        }
    }

    private void syncCurrentVolume(ViewGroup container) {
        AudioManager am = (AudioManager) container.getContext().getSystemService(Context.AUDIO_SERVICE);
        View seek = container.findViewWithTag(VOLUME_SEEK_TAG);
        View icon = container.findViewWithTag(VOLUME_ICON_TAG);
        if (am != null && seek instanceof SeekBar) {
            int vol = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            ((SeekBar) seek).setProgress(vol);
            if (icon instanceof ImageView) {
                updateIcon((ImageView) icon, vol);
            }
        }
    }

    private void updateIcon(ImageView icon, int vol) {
        icon.setImageResource(vol <= 0
                ? android.R.drawable.ic_lock_silent_mode
                : android.R.drawable.ic_lock_silent_mode_off);
        icon.setColorFilter(Color.parseColor("#666666"));
    }

    private int getRowTotalHeight(View row) {
        int h = row.getHeight() > 0 ? row.getHeight() : row.getMeasuredHeight();
        int topMargin = 0;
        if (row.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            topMargin = ((ViewGroup.MarginLayoutParams) row.getLayoutParams()).topMargin;
        }
        return h + topMargin;
    }

    private int dp(float density, int dpValue) {
        return Math.round(dpValue * density);
    }
}
