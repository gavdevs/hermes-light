#!/usr/bin/env python3
"""Generate kotlinx.serialization wire models from the pinned canonical gateway catalog.

The owner validates every frame against `tui_gateway/contracts/*.py` before a handler runs, and
publishes that catalog as OpenRPC (`gateway-contract.openrpc.json`). This script reads the pinned
copy plus a checked-in allow-list of methods and emits only the top-level params/results the app
uses. Nested contract shapes stay `JsonElement` on purpose: the phone reads a handful of fields per
method and must not drag 951 schemas into the APK. Regeneration is explicit:

    scripts/gen-canonical-models.py

`@SerialName` on every property means no wire parameter name is ever hand-typed at a call site.
"""

from __future__ import annotations

import argparse
import json
import keyword
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
DEFAULT_CONTRACT = ROOT / "tool/src/main/resources/contract/hermes-gateway-v1-v1.0.0.openrpc.json"
DEFAULT_METHODS = ROOT / "contracts/canonical-methods.txt"
DEFAULT_OUT = ROOT / "tool/src/main/kotlin/dev/loosewire/hermeslight/net/contract/CanonicalModels.kt"

KOTLIN_KEYWORDS = {
    "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in",
    "interface", "is", "null", "object", "package", "return", "super", "this", "throw",
    "true", "try", "typealias", "typeof", "val", "var", "when", "while", "by", "catch",
    "constructor", "delegate", "dynamic", "field", "file", "finally", "get", "import", "init",
    "param", "property", "receiver", "set", "setparam", "where", "actual", "abstract",
    "annotation", "companion", "const", "crossinline", "data", "enum", "expect", "external",
    "final", "infix", "inline", "inner", "internal", "lateinit", "noinline", "open", "operator",
    "out", "override", "private", "protected", "public", "reified", "sealed", "suspend",
    "tailrec", "vararg",
}


def snake_to_camel(name: str) -> str:
    parts = re.split(r"[._\-]+", name)
    if not parts:
        return name
    first = re.sub(r"[^0-9A-Za-z]", "", parts[0])
    rest = ["".join(piece[:1].upper() + piece[1:] for piece in re.split(r"[^0-9A-Za-z]", part)) for part in parts[1:]]
    return first + "".join(rest)


def pascal(name: str) -> str:
    camel = snake_to_camel(name)
    return camel[:1].upper() + camel[1:]


def kotlin_name(name: str) -> str:
    cleaned = re.sub(r"[^0-9A-Za-z_]", "_", snake_to_camel(name))
    if not cleaned or cleaned[0].isdigit():
        cleaned = "_" + cleaned
    if cleaned in KOTLIN_KEYWORDS:
        return f"`{cleaned}`"
    return cleaned


def method_key(name: str) -> str:
    return re.sub(r"[^0-9A-Za-z]+", "_", name).strip("_").upper()


def ref_name(schema: dict) -> str | None:
    ref = schema.get("$ref")
    if isinstance(ref, str) and ref.startswith("#/components/schemas/"):
        return ref.rsplit("/", 1)[-1]
    return None


def resolve(schema: dict, catalog: dict) -> dict:
    seen: set[str] = set()
    current = schema
    while True:
        name = ref_name(current)
        if not name or name in seen:
            return current
        seen.add(name)
        current = catalog.get("components", {}).get("schemas", {}).get(name, current)


def branches(schema: dict) -> list[dict]:
    for key in ("anyOf", "oneOf"):
        value = schema.get(key)
        if isinstance(value, list):
            return [branch for branch in value if not is_null(branch)]
    return [schema]


def is_null(schema: dict) -> bool:
    if schema.get("type") == "null":
        return True
    if isinstance(schema.get("enum"), list) and schema["enum"] == [None]:
        return True
    return False


def allows_null(schema: dict) -> bool:
    if schema.get("type") == "null":
        return True
    if isinstance(schema.get("type"), list) and "null" in schema["type"]:
        return True
    for key in ("anyOf", "oneOf"):
        value = schema.get(key)
        if isinstance(value, list) and any(is_null(branch) for branch in value):
            return True
    return False


def scalar_type(schema: dict) -> str | None:
    """A Kotlin type for every shape the phone reads; None means keep the value as JsonElement."""
    schema = resolve(schema, {})
    if ref_name(schema):
        return None
    if isinstance(schema.get("enum"), list):
        return "String"
    kind = schema.get("type")
    if isinstance(kind, list):
        kind = next((entry for entry in kind if entry != "null"), None)
    if isinstance(kind, dict):
        kind = kind.get("type")
    if kind == "string":
        return "String"
    if kind == "integer":
        return "Long"
    if kind == "number":
        return "Double"
    if kind == "boolean":
        return "Boolean"
    if kind == "array":
        items = schema.get("items")
        if isinstance(items, dict):
            inner = scalar_type(items)
            if inner in ("String", "Long", "Double", "Boolean"):
                return f"List<{inner}>"
        return "List<JsonElement>"
    if kind == "object":
        return "JsonObject"
    return None


def field_type(schema: dict, catalog: dict) -> str:
    if ref_name(schema):
        return "JsonElement"
    for key in ("anyOf", "oneOf"):
        value = schema.get(key)
        if isinstance(value, list):
            concrete = [branch for branch in value if not is_null(branch)]
            if len(concrete) == 1:
                return field_type(concrete[0], catalog)
            return "JsonElement"
    concrete = scalar_type(schema)
    return concrete or "JsonElement"


def sample(schema: dict, catalog: dict, seen: set[str] | None = None) -> object:
    """A minimal valid JSON value, used by the generated-model decode test."""
    seen = seen or set()
    name = ref_name(schema)
    if name:
        if name in seen:
            return {}
        resolved = catalog.get("components", {}).get("schemas", {}).get(name, {})
        return sample(resolved, catalog, seen | {name})
    for key in ("anyOf", "oneOf"):
        value = schema.get(key)
        if isinstance(value, list):
            concrete = [branch for branch in value if not is_null(branch)]
            if concrete:
                return sample(concrete[0], catalog, seen)
            return None
    if isinstance(schema.get("enum"), list) and schema["enum"]:
        value = schema["enum"][0]
        return value if value is not None else None
    kind = schema.get("type")
    if isinstance(kind, list):
        kind = next((entry for entry in kind if entry != "null"), None)
    if kind == "string":
        return "x"
    if kind == "integer":
        return 0
    if kind == "number":
        return 0.0
    if kind == "boolean":
        return False
    if kind == "array":
        return []
    if kind == "object":
        return {}
    return {}


def method_schema(entry: dict) -> tuple[dict, dict]:
    params = (entry.get("params") or [{}])[0].get("schema", {})
    result = entry.get("result", {}).get("schema", {})
    return params, result


def sample_const(name: str, value: object) -> str:
    """A raw-string constant whose JSON is pretty-printed so no line exceeds the lint width."""
    body = json.dumps(value, indent=2)
    return f'    const val {name} = """\n{body}\n"""'

def build(catalog: dict, methods: list[str]) -> str:
    by_name: dict[str, dict] = {}
    for entry in catalog.get("methods", []) or []:
        by_name[entry["name"]] = entry
    # Canonical overrides are the wire a `hermes-gateway-v1` client actually speaks.
    for entry in catalog.get("x-canonical-methods", []) or []:
        by_name[entry["name"]] = entry

    missing = [name for name in methods if name not in by_name]
    if missing:
        raise SystemExit(f"methods missing from the pinned catalog: {', '.join(missing)}")

    classes: list[str] = []
    samples: list[str] = []
    constants: list[str] = []

    for method in methods:
        params_schema, result_schema = method_schema(by_name[method])
        base = pascal(method)
        constants.append(f'    const val {method_key(method)} = "{method}"')

        for label, schema in (("Params", params_schema), ("Result", result_schema)):
            class_name = f"{base}{label}"
            concrete = resolve(schema, catalog)
            alternatives = [branch for key in ("anyOf", "oneOf") for branch in (concrete.get(key) or []) if not is_null(branch)]
            if alternatives:
                classes.append(f"/** `{method}` {label.lower()}: one of several contract shapes. */\ntypealias {class_name} = JsonElement\n")
                value = sample(concrete, catalog)
                samples.append(sample_const(f"{method_key(method)}_{label.upper()}", value))
                continue
            properties = concrete.get("properties")
            required = set(concrete.get("required") or [])
            if not isinstance(properties, dict) or not properties:
                classes.append(f"/** `{method}` {label.lower()}: an open contract object. */\ntypealias {class_name} = JsonObject\n")
                value = sample(concrete, catalog)
                samples.append(sample_const(f"{method_key(method)}_{label.upper()}", value))
                continue

            lines = [f"/** `{method}` {label.lower()} (`{snake_to_camel(method)}`). Generated; do not edit. */", "@Serializable", f"data class {class_name}("]
            fields: list[str] = []
            for wire_name, prop_schema in properties.items():
                prop_schema = prop_schema if isinstance(prop_schema, dict) else {}
                nullable = wire_name not in required or allows_null(prop_schema)
                kind = field_type(prop_schema, catalog)
                if nullable:
                    kind = f"{kind}?"
                annotation = f'@SerialName("{wire_name}") '
                default = " = null" if nullable else ""
                fields.append(f"    {annotation}val {kotlin_name(wire_name)}: {kind}{default},")
            if not fields:
                lines.append(")")
            else:
                lines.extend(fields)
                lines.append(")")
            classes.append("\n".join(lines) + "\n")

            sample_obj = {}
            for wire_name, prop_schema in properties.items():
                if wire_name in required:
                    sample_obj[wire_name] = sample(prop_schema if isinstance(prop_schema, dict) else {}, catalog)
            samples.append(sample_const(f"{method_key(method)}_{label.upper()}", sample_obj))

    methods_object = "object CanonicalMethods {\n" + "\n".join(constants) + "\n}\n"
    return (
        HEADER
        + "\n/** Method names from the pinned catalog; never type a wire method name by hand. */\n"
        + methods_object
        + "\n"
        + "\n".join(classes)
    ) + WIRE_OBJECT + "object CanonicalSamples {\n" + "\n".join(samples) + "\n}\n"


HEADER = '''/*
 * Copyright 2026 LooseWireDev
 *
 * GENERATED FILE - DO NOT EDIT. Source: scripts/gen-canonical-models.py
 * Contract: contracts/canonical-methods.txt + the pinned hermes-gateway-v1 OpenRPC catalog.
 * Provenance of the catalog: tool/src/main/resources/contract/PROVENANCE.md
 */
package dev.loosewire.hermeslight.net.contract

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
'''

WIRE_OBJECT = '''
/**
 * One encoding for every canonical frame: unknown owner fields are tolerated, absent optionals are
 * omitted, and defaults are not sent unless the caller set them.
 */
object CanonicalWire {
    val json =
        Json {
            ignoreUnknownKeys = true
            explicitNulls = false
            encodeDefaults = false
        }

    inline fun <reified T> decode(text: String): T = json.decodeFromString(text)

    inline fun <reified T> encode(value: T): JsonObject = json.encodeToJsonElement(value).jsonObject
}

'''


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--contract", type=Path, default=DEFAULT_CONTRACT)
    parser.add_argument("--methods", type=Path, default=DEFAULT_METHODS)
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT)
    parser.add_argument("--check", action="store_true", help="fail when the committed output is stale")
    args = parser.parse_args()

    catalog = json.loads(args.contract.read_text())
    methods = [line.strip() for line in args.methods.read_text().splitlines() if line.strip() and not line.strip().startswith("#")]
    rendered = build(catalog, methods)

    if args.check:
        current = args.out.read_text() if args.out.exists() else ""
        if current != rendered:
            print(f"stale generated models: run {Path(__file__).name}", file=sys.stderr)
            return 1
        return 0

    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(rendered)
    shown = args.out.relative_to(ROOT) if args.out.is_relative_to(ROOT) else args.out
    print(f"wrote {shown} ({len(methods)} methods)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
