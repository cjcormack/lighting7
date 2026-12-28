package uk.me.cormack.lighting7.state

import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.withContext
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.sql.Connection
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.nanoseconds

/**
 * How long one operation held the writer connection: the longest single hold in each of its phases, and all of
 * them together, from taking the connection to giving it back. A hold counts in the phase it began in. Covers what the
 * operation runs in its own coroutine, not work it leaves to another scope.
 */
class WriterHolds {
    private val nanos = ConcurrentHashMap<String, Long>()
    private val totalNanos = ConcurrentHashMap<String, Long>()

    /** The longest hold of each phase that held the writer at all. */
    val longest: Map<String, Duration> get() = nanos.mapValues { it.value.nanoseconds }

    /** Every hold of each phase added together. */
    val total: Map<String, Duration> get() = totalNanos.mapValues { it.value.nanoseconds }

    private fun held(phase: String, forNanos: Long) {
        nanos.merge(phase, forNanos, ::maxOf)
        totalNanos.merge(phase, forNanos, Long::plus)
    }

    private class Phase(val holds: WriterHolds, val name: String)

    private class Metered(private val delegate: Connection, private val phase: Phase) : InvocationHandler {
        private val takenAt = System.nanoTime()
        private var returned = false

        override fun invoke(proxy: Any, method: Method, args: Array<out Any?>?): Any? = try {
            method.invoke(delegate, *(args ?: emptyArray()))
        } catch (e: InvocationTargetException) {
            throw e.targetException
        } finally {
            if (method.name == "close" && !returned) {
                returned = true
                phase.holds.held(phase.name, System.nanoTime() - takenAt)
            }
        }
    }

    companion object {
        private val current = ThreadLocal<Phase?>()

        /** Run [block] with its holds counted in [holds], in [phase] until a [phase] inside says otherwise. */
        suspend fun <T> measure(holds: WriterHolds, phase: String, block: suspend () -> T): T =
            withContext(current.asContextElement(Phase(holds, phase))) { block() }

        /** [block] as phase [name] of the operation being measured, if one is. */
        fun <T> phase(name: String, block: () -> T): T {
            val outer = current.get() ?: return block()
            current.set(Phase(outer.holds, name))
            try {
                return block()
            } finally {
                current.set(outer)
            }
        }

        /** [phase] for suspending work. */
        suspend fun <T> phaseSuspending(name: String, block: suspend () -> T): T {
            val outer = current.get() ?: return block()
            return withContext(current.asContextElement(Phase(outer.holds, name))) { block() }
        }

        /** Whether this thread's work is being measured. */
        internal val isMeasuring: Boolean get() = current.get() != null

        /** [connection], just taken from the writer's pool, timed until it is given back if this thread is measured. */
        internal fun metered(connection: Connection): Connection {
            val phase = current.get() ?: return connection
            return Proxy.newProxyInstance(
                Connection::class.java.classLoader,
                arrayOf(Connection::class.java),
                Metered(connection, phase),
            ) as Connection
        }
    }
}
