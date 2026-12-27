package com.rudra.retro;

import android.app.AlertDialog;
import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.Window;
import android.view.WindowManager;

/** Shared glass surface for standard Detox dialogs across Home and Gaming. */
public final class DetoxDialogStyle {
    private static final int MATRIX_BACKDROP_TAG = 0x444D5458;
    private static final int SKIP_MATRIX_RAIN_TAG = 0x444D534B;
    private static final int BORDER_CLEANUP_TAG = 0x4442434C;
    private DetoxDialogStyle() {}

    static final int BUTTON_SECONDARY = 0;
    static final int BUTTON_PRIMARY = 1;
    static final int BUTTON_DANGER = 2;

    static void stopAnimatedBackground(Dialog dialog) {
        if (dialog == null || dialog.getWindow() == null) return;
        stopAnimatedBackground(dialog.getWindow().getDecorView());
    }

    static void stopAnimatedBackground(android.view.View view) {
        if (view == null) return;
        if (view.getBackground() instanceof GlowingBlobBorderDrawable) {
            ((GlowingBlobBorderDrawable) view.getBackground()).stop();
        } else if (view.getBackground() instanceof DetoxMatrixRainDrawable) {
            ((DetoxMatrixRainDrawable) view.getBackground()).stop();
        }
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                stopAnimatedBackground(group.getChildAt(i));
            }
        }
    }

    static void enableMatrixBackdrop(android.view.View view) {
        if (view != null) view.setTag(MATRIX_BACKDROP_TAG, Boolean.TRUE);
    }

    /** Opts a complex dialog out of the 30fps matrix glyph backdrop while preserving the glowing border. */
    static void disableMatrixBackdrop(android.view.View view) {
        if (view != null) view.setTag(SKIP_MATRIX_RAIN_TAG, Boolean.TRUE);
    }

    private static boolean hasTagInTree(android.view.View view, int key) {
        if (view == null) return false;
        if (Boolean.TRUE.equals(view.getTag(key))) return true;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                if (hasTagInTree(group.getChildAt(i), key)) return true;
            }
        }
        return false;
    }

    /** Standard auxiliary dialog builder; never replaces a caller's custom on-show listener. */
    public static AlertDialog.Builder builder(Activity host) {
        return new AlertDialog.Builder(host, android.R.style.Theme_Material_Dialog_Alert) {
            @Override public AlertDialog create() {
                AlertDialog dialog = super.create();
                prepareEntrance(dialog);
                dialog.setOnShowListener(ignored -> {
                    apply(dialog,
                            host.getSharedPreferences("config", 0).getBoolean("menuBlur", false),
                            Math.max(1, Math.round(host.getResources().getDisplayMetrics().density)));
                    animateEntrance(dialog);
                });
                return dialog;
            }
        };
    }

    /** Optional immediate-parent route for Settings-owned standard dialogs. */
    static AlertDialog.Builder builder(Activity host, Runnable parent) {
        return new AlertDialog.Builder(host, android.R.style.Theme_Material_Dialog_Alert) {
            @Override public AlertDialog create() {
                AlertDialog dialog=super.create();
                prepareEntrance(dialog);
                dialog.setOnShowListener(ignored->{
                    apply(dialog,host.getSharedPreferences("config",0).getBoolean("menuBlur",false),Math.max(1,Math.round(host.getResources().getDisplayMetrics().density)));
                    animateEntrance(dialog);
                });
                parentOnBack(dialog,host,parent);
                return dialog;
            }
        };
    }

    private static boolean motionEnabled(android.content.Context ctx) {
        android.content.SharedPreferences cfg = ctx.getSharedPreferences("config", 0);
        return TvMotionPolicy.motionAllowed(
                cfg.getBoolean("gamingMotion", true),
                cfg.contains("launcherMotionPreset"),
                cfg.getInt("launcherMotionPreset", 0),
                cfg.getInt("launcherAnimationMode", 0),
                Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled());
    }

    static void prepareEntrance(Dialog dialog) {
        if (dialog == null) return;
        Window window = dialog.getWindow();
        if (window == null) return;
        window.setWindowAnimations(0);
        android.view.View decor = window.getDecorView();
        if (decor == null) return;
        if (motionEnabled(dialog.getContext())) {
            decor.setAlpha(0f);
            decor.setScaleX(0.982f);
            decor.setScaleY(0.982f);
            decor.setTranslationY(6f * dialog.getContext().getResources().getDisplayMetrics().density);
        }
    }

    static void animateEntrance(Dialog dialog) {
        if (dialog == null) return;
        Window window = dialog.getWindow();
        if (window == null) return;
        android.view.View decor = window.getDecorView();
        if (decor == null) return;
        decor.animate().cancel();
        if (!motionEnabled(dialog.getContext())) {
            decor.setAlpha(1f);
            decor.setScaleX(1f);
            decor.setScaleY(1f);
            decor.setTranslationY(0f);
            return;
        }
        decor.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(155L)
                .setInterpolator(new android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f))
                .withLayer()
                .withEndAction(() -> {
                    decor.setAlpha(1f);
                    decor.setScaleX(1f);
                    decor.setScaleY(1f);
                    decor.setTranslationY(0f);
                })
                .start();
    }

    static void parentOnBack(Dialog dialog,Activity host,Runnable parent) {
        final SettingsNavigationPolicy.BackGate gate=new SettingsNavigationPolicy.BackGate();
        dialog.setOnKeyListener((d,key,event)->{
            if(parent==null||key!=android.view.KeyEvent.KEYCODE_BACK)return false;
            if(gate.accept(key,event.getAction(),event.getRepeatCount())){
                // Run the caller's cancel restoration before opening its parent.
                dialog.cancel();
                if(!host.isFinishing()&&!host.isDestroyed())parent.run();
            }
            return true;
        });
    }

    static void apply(AlertDialog dialog, boolean blurEnabled, int borderPx) {
        if (dialog == null) return;
        CompanionInput.dialog(dialog);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setWindowAnimations(0);
            MenuTypography.tree(window.getDecorView());
            float density = dialog.getContext().getResources().getDisplayMetrics().density;
            float radius = Math.max(1, borderPx) * 28f;
            boolean animated = motionEnabled(dialog.getContext());
            boolean rainAnimated = animated && !DetoxSmartEngine.isLowRamDevice(dialog.getContext());
            boolean matrixBackdrop = hasTagInTree(window.getDecorView(), MATRIX_BACKDROP_TAG);
            boolean skipMatrixBackdrop = !matrixBackdrop && hasTagInTree(window.getDecorView(), SKIP_MATRIX_RAIN_TAG);
            android.graphics.drawable.Drawable innerBackdrop = !skipMatrixBackdrop
                    ? new DetoxMatrixRainDrawable(radius, density, false, rainAnimated)
                    : menuSurface(radius, borderPx);
            int borderAccent = DetoxThemeEngine.accent(dialog.getContext());
            GlowingBlobBorderDrawable borderDrawable = new GlowingBlobBorderDrawable(
                    innerBackdrop, radius, borderPx, animated, borderAccent);
            window.setBackgroundDrawable(borderDrawable);
            android.view.View decor = window.getDecorView();
            if (decor != null && !Boolean.TRUE.equals(decor.getTag(BORDER_CLEANUP_TAG))) {
                decor.setTag(BORDER_CLEANUP_TAG, Boolean.TRUE);
                decor.addOnAttachStateChangeListener(new android.view.View.OnAttachStateChangeListener() {
                    @Override public void onViewAttachedToWindow(android.view.View v) { }
                    @Override public void onViewDetachedFromWindow(android.view.View v) {
                        if (v.getBackground() instanceof GlowingBlobBorderDrawable) {
                            ((GlowingBlobBorderDrawable) v.getBackground()).stop();
                        }
                    }
                });
            }
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams attributes = window.getAttributes();
            attributes.dimAmount = 0.68f;
            window.setAttributes(attributes);
            int screenWidth = dialog.getContext().getResources().getDisplayMetrics().widthPixels;
            if (attributes.width <= 0) {
                window.setLayout(Math.min(Math.round(560 * density), screenWidth - Math.round(48 * density)),
                        WindowManager.LayoutParams.WRAP_CONTENT);
            }
            // Native TV themes paint opaque blue panels above the window background.
            // Clear only framework panel containers, leaving custom content surfaces intact.
            for (String name : new String[]{"parentPanel", "topPanel", "contentPanel", "buttonPanel",
                    "customPanel", "title_template", "scrollView"}) {
                android.view.View panel = frameworkView(dialog, name);
                if (panel != null) panel.setBackgroundColor(android.graphics.Color.TRANSPARENT);
            }
            android.view.View buttonPanel = frameworkView(dialog, "buttonPanel");
            if (buttonPanel != null) {
                buttonPanel.setPadding(Math.round(20 * density), Math.round(6 * density),
                        Math.round(20 * density), Math.round(16 * density));
                if (buttonPanel instanceof android.widget.LinearLayout) {
                    android.widget.LinearLayout bp = (android.widget.LinearLayout) buttonPanel;
                    bp.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                }
            }
            android.view.View topPanel = frameworkView(dialog, "topPanel");
            android.view.View title = frameworkView(dialog, "alertTitle");
            if (title instanceof android.widget.TextView) {
                android.widget.TextView text = (android.widget.TextView) title;
                boolean emptyTitle = text.getText() == null || text.getText().toString().trim().isEmpty();
                if (emptyTitle && topPanel != null) {
                    topPanel.setVisibility(android.view.View.GONE);
                } else {
                    MenuTypography.set(text,true,MenuTextPolicy.headingSize(18)*density);
                    text.setSingleLine(false);text.setMaxLines(2);text.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    text.setPadding(text.getPaddingLeft(),text.getPaddingTop(),text.getPaddingRight(),Math.round(10*density));
                    text.setBackgroundColor(android.graphics.Color.TRANSPARENT);
                }
            }
            android.widget.TextView message = dialog.findViewById(android.R.id.message);
            if (message != null) styleText(message, 16, density);
            styleInputs(frameworkView(dialog, "customPanel"), density);
            android.widget.ListView list = dialog.getListView();
            if (list != null) {
                list.setBackgroundColor(android.graphics.Color.TRANSPARENT);
                list.setCacheColorHint(android.graphics.Color.TRANSPARENT);
                list.setDivider(null);
                list.setVerticalScrollBarEnabled(false);
                list.setSelector(rowSurface(true, density));
                android.widget.ListAdapter currentAdapter = list.getAdapter();
                if (currentAdapter != null && !(currentAdapter instanceof StyledListAdapter)) {
                    list.setAdapter(new StyledListAdapter(currentAdapter, density));
                } else {
                    list.setOnHierarchyChangeListener(new android.view.ViewGroup.OnHierarchyChangeListener() {
                        @Override public void onChildViewAdded(android.view.View parent, android.view.View child) { styleRow(child, density, parent); }
                        @Override public void onChildViewRemoved(android.view.View parent, android.view.View child) { }
                    });
                    for (int i=0;i<list.getChildCount();i++) styleRow(list.getChildAt(i), density, list);
                }
                MenuNavigationPolicy pace = new MenuNavigationPolicy();
                list.setOnKeyListener((view,key,event)->{
                    if(key!=android.view.KeyEvent.KEYCODE_DPAD_UP && key!=android.view.KeyEvent.KEYCODE_DPAD_DOWN)return false;
                    if(event.getAction()==android.view.KeyEvent.ACTION_UP){pace.release();return true;}
                    if(event.getAction()!=android.view.KeyEvent.ACTION_DOWN || !list.isEnabled())return true;
                    if(!pace.move(key,event.getRepeatCount()==0,android.os.SystemClock.uptimeMillis(),event.getDownTime()))return true;
                    int current=list.getSelectedItemPosition();
                    if(key==android.view.KeyEvent.KEYCODE_DPAD_DOWN&&list.getCount()>0&&current>=list.getCount()-1){
                        android.widget.Button primaryButton=null;
                        for(int id:new int[]{AlertDialog.BUTTON_POSITIVE,AlertDialog.BUTTON_NEUTRAL,AlertDialog.BUTTON_NEGATIVE}){
                            android.widget.Button candidate=dialog.getButton(id);
                            if(candidate!=null&&candidate.isEnabled()&&candidate.getVisibility()==android.view.View.VISIBLE){primaryButton=candidate;break;}
                        }
                        if(primaryButton!=null){
                            pace.release();
                            boolean focused=primaryButton.requestFocus();
                            if(!focused)focused=primaryButton.requestFocusFromTouch();
                            if(focused)return true;
                        }
                        pace.release();return false;
                    }
                    int next=current<0?0:Math.max(0,Math.min(list.getCount()-1,current+(key==android.view.KeyEvent.KEYCODE_DPAD_DOWN?1:-1)));
                    if(list.getCount()>0)list.setSelection(next);
                    return true;
                });
            }
            if (Build.VERSION.SDK_INT >= 31) {
                window.setBackgroundBlurRadius(blurEnabled && !matrixBackdrop ? Math.max(1, borderPx) * 28 : 0);
            }
            if (!matrixBackdrop) attachTerrainBackdrop(window.getDecorView(), Math.max(1, borderPx) * 28f);
        }
        float btnDensity = dialog.getContext().getResources().getDisplayMetrics().density;
        int accent = DetoxThemeEngine.accent(dialog.getContext());
        boolean motionOk = motionEnabled(dialog.getContext());
        for (int id : new int[]{AlertDialog.BUTTON_POSITIVE,
                AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL}) {
            android.widget.Button button = dialog.getButton(id);
            if (button != null) {
                int kind = (id == AlertDialog.BUTTON_POSITIVE) ? BUTTON_PRIMARY : BUTTON_SECONDARY;
                button.setSingleLine(true);
                button.setEllipsize(android.text.TextUtils.TruncateAt.END);
                android.view.ViewGroup.LayoutParams rawLp = button.getLayoutParams();
                if (rawLp instanceof android.view.ViewGroup.MarginLayoutParams) {
                    android.view.ViewGroup.MarginLayoutParams mlp = (android.view.ViewGroup.MarginLayoutParams) rawLp;
                    int gap = Math.round(5 * btnDensity);
                    mlp.leftMargin = gap;
                    mlp.rightMargin = gap;
                    button.setLayoutParams(mlp);
                }
                styleGlassButton(button, kind, btnDensity, accent, motionOk);
                if (dialog.getListView() != null) button.setNextFocusUpId(dialog.getListView().getId());
            }
        }
        android.widget.Button save=dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        android.widget.Button cancel=dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
        android.widget.Button neutral=dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        android.widget.Button downTarget=save!=null&&save.isEnabled()?save:neutral;
        if(downTarget==null||!downTarget.isEnabled())downTarget=cancel;
        if(dialog.getListView()!=null&&downTarget!=null&&downTarget.isEnabled())
            dialog.getListView().setNextFocusDownId(downTarget.getId());
        java.util.List<android.widget.Button> visibleButtons=new java.util.ArrayList<>();
        for(android.widget.Button candidate:new android.widget.Button[]{neutral,cancel,save}){
            if(candidate!=null&&candidate.getVisibility()==android.view.View.VISIBLE)visibleButtons.add(candidate);
        }
        for(int i=0;i<visibleButtons.size();i++){
            android.widget.Button btn=visibleButtons.get(i);
            if(i>0)btn.setNextFocusLeftId(visibleButtons.get(i-1).getId());
            if(i+1<visibleButtons.size())btn.setNextFocusRightId(visibleButtons.get(i+1).getId());
        }
    }

    static void attachTerrainBackdrop(android.view.View decor, final float radiusPx) {
        if (!(decor instanceof android.widget.FrameLayout)) return;
        android.widget.FrameLayout root = (android.widget.FrameLayout) decor;
        RetroStationTerrainView existing = findTerrainView(root);
        if (existing != null) {
            existing.setCornerRadius(radiusPx);
            return;
        }
        android.content.Context ctx = root.getContext();
        android.content.SharedPreferences retroPrefs = ctx.getSharedPreferences("detox_retro", 0);
        if (!retroPrefs.getBoolean("terrainBackdropEnabled", true)) return;
        // Static glass diagonal sheen only (never run a competing 30fps loop behind dialogs).
        RetroStationTerrainView sheen = RetroStationTerrainView.glassSheen(ctx, false, radiusPx);
        sheen.setBackgroundColor(android.graphics.Color.TRANSPARENT);
        sheen.setFocusable(false);
        sheen.setClickable(false);
        sheen.setImportantForAccessibility(android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(sheen, 0, new android.widget.FrameLayout.LayoutParams(-1, -1));
    }

    private static RetroStationTerrainView findTerrainView(android.view.View view) {
        if (view instanceof RetroStationTerrainView) return (RetroStationTerrainView) view;
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                RetroStationTerrainView found = findTerrainView(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static android.view.View frameworkView(AlertDialog dialog,String name) {
        int id=dialog.getContext().getResources().getIdentifier(name,"id","android");
        return id==0?null:dialog.findViewById(id);
    }
    private static void styleText(android.widget.TextView text,int size,float density) {
        MenuTypography.set(text,false,size*density);
    }
    private static void styleRow(android.view.View view, float density, android.view.View parent) {
        if(!(view instanceof android.widget.TextView))return;
        android.widget.TextView row=(android.widget.TextView)view;styleText(row,15,density);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setMinHeight(Math.round(44*density));
        row.setPadding(Math.round(20*density),Math.round(4*density),Math.round(20*density),Math.round(4*density));
        row.setSingleLine(true);row.setEllipsize(android.text.TextUtils.TruncateAt.END);
        CharSequence rawText = row.getText();
        String trimmed = rawText == null ? "" : rawText.toString().trim();
        String lower = trimmed.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(" · on") || lower.endsWith(" · off") || lower.endsWith(": on") || lower.endsWith(": off") || lower.endsWith("(on)") || lower.endsWith("(off)")) {
            boolean isOn = lower.endsWith(" · on") || lower.endsWith(": on") || lower.endsWith("(on)");
            row.setContentDescription(trimmed);
            String stripped = trimmed;
            if (lower.endsWith(" · on") || lower.endsWith(" · off")) {
                int cut = trimmed.lastIndexOf(" · ");
                if (cut > 0) stripped = trimmed.substring(0, cut).trim();
            } else if (lower.endsWith(": on") || lower.endsWith(": off")) {
                int cut = trimmed.lastIndexOf(':');
                if (cut > 0) stripped = trimmed.substring(0, cut).trim();
            } else if (lower.endsWith("(on)") || lower.endsWith("(off)")) {
                int cut = trimmed.lastIndexOf('(');
                if (cut > 0) stripped = trimmed.substring(0, cut).trim();
            }
            row.setText(stripped);
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, new DetoxToggleSwitchDrawable(density, isOn), null);
            row.setCompoundDrawablePadding(Math.round(12 * density));
        } else if (row instanceof android.widget.CheckedTextView) {
            android.widget.CheckedTextView checked = (android.widget.CheckedTextView) row;
            boolean multi = parent instanceof android.widget.ListView
                    && ((android.widget.ListView) parent).getChoiceMode() == android.widget.ListView.CHOICE_MODE_MULTIPLE;
            if (multi) {
                DetoxCheckboxDrawable cb = new DetoxCheckboxDrawable(DetoxThemeEngine.accent(row.getContext()), density);
                cb.setMotionAllowed(false);
                cb.setChecked(checked.isChecked(), false);
                checked.setCheckMarkDrawable(cb);
            } else {
                checked.setCheckMarkDrawable(new DetoxRadioDrawable(density, checked.isChecked()));
            }
        } else if (rawText != null && rawText.toString().startsWith("✓ ")) {
            row.setText(rawText.toString().substring(2).trim());
            row.setContentDescription(trimmed);
            DetoxCheckboxDrawable cb = new DetoxCheckboxDrawable(DetoxThemeEngine.accent(row.getContext()), density);
            cb.setMotionAllowed(false);
            cb.setChecked(true, false);
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, cb, null);
            row.setCompoundDrawablePadding(Math.round(12 * density));
        } else if (rawText != null && rawText.toString().startsWith("● ")) {
            row.setText(rawText.toString().substring(2).trim());
            row.setContentDescription(trimmed);
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, new DetoxRadioDrawable(density, true), null);
            row.setCompoundDrawablePadding(Math.round(12 * density));
        } else {
            row.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, null, null);
        }
    }

    private static void styleInputs(android.view.View view, float density) {
        if (view instanceof android.widget.EditText) {
            android.widget.EditText input = (android.widget.EditText) view;
            input.setTextColor(android.graphics.Color.WHITE);
            input.setHintTextColor(0x88CFE2F2);
            input.setPadding(Math.round(14 * density), Math.round(10 * density), Math.round(14 * density), Math.round(10 * density));
            MenuTypography.set(input, false, 15 * density);
            android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
            states.addState(new int[]{android.R.attr.state_focused}, new LatticeInputDrawable(true, density));
            states.addState(new int[]{}, new LatticeInputDrawable(false, density));
            input.setBackground(states);
            return;
        }
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) styleInputs(group.getChildAt(i), density);
        }
    }

    /**
     * Lattice-style obsidian input well (#070B12): subtle dark hairline at rest, crisp
     * #48F0C8 -> #00B7FF gradient rim + single translucent outer halo stroke on focus.
     * Zero blur, zero clipPath, zero allocations in draw().
     */
    private static final class LatticeInputDrawable extends android.graphics.drawable.Drawable {
        private static final int FOCUS_MINT = 0xFF48F0C8;
        private static final int FOCUS_SKY = 0xFF00B7FF;
        private static final int UNFOCUSED_WELL = 0xCC070B12;
        private static final int FOCUSED_WELL = 0xEB070B12;
        private static final int UNFOCUSED_RIM = 0x4D64748B;
        private static final int FOCUS_HALO_STROKE = 0x3D48F0C8;

        private final boolean focused;
        private final float density;
        private final android.graphics.Paint fillPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint rimPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint haloPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint catchPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF rect = new android.graphics.RectF();
        private final android.graphics.RectF haloRect = new android.graphics.RectF();
        private int cachedL = Integer.MIN_VALUE, cachedT = Integer.MIN_VALUE, cachedW = -1, cachedH = -1;
        private int alpha = 255;

        LatticeInputDrawable(boolean focused, float density) {
            this.focused = focused;
            this.density = Math.max(0.5f, density);
            fillPaint.setStyle(android.graphics.Paint.Style.FILL);
            fillPaint.setColor(focused ? FOCUSED_WELL : UNFOCUSED_WELL);
            rimPaint.setStyle(android.graphics.Paint.Style.STROKE);
            rimPaint.setStrokeWidth((focused ? 1.65f : 1.0f) * this.density);
            haloPaint.setStyle(android.graphics.Paint.Style.STROKE);
            haloPaint.setStrokeWidth(Math.max(2f, 2.6f * this.density));
            haloPaint.setColor(FOCUS_HALO_STROKE);
            catchPaint.setStyle(android.graphics.Paint.Style.STROKE);
            catchPaint.setStrokeWidth(Math.max(0.8f, 0.9f * this.density));
            catchPaint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
        }

        @Override public void draw(android.graphics.Canvas canvas) {
            android.graphics.Rect b = getBounds();
            if (b.isEmpty()) return;
            float haloInset = focused ? Math.max(1.5f, 2.0f * density) : 0f;
            float halfStroke = rimPaint.getStrokeWidth() * 0.5f;
            float inset = haloInset + halfStroke;
            rect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset);
            if (rect.width() <= 4f || rect.height() <= 4f) return;
            float r = Math.min(12f * density, rect.height() * 0.4f);

            if (cachedW != b.width() || cachedH != b.height() || cachedL != b.left || cachedT != b.top) {
                cachedW = b.width();
                cachedH = b.height();
                cachedL = b.left;
                cachedT = b.top;
                if (focused) {
                    rimPaint.setShader(new android.graphics.LinearGradient(
                            rect.left, rect.top, rect.right, rect.bottom,
                            new int[]{FOCUS_MINT, FOCUS_SKY},
                            null, android.graphics.Shader.TileMode.CLAMP));
                } else {
                    rimPaint.setShader(null);
                    rimPaint.setColor(UNFOCUSED_RIM);
                }
                catchPaint.setShader(new android.graphics.LinearGradient(
                        rect.left, rect.top, rect.right, rect.top,
                        new int[]{0x00FFFFFF, focused ? 0x52FFFFFF : 0x26FFFFFF, 0x00FFFFFF},
                        new float[]{0f, 0.5f, 1f}, android.graphics.Shader.TileMode.CLAMP));
            }

            if (focused) {
                haloRect.set(rect.left - haloInset * 0.65f, rect.top - haloInset * 0.65f,
                        rect.right + haloInset * 0.65f, rect.bottom + haloInset * 0.65f);
                haloPaint.setAlpha((int) (((FOCUS_HALO_STROKE >>> 24) & 255) * (alpha / 255f)));
                canvas.drawRoundRect(haloRect, r + haloInset * 0.65f, r + haloInset * 0.65f, haloPaint);
            }

            int baseFillAlpha = ((focused ? FOCUSED_WELL : UNFOCUSED_WELL) >>> 24) & 255;
            fillPaint.setAlpha((int) (baseFillAlpha * (alpha / 255f)));
            canvas.drawRoundRect(rect, r, r, fillPaint);

            float catchInset = Math.min(rect.width() * 0.16f, r * 0.9f);
            if (rect.width() > catchInset * 2f + 6f) {
                float catchY = rect.top + Math.max(1f, 1.15f * density);
                catchPaint.setAlpha(alpha);
                canvas.drawLine(rect.left + catchInset, catchY, rect.right - catchInset, catchY, catchPaint);
            }

            if (!focused) {
                rimPaint.setAlpha((int) (((UNFOCUSED_RIM >>> 24) & 255) * (alpha / 255f)));
            } else {
                rimPaint.setAlpha(alpha);
            }
            canvas.drawRoundRect(rect, r, r, rimPaint);
        }

        @Override public void setAlpha(int value) {
            int next = Math.max(0, Math.min(255, value));
            if (alpha == next) return;
            alpha = next;
            invalidateSelf();
        }

        @Override public void setColorFilter(android.graphics.ColorFilter cf) {
            fillPaint.setColorFilter(cf);
            rimPaint.setColorFilter(cf);
            haloPaint.setColorFilter(cf);
            catchPaint.setColorFilter(cf);
            invalidateSelf();
        }

        @Override @SuppressWarnings("deprecation") public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }
    static GradientDrawable menuSurface(float radius,int borderPx) {
        return menuSurface(radius,borderPx,false);
    }
    static GradientDrawable menuSurface(float radius,int borderPx,boolean frosted) {
        GradientDrawable surface=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                frosted ? new int[]{0xF0182436,0xF2121B2B,0xF50E1522,0xF2090E17}
                        : new int[]{0xEA141E2D,0xEE0E1623,0xF20B111C,0xEE080C14});
        surface.setCornerRadius(radius);
        surface.setStroke(Math.max(1,borderPx),frosted ? 0xA8FFFFFF : 0x7AFFFFFF);
        surface.setDither(true);
        return surface;
    }

    static android.graphics.drawable.Drawable glowingMenuSurface(
            android.content.Context context, float radius, int borderPx, boolean frosted) {
        boolean animated = context != null && motionEnabled(context);
        boolean rainAnimated = animated && !DetoxSmartEngine.isLowRamDevice(context);
        float density = context != null ? context.getResources().getDisplayMetrics().density : 1f;
        android.graphics.drawable.Drawable inner = rainAnimated
                ? new DetoxMatrixRainDrawable(radius, density, false, true)
                : menuSurface(radius, borderPx, frosted);
        int accent = context != null ? DetoxThemeEngine.accent(context) : 0xFF4FD6E7;
        return new GlowingBlobBorderDrawable(inner, radius, borderPx, animated, accent);
    }

    static GradientDrawable menuRow(boolean focused,boolean contrast,float radius) {
        if(!focused){
            GradientDrawable row=new GradientDrawable();
            row.setCornerRadius(radius);
            row.setColor(android.graphics.Color.TRANSPARENT);
            return row;
        }
        if(contrast){
            GradientDrawable row=new GradientDrawable();
            row.setCornerRadius(radius);
            row.setColor(0xCC182A3D);
            row.setStroke(Math.max(2,Math.round(radius*0.22f)),android.graphics.Color.WHITE);
            return row;
        }
        GradientDrawable row=new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0x5262B6D9,0x3E3B6396,0x342A3E68});
        row.setCornerRadius(radius);
        row.setStroke(Math.max(1,Math.round(radius*0.14f)),0xBB8BE6FF);
        return row;
    }

    static void styleGlassButton(android.widget.TextView button, int kind, float density, int accent, boolean animate) {
        if (button == null) return;
        button.setFocusable(true);
        button.setClickable(true);
        button.setAllCaps(false);
        button.setGravity(android.view.Gravity.CENTER);
        button.setSingleLine(true);
        button.setEllipsize(android.text.TextUtils.TruncateAt.END);
        MenuTypography.set(button, true, 13.5f * density);
        button.setIncludeFontPadding(false);
        button.setMinimumWidth(Math.round(88 * density));
        button.setMinimumHeight(Math.round(42 * density));
        button.setPadding(Math.round(14 * density), Math.round(9 * density),
                Math.round(14 * density), Math.round(9 * density));
        boolean allowRichMotion = animate && !DetoxSmartEngine.isLowRamDevice(button.getContext());
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        GlassPillButtonDrawable focusedDrawable = new GlassPillButtonDrawable(kind, true, density, accent, allowRichMotion);
        GlassPillButtonDrawable normalDrawable = new GlassPillButtonDrawable(kind, false, density, accent, false);
        states.addState(new int[]{android.R.attr.state_pressed}, focusedDrawable);
        states.addState(new int[]{android.R.attr.state_focused}, focusedDrawable);
        states.addState(new int[]{}, normalDrawable);
        button.setBackground(states);
        int unfocusedText = kind == BUTTON_DANGER ? 0xFFFECDD3
                : kind == BUTTON_PRIMARY ? 0xFFF1F7FF : 0xFFDCE9F5;
        button.setTextColor(new android.content.res.ColorStateList(
                new int[][]{
                        new int[]{android.R.attr.state_focused},
                        new int[]{android.R.attr.state_pressed},
                        new int[]{}
                },
                new int[]{android.graphics.Color.WHITE, android.graphics.Color.WHITE, unfocusedText}));
        button.setOnFocusChangeListener((v, hasFocus) -> {
            v.animate().cancel();
            float target = hasFocus ? 1.035f : 1f;
            if (hasFocus) focusedDrawable.triggerSheen();
            else focusedDrawable.stopSheen();
            if (!allowRichMotion) {
                v.setScaleX(target);
                v.setScaleY(target);
                return;
            }
            v.animate()
                    .scaleX(target)
                    .scaleY(target)
                    .setDuration(110L)
                    .setInterpolator(new android.view.animation.PathInterpolator(0.23f, 1f, 0.32f, 1f))
                    .start();
        });
    }

    /**
     * Frosted dark-glass pill button with subtle specular catchlight at rest,
     * glowing neon rim + outer halo on TV D-pad focus, and a one-shot 280ms interior
     * diagonal specular sheen sweep on focus gain when high-RAM and motion is allowed.
     * Cached shaders, zero clipPath, zero allocations in draw(), 0% idle CPU/GPU.
     */
    private static final class GlassPillButtonDrawable extends android.graphics.drawable.Drawable {
        private static final long SHEEN_DURATION_MS = 280L;
        private static final android.view.animation.PathInterpolator SHEEN_EASE_OUT =
                new android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f);

        private final int kind;
        private final boolean focused;
        private final float density;
        private final int accent;
        private final boolean sheenAllowed;
        private final android.graphics.Paint haloPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint bodyPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint catchPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint rimPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint sheenPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Matrix sheenMatrix = new android.graphics.Matrix();
        private final android.graphics.RectF rect = new android.graphics.RectF();
        private final android.graphics.RectF haloRect = new android.graphics.RectF();
        private android.graphics.LinearGradient sheenShader;
        private float sheenBandW;
        private android.animation.ValueAnimator sheenAnimator;
        private float sheenProgress = 1f;
        private int cachedW = -1, cachedH = -1, cachedL = Integer.MIN_VALUE, cachedT = Integer.MIN_VALUE;
        private int alpha = 255;

        GlassPillButtonDrawable(int kind, boolean focused, float density, int accent, boolean sheenAllowed) {
            this.kind = kind;
            this.focused = focused;
            this.density = Math.max(0.5f, density);
            this.accent = accent;
            this.sheenAllowed = focused && sheenAllowed;
            haloPaint.setStyle(android.graphics.Paint.Style.FILL);
            bodyPaint.setStyle(android.graphics.Paint.Style.FILL);
            catchPaint.setStyle(android.graphics.Paint.Style.STROKE);
            catchPaint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            rimPaint.setStyle(android.graphics.Paint.Style.STROKE);
            sheenPaint.setStyle(android.graphics.Paint.Style.FILL);
        }

        void triggerSheen() {
            if (!sheenAllowed) return;
            if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) return;
            stopSheen();
            sheenProgress = 0f;
            sheenAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f);
            sheenAnimator.setDuration(SHEEN_DURATION_MS);
            sheenAnimator.setInterpolator(SHEEN_EASE_OUT);
            sheenAnimator.addUpdateListener(anim -> {
                if (!isVisible() || getCallback() == null) {
                    stopSheen();
                    return;
                }
                sheenProgress = (float) anim.getAnimatedValue();
                invalidateSelf();
            });
            sheenAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
                private boolean cancelled;
                @Override public void onAnimationCancel(android.animation.Animator animation) {
                    cancelled = true;
                }
                @Override public void onAnimationEnd(android.animation.Animator animation) {
                    if (sheenAnimator == animation) sheenAnimator = null;
                    if (!cancelled) {
                        sheenProgress = 1f;
                        invalidateSelf();
                    }
                }
            });
            sheenAnimator.start();
        }

        void stopSheen() {
            if (sheenAnimator != null) {
                android.animation.ValueAnimator running = sheenAnimator;
                sheenAnimator = null;
                running.cancel();
            }
            if (sheenProgress != 1f) {
                sheenProgress = 1f;
                invalidateSelf();
            }
        }

        @Override public boolean setVisible(boolean visible, boolean restart) {
            boolean changed = super.setVisible(visible, restart);
            if (!visible) stopSheen();
            return changed;
        }

        private static int withAlpha(int color, int a) {
            return (color & 0x00FFFFFF) | (Math.max(0, Math.min(255, a)) << 24);
        }

        @Override public void draw(android.graphics.Canvas canvas) {
            android.graphics.Rect b = getBounds();
            if (b.isEmpty()) return;
            float strokeW = (focused ? 1.85f : 1.05f) * density;
            float haloPad = focused ? Math.max(2f, 2.6f * density) : 0f;
            float insetX = haloPad + strokeW * 0.5f;
            float insetY = haloPad + strokeW * 0.5f;
            rect.set(b.left + insetX, b.top + insetY, b.right - insetX, b.bottom - insetY);
            if (rect.width() <= 4f || rect.height() <= 4f) return;
            float r = rect.height() * 0.5f;

            if (cachedW != b.width() || cachedH != b.height() || cachedL != b.left || cachedT != b.top) {
                cachedW = b.width();
                cachedH = b.height();
                cachedL = b.left;
                cachedT = b.top;

                int topFill, botFill, rimStart, rimEnd, haloCol;
                if (kind == BUTTON_DANGER) {
                    if (focused) {
                        topFill = 0xE6E11D48;
                        botFill = 0xD9881337;
                        rimStart = 0xFFFFE4E6;
                        rimEnd = 0xFFFB7185;
                        haloCol = 0x52F43F5E;
                    } else {
                        topFill = 0x3D4C1322;
                        botFill = 0x2E240912;
                        rimStart = 0x7DFDA4AF;
                        rimEnd = 0x3DF43F5E;
                        haloCol = 0x00000000;
                    }
                } else if (kind == BUTTON_PRIMARY) {
                    int base = (accent & 0x00FFFFFF);
                    if (focused) {
                        topFill = withAlpha(base, 0xCC);
                        botFill = 0xD61D4ED8;
                        rimStart = 0xF5FFFFFF;
                        rimEnd = withAlpha(base, 0xFF);
                        haloCol = withAlpha(base, 0x58);
                    } else {
                        topFill = withAlpha(base, 0x38);
                        botFill = 0x30101E30;
                        rimStart = withAlpha(base, 0xA8);
                        rimEnd = 0x42FFFFFF;
                        haloCol = 0x00000000;
                    }
                } else {
                    int base = (accent & 0x00FFFFFF);
                    if (focused) {
                        topFill = 0xC82563EB;
                        botFill = withAlpha(base, 0xAA);
                        rimStart = 0xF5FFFFFF;
                        rimEnd = 0xFFBAE6FD;
                        haloCol = withAlpha(base, 0x4A);
                    } else {
                        topFill = 0x331B2A3E;
                        botFill = 0x2B0C1420;
                        rimStart = 0x72FFFFFF;
                        rimEnd = 0x28B8E4FF;
                        haloCol = 0x00000000;
                    }
                }

                bodyPaint.setShader(new android.graphics.LinearGradient(
                        rect.left, rect.top, rect.right, rect.bottom,
                        new int[]{topFill, botFill}, null, android.graphics.Shader.TileMode.CLAMP));
                rimPaint.setShader(new android.graphics.LinearGradient(
                        rect.left, rect.top, rect.right, rect.bottom,
                        new int[]{rimStart, rimEnd}, null, android.graphics.Shader.TileMode.CLAMP));
                catchPaint.setShader(new android.graphics.LinearGradient(
                        rect.left, rect.top, rect.right, rect.top,
                        new int[]{0x00FFFFFF, focused ? 0xC8FFFFFF : 0x62FFFFFF, 0x00FFFFFF},
                        new float[]{0f, 0.5f, 1f}, android.graphics.Shader.TileMode.CLAMP));
                haloPaint.setColor(haloCol);

                if (sheenAllowed) {
                    sheenBandW = Math.max(24f * density, Math.min(rect.width() * 0.52f, rect.height() * 1.6f));
                    sheenShader = new android.graphics.LinearGradient(
                            0f, 0f, sheenBandW, sheenBandW * 0.42f,
                            new int[]{0x00FFFFFF, 0x18FFFFFF, 0x58FFFFFF, 0x18FFFFFF, 0x00FFFFFF},
                            new float[]{0f, 0.25f, 0.5f, 0.75f, 1f},
                            android.graphics.Shader.TileMode.CLAMP);
                    sheenPaint.setShader(sheenShader);
                }
            }

            if (focused) {
                haloRect.set(rect.left - haloPad, rect.top - haloPad * 0.7f,
                        rect.right + haloPad, rect.bottom + haloPad);
                haloPaint.setAlpha((int) (((haloPaint.getColor() >>> 24) & 255) * (alpha / 255f)));
                canvas.drawRoundRect(haloRect, r + haloPad, r + haloPad, haloPaint);
            }

            bodyPaint.setAlpha(alpha);
            canvas.drawRoundRect(rect, r, r, bodyPaint);

            if (sheenAllowed && sheenShader != null && sheenProgress >= 0f && sheenProgress < 1f) {
                float startX = rect.left - sheenBandW * 1.2f;
                float endX = rect.right + sheenBandW * 0.35f;
                sheenMatrix.setTranslate(startX + (endX - startX) * sheenProgress, rect.top);
                sheenShader.setLocalMatrix(sheenMatrix);
                sheenPaint.setAlpha(alpha);
                canvas.drawRoundRect(rect, r, r, sheenPaint);
            }

            float catchY = rect.top + Math.max(1.4f, 1.5f * density);
            float catchInset = Math.min(rect.width() * 0.22f, r * 0.9f);
            if (rect.width() > catchInset * 2f + 6f) {
                catchPaint.setStrokeWidth(Math.max(1f, 0.95f * density));
                catchPaint.setAlpha(alpha);
                canvas.drawLine(rect.left + catchInset, catchY, rect.right - catchInset, catchY, catchPaint);
            }

            rimPaint.setStrokeWidth(strokeW);
            rimPaint.setAlpha(alpha);
            canvas.drawRoundRect(rect, r, r, rimPaint);
        }

        @Override public void setAlpha(int a) {
            if (alpha == a) return;
            alpha = a;
            invalidateSelf();
        }

        @Override public void setColorFilter(android.graphics.ColorFilter cf) {
            bodyPaint.setColorFilter(cf);
            rimPaint.setColorFilter(cf);
            invalidateSelf();
        }

        @Override @SuppressWarnings("deprecation") public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }

    private static GradientDrawable rowSurface(boolean focused,float density) {
        return menuRow(focused,false,8*density);
    }

    /*
     * One-shot PathMeasure perimeter trace inspired by Mamboleoo - https://codepen.io/Mamboleoo/pen/zYOJOGb
     * Traces smoothly for ~350ms ease-out on open/visible, then rests on a crisp static
     * specular accent rim (0% idle CPU/GPU, zero clipPath).
     */
    private static final class GlowingBlobBorderDrawable extends android.graphics.drawable.Drawable
            implements android.graphics.drawable.Drawable.Callback {
        private static final long TRACE_DURATION_MS = 350L;
        private static final android.view.animation.PathInterpolator TRACE_EASE_OUT =
                new android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f);

        private final android.graphics.drawable.Drawable innerSurface;
        private final float cornerRadius;
        private final float strokeWidth;
        private final boolean animated;
        private final int accentColor;
        private final android.graphics.Paint rimPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint tracePaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint tipPaint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF rect = new android.graphics.RectF();
        private final android.graphics.Path borderPath = new android.graphics.Path();
        private final android.graphics.Path tracePath = new android.graphics.Path();
        private final android.graphics.Path tipPath = new android.graphics.Path();
        private final android.graphics.PathMeasure pathMeasure = new android.graphics.PathMeasure();
        private float pathLength;
        private android.graphics.LinearGradient cachedRimShader;
        private int cachedW = -1, cachedH = -1, cachedL = Integer.MIN_VALUE, cachedT = Integer.MIN_VALUE;
        private android.animation.ValueAnimator animator;
        private boolean traceCompleted;
        private float progress;
        private int alpha = 255;

        GlowingBlobBorderDrawable(android.graphics.drawable.Drawable innerSurface, float cornerRadius, int borderPx, boolean animated, int accentColor) {
            this.innerSurface = innerSurface;
            this.innerSurface.setCallback(this);
            this.cornerRadius = cornerRadius;
            this.strokeWidth = Math.max(2.0f, borderPx * 1.9f);
            this.animated = animated;
            this.accentColor = accentColor;
            this.traceCompleted = !animated;
            this.progress = animated ? 0f : 1f;

            rimPaint.setStyle(android.graphics.Paint.Style.STROKE);
            rimPaint.setStrokeWidth(strokeWidth);

            tracePaint.setStyle(android.graphics.Paint.Style.STROKE);
            tracePaint.setStrokeWidth(strokeWidth);
            tracePaint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            tracePaint.setColor(accentColor);

            tipPaint.setStyle(android.graphics.Paint.Style.STROKE);
            tipPaint.setStrokeWidth(strokeWidth * 1.15f);
            tipPaint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            tipPaint.setColor(0xFFF2FAFF);
        }

        private void ensureAnimator() {
            if (!animated || traceCompleted || animator != null) return;
            if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
                traceCompleted = true;
                progress = 1f;
                return;
            }
            animator = android.animation.ValueAnimator.ofFloat(progress, 1f);
            animator.setDuration(Math.max(1L, Math.round(TRACE_DURATION_MS * (1f - progress))));
            animator.setInterpolator(TRACE_EASE_OUT);
            animator.addUpdateListener(anim -> {
                if (!isVisible() || getCallback() == null) {
                    stopAnimator();
                    return;
                }
                progress = (float) anim.getAnimatedValue();
                invalidateSelf();
            });
            animator.addListener(new android.animation.AnimatorListenerAdapter() {
                private boolean cancelled;
                @Override public void onAnimationCancel(android.animation.Animator animation) {
                    cancelled = true;
                }
                @Override public void onAnimationEnd(android.animation.Animator animation) {
                    if (animator == animation) animator = null;
                    if (!cancelled) {
                        traceCompleted = true;
                        progress = 1f;
                        invalidateSelf();
                    }
                }
            });
            animator.start();
        }

        private void stopAnimator() {
            if (animator != null) {
                android.animation.ValueAnimator running = animator;
                animator = null;
                running.cancel();
            }
        }

        void stop() {
            traceCompleted = true;
            progress = 1f;
            stopAnimator();
            innerSurface.setVisible(false, false);
        }

        @Override public void draw(android.graphics.Canvas canvas) {
            android.graphics.Rect b = getBounds();
            if (b.isEmpty()) return;
            innerSurface.setBounds(b);
            innerSurface.draw(canvas);
            if (animated && !traceCompleted && animator == null && isVisible()) ensureAnimator();

            float half = strokeWidth * 0.5f;
            rect.set(b.left + half, b.top + half, b.right - half, b.bottom - half);
            float w = rect.width(), h = rect.height();
            if (w <= 0f || h <= 0f) return;

            if (cachedRimShader == null || b.width() != cachedW || b.height() != cachedH
                    || b.left != cachedL || b.top != cachedT) {
                cachedW = b.width();
                cachedH = b.height();
                cachedL = b.left;
                cachedT = b.top;
                int base = accentColor & 0x00FFFFFF;
                cachedRimShader = new android.graphics.LinearGradient(
                        rect.left, rect.top, rect.right, rect.bottom,
                        new int[]{0xD9F2FAFF, base | 0xCC000000, base | 0x48000000, base | 0x99000000},
                        new float[]{0f, 0.30f, 0.68f, 1f},
                        android.graphics.Shader.TileMode.CLAMP);
                rimPaint.setShader(cachedRimShader);

                borderPath.rewind();
                borderPath.addRoundRect(rect, cornerRadius, cornerRadius, android.graphics.Path.Direction.CW);
                pathMeasure.setPath(borderPath, false);
                pathLength = pathMeasure.getLength();
            }

            if (traceCompleted || progress >= 1f || pathLength <= 0f) {
                // Crisp static specular accent rim (0% idle CPU/GPU)
                rimPaint.setAlpha(alpha);
                canvas.drawRoundRect(rect, cornerRadius, cornerRadius, rimPaint);
                return;
            }

            // Subtle base rim anchors the rounded frame while the one-shot trace draws
            rimPaint.setAlpha(Math.round(alpha * 0.28f));
            canvas.drawRoundRect(rect, cornerRadius, cornerRadius, rimPaint);

            float stopDist = pathLength * Math.max(0f, Math.min(1f, progress));
            if (stopDist > 0f) {
                tracePath.rewind();
                pathMeasure.getSegment(0f, stopDist, tracePath, true);
                tracePaint.setAlpha(alpha);
                canvas.drawPath(tracePath, tracePaint);

                float tipStart = Math.max(0f, stopDist - pathLength * 0.14f);
                tipPath.rewind();
                pathMeasure.getSegment(tipStart, stopDist, tipPath, true);
                tipPaint.setAlpha(Math.round(alpha * (1f - progress * 0.45f)));
                canvas.drawPath(tipPath, tipPaint);
            }
        }

        @Override public boolean setVisible(boolean visible, boolean restart) {
            boolean changed = super.setVisible(visible, restart);
            innerSurface.setVisible(visible, restart);
            if (visible) {
                if (restart && animated) {
                    traceCompleted = false;
                    progress = 0f;
                }
                ensureAnimator();
            } else {
                stopAnimator();
            }
            return changed;
        }

        @Override public void invalidateDrawable(android.graphics.drawable.Drawable who) {
            invalidateSelf();
        }

        @Override public void scheduleDrawable(android.graphics.drawable.Drawable who, Runnable what, long when) {
            scheduleSelf(what, when);
        }

        @Override public void unscheduleDrawable(android.graphics.drawable.Drawable who, Runnable what) {
            unscheduleSelf(what);
        }

        @Override public void setAlpha(int value) {
            int next = Math.max(0, Math.min(255, value));
            if (alpha == next) return;
            alpha = next;
            innerSurface.setAlpha(next);
            invalidateSelf();
        }

        @Override public void setColorFilter(android.graphics.ColorFilter colorFilter) {
            innerSurface.setColorFilter(colorFilter);
            rimPaint.setColorFilter(colorFilter);
            tracePaint.setColorFilter(colorFilter);
            tipPaint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override @SuppressWarnings("deprecation") public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }

    /** Re-applies row toggle/radio styling on every getView() so recycled ListView rows never keep stale icons. */
    private static final class StyledListAdapter extends android.widget.BaseAdapter implements android.widget.WrapperListAdapter {
        private final android.widget.ListAdapter delegate;
        private final float density;

        StyledListAdapter(android.widget.ListAdapter delegate, float density) {
            this.delegate = delegate;
            this.density = density;
        }

        @Override public android.widget.ListAdapter getWrappedAdapter() { return delegate; }
        @Override public boolean areAllItemsEnabled() { return delegate.areAllItemsEnabled(); }
        @Override public boolean isEnabled(int position) { return delegate.isEnabled(position); }
        @Override public void registerDataSetObserver(android.database.DataSetObserver observer) { delegate.registerDataSetObserver(observer); }
        @Override public void unregisterDataSetObserver(android.database.DataSetObserver observer) { delegate.unregisterDataSetObserver(observer); }
        @Override public int getCount() { return delegate.getCount(); }
        @Override public Object getItem(int position) { return delegate.getItem(position); }
        @Override public long getItemId(int position) { return delegate.getItemId(position); }
        @Override public boolean hasStableIds() { return delegate.hasStableIds(); }
        @Override public int getItemViewType(int position) { return delegate.getItemViewType(position); }
        @Override public int getViewTypeCount() { return delegate.getViewTypeCount(); }
        @Override public boolean isEmpty() { return delegate.isEmpty(); }
        @Override public android.view.View getView(int position, android.view.View convertView, android.view.ViewGroup parent) {
            android.view.View row = delegate.getView(position, convertView, parent);
            styleRow(row, density, parent);
            return row;
        }
    }
}
