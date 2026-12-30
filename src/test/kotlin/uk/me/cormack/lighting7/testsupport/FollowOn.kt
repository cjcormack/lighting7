package uk.me.cormack.lighting7.testsupport

import kotlinx.coroutines.runBlocking
import uk.me.cormack.lighting7.state.State
import kotlin.test.assertTrue

/** Wait until everything that follows a GO, a stop or a change of standby made so far has run. */
fun State.awaitFollowOn() = assertTrue(runBlocking { followOn.finish() }, "the follow-on work ran")
