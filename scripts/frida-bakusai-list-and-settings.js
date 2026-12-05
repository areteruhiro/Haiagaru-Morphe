// Read-only network and UI checks in the isolated ChMate builds.
rpc.exports.test = mode => new Promise((resolve, reject) => Java.perform(() => {
    const app = Java.use('android.app.ActivityThread').currentApplication();
    const pkg = String(app.getPackageName());
    if (!/\.reporter(191|226|242)$/.test(pkg)) return reject(Error('Isolated ChMate required'));
    const root = 'app.morphe.extension.chmate.';
    const Gateway = Java.use(root + 'SiteBoardGateway');
    const H = Java.use(root + 'Haiagaru');
    const gateway = Gateway.get(app);
    const TextView = Java.use('android.widget.TextView');
    const Group = Java.use('android.view.ViewGroup');
    const Switch = Java.use('android.widget.Switch');
    function find(view, label) {
        if (TextView.class.isInstance(view) && String(Java.cast(view, TextView).getText()) === label) return view;
        if (!Group.class.isInstance(view)) return null;
        const group = Java.cast(view, Group);
        for (let i = 0; i < group.getChildCount(); i++) {
            const found = find(group.getChildAt(i), label);
            if (found) return found;
        }
        return null;
    }
    if (mode === 'settings') {
        Java.scheduleOnMainThread(() => {
            const checks = [];
            function check(value, label) { if (!value) throw Error(label); checks.push(label); }
            try {
                const expected = app.getResources().getIdentifier('haiagaru_response_select', 'drawable', pkg);
                const menus = Java.use(root + 'ResponseMenuSettings');
                check(expected !== 0 && menus.selectionIcon(app) === expected, 'selection resolves bundled checkbox vector');
                check(String(app.getDrawable(expected).getClass().getName()) === 'android.graphics.drawable.VectorDrawable',
                    'checkbox allocated as a vector');
                const activity = H.toolbarActivity(null);
                check(menus.icon(0x4847382) === expected, 'response toolbar catalog uses the same vector');
                const popupMenu = Java.use('android.widget.PopupMenu').$new(activity, activity.getWindow().getDecorView());
                const menu = popupMenu.getMenu();
                Java.use(root + 'ResponseMultiSelection').add(menu, 0x4847382, '選択', null);
                check(String(menu.findItem(0x4847382).getIcon().getClass().getName()) ===
                    'android.graphics.drawable.VectorDrawable', 'native menu item uses the vector');
                const page = H.settingsCategory(activity, 'ADVANCED');
                const login = find(page, '爆サイにログイン（Zauth）');
                const toggle = find(page, '爆サイのCookieをブロックする');
                check(login && toggle, 'both controls in Haiagaru network settings');
                const prefsField = Gateway.class.getDeclaredField('prefs');
                prefsField.setAccessible(true);
                const prefs = Java.cast(prefsField.get(gateway), Java.use('android.content.SharedPreferences'));
                const key = 'blockBakusaiCookies';
                const wasPresent = prefs.contains(key);
                const old = prefs.getBoolean(key, false);
                try {
                    Java.cast(toggle, Switch).setChecked(!old);
                    check(prefs.getBoolean(key, old) === !old, 'toggle updates gateway cookie policy');
                    const other = Java.use('android.widget.LinearLayout').$new(activity);
                    Java.use(root + 'SiteBoardSettingsActivity').addBakusaiControls(activity, other);
                    check(Java.cast(find(other, '爆サイのCookieをブロックする'), Switch).isChecked() === !old,
                        'both entries read the same stored setting');
                } finally {
                    if (wasPresent) prefs.edit().putBoolean(key, old).commit();
                    else prefs.edit().remove(key).commit();
                }
                resolve(checks);
            } catch (error) { reject(error); }
        });
        return;
    }
    const address = 'https://bakusai.com/thr_tl/acode=7/ctgid=148/bid=1548/';
    const showAt = Java.use('android.widget.PopupWindow').showAtLocation
        .overload('android.view.View', 'int', 'int', 'int');
    const dismiss = Java.use('android.widget.PopupWindow').dismiss.overload();
    const upstream = Java.use(root + 'SiteBoardGateway$HttpTransport').get.overload('java.lang.String');
    const send = Gateway.send.overload('java.net.Socket', 'int', 'java.lang.String', '[B');
    const result = { banner: null, dismissed: false, count: null };
    function unhook() { for (const method of [showAt, dismiss, upstream, send]) method.implementation = null; }
    function label(window) {
        const content = window.getContentView();
        return content && TextView.class.isInstance(content) ? String(Java.cast(content, TextView).getText()) : '';
    }
    showAt.implementation = function (anchor, gravity, x, y) {
        const text = label(this);
        if (text.includes('ゆっくり読み込みしています')) result.banner = text;
        return showAt.call(this, anchor, gravity, x, y);
    };
    dismiss.implementation = function () {
        if (label(this).includes('ゆっくり読み込みしています')) result.dismissed = true;
        return dismiss.call(this);
    };
    upstream.implementation = function (url) {
        if (String(url).includes('/ctgid=148/bid=1548/')) Java.use('java.lang.Thread').sleep(1800);
        return upstream.call(this, url);
    };
    send.implementation = function (socket, status, type, bytes) {
        if (status === 200 && String(type).includes('Shift_JIS')) {
            const text = String(Java.use('java.lang.String').$new(bytes, 'windows-31j'));
            if (/\.dat<>/.test(text)) result.count = text.trim().split('\n').length;
        }
        return send.call(this, socket, status, type, bytes);
    };
    Java.scheduleOnMainThread(() => {
        try {
            const key = gateway.register(address, '奈良天気・災害');
            gateway.boardEnabled.overload('java.lang.String', 'boolean').call(gateway, key, true);
            const local = gateway.nativeUrl(key, null);
            const intent = Java.use('android.content.Intent').$new('android.intent.action.VIEW',
                Java.use('android.net.Uri').parse(local));
            intent.setClassName(pkg, 'jp.syoboi.a2chMate.activity.ThreadListActivity');
            intent.addFlags(0x10000000);
            app.startActivity(intent);
            setTimeout(() => Java.perform(() => {
                unhook();
                if (!result.banner || !result.dismissed || !result.count) return reject(Error(JSON.stringify(result)));
                resolve(result);
            }), 11000);
        } catch (error) { unhook(); reject(error); }
    });
}));
