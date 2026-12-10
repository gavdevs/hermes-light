/*
 * Copyright 2026 LooseWireDev
 *
 * Part of Hermes Light. A resume snapshot rebuilds the live turn without inventing a user row.
 */
package dev.loosewire.hermeslight.net

import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class InflightResumeTest {
    @Test
    fun `inflight assistant text becomes stream events and a hidden prompt is not shown`() {
        val snapshot =
            """{"session_id":"runtime","inflight":{"user":"hello","assistant":"partial answer",
                "streaming":true,"display_kind":null}}"""
        val events = GatewayEventParser.inflightEvents(hermesJson.parseToJsonElement(snapshot).jsonObject, "runtime")

        assertEquals(2, events.size)
        assertTrue(events[0] is GatewayEvent.MessageStart)
        assertEquals("partial answer", (events[1] as GatewayEvent.MessageDelta).text)

        val hidden =
            """{"session_id":"runtime","inflight":{"user":"hello","assistant":"x",
                "streaming":true,"display_kind":"hidden"}}"""
        assertTrue(GatewayEventParser.inflightEvents(hermesJson.parseToJsonElement(hidden).jsonObject, "runtime").isEmpty())
    }

    @Test
    fun `request cancel carries the withdrawn frame id`() {
        val frame =
            GatewayEventParser.parse(
                """{"jsonrpc":"2.0","method":"event","params":{"type":"request.cancel",
                    "payload":{"id":"req-1","method":"approval","reason":"timeout"}}}""",
            ) as ParsedFrame.Event
        val event = frame.event as GatewayEvent.RequestCancelled
        assertEquals("req-1", event.requestId)
        assertEquals("approval", event.method)
        assertEquals("timeout", event.reason)
    }
}
