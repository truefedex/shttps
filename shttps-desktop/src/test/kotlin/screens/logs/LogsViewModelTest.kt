package com.phlox.simpleserver.screens.logs

import com.phlox.server.request.Request
import com.phlox.server.request.RequestContext
import com.phlox.server.responses.Response
import com.phlox.simpleserver.utils.ServerLogsCollector
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The list on the screen has to stay within the log's limits however long the screen is open. */
class LogsViewModelTest {
    private val collector = ServerLogsCollector(100)
    private val viewModel = LogsViewModel().also { it.attach(collector, switchedOff = false) }

    private fun request(path: String) {
        val request = Request().also { it.method = "GET"; it.path = path }
        collector.onRequestResolved(RequestContext(null), request, Response(200, "OK"))
    }

    private fun await(what: String, condition: (LogsState) -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!condition(viewModel.uiState.value)) {
            assertTrue(System.currentTimeMillis() < end, "$what: ${viewModel.uiState.value.logs.map { it.path }}")
            Thread.sleep(10)
        }
    }

    @Test
    fun followsTheLogWithoutOutgrowingIt() {
        request("/0")
        await("first") { it.logs.size == 1 }
        val selected = viewModel.uiState.value.logs.first()
        viewModel.selectEntry(selected)
        for (i in 1..300) request("/$i")
        await("all") { it.logs.firstOrNull()?.path == "/300" }
        assertEquals(100, viewModel.uiState.value.logs.size)
        assertEquals("/201", viewModel.uiState.value.logs.last().path)
        assertSame(selected, viewModel.uiState.value.selectedEntry, "being read, so it stays")

        viewModel.setFilter("/25")
        assertEquals(10, viewModel.uiState.value.filteredLogs.size)
        request("/25-new")
        await("filtered") { it.filteredLogs.size == 11 }
    }

    @Test
    fun pausedShowsNothingNewUntilResumed() {
        request("/1")
        await("first") { it.logs.size == 1 }
        viewModel.togglePause()
        request("/2")
        Thread.sleep(300)
        assertEquals(listOf("/1"), viewModel.uiState.value.logs.map { it.path })
        viewModel.togglePause()
        assertEquals(listOf("/2", "/1"), viewModel.uiState.value.logs.map { it.path })
        viewModel.clearLogs()
        assertTrue(viewModel.uiState.value.logs.isEmpty())
        assertTrue(collector.logs.isEmpty())
    }
}
