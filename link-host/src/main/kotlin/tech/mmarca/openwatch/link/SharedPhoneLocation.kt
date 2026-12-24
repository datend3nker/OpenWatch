package tech.mmarca.openwatch.link

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The phone's positions for every workout that wants them (the fallback and the watch's phone GPS), over one
 * [PhoneRecordingService]: it starts with the first listener and stops with the last. Nothing is kept.
 */
@Singleton
class SharedPhoneLocation internal constructor(private val inner: PhoneLocationSource) {

    @Inject
    constructor(@ApplicationContext context: Context) : this(AndroidPhoneLocationSource(context) as PhoneLocationSource)

    private class Listener(val onFix: (PhoneFix) -> Unit, val onFailed: () -> Unit)

    private val listeners = mutableMapOf<PhoneLocationSource, Listener>()

    /** One user's own end of the shared listening; its [PhoneLocationSource.stop] ends only its own. */
    internal fun handle(): PhoneLocationSource = object : PhoneLocationSource {
        override fun own() = handle()

        override fun start(onFix: (PhoneFix) -> Unit, onFailed: () -> Unit) = add(this, Listener(onFix, onFailed))

        override fun stop() = remove(this)
    }

    @Synchronized
    private fun add(handle: PhoneLocationSource, listener: Listener): PhoneLocationSource.Start {
        val first = listeners.isEmpty()
        listeners[handle] = listener
        if (!first) return PhoneLocationSource.Start.STARTED
        val started = inner.start(::deliver, ::failed)
        if (started != PhoneLocationSource.Start.STARTED) listeners.remove(handle)
        return started
    }

    @Synchronized
    private fun remove(handle: PhoneLocationSource) {
        if (listeners.remove(handle) != null && listeners.isEmpty()) inner.stop()
    }

    private fun deliver(fix: PhoneFix) {
        synchronized(this) { listeners.values.toList() }.forEach { it.onFix(fix) }
    }

    private fun failed() {
        val all = synchronized(this) {
            listeners.values.toList().also {
                listeners.clear()
                inner.stop()
            }
        }
        all.forEach { it.onFailed() }
    }
}
