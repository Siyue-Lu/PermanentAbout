package com.permanentabout

import android.app.AndroidAppHelper
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedBridge.log
import de.robv.android.xposed.callbacks.XC_LoadPackage
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.wrap.DexMethod
import java.io.File
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/**
 * Forces every About the user sets in WhatsApp to be permanent.
 *
 * WhatsApp has a single entry point for setting the About:
 * `setAbout(text, emoji, onSuccess: Function0, onError: Function1, durationSec: long)`
 * (X.GKY.A05 in 2.26.48.78). It stores the duration locally
 * (my_current_evolved_about_duration) and sends it to the server as
 * ephemeral_duration_sec in the UpdateTextStatus mutation. A duration of -1 means
 * "never expires"; WhatsApp itself uses -1 for its built-in permanent About.
 *
 * The obfuscated class and method names change with every WhatsApp release, so the
 * method is located at runtime with DexKit by its signature and the GraphQL strings
 * it uses. The result is cached per installed APK, so the scan only runs once per
 * WhatsApp update.
 *
 * The user sets the text and emoji in WhatsApp's own About screen as usual.
 * This hook rewrites the duration argument to -1 and shows the server's answer as a Toast.
 */
class XposedInit : IXposedHookLoadPackage {

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private companion object {
        const val TAG = "[PermanentAbout]"
        const val NO_EXPIRY = -1L
        const val CACHE_FILE = "permanentabout_method"

        const val ON_SUCCESS_ARG = 2
        const val ON_ERROR_ARG = 3
        const val DURATION_ARG = 4

        val PARAM_TYPES = arrayOf(
            "java.lang.String",
            "java.lang.String",
            "kotlin.jvm.functions.Function0",
            "kotlin.jvm.functions.Function1",
            "long",
        )

        // Strings used directly inside the target method to build the mutation.
        val ANCHOR_STRINGS = arrayOf("ephemeral_duration_sec", "UpdateTextStatus", "text_status_input")

        // toString() of the objects WhatsApp passes to onError. Their class names are
        // obfuscated, but these values come from Kotlin data objects and are stable.
        val ERROR_NAMES = mapOf(
            "ServerRejected" to "server rejected the update",
            "UnknownResponse" to "missing or unknown status in server response",
        )
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != "com.whatsapp" || lpparam.processName != "com.whatsapp") return

        val target = try {
            findTarget(lpparam)
        } catch (t: Throwable) {
            log("$TAG Method search failed: $t")
            null
        } ?: return

        try {
            XposedBridge.hookMethod(target, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val duration = param.args[DURATION_ARG] as Long
                    // 0 is used when clearing the About; leave that (and -1) untouched.
                    if (duration <= 0) return

                    param.args[DURATION_ARG] = NO_EXPIRY
                    log("$TAG duration $duration s -> $NO_EXPIRY (never expires), sending...")

                    val cl = lpparam.classLoader
                    param.args[ON_SUCCESS_ARG] = wrap(cl, "kotlin.jvm.functions.Function0", param.args[ON_SUCCESS_ARG]) {
                        toast("Permanent About set successfully")
                    }
                    param.args[ON_ERROR_ARG] = wrap(cl, "kotlin.jvm.functions.Function1", param.args[ON_ERROR_ARG]) { args ->
                        val err = args?.firstOrNull()?.toString()
                        toast("Permanent About failed: ${ERROR_NAMES[err] ?: err}")
                    }
                }
            })
            log("$TAG Hooked ${target.declaringClass.name}.${target.name}")
        } catch (t: Throwable) {
            log("$TAG Hook failed: $t")
        }
    }

    /**
     * Returns the About setter for the installed WhatsApp build, from the cache when the
     * APK has not changed, otherwise by scanning it with DexKit.
     */
    private fun findTarget(lpparam: XC_LoadPackage.LoadPackageParam): Method? {
        val apk = File(lpparam.appInfo.sourceDir)
        val apkKey = "${apk.length()}:${apk.lastModified()}"
        val cacheFile = File(lpparam.appInfo.dataDir, "cache/$CACHE_FILE")

        readCache(cacheFile, apkKey)?.let { descriptor ->
            runCatching { DexMethod(descriptor).getMethodInstance(lpparam.classLoader) }
                .onSuccess { return it }
                .onFailure { log("$TAG Cached method invalid, searching again: $it") }
        }

        System.loadLibrary("dexkit")
        DexKitBridge.create(apk.path).use { bridge ->
            val matches = bridge.findMethod {
                matcher {
                    paramTypes(*PARAM_TYPES)
                    returnType = "void"
                    usingStrings(*ANCHOR_STRINGS)
                }
            }
            if (matches.size != 1) {
                // Zero: WhatsApp changed this code. More than one: the match is ambiguous
                // and hooking a guess could break something else.
                log("$TAG Expected 1 About setter, found ${matches.size}; not hooking")
                return null
            }
            val match = matches.single()
            writeCache(cacheFile, apkKey, match.descriptor)
            return match.getMethodInstance(lpparam.classLoader)
        }
    }

    private fun readCache(file: File, apkKey: String): String? = runCatching {
        val lines = file.readLines()
        if (lines.size == 2 && lines[0] == apkKey) lines[1] else null
    }.getOrNull()

    private fun writeCache(file: File, apkKey: String, descriptor: String) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText("$apkKey\n$descriptor")
        }.onFailure { log("$TAG Could not write cache: $it") }
    }

    /**
     * Shows a Toast inside WhatsApp. The server callbacks may run on a background
     * thread, so the Toast is posted to the main looper.
     */
    private fun toast(text: String) {
        mainHandler.post {
            val context = AndroidAppHelper.currentApplication() ?: return@post
            Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        }
    }

    /**
     * Returns a proxy implementing [iface] as loaded by WhatsApp's class loader (the
     * module's own Kotlin classes would not match). It runs [onInvoke] and then
     * delegates every call to [original], so WhatsApp's callback behaviour is unchanged.
     */
    private fun wrap(
        cl: ClassLoader,
        iface: String,
        original: Any?,
        onInvoke: (Array<out Any?>?) -> Unit,
    ): Any? {
        if (original == null) return null
        val handler = InvocationHandler { _, method, args ->
            if (method.name == "invoke") {
                runCatching { onInvoke(args) }
            }
            try {
                method.invoke(original, *(args ?: emptyArray()))
            } catch (e: InvocationTargetException) {
                throw e.targetException
            }
        }
        return Proxy.newProxyInstance(cl, arrayOf(cl.loadClass(iface)), handler)
    }
}
