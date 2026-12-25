package com.permanentabout

import android.app.AndroidAppHelper
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge.log
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy

/**
 * Forces every About the user sets in WhatsApp to be permanent.
 *
 * In WhatsApp 2.26.48.78, X.GKY.A05(text, emoji, onSuccess, onError, durationSec)
 * is the single entry point used to set the About. It stores the duration locally
 * (my_current_evolved_about_duration) and sends it to the server as
 * ephemeral_duration_sec in the UpdateTextStatus mutation. A duration of -1 means
 * "never expires"; WhatsApp itself uses -1 for its built-in permanent About.
 *
 * The user sets the text and emoji in WhatsApp's own About screen as usual.
 * This hook rewrites the duration argument to -1 and shows the server's answer as a Toast.
 */
class XposedInit : IXposedHookLoadPackage {

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private companion object {
        const val TAG = "[PermanentAbout]"
        const val TARGET_CLASS = "X.GKY"
        const val TARGET_METHOD = "A05"
        const val NO_EXPIRY = -1L

        const val ON_SUCCESS_ARG = 2
        const val ON_ERROR_ARG = 3
        const val DURATION_ARG = 4

        // Values WhatsApp passes to onError (see X.5AY case 19).
        val ERROR_NAMES = mapOf(
            "X.4zN" to "FAILURE (server rejected the update)",
            "X.4zO" to "missing or unknown status in server response",
        )
    }

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != "com.whatsapp" || lpparam.processName != "com.whatsapp") return

        try {
            XposedHelpers.findAndHookMethod(
                TARGET_CLASS,
                lpparam.classLoader,
                TARGET_METHOD,
                String::class.java,
                String::class.java,
                "kotlin.jvm.functions.Function0",
                "kotlin.jvm.functions.Function1",
                Long::class.javaPrimitiveType,
                object : XC_MethodHook() {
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
                            val err = args?.firstOrNull()
                            val name = err?.javaClass?.name
                            toast("Permanent About failed: ${ERROR_NAMES[name] ?: "$name: $err"}")
                        }
                    }
                }
            )
            log("$TAG Hooked $TARGET_CLASS.$TARGET_METHOD")
        } catch (t: Throwable) {
            // Obfuscated names change between WhatsApp versions.
            log("$TAG Hook failed (this module targets WhatsApp 2.26.48.78): $t")
        }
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
