import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const [checkout, mode] = process.argv.slice(2);
if (!checkout || (mode !== undefined && mode !== '--check') || process.argv.length > 4) {
  throw new Error('用法：node build_tools/sync_codex_kotlin_types.mjs <Codex checkout> [--check]');
}

const androidRoot = fileURLToPath(new URL('../', import.meta.url));
const schemaRoot = resolve(checkout, 'codex-rs/app-server-protocol/schema/json/v2');
const kotlinRoot = resolve(androidRoot, 'android-agent-host/src/main/java/com/ririv/infinity/webui/protocol');
const typeNames = ['ThreadReadParams'];
const primitives = new Map([['string', 'String'], ['boolean', 'Boolean']]);

function requireKeys(object, allowed, context) {
  for (const key of Object.keys(object)) {
    if (!allowed.includes(key)) throw new Error(`${context}：尚不支持 ${key}`);
  }
}

function generate(schema, name) {
  requireKeys(schema, ['$schema', 'title', 'type', 'description', 'properties', 'required'], name);
  if (schema.title !== name || schema.type !== 'object' || !schema.properties) {
    throw new Error(`${name}：需要有明确名称和字段的对象 Schema`);
  }
  const required = new Set(schema.required ?? []);
  const names = Object.keys(schema.properties).sort();
  for (const key of required) {
    if (!Object.hasOwn(schema.properties, key)) throw new Error(`${name}：必填字段不存在：${key}`);
  }
  const fields = names.map(key => {
    if (!/^[a-zA-Z_][a-zA-Z0-9_]*$/.test(key)) throw new Error(`${name}：字段名非法：${key}`);
    const shape = schema.properties[key];
    requireKeys(shape, ['description', 'type'], `${name}.${key}`);
    const type = primitives.get(shape.type);
    if (!type) throw new Error(`${name}.${key}：尚不支持该字段类型`);
    return { key, type, optional: !required.has(key) };
  }).sort((a, b) => Number(a.optional) - Number(b.optional));

  const params = fields.map(({ key, type, optional }) =>
    `    val \`${key}\`: ${type}${optional ? '? = null' : ''},`,
  );
  const writes = fields.map(({ key, optional }) => optional
    ? `        \`${key}\`?.let { put("${key}", it) }`
    : `        put("${key}", \`${key}\`)`);
  return [
    '// 由 Codex app-server JSON Schema 生成，请勿手改。',
    'package com.ririv.infinity.webui.protocol',
    '',
    'import org.json.JSONObject',
    '',
    `data class ${name}(`,
    ...params,
    ') {',
    '    fun toJson(): JSONObject = JSONObject().apply {',
    ...writes,
    '    }',
    '}',
    '',
  ].join('\n');
}

for (const name of typeNames) {
  const schema = JSON.parse(readFileSync(resolve(schemaRoot, `${name}.json`), 'utf8'));
  const output = resolve(kotlinRoot, `${name}.kt`);
  const next = generate(schema, name);
  if (mode === '--check') {
    if (readFileSync(output, 'utf8') !== next) throw new Error(`${name} 的 Kotlin 产物已过期`);
  } else {
    mkdirSync(kotlinRoot, { recursive: true });
    writeFileSync(output, next);
  }
}
