package com.retro99.cloud.implementation

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.arch.core.executor.ArchTaskExecutor
import androidx.arch.core.executor.TaskExecutor
import java.lang.reflect.Proxy

actual fun prepareSupabaseHostPlatform() {
    // multiplatform-settings' no-arg Settings() reads the Context its SettingsInitializer stored.
    val initializer = Class.forName("com.russhwolf.settings.SettingsInitializer")
        .getDeclaredConstructor().newInstance()
    initializer.javaClass.getMethod("create", Context::class.java)
        .invoke(initializer, HostContext)
    // Auth's Android setup adds a ProcessLifecycleOwner observer on Dispatchers.Main, and
    // LifecycleRegistry checks for the main Looper, which a host JVM lacks. Treat the test
    // thread as the main thread, as InstantTaskExecutorRule does.
    ArchTaskExecutor.getInstance().setDelegate(object : TaskExecutor() {
        override fun executeOnDiskIO(runnable: Runnable) = runnable.run()
        override fun postToMainThread(runnable: Runnable) = runnable.run()
        override fun isMainThread(): Boolean = true
    })
}

private object HostContext : ContextWrapper(null) {
    override fun getApplicationContext(): Context = this
    override fun getPackageName(): String = "com.retro99.cloud.implementation.test"
    private val values = mutableMapOf<String, Any?>()

    // In-memory SharedPreferences: getX(key, default), contains, getAll, and an editor whose
    // putX/remove/clear write straight through.
    private val preferences = proxy<SharedPreferences> { method, args ->
        when (method) {
            "contains" -> args[0] in values
            "getAll" -> values.toMap()
            "edit" -> editor
            "registerOnSharedPreferenceChangeListener",
            "unregisterOnSharedPreferenceChangeListener" -> null
            else -> if (args[0] in values) values[args[0]] else args[1]
        }
    }

    private val editor: SharedPreferences.Editor = proxy { method, args ->
        when (method) {
            "commit", "apply" -> Unit
            "clear" -> values.clear()
            "remove" -> values.remove(args[0])
            else -> values[args[0] as String] = args[1]
        }
        if (method == "commit") true else editor
    }

    override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = preferences
}

private inline fun <reified T> proxy(crossinline handle: (String, Array<Any?>) -> Any?): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
        handle(method.name, args ?: emptyArray())
    } as T
