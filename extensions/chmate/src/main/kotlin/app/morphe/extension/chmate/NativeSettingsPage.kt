package app.morphe.extension.chmate

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import java.util.Locale

/** Bridges the stock preference index with Haiagaru's existing setting editors. */
object NativeSettingsPage {
    private const val STOCK = "jp.syoboi.a2chMate.activity.SettingActivity"
    private const val XML = "haiagaru_settings_index"
    private const val PREFIX = "haiagaru.settings."
    private const val CONTENT = PREFIX + "content"
    const val SEARCH = PREFIX + "nativeSearch"
    private const val CATEGORY = PREFIX + "category"
    private const val HIGHLIGHT = PREFIX + "highlight"

    @JvmStatic
    fun indexResource(context: Context): Int = context.resources.getIdentifier(XML, "xml", context.packageName)

    @JvmStatic
    fun indexIntent(activity: Activity): Intent = Intent().setClassName(activity, STOCK)
        .putExtra("preferenceXml", indexResource(activity))

    @JvmStatic
    fun categoryIntent(activity: Activity, source: String, label: String): Intent =
        editorIntent(activity).putExtra(CATEGORY, source).putExtra(HIGHLIGHT, label)

    @JvmStatic
    fun searchIntent(activity: Activity): Intent = editorIntent(activity).putExtra(SEARCH, true)

    private fun editorIntent(activity: Activity): Intent = indexIntent(activity).putExtra(CONTENT, true)

    private fun activity(context: Context): Activity? {
        var current = context
        while (current is ContextWrapper) {
            if (current is Activity) return current
            val base = current.baseContext ?: return null
            if (base === current) return null
            current = base
        }
        return null
    }

    private fun english(activity: Activity): Boolean = SettingsLanguage.text(
        activity.getSharedPreferences(WacchoiSearchOptions.PREFS, 0).getString("settingsLanguage", "ja"),
        Locale.getDefault(), "ja", "en"
    ) == "en"

    @JvmStatic fun bind191(fragment: Any, screen: Any) = bindIndex(fragment, screen, 191)
    @JvmStatic fun bind226(fragment: Any, screen: Any) = bindIndex(fragment, screen, 226)
    @JvmStatic fun bind242(fragment: Any, screen: Any) = bindIndex(fragment, screen, 242)

    private fun bindIndex(fragment: Any, screen: Any, version: Int) {
        val host = try { fragment.javaClass.getMethod("getActivity").invoke(fragment) as? Activity }
            catch (error: ReflectiveOperationException) { Log.w("Haiagaru", "Could not resolve settings activity", error); null }
            ?: return
        if (!ownsPage(fragment, host)) return
        try {
            val loader = host.classLoader
            val preference = loader.loadClass("androidx.preference.Preference")
            val group = loader.loadClass("androidx.preference.PreferenceGroup")
            val find = group.getMethod(when (version) { 191 -> "a"; 226 -> "b"; else -> "e" }, CharSequence::class.java)
            val setTitle = preference.getMethod(if (version == 242) "b" else "e", CharSequence::class.java)
            val setSummary = preference.getMethod(if (version == 191) "c" else "d", CharSequence::class.java)
            val setIntent = preference.getMethod(when (version) { 191 -> "HQ_"; 226 -> "a"; else -> "d" }, Intent::class.java)
            val en = english(host)
            fun row(key: String, title: String, summary: String? = null, intent: Intent? = null) {
                val target = checkNotNull(find.invoke(screen, PREFIX + key)) { "Missing Haiagaru preference $key" }
                setTitle.invoke(target, title)
                if (summary != null) setSummary.invoke(target, summary)
                if (intent != null) setIntent.invoke(target, intent)
            }
            row("search", if (en) "Find a setting" else "設定を検索",
                "Patch ${BuildConfig.HAIAGARU_VERSION}", searchIntent(host))
            for (area in SettingsArea.entries) row(area.name, if (en) area.en else area.ja)
            for (entry in settingsGroups()) {
                row(entry.source, entry.title(en), if (en) entry.enSummary else entry.summary,
                    categoryIntent(host, entry.source, ""))
            }
            row("more", if (en) "Settings sharing and support" else "設定の共有・サポート",
                if (en) "Import, update history and help" else "読み込み、更新履歴、よくある質問", editorIntent(host))
        } catch (error: ReflectiveOperationException) {
            Log.e("Haiagaru", "Could not bind the native settings page", error)
        } catch (error: IllegalStateException) {
            Log.e("Haiagaru", "Native settings page resources changed", error)
        }
    }

    @JvmStatic
    fun prepareLegacyEditor(host: Activity) {
        if (!host.intent.getBooleanExtra(CONTENT, false)) return
        // Legacy two-pane activities can restore their previous page instead of
        // honoring the explicit XML destination. The stock window still owns Back.
        android.os.Handler(android.os.Looper.getMainLooper()).post {
            val content = host.findViewById<ViewGroup>(android.R.id.content) ?: return@post
            if (!host.isFinishing && !host.isDestroyed &&
                content.findViewWithTag<View>(PREFIX + "editor") == null) {
                mountEditor(host, content)
            }
        }
    }

    @JvmStatic
    fun attach(fragment: Any, view: View) {
        val host = activity(view.context) ?: return
        if (!ownsPage(fragment, host) || view !is ViewGroup) return
        // The stock Fragment owns its recycler and lifecycle. Leave them in the hierarchy.
        if (host.intent.getBooleanExtra(CONTENT, false)) {
            view.post {
                if (view.isAttachedToWindow && !host.isFinishing &&
                    host.window.decorView.findViewWithTag<View>(PREFIX + "editor") == null) mountEditor(host, view)
            }
        } else {
            view.post {
                if (view.isAttachedToWindow && !host.isFinishing) {
                    SettingsBackupIntroduction.offer(host) {
                        SettingsSupport.offer(host) { MinimalSetup.offer(host) }
                    }
                }
            }
        }
    }

    private fun mountEditor(host: Activity, view: ViewGroup) {
        val controller = SettingsScreenController(host, host.intent, true)
        val editor = SettingsTabUi.composeView(host) { HaiagaruUi.Theme { controller.Content() } }
        editor.tag = PREFIX + "editor"
        for (index in 0 until view.childCount) view.getChildAt(index).visibility = View.GONE
        view.addView(editor, ViewGroup.LayoutParams(-1, -1))
        editor.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                Haiagaru.onSettingsResume(host)
            }
            override fun onViewDetachedFromWindow(view: View) {
                Haiagaru.settingsClosed()
            }
        })
    }

    private fun ownsPage(fragment: Any, host: Activity): Boolean {
        val xml = indexResource(host)
        if (xml == 0) return false
        val args = try { fragment.javaClass.getMethod("getArguments").invoke(fragment) as? android.os.Bundle }
            catch (error: ReflectiveOperationException) { Log.w("Haiagaru", "Could not read settings route", error); null }
        return args?.getInt("layoutId") == xml
    }
}
