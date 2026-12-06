package uk.me.cormack.lighting7.testsupport

import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import uk.me.cormack.lighting7.models.BuskDeskFunction
import uk.me.cormack.lighting7.models.DaoBuskBank
import uk.me.cormack.lighting7.models.DaoBuskColumn
import uk.me.cormack.lighting7.models.DaoBuskPad
import uk.me.cormack.lighting7.models.DaoBuskPage
import uk.me.cormack.lighting7.models.DaoProject
import uk.me.cormack.lighting7.state.State

/** Seeds a page holding one bank with the arm pad on it in [projectId]; returns the pad's id. */
fun seedArmPad(state: State, projectId: Int): Int = transaction(state.database) {
    val page = DaoBuskPage.new { project = DaoProject[projectId]; name = "arm"; sortOrder = 0 }
    val column = DaoBuskColumn.new { this.page = page; row = 0; sortOrder = 0; width = 12 }
    val bank = DaoBuskBank.new { this.column = column; sortOrder = 0; name = "pyro"; solo = false }
    DaoBuskPad.new { this.bank = bank; sortOrder = 0; deskFunction = BuskDeskFunction.EFFECTS_ARM.name }.id.value
}
