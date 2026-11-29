package dev.loosewire.hermeslight

import dev.loosewire.hermeslight.ui.ambientModelLabel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelSelectorTest {
    private val json = Json { ignoreUnknownKeys = true }

    private fun objectOf(text: String): JsonObject = json.parseToJsonElement(text) as JsonObject

    @Test
    fun `config exposes provider-prefixed current and provider models`() {
        val catalog =
            ModelConfig.parseConfig(
                objectOf(
                    """
                    {
                      "model": "openai/gpt-5",
                      "providers": {
                        "openai": {
                          "models": {"gpt-5": {}, "gpt-5-mini": {}},
                          "model": "gpt-5"
                        },
                        "anthropic": {"models": ["claude-sonnet-4.6"]}
                      }
                    }
                    """,
                ),
            )

        assertEquals(ModelOption("openai", "gpt-5"), catalog.current)
        assertEquals(
            listOf(
                ModelOption("openai", "gpt-5"),
                ModelOption("openai", "gpt-5-mini"),
                ModelOption("anthropic", "claude-sonnet-4.6"),
            ),
            catalog.options,
        )
    }

    @Test
    fun `config accepts a legacy model block and array model rows`() {
        val catalog =
            ModelConfig.parseConfig(
                objectOf(
                    """
                    {
                      "model": {"provider": "anthropic", "default": "claude-sonnet-4.6"},
                      "providers": {
                        "anthropic": {
                          "models": ["claude-sonnet-4.6", {"id": "claude-opus-4.7"}],
                          "model": "claude-haiku"
                        }
                      }
                    }
                    """,
                ),
            )

        assertEquals(ModelOption("anthropic", "claude-sonnet-4.6"), catalog.current)
        assertEquals(
            listOf(
                ModelOption("anthropic", "claude-sonnet-4.6"),
                ModelOption("anthropic", "claude-opus-4.7"),
                ModelOption("anthropic", "claude-haiku"),
            ),
            catalog.options,
        )
    }

    @Test
    fun `model options endpoint enriches the catalog`() {
        val options =
            ModelConfig.parseOptions(
                objectOf(
                    """
                    {
                      "providers": [
                        {"slug": "openai", "models": ["gpt-5", "gpt-5-mini"]},
                        {"slug": "anthropic", "models": [{"id": "claude-sonnet-4.6"}]}
                      ]
                    }
                    """,
                ),
            )

        assertEquals(
            listOf(
                ModelOption("openai", "gpt-5"),
                ModelOption("openai", "gpt-5-mini"),
                ModelOption("anthropic", "claude-sonnet-4.6"),
            ),
            options,
        )
    }

    @Test
    fun `merge dedupes provider and model case-insensitively in first-seen order`() {
        val merged =
            ModelConfig.merge(
                listOf(ModelOption("openai", "gpt-5"), ModelOption("anthropic", "claude")),
                listOf(ModelOption("OpenAI", "GPT-5"), ModelOption("openai", "gpt-6")),
            )

        assertEquals(
            listOf(
                ModelOption("openai", "gpt-5"),
                ModelOption("anthropic", "claude"),
                ModelOption("openai", "gpt-6"),
            ),
            merged,
        )
    }

    @Test
    fun `loading keeps the confirmed model and merges the new catalog`() {
        val previous = ModelOption("openai", "gpt-5")
        val old = ModelSelectorState(current = previous, options = listOf(previous))
        val loading = old.loadStarted()

        assertTrue(loading.loading)
        assertNull(loading.error)
        assertNull(loading.confirmation)

        val loaded =
            loading.modelsLoaded(
                ModelCatalog(
                    current = ModelOption("openai", "gpt-6"),
                    options = listOf(ModelOption("openai", "gpt-6"), previous),
                ),
            )

        assertEquals(ModelOption("openai", "gpt-6"), loaded.current)
        assertEquals(listOf(previous, ModelOption("openai", "gpt-6")), loaded.options)
        assertFalse(loaded.loading)
    }

    @Test
    fun `a session model outranks the profile default`() {
        val sessionModel = ModelOption("anthropic", "claude-sonnet-4.6")
        val loaded =
            ModelSelectorState(current = ModelOption("openai", "gpt-5"))
                .modelsLoaded(
                    ModelCatalog(ModelOption("openai", "gpt-6"), emptyList()),
                    sessionCurrent = sessionModel,
                )

        assertEquals(sessionModel, loaded.current)
        assertTrue(loaded.options.contains(sessionModel))
        assertTrue(loaded.options.contains(ModelOption("openai", "gpt-6")))
    }

    @Test
    fun `a failed load keeps the last good model and catalog`() {
        val current = ModelOption("openai", "gpt-5")
        val failed =
            ModelSelectorState(current = current, options = listOf(current))
                .loadStarted()
                .modelsFailed("Dashboard unreachable — check address")

        assertEquals(current, failed.current)
        assertEquals(listOf(current), failed.options)
        assertFalse(failed.loading)
        assertEquals("Dashboard unreachable — check address", failed.error)
    }

    @Test
    fun `an accepted switch moves the label only after the acknowledgement`() {
        val old = ModelOption("openai", "gpt-5")
        val target = ModelOption("openai", "gpt-6")
        val waiting = ModelSelectorState(current = old).switchStarted()

        assertTrue(waiting.saving)
        assertEquals(old, waiting.current)
        assertEquals("openai/gpt-5", waiting.ambientModelLabel())

        val reply =
            ModelConfig.parseSwitch(
                objectOf("""{"status":"ok","model":"gpt-6","provider":"openai"}"""),
                target,
            )
        assertTrue(reply is ModelSwitchReply.Applied)
        reply as ModelSwitchReply.Applied

        val applied = waiting.switchApplied(reply.option)
        assertEquals(target, applied.current)
        assertFalse(applied.saving)
        assertNull(applied.error)
        assertEquals("openai/gpt-6", applied.ambientModelLabel())
        assertTrue(applied.isCurrentModel(ModelOption("OpenAI", "GPT-6")))
        assertFalse(applied.isCurrentModel(old))
    }

    @Test
    fun `a guarded model surfaces confirmation without changing the current model`() {
        val old = ModelOption("openai", "gpt-5")
        val target = ModelOption("openai", "expensive")
        val reply =
            ModelConfig.parseSwitch(
                objectOf(
                    """{"status":"confirmation_required","confirm":"token-1",""" +
                        """"confirm_message":"expensive IS EXPENSIVE"}""",
                ),
                target,
            )

        assertTrue(reply is ModelSwitchReply.ConfirmationRequired)
        reply as ModelSwitchReply.ConfirmationRequired
        assertEquals("token-1", reply.token)

        val state =
            ModelSelectorState(current = old)
                .switchStarted()
                .switchConfirmationRequired(reply.message)

        assertEquals(old, state.current)
        assertEquals("expensive IS EXPENSIVE", state.confirmation)
        assertFalse(state.saving)
        assertEquals("openai/gpt-5", state.ambientModelLabel())
    }

    @Test
    fun `confirmation missing its token cannot be confirmed`() {
        val reply =
            ModelConfig.parseSwitch(
                objectOf("""{"status":"confirmation_required","confirm_message":"expensive IS EXPENSIVE"}"""),
                ModelOption("openai", "expensive"),
            )

        assertTrue(reply is ModelSwitchReply.ConfirmationRequired)
        assertNull((reply as ModelSwitchReply.ConfirmationRequired).token)
    }

    @Test
    fun `the confirmed retry applies the same pick and moves the label once`() {
        val old = ModelOption("openai", "gpt-5")
        val target = ModelOption("openai", "expensive")
        val awaiting =
            ModelSelectorState(current = old)
                .switchStarted()
                .switchConfirmationRequired("expensive IS EXPENSIVE")

        val retry =
            ModelConfig.parseSwitch(
                objectOf("""{"status":"ok","model":"expensive","provider":"openai"}"""),
                target,
            )
        assertTrue(retry is ModelSwitchReply.Applied)

        val applied = awaiting.switchStarted().switchApplied((retry as ModelSwitchReply.Applied).option)
        assertEquals(target, applied.current)
        assertNull(applied.confirmation)
        assertFalse(applied.saving)
    }

    @Test
    fun `a refused or unanswered switch preserves the confirmed model`() {
        val old = ModelOption("openai", "gpt-5")
        val refused = ModelConfig.parseSwitch(objectOf("""{"status":"error","message":"unknown model"}"""), old)
        assertTrue(refused is ModelSwitchReply.Refused)

        val unanswered = ModelConfig.parseSwitch(null, old)
        assertTrue(unanswered is ModelSwitchReply.Refused)

        val state =
            ModelSelectorState(current = old)
                .switchStarted()
                .switchFailed((refused as ModelSwitchReply.Refused).message)

        assertEquals(old, state.current)
        assertFalse(state.saving)
        assertEquals("unknown model", state.error)
        assertNull(state.confirmation)
    }

    @Test
    fun `dismiss clears an unanswered confirmation without cancelling a sent mutation`() {
        val pending =
            ModelSelectorState(saving = false, confirmation = "continue?", error = "old")
                .dismissed()
        assertNull(pending.confirmation)
        assertNull(pending.error)

        val saving =
            ModelSelectorState(saving = true, error = "old")
                .dismissed()
        assertTrue(saving.saving)
        assertNull(saving.error)
    }

    @Test
    fun `a reply from an abandoned session, connection or profile is stale`() {
        val scope = ModelRequestScope("session-a", 4, "profile-a")

        assertTrue(scope.owns("session-a", 4, "profile-a"))
        assertFalse(scope.owns("session-b", 4, "profile-a"))
        assertFalse(scope.owns("session-a", 5, "profile-a"))
        assertFalse(scope.owns("session-a", 4, "profile-b"))
        assertFalse(scope.owns(null, 4, "profile-a"))
    }

    @Test
    fun `resume snapshot recovers the session model and both mutation fences`() {
        val snapshot =
            ModelConfig.parseSnapshot(
                objectOf(
                    """
                    {
                      "session_id": "runtime-1",
                      "revision": 12,
                      "execution_generation": 3,
                      "info": {"model": "claude-sonnet-4.6", "provider": "anthropic"}
                    }
                    """,
                ),
            )

        assertEquals(ModelOption("anthropic", "claude-sonnet-4.6"), snapshot.model)
        assertEquals(12, snapshot.revision)
        assertEquals(3, snapshot.generation)
    }

    @Test
    fun `session info without a provider splits a provider-prefixed model`() {
        val snapshot =
            ModelConfig.parseSnapshot(
                objectOf("""{"revision": 2, "execution_generation": 1, "model": "openai/gpt-5"}"""),
            )

        assertEquals(ModelOption("openai", "gpt-5"), snapshot.model)
    }

    @Test
    fun `model identity ignores case`() {
        assertTrue(ModelOption("OpenAI", "GPT-5").sameModelAs(ModelOption("openai", "gpt-5")))
        assertFalse(ModelOption("openai", "gpt-5").sameModelAs(ModelOption("openai", "gpt-6")))
    }

    @Test
    fun `option labels are provider slash model`() {
        assertEquals("openai/gpt-5", ModelOption("openai", "gpt-5").label)
        assertEquals("gpt-5", ModelOption("", "gpt-5").label)
    }

    @Test
    fun `malformed config yields an empty catalog rather than guesses`() {
        val catalog = ModelConfig.parseConfig(buildJsonObject { put("model", "") })

        assertNull(catalog.current)
        assertTrue(catalog.options.isEmpty())
    }
}
