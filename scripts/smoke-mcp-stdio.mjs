import assert from "node:assert/strict";
import { resolve } from "node:path";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { getDefaultEnvironment, StdioClientTransport } from "@modelcontextprotocol/sdk/client/stdio.js";

const serverPath = resolve("apps/mcp-server/dist/index.js");
const transport = new StdioClientTransport({
  command: process.execPath,
  args: [serverPath],
  cwd: process.cwd(),
  env: {
    ...getDefaultEnvironment(),
    MINECRAFT_BRIDGE_TOKEN: "stdio-smoke-test-token-with-at-least-32-chars",
    MINECRAFT_BRIDGE_PORT: "0",
  },
});
const client = new Client({ name: "minecraft-ai-bridge-stdio-smoke", version: "0.1.0" });

try {
  await client.connect(transport);
  const tools = await client.listTools();
  assert.deepEqual(tools.tools.map((tool) => tool.name), [
    "minecraft_status",
    "get_world_info",
    "get_player_state",
    "get_player_inventory",
    "get_block_state",
    "break_block",
    "get_player_region",
    "get_recipe_snapshot",
    "get_quest_snapshot",
    "inspect_schematic",
    "download_schematic",
    "list_schematics",
    "search_schematics",
    "get_schematic_info",
    "get_schematic_materials",
    "propose_schematic_build",
    "get_schematic_build_status",
    "get_registry_snapshot",
  ]);

  const status = await client.callTool({
    name: "minecraft_status",
    arguments: {},
  });
  assert.equal(status.isError, true);
  assert.ok(Array.isArray(status.content));
  const text = status.content.find(
    (item) =>
      typeof item === "object" &&
      item !== null &&
      "type" in item &&
      item.type === "text" &&
      "text" in item &&
      typeof item.text === "string",
  );
  assert.ok(text && "text" in text && text.text.includes("not connected"));
  console.log("PASS: stdio MCP lists its tools and reports the absent mod without fake data.");
} finally {
  await client.close();
}
