package app.morphe.extension.chmate;

import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PointF;
import android.graphics.RectF;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.view.MotionEvent;
import android.view.View;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/** Displays the native sequence and offers only actions available in the current layout. */
public final class GestureGuide {
    static final String KEY = "showGestureGuide";
    static final String MIN_DIRECTIONS_KEY = "gestureGuideMinDirections";
    static final int DEFAULT_MIN_DIRECTIONS = 2;
    static final int MAX_DIRECTIONS = 9;
    private static final String ALIAS_PREFIX = "haiagaru.multiGesture.";
    private static final Map<View, State> STATES = new WeakHashMap<>();
    private static final int MAX_CHOICES = 4;
    private static final long HOLD_MS = 350;
    private static final long TAP_WINDOW_MS = 4_000;
    private static Method formatter;
    private static Method lookup;

    private GestureGuide() {}

    // Bound to the native implementations by the version-specific gesture patch.
    private static String formatterType() { return ""; }
    private static String formatterName() { return ""; }
    private static String lookupName() { return ""; }
    private static String completionName() { return ""; }

    private static final class Choice {
        final int code;
        final String name;
        final String directions;

        Choice(int code, String name, String directions) {
            this.code = code;
            this.name = name;
            this.directions = directions;
        }
    }

    private static final class State {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF area = new RectF();
        List<Choice> choices = new ArrayList<>();
        int code;
        float tileWidth;
        long renderedAt;
        long choicesSince;
        String directions = "";
        boolean selecting;
        int highlighted = -1;
        float previousY = Float.NaN;
    }

    public static void draw(View view, Canvas canvas, int code, Object registry) {
        if (!SettingsProfiles.prefs(view.getContext()).getBoolean(KEY, false)) return;
        if (code == 0 || registry == null || view.getWidth() == 0) {
            STATES.remove(view);
            return;
        }
        State state = STATES.get(view);
        long now = SystemClock.uptimeMillis();
        if (state == null || now - state.renderedAt > 650) {
            state = new State();
            STATES.put(view, state);
        }
        state.renderedAt = now;
        if (state.code != code) {
            String directions = label(view, code);
            if (directions.isEmpty()) return;
            // Preserve the shown choices while the final upward motion is selecting one.
            if (!state.selecting) {
                state.choices = choices(view, registry, directions);
                state.choicesSince = now;
            }
            state.code = code;
            state.directions = directions;
        }
        if (state.directions.isEmpty()) return;
        float density = view.getResources().getDisplayMetrics().density;
        float fontDensity = view.getResources().getDisplayMetrics().scaledDensity;
        float pad = 12 * density;
        float row = Math.max(58 * density, 36 * fontDensity);
        float width = Math.min(view.getWidth() - pad * 2, 480 * density);
        if (width <= pad * 2) return;
        float left = (view.getWidth() - width) / 2;
        float top = view.getHeight() * 0.53f;
        int count = state.choices.size();
        state.tileWidth = count == 0 ? 0 : width / count;
        state.area.set(left, top, left + width, count == 0 ? top : top + row);
        for (int i = 0; i < count; i++) {
            Choice choice = state.choices.get(i);
            float x = left + i * state.tileWidth;
            float right = x + state.tileWidth - 4 * density;
            state.paint.setColor(i == state.highlighted ? 0xf0254567 : 0xee252525);
            canvas.drawRect(x, top, right, top + row, state.paint);
            state.paint.setColor(0xffffffff);
            state.paint.setStrokeWidth(density);
            state.paint.setStyle(Paint.Style.STROKE);
            canvas.drawRect(x, top, right, top + row, state.paint);
            state.paint.setStyle(Paint.Style.FILL);
            state.paint.setTextAlign(Paint.Align.CENTER);
            state.paint.setTextSize(12 * fontDensity);
            drawLine(canvas, state.paint, choice.name, (x + right) / 2, top + row * .33f, right - x - 6 * density);
            state.paint.setTextSize(15 * fontDensity);
            drawLine(canvas, state.paint, choice.directions, (x + right) / 2, top + row * .72f, right - x - 6 * density);
        }
        float arrowY = Math.min(view.getHeight() - pad, state.area.bottom + row);
        state.paint.setTextSize(23 * fontDensity);
        state.paint.setTextAlign(Paint.Align.CENTER);
        float center = view.getWidth() / 2f;
        float half = state.paint.measureText(state.directions) / 2 + pad;
        state.paint.setColor(0xee202020);
        canvas.drawRoundRect(center - half, arrowY - row, center + half, arrowY,
                pad, pad, state.paint);
        state.paint.setColor(0xffffffff);
        canvas.drawText(state.directions, center, arrowY - (row + state.paint.ascent() + state.paint.descent()) / 2, state.paint);
    }

    private static void drawLine(Canvas canvas, Paint paint, String value, float x, float y, float width) {
        String line = android.text.TextUtils.ellipsize(value, new android.text.TextPaint(paint),
                Math.max(0, width), android.text.TextUtils.TruncateAt.END).toString();
        canvas.drawText(line, x, y - (paint.ascent() + paint.descent()) / 2, paint);
    }

    public static int complete(View view, int code, PointF start, PointF end) {
        State state = STATES.remove(view);
        if (state == null || !SettingsProfiles.prefs(view.getContext()).getBoolean(KEY, false)) return code;
        if (state.selecting && state.highlighted >= 0 && state.highlighted < state.choices.size())
            return state.choices.get(state.highlighted).code;
        if (!readyToPin(state)) return code;
        PointF origin = start == null ? new PointF() : new PointF(start.x, start.y);
        PointF release = end == null ? origin : new PointF(end.x, end.y);
        view.post(() -> showPinned(view, state, origin, release));
        return -1;
    }

    private static boolean readyToPin(State state) {
        return !state.choices.isEmpty() && !state.area.isEmpty()
                && SystemClock.uptimeMillis() - state.choicesSince >= HOLD_MS;
    }

    private static void showPinned(View view, State state, PointF start, PointF end) {
        if (!view.isAttachedToWindow() || !view.isShown()
                || !SettingsProfiles.prefs(view.getContext()).getBoolean(KEY, false)) return;
        LinearLayout tiles = new LinearLayout(view.getContext());
        tiles.setOrientation(LinearLayout.HORIZONTAL);
        float density = view.getResources().getDisplayMetrics().density;
        int gap = Math.round(4 * density);
        PopupWindow popup = new PopupWindow(tiles, Math.round(state.area.width()), Math.round(state.area.height()), true);
        popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
        popup.setOutsideTouchable(true);
        for (Choice choice : state.choices) {
            LinearLayout button = new LinearLayout(view.getContext());
            button.setOrientation(LinearLayout.VERTICAL);
            button.setContentDescription(choice.name + " " + choice.directions);
            button.setGravity(Gravity.CENTER);
            button.addView(tileLine(view, choice.name, 12), new LinearLayout.LayoutParams(-1, -2));
            button.addView(tileLine(view, choice.directions, 15), new LinearLayout.LayoutParams(-1, -2));
            android.graphics.drawable.GradientDrawable border = new android.graphics.drawable.GradientDrawable();
            border.setColor(0xff252525);
            border.setStroke(Math.max(1, Math.round(density)), 0xffeeeeee);
            button.setBackground(border);
            LinearLayout.LayoutParams tile = new LinearLayout.LayoutParams(0, -1, 1f);
            tile.rightMargin = gap;
            tiles.addView(button, tile);
            button.setOnClickListener(clicked -> {
                popup.dismiss();
                if (!view.isAttachedToWindow()) return;
                try {
                    Method method = view.getClass().getDeclaredMethod(completionName(), int.class, PointF.class, PointF.class);
                    method.setAccessible(true);
                    method.invoke(view, choice.code, start, end);
                } catch (ReflectiveOperationException | RuntimeException error) {
                    android.util.Log.w("Haiagaru", "Could not run selected gesture", error);
                }
            });
        }
        int[] window = new int[2];
        view.getLocationInWindow(window);
        popup.showAtLocation(view, Gravity.TOP | Gravity.LEFT,
                window[0] + Math.round(state.area.left), window[1] + Math.round(state.area.top));
        Runnable expire = popup::dismiss;
        popup.setOnDismissListener(() -> view.removeCallbacks(expire));
        view.postDelayed(expire, TAP_WINDOW_MS);
    }

    private static TextView tileLine(View view, String text, float size) {
        TextView label = new TextView(view.getContext());
        label.setText(text);
        label.setTextColor(0xffffffff);
        label.setTextSize(size);
        label.setGravity(Gravity.CENTER);
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return label;
    }

    public static void touch(View view, MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_CANCEL
                || event.getPointerCount() != 1) {
            STATES.remove(view);
            return;
        }
        State state = STATES.get(view);
        if (state == null || !SettingsProfiles.prefs(view.getContext()).getBoolean(KEY, false)) return;
        float x = event.getX(), y = event.getY();
        boolean inside = state.area.contains(x, y);
        if (action == MotionEvent.ACTION_MOVE && inside && state.previousY >= state.area.bottom) {
            state.selecting = true;
        }
        state.previousY = y;
        int next = state.selecting && inside && state.tileWidth > 0
                ? (int) ((x - state.area.left) / state.tileWidth) : -1;
        if (next != state.highlighted) {
            state.highlighted = next;
            view.invalidate();
        }
        if (action == MotionEvent.ACTION_UP && readyToPin(state)) {
            // Some incomplete gestures never reach the native completion callback.
            view.post(() -> {
                if (STATES.get(view) != state) return;
                STATES.remove(view);
                PointF release = new PointF(x, y);
                showPinned(view, state, release, release);
            });
        }
    }

    private static List<Choice> choices(View view, Object registry, String prefix) {
        List<Choice> result = new ArrayList<>();
        int minDirections = SettingsProfiles.prefs(view.getContext())
                .getInt(MIN_DIRECTIONS_KEY, DEFAULT_MIN_DIRECTIONS);
        if (prefix.length() < Math.max(1, Math.min(MAX_DIRECTIONS, minDirections))) return result;
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(view.getContext());
        Map<String, ?> stored = prefs.getAll();
        Set<String> names = new HashSet<>();
        for (Map.Entry<String, ?> entry : new java.util.TreeMap<>(stored).entrySet()) {
            String key = entry.getKey();
            if (!key.startsWith("gesture") || "gestureLength".equals(key)
                    || !(entry.getValue() instanceof Integer)) continue;
            int primary = (Integer) entry.getValue();
            if (primary == 0) continue;
            String name = actionName(registry, primary);
            if (name.isEmpty() || names.contains(name)) continue;
            int match = label(view, primary).startsWith(prefix) ? primary : 0;
            Object aliases = stored.get(ALIAS_PREFIX + key);
            if (match == 0 && aliases instanceof Set) {
                for (Object alias : (Set<?>) aliases) {
                    try {
                        int code = Integer.parseInt(String.valueOf(alias));
                        if (label(view, code).startsWith(prefix)) { match = code; break; }
                    } catch (NumberFormatException ignored) {}
                }
            }
            if (match != 0) {
                names.add(name);
                result.add(new Choice(primary, name, label(view, match)));
                if (result.size() == MAX_CHOICES) break;
            }
        }
        return result;
    }

    private static String label(View view, int code) {
        try {
            if (formatter == null) {
                Class<?> owner = Class.forName(formatterType(), false, view.getContext().getClassLoader());
                formatter = owner.getDeclaredMethod(formatterName(), int.class);
                formatter.setAccessible(true);
            }
            Object text = formatter.invoke(null, code);
            return text instanceof String ? ((String) text).replaceAll("[^←↑→↓↖↗↘↙]", "") : "";
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return "";
        }
    }

    private static String actionName(Object registry, int code) {
        try {
            if (lookup == null || !lookup.getDeclaringClass().isInstance(registry)) {
                lookup = registry.getClass().getMethod(lookupName(), int.class);
                lookup.setAccessible(true);
            }
            Object action = lookup.invoke(registry, code);
            if (action != null) {
                for (Field field : action.getClass().getDeclaredFields()) {
                    if (field.getType() != String.class) continue;
                    field.setAccessible(true);
                    Object name = field.get(action);
                    if (name instanceof String) return (String) name;
                }
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {}
        return "";
    }
}
