/*
 * Copyright 2026 LooseWireDev
 *
 * Part of Hermes Light. Session model selection mirrors Hermes Mobile
 * (https://github.com/Hy4ri/hermes-mobile), licensed under the Apache
 * License, Version 2.0. See NOTICE.
 */
package dev.loosewire.hermeslight

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

/** One selectable model, identified by its dashboard provider slug and model id. */
data class ModelOption(
    val provider: String,
    val model: String,
) {
    /** Provider/model caption for the ambient header and model list. */
    val label: String
        get() = if (provider.isBlank()) model else "$provider/$model"
}

/**
 * Model picker state for the open thread.
 *
 * [current] is the server-confirmed session model. It changes only after a `session.mutate`
 * acknowledgement or an authoritative `session.info`/resume snapshot, never on a local pick.
 * [confirmation] is the dashboard's guarded-model prompt; [AppController.confirmModel] resends the
 * same pick with the refusal's one-time token and [AppController.dismissModels] drops it.
 */
data class ModelSelectorState(
    val current: ModelOption? = null,
    val options: List<ModelOption> = emptyList(),
    val loading: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
    val confirmation: String? = null,
)

/** Catalog parsed from `GET api/config` and optionally enriched by `GET api/model/options`. */
internal data class ModelCatalog(
    val current: ModelOption?,
    val options: List<ModelOption>,
)

/** Model fields of a `session.resume` snapshot or a `session.info` event. */
internal data class ModelSnapshot(
    val model: ModelOption?,
    val revision: Int?,
    val generation: Int?,
)

/** The dashboard's answer to one `session.mutate operation=model`. */
internal sealed interface ModelSwitchReply {
    data class Applied(
        val option: ModelOption,
    ) : ModelSwitchReply

    data class ConfirmationRequired(
        val message: String,
        val token: String?,
    ) : ModelSwitchReply

    data class Refused(
        val message: String,
    ) : ModelSwitchReply
}

/**
 * Identity of one model request. A reply may only write state while the same session, connection
 * and dashboard profile are still selected, so a slow answer from an abandoned thread is ignored.
 */
internal data class ModelRequestScope(
    val sessionId: String,
    val connectionEpoch: Int,
    val profileId: String?,
) {
    fun owns(
        sessionId: String?,
        connectionEpoch: Int,
        profileId: String?,
    ): Boolean =
        this.sessionId == sessionId &&
            this.connectionEpoch == connectionEpoch &&
            this.profileId == profileId
}

internal object ModelConfig {
    private const val GENERIC_CONFIRMATION = "This model requires confirmation to switch."
    private const val REFUSED =
        "Dashboard refused the model switch — the session is unchanged."

    /**
     * `GET api/config` returns the saved profile config: `model` is the configured default model
     * id (a flattened `provider/model` string, or a legacy `{provider, default}` block) and
     * `providers.<slug>.models` lists each provider's models. No model catalog endpoint is
     * required to populate the picker.
     */
    fun parseConfig(root: JsonObject): ModelCatalog {
        val providerHint = root.string("provider")
        val modelElement = root["model"]
        val current =
            when (modelElement) {
                is JsonPrimitive -> parseModelId(modelElement.takeIf { it.isString }?.content, providerHint)
                is JsonObject ->
                    parseModelId(
                        modelElement.string("default")
                            ?: modelElement.string("model")
                            ?: modelElement.string("name"),
                        modelElement.string("provider") ?: providerHint,
                    )
                else -> null
            }
        val options = LinkedHashMap<String, ModelOption>()
        current?.let { addOption(options, it) }
        when (val providers = root["providers"]) {
            is JsonObject ->
                providers.forEach { (provider, entry) ->
                    if (entry is JsonObject) addProviderOptions(provider, entry, options)
                }
            is JsonArray ->
                providers.forEach { element ->
                    val entry = element as? JsonObject ?: return@forEach
                    addProviderOptions(
                        entry.string("slug") ?: entry.string("provider") ?: entry.string("name"),
                        entry,
                        options,
                    )
                }
            else -> Unit
        }
        when (val custom = root["custom_providers"]) {
            is JsonArray ->
                custom.forEach { element ->
                    val entry = element as? JsonObject ?: return@forEach
                    addProviderOptions(
                        entry.string("provider") ?: entry.string("slug") ?: entry.string("name"),
                        entry,
                        options,
                    )
                }
            is JsonObject ->
                custom.forEach { (provider, entry) ->
                    if (entry is JsonObject) addProviderOptions(provider, entry, options)
                }
            else -> Unit
        }
        return ModelCatalog(current, options.values.toList())
    }

    /**
     * `GET api/model/options` returns `{providers: [{slug, models: [...]}]}`. It enriches the
     * config catalog with authenticated provider models; malformed rows are skipped, never guessed.
     */
    fun parseOptions(root: JsonObject): List<ModelOption> {
        val options = LinkedHashMap<String, ModelOption>()
        when (val providers = root["providers"]) {
            is JsonArray ->
                providers.forEach { element ->
                    val entry = element as? JsonObject ?: return@forEach
                    addProviderOptions(
                        entry.string("slug") ?: entry.string("provider") ?: entry.string("name"),
                        entry,
                        options,
                    )
                }
            is JsonObject ->
                providers.forEach { (provider, entry) ->
                    if (entry is JsonObject) addProviderOptions(provider, entry, options)
                }
            else -> Unit
        }
        return options.values.toList()
    }

    /** A resume snapshot carries `{info: {model, provider}}` plus both mutation fences. */
    fun parseSnapshot(root: JsonObject): ModelSnapshot {
        val info = root["info"] as? JsonObject
        val model =
            parseModelId(
                info?.string("model") ?: root.string("model"),
                info?.string("provider") ?: root.string("provider"),
            )
        return ModelSnapshot(
            model = model,
            revision = root.int("revision"),
            generation = root.int("execution_generation"),
        )
    }

    /** Resolve a raw model id with an optional known provider into a picker option. */
    fun parseModelId(
        raw: String?,
        provider: String? = null,
    ): ModelOption? {
        val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val known = provider?.trim()?.takeIf { it.isNotEmpty() }
        if (known != null) {
            val prefix = "$known/"
            return ModelOption(known, text.removePrefix(prefix).takeIf { it.isNotEmpty() } ?: text)
        }
        val slash = text.indexOf('/')
        return if (slash > 0 && slash < text.lastIndex) {
            ModelOption(text.substring(0, slash), text.substring(slash + 1))
        } else {
            ModelOption("", text)
        }
    }

    /** Stable provider+model dedupe in first-seen order. */
    fun merge(vararg groups: List<ModelOption>): List<ModelOption> {
        val merged = LinkedHashMap<String, ModelOption>()
        groups.forEach { group -> group.forEach { addOption(merged, it) } }
        return merged.values.toList()
    }

    /** Maps one `session.mutate operation=model` result to an explicit outcome. */
    fun parseSwitch(
        result: JsonObject?,
        target: ModelOption,
    ): ModelSwitchReply {
        if (result == null) {
            return ModelSwitchReply.Refused("Dashboard did not answer the model switch — the session is unchanged.")
        }
        val status = result.string("status")?.lowercase()
        if ((result["ok"] as? JsonPrimitive)?.booleanOrNull == false) {
            return ModelSwitchReply.Refused(
                result.string("message") ?: result.string("detail") ?: REFUSED,
            )
        }
        if (status == "confirmation_required") {
            return ModelSwitchReply.ConfirmationRequired(
                message =
                    result.string("confirm_message")
                        ?: result.string("message")
                        ?: GENERIC_CONFIRMATION,
                token = result.string("confirm")?.takeIf { it.isNotBlank() },
            )
        }
        if (status == "nothing" || status == "refused" || status == "rejected" || status == "error") {
            return ModelSwitchReply.Refused(
                result.string("message") ?: result.string("detail") ?: REFUSED,
            )
        }
        val applied =
            parseModelId(
                result.string("model"),
                result.string("provider") ?: target.provider,
            )
        // Some gateways acknowledge without echoing the model; the target was accepted.
        return ModelSwitchReply.Applied(applied ?: target)
    }

    private fun addProviderOptions(
        providerRaw: String?,
        entry: JsonObject,
        sink: LinkedHashMap<String, ModelOption>,
    ) {
        val provider = providerRaw?.trim()?.takeIf { it.isNotEmpty() } ?: return
        if ((entry["enabled"] as? JsonPrimitive)?.booleanOrNull == false) return
        when (val models = entry["models"]) {
            is JsonObject ->
                models.keys.forEach { model -> addOption(sink, ModelOption(provider, model.trim())) }
            is JsonArray ->
                models.forEach { element ->
                    when (element) {
                        is JsonPrimitive ->
                            if (element.isString) {
                                addOption(sink, ModelOption(provider, element.content.trim()))
                            }
                        is JsonObject ->
                            (element.string("id") ?: element.string("model") ?: element.string("name"))
                                ?.let { addOption(sink, ModelOption(provider, it.trim())) }
                        else -> Unit
                    }
                }
            else -> Unit
        }
        (entry.string("model") ?: entry.string("default_model"))
            ?.let { addOption(sink, ModelOption(provider, it.trim())) }
    }

    private fun addOption(
        sink: LinkedHashMap<String, ModelOption>,
        option: ModelOption,
    ) {
        if (option.provider.isBlank() || option.model.isBlank()) return
        sink.putIfAbsent(option.key(), option)
    }

    private fun ModelOption.key(): String = "${provider.lowercase()}\u0000${model.lowercase()}"
}

internal fun ModelSelectorState.loadStarted(): ModelSelectorState = copy(loading = true, error = null, confirmation = null)

/**
 * A completed catalog load. [sessionCurrent] is the session-confirmed model the resume/info path
 * already established; it wins over the profile default in `GET api/config`. Without it the config
 * default becomes the display model until the session reports its own.
 */
internal fun ModelSelectorState.modelsLoaded(
    catalog: ModelCatalog,
    sessionCurrent: ModelOption? = null,
): ModelSelectorState =
    copy(
        current = sessionCurrent ?: catalog.current ?: current,
        options = ModelConfig.merge(options, catalog.options, listOfNotNull(sessionCurrent, catalog.current)),
        loading = false,
        error = null,
    )

/** A failed load never discards the last good catalog or the confirmed current model. */
internal fun ModelSelectorState.modelsFailed(message: String): ModelSelectorState = copy(loading = false, error = message)

internal fun ModelSelectorState.switchStarted(): ModelSelectorState =
    copy(saving = true, loading = false, error = null, confirmation = null)

/** Case-insensitive identity of one provider/model pick. */
internal fun ModelOption.sameModelAs(other: ModelOption): Boolean =
    provider.equals(other.provider, ignoreCase = true) && model.equals(other.model, ignoreCase = true)

internal fun ModelSelectorState.isCurrentModel(option: ModelOption): Boolean = current?.sameModelAs(option) == true

/** Only an accepted `session.mutate` moves the label; a local pick alone does not. */
internal fun ModelSelectorState.switchApplied(option: ModelOption): ModelSelectorState =
    copy(current = option, saving = false, error = null, confirmation = null)

internal fun ModelSelectorState.switchConfirmationRequired(message: String): ModelSelectorState =
    copy(saving = false, error = null, confirmation = message)

internal fun ModelSelectorState.switchFailed(message: String): ModelSelectorState =
    copy(saving = false, error = message, confirmation = null)

/** Dismissing the sheet drops an unanswered confirmation; a sent mutation is never cancelled. */
internal fun ModelSelectorState.dismissed(): ModelSelectorState = copy(error = null, confirmation = null)

/** Authoritative session model from a resume snapshot or `session.info`; no error/confirmation left. */
internal fun ModelSelectorState.sessionModel(option: ModelOption): ModelSelectorState = copy(current = option)

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

private fun JsonObject.int(key: String): Int? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    return primitive.intOrNull ?: primitive.content.toIntOrNull()
}
