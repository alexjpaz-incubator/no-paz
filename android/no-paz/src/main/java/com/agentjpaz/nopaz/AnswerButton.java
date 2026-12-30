package com.agentjpaz.nopaz;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

/**
 * A button that answers a nudge by a gesture of the settings: a tap, a slide to the right, a hold of a second, or
 * three taps. It shows how far the gesture is, and does nothing until it is complete.
 */
public final class AnswerButton extends View {
    static final long HOLD = 1_000;
    static final int TAPS = 3;
    private static final long TAPS_WITHIN = 1_500;
    private static final float SLIDE_TO = 0.85f; // of the way

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density = getResources().getDisplayMetrics().density;
    private String gesture = Answers.TAP;
    private String label = "";
    private int fill;
    private int ink;
    private Runnable done = () -> { };
    private float progress; // of the gesture, 0 to 1
    private float downX;
    private long downAt;
    private int taps;
    private long firstTap;
    private final Runnable holding = this::holding;
    private final Runnable forget = () -> {
        taps = 0;
        show(0);
    };

    public AnswerButton(Context context, AttributeSet attrs) {
        super(context, attrs);
        setClickable(true);
        setFocusable(true);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paint.setTextAlign(Paint.Align.CENTER);
        colors(context.getColor(R.color.green), context.getColor(R.color.green_ink));
    }

    void colors(int fill, int ink) {
        this.fill = fill;
        this.ink = ink;
        invalidate();
    }

    /** What it says and how it is pressed. */
    void set(String label, String gesture) {
        if (!label.equals(this.label) || !gesture.equals(this.gesture)) {
            this.label = label;
            this.gesture = gesture;
            taps = 0;
            progress = 0;
            setContentDescription(label + hint());
            invalidate();
        }
    }

    void onDone(Runnable done) {
        this.done = done;
    }

    String gesture() {
        return gesture;
    }

    private String hint() {
        return switch (gesture) {
            case Answers.SLIDE -> " " + getResources().getString(R.string.hint_slide);
            case Answers.HOLD -> " " + getResources().getString(R.string.hint_hold);
            case Answers.TAPS -> " " + getResources().getString(R.string.hint_taps);
            default -> "";
        };
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                downX = event.getX();
                downAt = event.getEventTime();
                setPressed(true);
                if (gesture.equals(Answers.SLIDE)) {
                    getParent().requestDisallowInterceptTouchEvent(true); // or the pages take the swipe
                } else if (gesture.equals(Answers.HOLD)) {
                    postOnAnimation(holding);
                }
            }
            case MotionEvent.ACTION_MOVE -> {
                if (gesture.equals(Answers.SLIDE)) {
                    show(Math.max(0, Math.min(1, (event.getX() - downX) / (getWidth() * SLIDE_TO - knob()))));
                }
            }
            case MotionEvent.ACTION_UP -> {
                setPressed(false);
                switch (gesture) {
                    case Answers.SLIDE -> finish(progress >= 1);
                    case Answers.HOLD -> finish(event.getEventTime() - downAt >= HOLD);
                    case Answers.TAPS -> tap(event.getEventTime());
                    default -> finish(true);
                }
            }
            case MotionEvent.ACTION_CANCEL -> {
                setPressed(false);
                if (!gesture.equals(Answers.TAPS)) {
                    finish(false);
                }
            }
            default -> { }
        }
        return true;
    }

    private void holding() {
        if (isPressed() && gesture.equals(Answers.HOLD)) {
            show(Math.min(1, (android.os.SystemClock.uptimeMillis() - downAt) / (float) HOLD));
            if (progress < 1) {
                postOnAnimation(holding);
            } else {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            }
        }
    }

    private void tap(long now) {
        if (taps == 0 || now - firstTap > TAPS_WITHIN) {
            taps = 0;
            firstTap = now;
        }
        taps++;
        removeCallbacks(forget);
        if (taps >= TAPS) {
            finish(true);
        } else {
            show(taps / (float) TAPS);
            postDelayed(forget, TAPS_WITHIN);
        }
    }

    private void finish(boolean complete) {
        removeCallbacks(holding);
        removeCallbacks(forget);
        taps = 0;
        show(0);
        if (complete) {
            performHapticFeedback(HapticFeedbackConstants.CONFIRM);
            done.run();
        }
    }

    /** For a screen reader, a keyboard and the tests: the gesture is for fingers. */
    @Override
    public boolean performClick() {
        super.performClick();
        done.run();
        return true;
    }

    private void show(float progress) {
        if (this.progress != progress) {
            this.progress = progress;
            invalidate();
        }
    }

    float progress() {
        return progress;
    }

    private float knob() {
        return getHeight() - 12 * density;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float width = getWidth();
        float height = getHeight();
        float round = height / 2;
        boolean plain = gesture.equals(Answers.TAP);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(fill);
        paint.setAlpha(plain ? (isPressed() ? 200 : 255) : 70);
        canvas.drawRoundRect(0, 0, width, height, round, round, paint);
        paint.setAlpha(255);
        if (gesture.equals(Answers.SLIDE)) {
            float inset = 6 * density;
            float left = inset + progress * (width - knob() - 2 * inset);
            canvas.drawRoundRect(0, 0, left + knob() + inset, height, round, round, paint);
            paint.setColor(ink);
            float middle = left + knob() / 2;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.5f * density);
            paint.setStrokeCap(Paint.Cap.ROUND);
            float arrow = 5 * density;
            canvas.drawLine(middle - arrow, height / 2 - arrow, middle + arrow / 2, height / 2, paint);
            canvas.drawLine(middle - arrow, height / 2 + arrow, middle + arrow / 2, height / 2, paint);
            paint.setStyle(Paint.Style.FILL);
        } else if (!plain && progress > 0) {
            canvas.save();
            canvas.clipRect(0, 0, width * progress, height);
            canvas.drawRoundRect(0, 0, width, height, round, round, paint);
            canvas.restore();
        }
        paint.setColor(plain || (progress > 0.5f && !gesture.equals(Answers.SLIDE)) ? ink
                : getContext().getColor(R.color.text));
        paint.setTextSize(15 * density);
        float space = gesture.equals(Answers.SLIDE) ? knob() + 12 * density : 0;
        String text = android.text.TextUtils.ellipsize(label, new android.text.TextPaint(paint),
                width - space - 16 * density, android.text.TextUtils.TruncateAt.END).toString();
        boolean dots = gesture.equals(Answers.TAPS);
        float baseline = height / 2 - (paint.descent() + paint.ascent()) / 2 - (dots ? 5 * density : 0);
        canvas.drawText(text, space / 2 + width / 2, baseline, paint);
        if (dots) {
            float gap = 10 * density;
            for (int i = 0; i < TAPS; i++) {
                paint.setAlpha(i < Math.round(progress * TAPS) ? 255 : 90);
                canvas.drawCircle(width / 2 + (i - 1) * gap, height - 11 * density, 2.5f * density, paint);
            }
            paint.setAlpha(255);
        }
    }
}
