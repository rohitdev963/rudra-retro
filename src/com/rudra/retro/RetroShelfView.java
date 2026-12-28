package com.rudra.retro;

import android.content.Context;
import android.util.SparseArray;
import android.view.Choreographer;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SoundEffectConstants;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import java.util.ArrayDeque;
import java.util.function.IntConsumer;

/** Native Choreographer vsync horizontal shelf: shifts GPU scrollX directly without per-frame measure/layout. */
final class RetroShelfView extends ViewGroup implements Choreographer.FrameCallback {
    private static final int KEY_TAG_INDEX = 0x7f0b0011;
    private final BaseAdapter adapter;
    private final int cardW, cardH, spacing, stepPx;
    private final SparseArray<View> attached = new SparseArray<>();
    private final ArrayDeque<View> scrap = new ArrayDeque<>();
    private int selectedIndex, centerOffsetX, firstVis = -1, lastVis = -2;
    private float currentScrollX, targetScrollX;
    private boolean animating;
    private boolean longPressFired;
    private boolean centerDown;
    private long lastFrameNanos;
    private final int touchSlop;
    private boolean dragging;
    private int dragPointerId = MotionEvent.INVALID_POINTER_ID;
    private float dragDownX, dragDownY, dragStartScrollX;
    private IntConsumer selectionListener, activateListener, longActivateListener;

    RetroShelfView(Context context, int cardW, int cardH, int spacing, BaseAdapter adapter) {
        super(context);
        this.cardW = Math.max(1, cardW);
        this.cardH = Math.max(1, cardH);
        this.spacing = Math.max(0, spacing);
        this.stepPx = this.cardW + this.spacing;
        this.adapter = adapter;
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setFocusable(true);
        setFocusableInTouchMode(true);
        setClipToPadding(false);
        setClipChildren(false);
        setWillNotDraw(true);
    }

    void setSelectionListener(IntConsumer listener) { selectionListener = listener; }
    void setActivateListener(IntConsumer listener) { activateListener = listener; }
    void setLongActivateListener(IntConsumer listener) { longActivateListener = listener; }
    int getSelectedItemPosition() { return selectedIndex; }
    boolean isFastChasing() { return Math.abs(targetScrollX - currentScrollX) > stepPx * 0.65f; }

    void setSelection(int index, boolean smooth) {
        int count = adapter.getCount();
        if (count <= 0) { selectedIndex = 0; return; }
        int clamped = Math.max(0, Math.min(count - 1, index));
        boolean changed = clamped != selectedIndex;
        selectedIndex = clamped;
        targetScrollX = computeTargetScrollX(clamped);
        if (!smooth || getWidth() <= 0) {
            stopAnimation();
            currentScrollX = targetScrollX;
            if (getWidth() > 0) {
                scrollTo(Math.round(currentScrollX), 0);
                syncVisibleWindow(false);
            }
        } else if (!animating) {
            animating = true;
            lastFrameNanos = 0L;
            Choreographer.getInstance().postFrameCallback(this);
        }
        if (changed && selectionListener != null) selectionListener.accept(clamped);
    }

    @Override public void doFrame(long frameTimeNanos) {
        if (!animating || !isAttachedToWindow()) { animating = false; return; }
        if (lastFrameNanos == 0L) lastFrameNanos = frameTimeNanos;
        float dt = Math.max(0.004f, Math.min(0.032f, (frameTimeNanos - lastFrameNanos) * 1e-9f));
        lastFrameNanos = frameTimeNanos;
        float diff = targetScrollX - currentScrollX;
        if (Math.abs(diff) < 0.75f) {
            currentScrollX = targetScrollX;
            scrollTo(Math.round(currentScrollX), 0);
            syncVisibleWindow(false);
            animating = false;
            return;
        }
        float alpha = 1f - (float) Math.exp(-dt * 22.0);
        currentScrollX += diff * alpha;
        scrollTo(Math.round(currentScrollX), 0);
        syncVisibleWindow(false);
        Choreographer.getInstance().postFrameCallback(this);
    }

    private void stopAnimation() {
        animating = false;
        Choreographer.getInstance().removeFrameCallback(this);
    }

    @Override protected void onDetachedFromWindow() {
        centerDown = false;
        longPressFired = false;
        stopAnimation();
        super.onDetachedFromWindow();
    }

    @Override protected void onFocusChanged(boolean gainFocus, int direction, android.graphics.Rect previouslyFocusedRect) {
        if (!gainFocus) {
            centerDown = false;
            longPressFired = false;
        }
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect);
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED ? cardW * 5 : MeasureSpec.getSize(widthMeasureSpec);
        int h = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY ? MeasureSpec.getSize(heightMeasureSpec) : cardH + 8;
        setMeasuredDimension(w, h);
    }

    private float computeTargetScrollX(int index) {
        int w = getWidth();
        int count = adapter.getCount();
        if (w <= 0 || count <= 0) return index * (float) stepPx;
        float totalWidth = centerOffsetX + count * (float) stepPx;
        float maxScroll = Math.max(0f, totalWidth - w);
        float desired = centerOffsetX + index * (float) stepPx - (w - cardW) * 0.38f;
        return Math.max(0f, Math.min(maxScroll, desired));
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        centerOffsetX = Math.max(0, spacing / 2);
        targetScrollX = computeTargetScrollX(selectedIndex);
        if (!animating) currentScrollX = targetScrollX;
        scrollTo(Math.round(currentScrollX), 0);
        syncVisibleWindow(true);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        if (changed) syncVisibleWindow(true);
    }

    private void syncVisibleWindow(boolean forceRelayout) {
        int count = adapter.getCount();
        int w = getWidth(), h = getHeight();
        if (count <= 0 || w <= 0 || h <= 0) return;
        float sx = currentScrollX;
        int visStart = Math.max(0, (int) Math.floor((sx - centerOffsetX - cardW) / (double) stepPx) - 1);
        int visEnd = Math.min(count - 1, (int) Math.ceil((sx - centerOffsetX + w) / (double) stepPx) + 1);
        if (!forceRelayout && visStart == firstVis && visEnd == lastVis) return;

        for (int i = attached.size() - 1; i >= 0; i--) {
            int idx = attached.keyAt(i);
            if (idx < visStart || idx > visEnd) {
                View v = attached.valueAt(i);
                v.animate().cancel();
                attached.removeAt(i);
                detachViewFromParent(v);
                removeDetachedView(v, false);
                scrap.push(v);
            }
        }
        int top = Math.max(0, (h - cardH) / 2);
        int bottom = top + cardH;
        int wSpec = MeasureSpec.makeMeasureSpec(cardW, MeasureSpec.EXACTLY);
        int hSpec = MeasureSpec.makeMeasureSpec(cardH, MeasureSpec.EXACTLY);
        for (int i = visStart; i <= visEnd; i++) {
            View existing = attached.get(i);
            int left = centerOffsetX + i * stepPx;
            if (existing != null) {
                if (forceRelayout) {
                    existing.measure(wSpec, hSpec);
                    existing.layout(left, top, left + cardW, bottom);
                }
                continue;
            }
            View recycled = scrap.isEmpty() ? null : scrap.pop();
            boolean fresh = recycled == null;
            View child = adapter.getView(i, recycled, this);
            child.setTag(KEY_TAG_INDEX, i);
            if (fresh) {
                child.setOnClickListener(v -> {
                    Object raw = v.getTag(KEY_TAG_INDEX);
                    if (!(raw instanceof Integer)) return;
                    int idx = (Integer) raw;
                    if (idx == selectedIndex) {
                        if (activateListener != null) activateListener.accept(idx);
                    } else setSelection(idx, true);
                });
                child.setOnLongClickListener(v -> {
                    Object raw = v.getTag(KEY_TAG_INDEX);
                    if (!(raw instanceof Integer)) return false;
                    int idx = (Integer) raw;
                    if (idx != selectedIndex) setSelection(idx, true);
                    if (longActivateListener != null) longActivateListener.accept(idx);
                    return true;
                });
            }
            attached.put(i, child);
            LayoutParams lp = child.getLayoutParams();
            if (lp == null) lp = new LayoutParams(cardW, cardH);
            addViewInLayout(child, -1, lp, true);
            child.measure(wSpec, hSpec);
            child.layout(left, top, left + cardW, bottom);
        }
        firstVis = visStart;
        lastVis = visEnd;
        invalidate();
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        int count = adapter.getCount();
        if (count > 0) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (selectedIndex > 0) {
                    playSoundEffect(SoundEffectConstants.NAVIGATION_LEFT);
                    setSelection(selectedIndex - 1, true);
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (selectedIndex + 1 < count) {
                    playSoundEffect(SoundEffectConstants.NAVIGATION_RIGHT);
                    setSelection(selectedIndex + 1, true);
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                if (event.getRepeatCount() == 0) {
                    centerDown = true;
                    longPressFired = false;
                    event.startTracking();
                } else if (!longPressFired && (event.isLongPress()
                        || (event.getEventTime() - event.getDownTime()) >= android.view.ViewConfiguration.getLongPressTimeout())) {
                    triggerLongActivate();
                }
                return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override public boolean onKeyLongPress(int keyCode, KeyEvent event) {
        if ((keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER)
                && selectedIndex >= 0 && selectedIndex < adapter.getCount()) {
            triggerLongActivate();
            return true;
        }
        return super.onKeyLongPress(keyCode, event);
    }

    private void triggerLongActivate() {
        if (longPressFired) return;
        longPressFired = true;
        if (selectedIndex >= 0 && selectedIndex < adapter.getCount() && longActivateListener != null) {
            playSoundEffect(SoundEffectConstants.CLICK);
            longActivateListener.accept(selectedIndex);
        }
    }

    @Override public boolean onKeyUp(int keyCode, KeyEvent event) {
        if ((keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) && !event.isCanceled()) {
            boolean hadDown = centerDown;
            centerDown = false;
            if (longPressFired) {
                longPressFired = false;
                return true;
            }
            if (!hadDown) return true;
            if (selectedIndex >= 0 && selectedIndex < adapter.getCount() && activateListener != null) {
                playSoundEffect(SoundEffectConstants.CLICK);
                activateListener.accept(selectedIndex);
                return true;
            }
        }
        return super.onKeyUp(keyCode, event);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (adapter.getCount() <= 1 || getWidth() <= 0) return false;
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            dragging = false;
            dragPointerId = ev.getPointerId(0);
            dragDownX = ev.getX();
            dragDownY = ev.getY();
            dragStartScrollX = currentScrollX;
            return false;
        }
        if (action == MotionEvent.ACTION_MOVE && dragPointerId != MotionEvent.INVALID_POINTER_ID) {
            int idx = ev.findPointerIndex(dragPointerId);
            if (idx < 0) return false;
            float dx = ev.getX(idx) - dragDownX;
            float dy = ev.getY(idx) - dragDownY;
            if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.15f) {
                dragging = true;
                stopAnimation();
                dragStartScrollX = currentScrollX;
                dragDownX = ev.getX(idx);
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            }
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            dragging = false;
            dragPointerId = MotionEvent.INVALID_POINTER_ID;
        }
        return false;
    }

    @Override public boolean onTouchEvent(MotionEvent ev) {
        int count = adapter.getCount();
        if (count <= 1 || getWidth() <= 0) return super.onTouchEvent(ev);
        int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            dragPointerId = ev.getPointerId(0);
            dragDownX = ev.getX();
            dragDownY = ev.getY();
            dragStartScrollX = currentScrollX;
            return true;
        }
        if (action == MotionEvent.ACTION_MOVE && dragPointerId != MotionEvent.INVALID_POINTER_ID) {
            int idx = ev.findPointerIndex(dragPointerId);
            if (idx < 0) return false;
            float dx = ev.getX(idx) - dragDownX;
            if (!dragging && Math.abs(dx) > touchSlop) {
                dragging = true;
                stopAnimation();
                dragStartScrollX = currentScrollX;
                dragDownX = ev.getX(idx);
                dx = 0f;
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            }
            if (dragging) {
                float totalWidth = centerOffsetX + count * (float) stepPx;
                float maxScroll = Math.max(0f, totalWidth - getWidth());
                currentScrollX = Math.max(0f, Math.min(maxScroll, dragStartScrollX - dx));
                targetScrollX = currentScrollX;
                scrollTo(Math.round(currentScrollX), 0);
                syncVisibleWindow(false);
                return true;
            }
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            boolean wasDragging = dragging;
            dragging = false;
            dragPointerId = MotionEvent.INVALID_POINTER_ID;
            if (wasDragging) {
                int w = getWidth();
                int nearest = Math.round((currentScrollX + (w - cardW) * 0.38f - centerOffsetX) / (float) stepPx);
                setSelection(Math.max(0, Math.min(count - 1, nearest)), true);
                return true;
            }
        }
        return super.onTouchEvent(ev);
    }

    @Override public boolean onGenericMotionEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_SCROLL) {
            float hScroll = event.getAxisValue(MotionEvent.AXIS_HSCROLL);
            float vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
            float delta = Math.abs(hScroll) > Math.abs(vScroll) ? hScroll : -vScroll;
            if (delta > 0.1f) { setSelection(selectedIndex + 1, true); return true; }
            if (delta < -0.1f) { setSelection(selectedIndex - 1, true); return true; }
        }
        return super.onGenericMotionEvent(event);
    }
}
