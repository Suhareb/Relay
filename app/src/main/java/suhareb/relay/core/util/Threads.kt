package suhareb.relay.core.util

import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger

/** Daemon threads with a small stack: Relay can have dozens of idle tunnel threads and the default stack is wasteful. */
class SmallStackFactory(private val prefix: String) : ThreadFactory {
    private val count = AtomicInteger()
    override fun newThread(r: Runnable): Thread =
        Thread(null, r, "$prefix-${count.incrementAndGet()}", 256 * 1024).apply { isDaemon = true }
}
