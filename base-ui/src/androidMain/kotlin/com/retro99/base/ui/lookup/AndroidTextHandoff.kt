package com.retro99.base.ui.lookup

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.os.Build
import com.retro99.translations.StringRes
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import resources.translations.lookup_translate_with

/** Intents Parrot builds for other apps. Pure (no Context), so tests can read them. */
internal object HandoffIntents {
    const val ACTION_DEFINE = "android.intent.action.DEFINE"
    const val ACTION_TRANSLATE = "android.intent.action.TRANSLATE"
    const val GOOGLE_TRANSLATE = "com.google.android.apps.translate"

    /** The system's "text selection menu" intent: a read-only hand-over, no reply expected. */
    fun processText(text: String, component: ComponentName? = null): Intent =
        Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain")
            .putExtra(Intent.EXTRA_PROCESS_TEXT, text)
            .putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .also { if (component != null) it.component = component }

    fun define(text: String, component: ComponentName? = null): Intent =
        Intent(ACTION_DEFINE).putExtra(Intent.EXTRA_TEXT, text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .also { if (component != null) it.component = component }

    fun translate(text: String): Intent =
        Intent(ACTION_TRANSLATE).putExtra(Intent.EXTRA_TEXT, text).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** A target id: "process:pkg/cls" or "define:pkg/cls". */
    fun targetId(kind: String, info: ResolveInfo): String = "$kind:${info.activityInfo.packageName}/${info.activityInfo.name}"

    fun componentOf(id: String): ComponentName? = id.substringAfter(':', "").let(ComponentName::unflattenFromString)
}

/**
 * Android: the system's text-processing apps (ACTION_PROCESS_TEXT: dictionaries and translators such as
 * Google Translate, ColorDict, Livio), ACTION_DEFINE where an app has it, and ACTION_TRANSLATE (Android 15+).
 * The text goes to the app the person picked; no Parrot server sees it.
 */
class AndroidTextHandoff(private val context: Context) : TextHandoff {
    private val packages get() = context.packageManager

    private fun query(intent: Intent): List<ResolveInfo> = try {
        if (Build.VERSION.SDK_INT >= 33) packages.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
        else @Suppress("DEPRECATION") packages.queryIntentActivities(intent, 0)
    } catch (_: RuntimeException) {
        emptyList()
    }.filter { it.activityInfo.exported && it.activityInfo.packageName != context.packageName }

    private fun label(info: ResolveInfo): String {
        val activity = info.loadLabel(packages).toString()
        val app = info.activityInfo.applicationInfo.loadLabel(packages).toString()
        return if (activity == app || activity.isBlank()) app else "$app · $activity"
    }

    private fun target(kind: String, info: ResolveInfo) = LookupApp(
        HandoffIntents.targetId(kind, info), label(info),
        app = info.activityInfo.applicationInfo.loadLabel(packages).toString(), action = info.loadLabel(packages).toString(),
    )

    private fun processTextApps() = query(HandoffIntents.processText(""))
    private fun defineApps() = query(HandoffIntents.define(""))

    override fun lookupTargets(): List<LookupApp> =
        (processTextApps().map { target("process", it) } + defineApps().map { target("define", it) })
            .distinctBy { it.id }.sortedBy { it.label.lowercase() }

    override val canAsk: Boolean get() = true

    override fun lookUp(word: String, choice: LookupChoice, bookLanguage: String?): HandoffResult {
        val targets = lookupTargets().map { it.id }.toSet()
        return when (val plan = resolveLookupPlan(choice, targets, canAsk = true)) {
            is LookupPlan.Direct -> start(directIntent(plan.id, word))
            LookupPlan.Chooser, null -> chooser(word)
        }
    }

    private fun directIntent(id: String, word: String): Intent? {
        val component = HandoffIntents.componentOf(id) ?: return null
        return if (id.startsWith("define:")) HandoffIntents.define(word, component) else HandoffIntents.processText(word, component)
    }

    /** The system chooser: every PROCESS_TEXT app, with the DEFINE activities as extra entries. */
    private fun chooser(word: String): HandoffResult {
        val process = processTextApps()
        val define = defineApps()
        if (process.isEmpty() && define.isEmpty()) return HandoffResult.NoApp
        val base = if (process.isNotEmpty()) HandoffIntents.processText(word) else HandoffIntents.define(word)
        val extras = (if (process.isNotEmpty()) define else define.drop(1)).map {
            HandoffIntents.define(word, ComponentName(it.activityInfo.packageName, it.activityInfo.name))
        }
        val choose = Intent.createChooser(base, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (extras.isNotEmpty()) choose.putExtra(Intent.EXTRA_INITIAL_INTENTS, extras.toTypedArray())
        return start(choose)
    }

    override fun translators(): List<LookupApp> = emptyList()

    override fun translate(text: String, translatorId: String?): HandoffResult {
        val google = processTextApps().firstOrNull { it.activityInfo.packageName == HandoffIntents.GOOGLE_TRANSLATE }
        val hasAction = query(HandoffIntents.translate("")).isNotEmpty()
        return when (translatePlan(google != null, hasAction, processTextApps().isNotEmpty())) {
            TranslatePlan.GoogleTranslate -> start(HandoffIntents.processText(text, ComponentName(google!!.activityInfo.packageName, google.activityInfo.name)))
            TranslatePlan.TranslateAction -> start(HandoffIntents.translate(text))
            TranslatePlan.Chooser -> start(translateChooser(text))
            TranslatePlan.None -> HandoffResult.NoApp
        }
    }

    // No filtering: labels are localized and a real translator (Reverso) need not say "translate", so hiding apps could hide the one wanted.
    private fun translateChooser(text: String): Intent =
        Intent.createChooser(HandoffIntents.processText(text), runBlocking { getString(StringRes.lookup_translate_with) }).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** An app that vanished or refuses the intent is a message to the person, never a crash. */
    private fun start(intent: Intent?): HandoffResult {
        intent ?: return HandoffResult.NoApp
        return try {
            context.startActivity(intent)
            HandoffResult.Opened
        } catch (_: ActivityNotFoundException) {
            HandoffResult.NoApp
        } catch (_: SecurityException) {
            HandoffResult.Failed
        }
    }
}
