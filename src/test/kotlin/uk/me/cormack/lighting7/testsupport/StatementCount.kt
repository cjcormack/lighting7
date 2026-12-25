package uk.me.cormack.lighting7.testsupport

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.slf4j.LoggerFactory

/**
 * The SQL Exposed runs while [block] does, in order, from one thread: the caller's, or, for a [block]
 * that calls a route, the thread that runs the statement [reading] is in. The desk's own background
 * reads, on theirs, are left out.
 */
fun <T> statementsOf(reading: String? = null, block: () -> T): Pair<T, List<String>> {
    val logger = LoggerFactory.getLogger("Exposed") as Logger // Exposed writes each statement to it at debug.
    val level = logger.level
    val appender = ListAppender<ILoggingEvent>().apply { start() }
    logger.addAppender(appender)
    logger.level = Level.DEBUG
    try {
        val result = block()
        val run = synchronized(appender.list) { appender.list.map { it.threadName to it.formattedMessage } }
        val thread = if (reading == null) Thread.currentThread().name else run.first { reading in it.second }.first
        return result to run.filter { it.first == thread }.map { it.second }
    } finally {
        logger.level = level
        logger.detachAppender(appender)
        appender.stop()
    }
}
