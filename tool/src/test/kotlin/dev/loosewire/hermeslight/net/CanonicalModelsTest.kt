/*
 * Copyright 2026 LooseWireDev
 *
 * Part of Hermes Light. Guards the generated canonical wire models against a stale generation:
 * every model must decode the sample its generator emitted from the pinned catalog.
 */
package dev.loosewire.hermeslight.net

import dev.loosewire.hermeslight.net.contract.ApprovalRespondParams
import dev.loosewire.hermeslight.net.contract.ApprovalRespondResult
import dev.loosewire.hermeslight.net.contract.CanonicalSamples
import dev.loosewire.hermeslight.net.contract.CanonicalWire
import dev.loosewire.hermeslight.net.contract.ClarifyRespondParams
import dev.loosewire.hermeslight.net.contract.ClarifyRespondResult
import dev.loosewire.hermeslight.net.contract.ClientCapabilitiesParams
import dev.loosewire.hermeslight.net.contract.ClientCapabilitiesResult
import dev.loosewire.hermeslight.net.contract.ClientHelloParams
import dev.loosewire.hermeslight.net.contract.ClientHelloResult
import dev.loosewire.hermeslight.net.contract.CommandsCatalogParams
import dev.loosewire.hermeslight.net.contract.CommandsCatalogResult
import dev.loosewire.hermeslight.net.contract.ConfigGetParams
import dev.loosewire.hermeslight.net.contract.ConfigGetResult
import dev.loosewire.hermeslight.net.contract.ModelOptionsParams
import dev.loosewire.hermeslight.net.contract.ModelOptionsResult
import dev.loosewire.hermeslight.net.contract.ProfilesListParams
import dev.loosewire.hermeslight.net.contract.ProfilesListResult
import dev.loosewire.hermeslight.net.contract.PromptSubmitParams
import dev.loosewire.hermeslight.net.contract.PromptSubmitResult
import dev.loosewire.hermeslight.net.contract.RequestAnswerParams
import dev.loosewire.hermeslight.net.contract.RequestAnswerResult
import dev.loosewire.hermeslight.net.contract.RuntimeDescribeParams
import dev.loosewire.hermeslight.net.contract.RuntimeDescribeResult
import dev.loosewire.hermeslight.net.contract.SessionCreateParams
import dev.loosewire.hermeslight.net.contract.SessionCreateResult
import dev.loosewire.hermeslight.net.contract.SessionEventsSinceParams
import dev.loosewire.hermeslight.net.contract.SessionEventsSinceResult
import dev.loosewire.hermeslight.net.contract.SessionHistoryParams
import dev.loosewire.hermeslight.net.contract.SessionHistoryResult
import dev.loosewire.hermeslight.net.contract.SessionInterruptParams
import dev.loosewire.hermeslight.net.contract.SessionInterruptResult
import dev.loosewire.hermeslight.net.contract.SessionListParams
import dev.loosewire.hermeslight.net.contract.SessionListResult
import dev.loosewire.hermeslight.net.contract.SessionMutateParams
import dev.loosewire.hermeslight.net.contract.SessionMutateResult
import dev.loosewire.hermeslight.net.contract.SessionResumeParams
import dev.loosewire.hermeslight.net.contract.SessionResumeResult
import dev.loosewire.hermeslight.net.contract.SessionStatusParams
import dev.loosewire.hermeslight.net.contract.SessionStatusResult
import dev.loosewire.hermeslight.net.contract.SessionSteerParams
import dev.loosewire.hermeslight.net.contract.SessionSteerResult
import kotlin.test.Test
import kotlin.test.assertEquals

class CanonicalModelsTest {
    @Test
    fun `every generated parameter model decodes its sample`() {
        CanonicalWire.decode<RuntimeDescribeParams>(CanonicalSamples.RUNTIME_DESCRIBE_PARAMS)
        CanonicalWire.decode<ClientCapabilitiesParams>(CanonicalSamples.CLIENT_CAPABILITIES_PARAMS)
        CanonicalWire.decode<ClientHelloParams>(CanonicalSamples.CLIENT_HELLO_PARAMS)
        CanonicalWire.decode<SessionCreateParams>(CanonicalSamples.SESSION_CREATE_PARAMS)
        CanonicalWire.decode<SessionListParams>(CanonicalSamples.SESSION_LIST_PARAMS)
        CanonicalWire.decode<SessionResumeParams>(CanonicalSamples.SESSION_RESUME_PARAMS)
        CanonicalWire.decode<SessionHistoryParams>(CanonicalSamples.SESSION_HISTORY_PARAMS)
        CanonicalWire.decode<SessionStatusParams>(CanonicalSamples.SESSION_STATUS_PARAMS)
        CanonicalWire.decode<SessionEventsSinceParams>(CanonicalSamples.SESSION_EVENTS_SINCE_PARAMS)
        CanonicalWire.decode<SessionInterruptParams>(CanonicalSamples.SESSION_INTERRUPT_PARAMS)
        CanonicalWire.decode<SessionSteerParams>(CanonicalSamples.SESSION_STEER_PARAMS)
        CanonicalWire.decode<PromptSubmitParams>(CanonicalSamples.PROMPT_SUBMIT_PARAMS)
        CanonicalWire.decode<RequestAnswerParams>(CanonicalSamples.REQUEST_ANSWER_PARAMS)
        CanonicalWire.decode<ApprovalRespondParams>(CanonicalSamples.APPROVAL_RESPOND_PARAMS)
        CanonicalWire.decode<ClarifyRespondParams>(CanonicalSamples.CLARIFY_RESPOND_PARAMS)
        CanonicalWire.decode<ModelOptionsParams>(CanonicalSamples.MODEL_OPTIONS_PARAMS)
        CanonicalWire.decode<ConfigGetParams>(CanonicalSamples.CONFIG_GET_PARAMS)
        CanonicalWire.decode<ProfilesListParams>(CanonicalSamples.PROFILES_LIST_PARAMS)
        CanonicalWire.decode<CommandsCatalogParams>(CanonicalSamples.COMMANDS_CATALOG_PARAMS)
        CanonicalWire.decode<SessionMutateParams>(CanonicalSamples.SESSION_MUTATE_PARAMS)
    }

    @Test
    fun `every generated result model decodes its sample`() {
        CanonicalWire.decode<RuntimeDescribeResult>(CanonicalSamples.RUNTIME_DESCRIBE_RESULT)
        CanonicalWire.decode<ClientCapabilitiesResult>(CanonicalSamples.CLIENT_CAPABILITIES_RESULT)
        CanonicalWire.decode<ClientHelloResult>(CanonicalSamples.CLIENT_HELLO_RESULT)
        CanonicalWire.decode<SessionCreateResult>(CanonicalSamples.SESSION_CREATE_RESULT)
        CanonicalWire.decode<SessionListResult>(CanonicalSamples.SESSION_LIST_RESULT)
        CanonicalWire.decode<SessionResumeResult>(CanonicalSamples.SESSION_RESUME_RESULT)
        CanonicalWire.decode<SessionHistoryResult>(CanonicalSamples.SESSION_HISTORY_RESULT)
        CanonicalWire.decode<SessionStatusResult>(CanonicalSamples.SESSION_STATUS_RESULT)
        CanonicalWire.decode<SessionEventsSinceResult>(CanonicalSamples.SESSION_EVENTS_SINCE_RESULT)
        CanonicalWire.decode<SessionInterruptResult>(CanonicalSamples.SESSION_INTERRUPT_RESULT)
        CanonicalWire.decode<SessionSteerResult>(CanonicalSamples.SESSION_STEER_RESULT)
        CanonicalWire.decode<PromptSubmitResult>(CanonicalSamples.PROMPT_SUBMIT_RESULT)
        CanonicalWire.decode<RequestAnswerResult>(CanonicalSamples.REQUEST_ANSWER_RESULT)
        CanonicalWire.decode<ApprovalRespondResult>(CanonicalSamples.APPROVAL_RESPOND_RESULT)
        CanonicalWire.decode<ClarifyRespondResult>(CanonicalSamples.CLARIFY_RESPOND_RESULT)
        CanonicalWire.decode<ModelOptionsResult>(CanonicalSamples.MODEL_OPTIONS_RESULT)
        CanonicalWire.decode<ConfigGetResult>(CanonicalSamples.CONFIG_GET_RESULT)
        CanonicalWire.decode<ProfilesListResult>(CanonicalSamples.PROFILES_LIST_RESULT)
        CanonicalWire.decode<CommandsCatalogResult>(CanonicalSamples.COMMANDS_CATALOG_RESULT)
        CanonicalWire.decode<SessionMutateResult>(CanonicalSamples.SESSION_MUTATE_RESULT)
    }

    @Test
    fun `runtime describe keeps the owner's negotiation fields`() {
        val info =
            CanonicalWire.decode<RuntimeDescribeResult>(
                """{"instance_id":"i","profile_id":"p","authority_epoch":7,"capabilities":["server-requests"],
                    "session_create":{"sources":["tui","gui"],"parameters":["title","client"]}}""",
            )
        assertEquals(7L, info.authorityEpoch)
        assertEquals(listOf("server-requests"), info.capabilities)
    }
}
