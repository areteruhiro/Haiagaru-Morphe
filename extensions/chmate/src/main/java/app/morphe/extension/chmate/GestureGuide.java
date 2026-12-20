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
import android.graphics.drawable.GradientDrawable;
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
    private static final String LEGACY_KEY = "showGestureGuide";
    static final String INPUT_KEY = "showGestureGuideInput";
    static final String CANDIDATES_KEY = "showGestureGuideCandidates";
    static final String MIN_DIRECTIONS_KEY = "gestureGuideMinDirections";
    static final int DEFAULT_MIN_DIRECTIONS = 2;
    static final int MAX_DIRECTIONS = 9;
    private static final String ALIAS_PREFIX = "haiagaru.multiGesture.";
    private static final Map<View, State> STATES = new WeakHashMap<>();
    private static final int MAX_CHOICES = 4;
    private static final long HOLD_MS = 350;
    private static final long PIN_MS = 5000;
    private static final Map<View, PointF> STARTS = new WeakHashMap<>();
    private static final ThreadLocal<Integer> SELECTED_CODE = new ThreadLocal<>();
    private static Method formatter;
    private static Method lookup;
    private static final Map<Class<?>, List<Field>> REGISTRY_KEYS = new java.util.HashMap<>();

    private GestureGuide() {}

    static boolean enabled(SharedPreferences prefs, String key) {
        return prefs.getBoolean(key, prefs.getBoolean(LEGACY_KEY, false));
    }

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
        long choicesSince;
        String directions = "";
        boolean selecting;
        boolean pinned;
        boolean dispatchPending;
        boolean drawnThisFrame;
        PopupWindow popup;
        int pressed = -1;
        PointF start, end;
        int highlighted = -1;
        float previousY = Float.NaN;
    }

    public static void draw(View view, Canvas canvas, int code, Object registry) {
        SharedPreferences prefs = SettingsProfiles.prefs(view.getContext());
        boolean input = enabled(prefs, INPUT_KEY);
        boolean candidates = enabled(prefs, CANDIDATES_KEY);
        if (!input && !candidates) {
            STATES.remove(view);
            return;
        }
        State state = STATES.get(view);
        if (state != null && state.pinned && candidates) return;
        if (code == 0 || registry == null || view.getWidth() == 0) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        if (state == null || state.pinned) {
            state = new State();
            state.start = STARTS.get(view);
            STATES.put(view, state);
        }
        if (state.code != code) {
            String directions = label(view, code);
            if (directions.isEmpty()) return;
            // Preserve the shown choices while the final upward motion is selecting one.
            if (!state.selecting) {
                List<Choice> next = candidates ? choices(view, registry, directions) : new ArrayList<>();
                if (!next.isEmpty() || !readyToPin(state)) {
                    if (!sameChoices(state.choices, next)) state.choicesSince = now;
                    state.choices = next;
                }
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
        int count = candidates ? state.choices.size() : 0;
        state.tileWidth = count == 0 ? 0 : width / count;
        state.area.set(left, top, left + width, count == 0 ? top : top + row);
        if (count > 0) {
            drawTiles(view, canvas, state);
            state.drawnThisFrame = true;
        }
        if (!input) return;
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

    public static void drawPinned(View view, Canvas canvas) {
        State state = STATES.get(view);
        if (state == null) return;
        if (!state.drawnThisFrame && (state.pinned || readyToPin(state))
                && (state.popup == null || !state.popup.isShowing())
                && enabled(SettingsProfiles.prefs(view.getContext()), CANDIDATES_KEY)) {
            drawTiles(view, canvas, state);
        }
        state.drawnThisFrame = false;
    }

    private static boolean sameChoices(List<Choice> before, List<Choice> after) {
        if (before.size() != after.size()) return false;
        for (int i = 0; i < before.size(); i++) {
            Choice left = before.get(i), right = after.get(i);
            if (left.code != right.code || !left.directions.equals(right.directions)) return false;
        }
        return true;
    }

    private static void drawTiles(View view, Canvas canvas, State state) {
        float density = view.getResources().getDisplayMetrics().density;
        float fontDensity = view.getResources().getDisplayMetrics().scaledDensity;
        float left = state.area.left, top = state.area.top, row = state.area.height();
        float radius = 8 * density;
        int count = state.choices.size();
        for (int i = 0; i < count; i++) {
            Choice choice = state.choices.get(i);
            float x = left + i * state.tileWidth;
            float right = x + state.tileWidth - 4 * density;
            state.paint.setColor(i == state.highlighted || i == state.pressed ? 0xf0254567 : 0xee252525);
            canvas.drawRoundRect(x, top, right, top + row, radius, radius, state.paint);
            state.paint.setColor(0xffffffff);
            state.paint.setStrokeWidth(density);
            state.paint.setStyle(Paint.Style.STROKE);
            canvas.drawRoundRect(x, top, right, top + row, radius, radius, state.paint);
            state.paint.setStyle(Paint.Style.FILL);
            state.paint.setTextAlign(Paint.Align.CENTER);
            state.paint.setTextSize(12 * fontDensity);
            drawLine(canvas, state.paint, choice.name, (x + right) / 2, top + row * .33f, right - x - 6 * density);
            state.paint.setTextSize(15 * fontDensity);
            drawLine(canvas, state.paint, choice.directions, (x + right) / 2, top + row * .72f, right - x - 6 * density);
        }
    }

    private static void drawLine(Canvas canvas, Paint paint, String value, float x, float y, float width) {
        String line = android.text.TextUtils.ellipsize(value, new android.text.TextPaint(paint),
                Math.max(0, width), android.text.TextUtils.TruncateAt.END).toString();
        canvas.drawText(line, x, y - (paint.ascent() + paint.descent()) / 2, paint);
    }

    public static int complete(View view, int code, PointF start, PointF end) {
        State state = STATES.get(view);
        if (state == null) return code;
        if (!enabled(SettingsProfiles.prefs(view.getContext()), CANDIDATES_KEY)) {
            clear(view);
            return code;
        }
        if (state.dispatchPending) return -1;
        if (!state.pinned && state.selecting && state.highlighted >= 0 && state.highlighted < state.choices.size()) {
            int selected = state.choices.get(state.highlighted).code;
            state.start = start;
            state.end = end;
            clear(view);
            view.post(() -> dispatch(view, state, selected));
            return -1;
        }
        if (!state.pinned && !hasChoices(state)) {
            STATES.remove(view);
            return code;
        }
        if (start != null) state.start = new PointF(start.x, start.y);
        if (end != null) state.end = new PointF(end.x, end.y);
        pin(view, state);
        return -1;
    }

    private static boolean readyToPin(State state) {
        return hasChoices(state) && SystemClock.uptimeMillis() - state.choicesSince >= HOLD_MS;
    }

    private static boolean hasChoices(State state) {
        return !state.choices.isEmpty() && !state.area.isEmpty();
    }
    private static void pin(View view, State state) {
        if (state.pinned) return;
        state.pinned = true;
        state.highlighted = -1;
        view.invalidate();
        view.post(() -> showPinned(view, state));
    }

    private static void showPinned(View view, State state) {
        if (STATES.get(view) != state || !view.isAttachedToWindow()) return;
        float density = view.getResources().getDisplayMetrics().density;
        LinearLayout row = new LinearLayout(view.getContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        PopupWindow popup = new PopupWindow(row, Math.round(state.area.width()),
                Math.round(state.area.height()), false);
        state.popup = popup;
        popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        popup.setTouchable(true);
        popup.setOutsideTouchable(true);
        popup.setElevation(2 * density);
        for (Choice choice : state.choices) {
            TextView tile = new TextView(view.getContext());
            tile.setText(choice.name + "\n" + choice.directions);
            tile.setTextColor(0xffffffff);
            tile.setTextSize(12);
            tile.setGravity(Gravity.CENTER);
            tile.setMaxLines(2);
            tile.setEllipsize(android.text.TextUtils.TruncateAt.END);
            GradientDrawable background = new GradientDrawable();
            background.setColor(0xee252525);
            background.setCornerRadius(8 * density);
            background.setStroke(Math.max(1, Math.round(density)), 0xffffffff);
            tile.setBackground(background);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1);
            params.rightMargin = Math.round(4 * density);
            row.addView(tile, params);
            tile.setOnClickListener(clicked -> {
                clear(view);
                view.post(() -> dispatch(view, state, choice.code));
            });
        }
        popup.setOnDismissListener(() -> {
            if (STATES.get(view) == state) {
                STATES.remove(view);
                view.invalidate();
            }
        });
        int[] location = new int[2];
        view.getLocationInWindow(location);
        try {
            popup.showAtLocation(view, Gravity.TOP | Gravity.LEFT,
                    location[0] + Math.round(state.area.left), location[1] + Math.round(state.area.top));
            view.postDelayed(() -> { if (popup.isShowing()) popup.dismiss(); }, PIN_MS);
        } catch (RuntimeException unavailable) {
            clear(view);
        }
    }

    private static void clear(View view) {
        State state = STATES.remove(view);
        if (state != null && state.popup != null) state.popup.dismiss();
        view.invalidate();
    }

    private static int tileAt(State state, float x, float y) {
        if (!state.area.contains(x, y) || state.tileWidth <= 0) return -1;
        return Math.min(state.choices.size() - 1, (int) ((x - state.area.left) / state.tileWidth));
    }

    private static void dispatch(View view, State state, int code) {
        if (!view.isAttachedToWindow()) return;
        PointF start = state.start == null ? new PointF(view.getWidth() / 2f, view.getHeight() / 2f) : state.start;
        PointF end = state.end == null ? start : state.end;
        try {
            if (NgEditGesture.onGesture(view, code, start)) return;
            for (Class<?> type = view.getClass(); type != null; type = type.getSuperclass()) {
                Method method;
                try {
                    method = type.getDeclaredMethod(completionName(), int.class, PointF.class, PointF.class);
                } catch (NoSuchMethodException inherited) {
                    continue;
                }
                method.setAccessible(true);
                SELECTED_CODE.set(code);
                try {
                    method.invoke(view, code, start, end);
                } finally {
                    SELECTED_CODE.remove();
                }
                return;
            }
        } catch (ReflectiveOperationException | RuntimeException error) {
            android.util.Log.w("Haiagaru", "Could not run selected gesture", error);
        }
    }

    public static int lookupCode(int recognized) {
        Integer selected = SELECTED_CODE.get();
        return selected == null ? recognized : selected;
    }

    public static boolean touch(View view, MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN
                && enabled(SettingsProfiles.prefs(view.getContext()), CANDIDATES_KEY))
            STARTS.put(view, new PointF(event.getX(), event.getY()));
        State state = STATES.get(view);
        if (state == null) return false;
        boolean candidates = enabled(SettingsProfiles.prefs(view.getContext()), CANDIDATES_KEY);
        if (state.pinned && candidates
                && (action == MotionEvent.ACTION_CANCEL || event.getPointerCount() != 1)) {
            boolean captured = state.pressed >= 0;
            state.pressed = -1;
            view.invalidate();
            return captured;
        }
        if (action == MotionEvent.ACTION_CANCEL && candidates && hasChoices(state)) {
            pin(view, state);
            return false;
        }
        if (action == MotionEvent.ACTION_CANCEL || event.getPointerCount() != 1 || !candidates) {
            boolean captured = state.pinned && state.pressed >= 0;
            if (state.pinned || action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_DOWN
                    || event.getPointerCount() != 1) clear(view);
            return captured;
        }
        float x = event.getX(), y = event.getY();
        int tile = tileAt(state, x, y);
        if (state.pinned) {
            if (action == MotionEvent.ACTION_DOWN) {
                if (tile < 0) {
                    clear(view);
                    return false;
                }
                state.pressed = tile;
                view.invalidate();
                return true;
            }
            if (state.pressed < 0) return false;
            if (action == MotionEvent.ACTION_UP) {
                int picked = state.pressed;
                if (tile == picked) {
                    clear(view);
                    dispatch(view, state, state.choices.get(picked).code);
                } else {
                    state.pressed = -1;
                    view.invalidate();
                }
            }
            return true;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            clear(view);
            return false;
        }
        if (action == MotionEvent.ACTION_MOVE && tile >= 0 && state.previousY >= state.area.bottom)
            state.selecting = true;
        state.previousY = y;
        int next = state.selecting ? tile : -1;
        if (next != state.highlighted) {
            state.highlighted = next;
            view.invalidate();
        }
        if (action == MotionEvent.ACTION_UP && hasChoices(state)) {
            state.end = new PointF(x, y);
            if (next >= 0) {
                int selected = state.choices.get(next).code;
                state.dispatchPending = true;
                view.post(() -> {
                    if (STATES.get(view) != state) return;
                    clear(view);
                    dispatch(view, state, selected);
                });
            } else {
                pin(view, state);
            }
        }
        return false;
    }

    private static List<Choice> choices(View view, Object registry, String prefix) {
        List<Choice> result = new ArrayList<>();
        int minDirections = SettingsProfiles.prefs(view.getContext())
                .getInt(MIN_DIRECTIONS_KEY, DEFAULT_MIN_DIRECTIONS);
        if (prefix.length() < Math.max(1, Math.min(MAX_DIRECTIONS, minDirections))) return result;
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(view.getContext());
        Map<String, ?> stored = prefs.getAll();
        Set<String> names = new HashSet<>();
        // ChMate can install default actions without writing any preference value.
        for (int code : nativeCodes(registry)) {
            String directions = label(view, code);
            if (!directions.startsWith(prefix)) continue;
            String name = actionName(registry, code);
            if (name.isEmpty() || !names.add(name)) continue;
            result.add(new Choice(code, name, directions));
        }
        for (Map.Entry<String, ?> entry : new java.util.TreeMap<>(stored).entrySet()) {
            String key = entry.getKey();
            if (!(key.startsWith("gesture") || key.startsWith("haiagaruGesture")) || "gestureLength".equals(key)
                    || !(entry.getValue() instanceof Integer)) continue;
            int primary = (Integer) entry.getValue();
            if (primary == 0) continue;
            String name = key.startsWith("haiagaruGesture")
                    ? NgEditGesture.actionLabel(view, primary, key) : actionName(registry, primary);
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
                result.add(new Choice(match, name, label(view, match)));
            }
        }
        result.sort(java.util.Comparator.comparingInt(choice -> choice.directions.length()));
        if (result.size() > MAX_CHOICES) return new ArrayList<>(result.subList(0, MAX_CHOICES));
        return result;
    }

    private static Set<Integer> nativeCodes(Object registry) {
        Set<Integer> keys = new java.util.LinkedHashSet<>();
        if (registry instanceof android.util.SparseArray) {
            android.util.SparseArray<?> table = (android.util.SparseArray<?>) registry;
            for (int i = 0; i < Math.min(table.size(), 256); i++) keys.add(table.keyAt(i));
            return keys;
        }
        List<Field> fields = REGISTRY_KEYS.get(registry.getClass());
        if (fields == null) {
            fields = new ArrayList<>();
            for (Class<?> type = registry.getClass(); type != null; type = type.getSuperclass()) {
                for (Field field : type.getDeclaredFields()) {
                    if (field.getType() == int[].class && !java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                        field.setAccessible(true);
                        fields.add(field);
                    }
                }
            }
            REGISTRY_KEYS.put(registry.getClass(), fields);
        }
        for (Field field : fields) {
            try {
                int[] values = (int[]) field.get(registry);
                if (values == null) continue;
                for (int i = 0; i < Math.min(values.length, 256); i++) {
                    if (values[i] > 0) keys.add(values[i]);
                }
            } catch (IllegalAccessException | RuntimeException ignored) {}
        }
        return keys;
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
