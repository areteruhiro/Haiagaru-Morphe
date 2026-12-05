// Exercise the native 242 response and both automatic reveal paths after selection startup.
rpc.exports.test = function (mode) {
    return new Promise((resolve, reject) => Java.perform(() => Java.scheduleOnMainThread(() => {
        const classes = Java.use('android.app.ActivityThread');
        const haiagaru = Java.use('app.morphe.extension.chmate.Haiagaru');
        const guard = Java.use('app.morphe.extension.chmate.CardTextSelection');
        const viewType = Java.use('android.view.View');
        const groupType = Java.use('android.view.ViewGroup');
        const bodyType = Java.use('o.zzbhr');
        const recyclerType = Java.use('androidx.recyclerview.widget.RecyclerView');
        const selection = Java.use('android.text.Selection');
        const spans = Java.use('android.text.Spannable');
        const rect = Java.use('android.graphics.Rect');
        const clock = Java.use('android.os.SystemClock');
        const motion = Java.use('android.view.MotionEvent');
        const checks = [];
        let body, row, recycler, originalHeight, originalSelectable;

        function check(value, detail) {
            if (!value) throw new Error(detail);
            checks.push(detail);
        }
        function find(view) {
            if (!view || !view.isShown()) return null;
            if (bodyType.class.isInstance(view)) {
                const text = Java.cast(view, bodyType);
                if (text.getText().length() > 40) return text;
            }
            if (groupType.class.isInstance(view)) {
                const group = Java.cast(view, groupType);
                for (let i = 0; i < group.getChildCount(); i++) {
                    const match = find(group.getChildAt(i));
                    if (match !== null) return match;
                }
            }
            return null;
        }
        function cleanup() {
            if (originalHeight === undefined) return;
            const params = body.getLayoutParams();
            params.height.value = originalHeight;
            body.setLayoutParams(params);
            body.setTextIsSelectable(originalSelectable);
        }
        function after(ms, next) {
            setTimeout(() => Java.perform(() => Java.scheduleOnMainThread(() => {
                try { next(); } catch (error) { cleanup(); reject(error); }
            })), ms);
        }

        try {
            const app = classes.currentApplication();
            const activity = haiagaru.toolbarActivity(null);
            check(String(app.getPackageName()).endsWith('.reporter242'), 'isolated 242');
            check(String(activity.getClass().getName()).endsWith('.ResListActivity'), 'native reader');
            body = Java.retain(find(activity.getWindow().getDecorView()));
            row = Java.retain(Java.cast(body, viewType));
            while (!recyclerType.class.isInstance(row.getParent())) {
                row = Java.retain(Java.cast(row.getParent(), viewType));
            }
            recycler = Java.retain(Java.cast(row.getParent(), recyclerType));
            const params = body.getLayoutParams();
            originalHeight = params.height.value;
            originalSelectable = body.isTextSelectable();
            params.height.value = recycler.getHeight() + 300;
            body.setLayoutParams(params);
            after(220, () => {
                check(body.getHeight() > recycler.getHeight(), 'tall response simulates cards or video thumbnails');
                const touch = bodyType.class.getDeclaredField('c');
                touch.setAccessible(true);
                const now = clock.uptimeMillis();
                const event = motion.obtain(now, now, 0, 40, 12, 0);
                touch.set(body, event);
                try { bodyType.d.overload().call(body); } finally { touch.set(body, null); event.recycle(); }
                const text = Java.retain(Java.cast(body.getText(), spans));
                if (!body.hasSelection()) selection.setSelection(text, 1, 3);
                after(550, () => {
                    selection.setSelection(text, 1, 18); // Drag a selection handle after startup.
                    check(body.getSelectionEnd() === 18, 'selection range can expand');
                    const guarded = guard.suppressScroll(body);
                    if (mode === 'baseline') {
                        check(!guarded, 'old guard expires with selection still active');
                        cleanup();
                        resolve(checks);
                        return;
                    }
                    check(guarded, 'extended selection stays protected');
                    check(body.findFocus() !== null, 'body retains focus');
                    const top = row.getTop();
                    const reveal = rect.$new(0, row.getHeight() - 40, 40, row.getHeight() - 10);
                    check(!recycler.requestChildRectangleOnScreen(row, reveal, true), 'parent rectangle reveal blocked');
                    recycler.requestChildOnScreen.overload('android.view.View', 'android.view.View').call(recycler, row, body);
                    after(150, () => {
                        check(row.getTop() === top, 'selected response stayed in place');
                        selection.removeSelection(text);
                        check(!guard.suppressScroll(body), 'general scrolling restored when selection ends');
                        cleanup();
                        resolve(checks);
                    });
                });
            });
        } catch (error) { cleanup(); reject(error); }
    })));
};
