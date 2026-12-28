package com.sh1roko.sdjupocket.data.remote.study

import android.annotation.SuppressLint
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import androidx.webkit.ProcessGlobalConfig
import androidx.webkit.WebViewFeature
import com.sh1roko.sdjupocket.data.local.StudyCredentials
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private const val OPEN = 1
private const val READY = 2
private const val SUBMIT = 3
private const val SUCCESS = 4
private const val INTERACTION = 5
private const val UNAVAILABLE = 6
private const val FAILED = 7
private const val CANCEL = 8

private fun inbox(onMessage: (Message) -> Unit) = Messenger(Handler(Looper.getMainLooper()) { message ->
    if (message.sendingUid == Process.myUid()) onMessage(message)
    true
})

private fun Messenger.post(code: Int, reply: Messenger? = null, values: List<String>? = null) {
    send(Message.obtain(null, code).apply {
        replyTo = reply
        if (values != null) data.putStringArrayList("values", ArrayList(values))
    })
}

/** The explicit bind intent never contains a password or a session. Use a new reply binder per attempt. */
internal suspend fun signInWithPrivateBrowser(
    context: Context,
    provide: () -> StudyCredentials,
): List<String> {
    val remote = CompletableDeferred<Messenger>()
    val events = Channel<Message>(capacity = 2)
    // The framework recycles the original Message when the Handler returns.
    val client = inbox { events.trySend(Message.obtain(it)) }
    val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            remote.complete(Messenger(service))
        }

        private fun disconnected() {
            remote.completeExceptionally(IOException())
            events.close(IOException())
        }

        override fun onBindingDied(name: ComponentName) = disconnected()
        override fun onNullBinding(name: ComponentName) = disconnected()
        override fun onServiceDisconnected(name: ComponentName) = disconnected()
    }
    var server: Messenger? = null
    try {
        val intent = Intent(context, StudyLoginService::class.java)
        if (!context.bindService(intent, connection, Context.BIND_AUTO_CREATE)) throw IOException()
        return withTimeoutOrNull(32_000L) {
            val service = remote.await()
            server = service
            service.post(OPEN, client)
            val ready = events.receive()
            if (ready.what != READY) fail(ready.what)
            val credentials = provide() // Recheck the account and module after the form has loaded.
            service.post(SUBMIT, client, listOf(credentials.account, credentials.password))
            val result = events.receive()
            if (result.what != SUCCESS) fail(result.what)
            result.data.getStringArrayList("values") ?: throw IOException()
        } ?: throw IOException()
    } finally {
        remote.cancel()
        events.cancel()
        runCatching { server?.post(CANCEL, client) }
        runCatching { context.unbindService(connection) }
    }
}

private fun fail(code: Int): Nothing = when (code) {
    INTERACTION -> throw StudyInteractionRequired()
    UNAVAILABLE -> throw StudyBrowserUnsupported()
    else -> throw IOException()
}

/** Old WebViews get an app-private process, not the cookie jar used by interactive login. */
internal class StudyLoginService : Service() {
    private val scope = MainScope()
    private var active: Messenger? = null
    private var form: CompletableDeferred<StudyCredentials>? = null
    private var job: Job? = null
    private val endpoint = inbox { message ->
        val client = message.replyTo ?: return@inbox
        when {
            message.what == OPEN -> startForm(client)
            active != client -> Unit
            message.what == CANCEL -> cancelForm()
            message.what == SUBMIT -> {
                val values = message.data.getStringArrayList("values")
                val pending = form ?: return@inbox
                form = null
                val credentials = values?.takeIf { it.size == 2 }?.let {
                    runCatching { StudyCredentials(it[0], it[1]) }.getOrNull()
                }
                if (credentials == null) pending.completeExceptionally(IOException()) else pending.complete(credentials)
            }
        }
    }

    // The WebView provider must not have been loaded in this process yet. A service may be
    // rebound after destruction, so apply the process-wide configuration only once.
    internal val directoryReady get() = directoryConfigured

    override fun onCreate() {
        super.onCreate()
        if (!directoryConfigured) directoryConfigured = runCatching { configureDirectory() }.getOrDefault(false)
    }

    // WebKit 1.13's lint metadata still names isConfigFeatureSupported(String, Context).
    // Its public guard is isStartupFeatureSupported(Context, String).
    @SuppressLint("RequiresFeature")
    private fun configureDirectory(): Boolean {
        if (!WebViewFeature.isStartupFeatureSupported(this, WebViewFeature.STARTUP_FEATURE_SET_DATA_DIRECTORY_SUFFIX)) {
            return false
        }
        ProcessGlobalConfig.apply(ProcessGlobalConfig().setDataDirectorySuffix(this, "study_login"))
        return true
    }

    private fun startForm(client: Messenger) {
        cancelForm()
        active = client
        job = scope.launch {
            try {
                if (!directoryReady) throw StudyBrowserUnsupported()
                val values = StudyForm(this@StudyLoginService).run {
                    val pending = CompletableDeferred<StudyCredentials>()
                    form = pending
                    client.post(READY)
                    pending.await()
                }
                client.post(SUCCESS, values = values)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                val code = when (e) {
                    is StudyBrowserUnsupported -> UNAVAILABLE
                    is StudyInteractionRequired -> INTERACTION
                    else -> FAILED
                }
                runCatching { client.post(code) }
            } finally {
                if (active == client) {
                    active = null
                    form = null
                }
            }
        }
    }

    private fun cancelForm() {
        active = null
        form = null
        job?.cancel()
        job = null
    }

    override fun onBind(intent: Intent): IBinder = endpoint.binder

    override fun onUnbind(intent: Intent): Boolean {
        cancelForm()
        return false
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        var directoryConfigured = false
    }
}
