// Run from the HOME screen of an isolated settingsdirectreview APK.
// The companion runner taps the actual ChMate settings row via accessibility.
const STOCK = 'jp.syoboi.a2chMate.activity.SettingActivity';
const HAIAGARU = 'app.morphe.extension.chmate.HaiagaruSettingsActivity';
const PREFS = 'haiagaru.settings.appearance';
let routes = [];
let observer;

function onMain(action) {
    return new Promise((resolve, reject) => Java.perform(() => Java.scheduleOnMainThread(() => {
        try { resolve(action(Java.use('android.app.ActivityThread').currentApplication())); }
        catch (error) { reject(error); }
    })));
}

rpc.exports = {
    open(renderer) {
        return onMain(app => {
            const pkg = String(app.getPackageName());
            if (!/\.settingsdirectreview(191|226|242)$/.test(pkg)) throw Error('Isolated APK required');
            if (!['chmate', 'haiagaru'].includes(renderer)) throw Error('Invalid renderer');
            if (!observer) {
                const callbacks = Java.use('android.app.Application$ActivityLifecycleCallbacks');
                const methods = {};
                for (const method of callbacks.class.getMethods()) {
                    const name = String(method.getName());
                    if (!/^onActivity/.test(name)) continue;
                    if (name === 'onActivityCreated' || name === 'onActivityResumed') {
                        methods[name] = a => { routes.push([
                            name === 'onActivityCreated' ? 'created' : 'resumed', String(a.getClass().getName())
                        ]); };
                    } else methods[name] = () => {};
                }
                observer = Java.retain(Java.registerClass({
                    name: 'app.haiagaru.tests.SettingsRouteObserver',
                    implements: [callbacks],
                    methods
                }).$new());
                app.registerActivityLifecycleCallbacks(observer);
            }
            const intent = Java.use('android.content.Intent').$new();
            intent.setClassName(pkg, STOCK);
            intent.addFlags(0x10000000);
            app.getSharedPreferences('haiagaru.settings-introduction', 0).edit()
                .putBoolean('automaticBackupOfferedV1', true).putBoolean('supportOffered', true).apply();
            app.getSharedPreferences('haiagaru_crash_reporting', 0).edit().putLong('consent_at', -1).apply();
            app.getSharedPreferences('io.github.areteruhiro.chmate.haiagaru.ui-config', 0).edit()
                .putBoolean('minimalSetupPromptV1', true).apply();
            app.getSharedPreferences(PREFS, 0).edit().putString('renderer', renderer).apply();
            app.startActivity(intent);
        });
    },
    stock() {
        return onMain(app => app.getSharedPreferences(PREFS, 0).edit()
            .putString('renderer', 'chmate').apply());
    },
    clear() { return onMain(() => { routes = []; }); },
    dispose() {
        return onMain(app => {
            if (observer) {
                app.unregisterActivityLifecycleCallbacks(observer);
                observer.$dispose();
                observer = null;
            }
        });
    },
    assertdirect() {
        if (!routes.some(([event, name]) => event === 'resumed' && name === HAIAGARU)
            || routes.filter(([event, name]) => event === 'created' && name === STOCK).length > 1)
            throw Error(JSON.stringify(routes));
        return routes;
    },
    assertstock() {
        if (routes.some(([, name]) => name === HAIAGARU)) throw Error(JSON.stringify(routes));
        return routes;
    }
};
