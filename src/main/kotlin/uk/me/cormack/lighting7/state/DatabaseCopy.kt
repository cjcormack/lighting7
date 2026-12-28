package uk.me.cormack.lighting7.state

import java.nio.file.Path
import java.sql.DriverManager

/** How long a [copyDatabase] waits for the database, in milliseconds. */
private const val COPY_BUSY_TIMEOUT_MS = 10_000

/** `VACUUM INTO` [target] on a connection of its own, never the pool's, so the desk's writer stays free. */
internal fun copyDatabase(database: Path, target: Path) {
    DriverManager.getConnection("jdbc:sqlite:$database").use { connection ->
        connection.autoCommit = true
        connection.createStatement().use { statement ->
            statement.execute("PRAGMA busy_timeout = $COPY_BUSY_TIMEOUT_MS")
            statement.execute("VACUUM INTO '${target.toString().replace("'", "''")}'")
        }
    }
}
