package run.freefall.android

import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class FreefallWsClientTest {

    private class FakeWebSocket : WebSocket {
        var closes = 0
        override fun close(code: Int, reason: String?): Boolean {
            closes++
            return true
        }

        override fun cancel() = error("Unexpected cancel")
        override fun send(text: String) = error("Unexpected text")
        override fun send(bytes: ByteString) = error("Unexpected frame")
        override fun request(): Request = error("Unexpected request")
        override fun queueSize() = 0L
    }

    private fun runScenario(lateForFirst: String?, terminal: String) {
        val socket = FakeWebSocket()
        val title = "Check the list"
        val logs = mutableListOf<String>()
        val client = FreefallWsClient("", "dry-run", false, title, logs::add) { _, _ ->
            error("Unexpected confirmation")
        }

        val wsField = FreefallWsClient::class.java.getDeclaredField("ws").apply { isAccessible = true }
        wsField.set(client, socket)
        val handleMessage = FreefallWsClient::class.java.getDeclaredMethod(
            "handleMessage",
            WebSocket::class.java,
            String::class.java,
        ).apply { isAccessible = true }

        var seq = 0
        fun sendTaskUpdate(id: Long, state: String, expectedCloses: Int = 0) {
            val task = JSONObject().put("task_id", id).put("state", state).put("title", title)
            seq++
            val event = JSONObject()
                .put("type", "task.updated")
                .put("data", task)
                .put("id", "evt_$seq")
                .put("session", "s_test")
                .put("ts", seq)
            handleMessage.invoke(client, socket, event.toString())
            assertEquals("Task $id $state closes", expectedCloses, socket.closes)
        }

        val first = 3_000_000_000_000_001L
        val second = first + 1
        sendTaskUpdate(first, "active")
        if (lateForFirst == null) {
            sendTaskUpdate(first, terminal, expectedCloses = 1)
        } else {
            sendTaskUpdate(second, "queued")
            sendTaskUpdate(first, "queued")
            sendTaskUpdate(second, "active")
            logs.clear()
            sendTaskUpdate(first, lateForFirst, expectedCloses = 0)
            assertFalse("Unrelated terminal update should be ignored", "Task $lateForFirst" in logs)
            sendTaskUpdate(second, terminal, expectedCloses = 1)
        }
    }

    @Test
    fun singleTaskTerminalUpdatesCloseSocket() {
        runScenario(lateForFirst = null, terminal = "done")
        runScenario(lateForFirst = null, terminal = "stopped")
    }

    @Test
    fun lateTerminalUpdateForPreviousTaskDoesNotCloseActiveTaskSocket() {
        runScenario(lateForFirst = "done", terminal = "done")
        runScenario(lateForFirst = "done", terminal = "stopped")
        runScenario(lateForFirst = "stopped", terminal = "done")
        runScenario(lateForFirst = "stopped", terminal = "stopped")
    }
}
