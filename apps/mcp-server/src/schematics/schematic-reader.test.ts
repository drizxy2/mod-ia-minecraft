import assert from "node:assert/strict";
import { copyFile, mkdir, mkdtemp, open, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { gzipSync } from "node:zlib";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import WebSocket from "ws";
import { startBridgeSocketServer } from "../bridge/socket-server.js";
import { createMcpServer } from "../mcp-server.js";
import { inspectSchematic, SchematicInspectionError } from "./schematic-reader.js";

const TOKEN = "schematic-test-token-with-at-least-thirty-two-characters";

function byte(value: number): Buffer {
  const buffer = Buffer.alloc(1);
  buffer.writeUInt8(value);
  return buffer;
}

function short(value: number): Buffer {
  const buffer = Buffer.alloc(2);
  buffer.writeInt16BE(value);
  return buffer;
}

function int(value: number): Buffer {
  const buffer = Buffer.alloc(4);
  buffer.writeInt32BE(value);
  return buffer;
}

function long(value: bigint): Buffer {
  const buffer = Buffer.alloc(8);
  buffer.writeBigInt64BE(value);
  return buffer;
}

function string(value: string): Buffer {
  const contents = Buffer.from(value, "utf8");
  return Buffer.concat([short(contents.length), contents]);
}

function named(type: number, name: string, value: Buffer): Buffer {
  return Buffer.concat([byte(type), string(name), value]);
}

function compoundPayload(children: Buffer[]): Buffer {
  return Buffer.concat([...children, byte(0)]);
}

function compound(name: string, children: Buffer[]): Buffer {
  return named(10, name, compoundPayload(children));
}

function list(name: string, elementType: number, elements: Buffer[]): Buffer {
  return named(9, name, Buffer.concat([byte(elementType), int(elements.length), ...elements]));
}

function byteArray(name: string, values: number[]): Buffer {
  return named(7, name, Buffer.concat([int(values.length), Buffer.from(values)]));
}

function longArray(name: string, values: bigint[]): Buffer {
  return named(12, name, Buffer.concat([int(values.length), ...values.map(long)]));
}

function stringTag(name: string, value: string): Buffer {
  return named(8, name, string(value));
}

function intTag(name: string, value: number): Buffer {
  return named(3, name, int(value));
}

function root(children: Buffer[]): Buffer {
  return Buffer.concat([byte(10), string(""), compoundPayload(children)]);
}

function paletteEntry(id: string): Buffer {
  return compoundPayload([stringTag("Name", id)]);
}

function makeSamples(): Map<string, Buffer> {
  const litematicRegion = compound("JapaneseTreeNP60", [
    compound("Size", [intTag("x", 2), intTag("y", 1), intTag("z", 1)]),
    compound("Position", [intTag("x", 0), intTag("y", 0), intTag("z", 0)]),
    list("BlockStatePalette", 10, [
      paletteEntry("minecraft:air"),
      paletteEntry("minecraft:stone"),
    ]),
    longArray("BlockStates", [4n]),
  ]);
  const litematic = gzipSync(root([compound("Regions", [litematicRegion])]));

  const sponge = gzipSync(root([
    compound("Schematic", [
      intTag("Version", 2),
      named(2, "Width", short(2)),
      named(2, "Height", short(2)),
      named(2, "Length", short(1)),
      compound("Blocks", [
        compound("Palette", [
          intTag("minecraft:air", 0),
          intTag("minecraft:stone", 1),
          intTag("minecraft:oak_log[axis=y]", 2),
        ]),
        byteArray("Data", [0, 1, 2, 0]),
      ]),
    ]),
  ]));

  const vanilla = gzipSync(root([
    list("size", 3, [int(2), int(1), int(1)]),
    list("palette", 10, [paletteEntry("minecraft:air"), paletteEntry("minecraft:stone")]),
    list("blocks", 10, [
      compoundPayload([
        list("pos", 3, [int(1), int(0), int(0)]),
        intTag("state", 1),
        compound("nbt", [stringTag("CustomName", "display-only")]),
      ]),
    ]),
    list("entities", 10, [compoundPayload([stringTag("id", "minecraft:armor_stand")])]),
  ]));

  const legacy = gzipSync(root([
    named(2, "Width", short(2)),
    named(2, "Height", short(1)),
    named(2, "Length", short(1)),
    byteArray("Blocks", [0, 1]),
    byteArray("Data", [0, 0]),
    byteArray("AddBlocks", [0x10]),
  ]));

  return new Map([
    ["tree.litematic", litematic],
    ["tree.schem", sponge],
    ["tree.nbt", vanilla],
    ["tree.schematic", legacy],
  ]);
}

async function createSamples(): Promise<{ directory: string; cleanup: () => Promise<void> }> {
  const directory = await mkdtemp(join(tmpdir(), "minecraft-ai-bridge-schematics-"));
  for (const [fileName, contents] of makeSamples()) {
    await writeFile(join(directory, fileName), contents);
  }
  return { directory, cleanup: () => rm(directory, { recursive: true, force: true }) };
}

test("inspects bounded previews for the four supported schematic formats", async () => {
  const samples = await createSamples();
  try {
    const litematic = await inspectSchematic(samples.directory, "tree.litematic", 0, 20);
    assert.deepEqual(litematic.dimensions, { x: 2, y: 1, z: 1 });
    assert.equal(litematic.totalBlocks, 2);
    assert.equal(litematic.nonAirBlocks, 1);
    assert.deepEqual(litematic.palette, [{ blockId: "minecraft:stone", count: 1 }]);

    const sponge = await inspectSchematic(samples.directory, "tree.schem", 0, 1);
    assert.equal(sponge.format, "sponge_schematic");
    assert.deepEqual(sponge.dimensions, { x: 2, y: 2, z: 1 });
    assert.equal(sponge.nonAirBlocks, 2);
    assert.equal(sponge.uniqueBlockTypes, 2);
    assert.equal(sponge.hasMore, true);
    const nextPage = await inspectSchematic(samples.directory, "tree.schem", 1, 1);
    assert.equal(nextPage.palette.length, 1);
    assert.equal(nextPage.hasMore, false);

    const vanilla = await inspectSchematic(samples.directory, "tree.nbt", 0, 20);
    assert.equal(vanilla.format, "vanilla_structure");
    assert.deepEqual(vanilla.palette, [{ blockId: "minecraft:stone", count: 1 }]);

    const legacy = await inspectSchematic(samples.directory, "tree.schematic", 0, 20);
    assert.equal(legacy.format, "schematic");
    assert.deepEqual(legacy.palette, [{ blockId: "legacy_block_id:257", count: 1 }]);
  } finally {
    await samples.cleanup();
  }
});

test("rejects unsafe paths, unsupported extensions, invalid files, and out-of-range pages", async () => {
  const samples = await createSamples();
  try {
    await assert.rejects(
      inspectSchematic(samples.directory, "..\\outside.schem", 0, 20),
      (error: unknown) => error instanceof SchematicInspectionError && error.code === "invalid_file_name",
    );
    await assert.rejects(
      inspectSchematic(samples.directory, "tree:stream.schem", 0, 20),
      (error: unknown) => error instanceof SchematicInspectionError && error.code === "invalid_file_name",
    );
    await assert.rejects(
      inspectSchematic(samples.directory, "CON.schem", 0, 20),
      (error: unknown) => error instanceof SchematicInspectionError && error.code === "invalid_file_name",
    );
    await assert.rejects(
      inspectSchematic(undefined, "tree.schem", 0, 20),
      (error: unknown) =>
        error instanceof SchematicInspectionError && error.code === "schematics_directory_unavailable",
    );
    await assert.rejects(
      inspectSchematic(samples.directory, "tree.json", 0, 20),
      (error: unknown) => error instanceof SchematicInspectionError && error.code === "unsupported_format",
    );
    await assert.rejects(
      inspectSchematic(samples.directory, "missing.schem", 0, 20),
      (error: unknown) => error instanceof SchematicInspectionError && error.code === "file_not_found",
    );
    await assert.rejects(
      inspectSchematic(samples.directory, "tree.schem", 2, 1),
      (error: unknown) => error instanceof SchematicInspectionError && error.code === "page_out_of_range",
    );
    await writeFile(join(samples.directory, "broken.nbt"), Buffer.from([1, 2, 3]));
    await assert.rejects(
      inspectSchematic(samples.directory, "broken.nbt", 0, 20),
      (error: unknown) => error instanceof SchematicInspectionError && error.code === "invalid_schematic",
    );
    await writeFile(join(samples.directory, "oversized.schem"), gzipSync(root([
      compound("Schematic", [
        named(2, "Width", short(1000)),
        named(2, "Height", short(1000)),
        named(2, "Length", short(2)),
        compound("Blocks", [
          compound("Palette", [intTag("minecraft:air", 0)]),
          byteArray("Data", []),
        ]),
      ]),
    ])));
    await assert.rejects(
      inspectSchematic(samples.directory, "oversized.schem", 0, 20),
      (error: unknown) => error instanceof SchematicInspectionError && error.code === "limits_exceeded",
    );
    const oversizedFile = await open(join(samples.directory, "large.schem"), "w");
    try {
      await oversizedFile.truncate(16 * 1024 * 1024 + 1);
    } finally {
      await oversizedFile.close();
    }
    await assert.rejects(
      inspectSchematic(samples.directory, "large.schem", 0, 20),
      (error: unknown) => error instanceof SchematicInspectionError && error.code === "file_too_large",
    );
  } finally {
    await samples.cleanup();
  }
});

test("exposes the schematic preview as a local MCP tool without a connected Minecraft mod", async () => {
  const samples = await createSamples();
  const bridge = await startBridgeSocketServer(TOKEN, 0);
  const server = createMcpServer(bridge.state, samples.directory);
  const client = new Client({ name: "schematic-preview-test", version: "1.0.0" });
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
  try {
    await server.connect(serverTransport);
    await client.connect(clientTransport);
    const result = await client.callTool({
      name: "inspect_schematic",
      arguments: { fileName: "tree.schem", page: 0, pageSize: 10 },
    });

    test("uses the authenticated integrated client schematic directory when no override is set", async () => {
      const samples = await createSamples();
      const instanceDirectory = await mkdtemp(join(tmpdir(), "minecraft-ai-bridge-instance-"));
      const schematicsDirectory = join(instanceDirectory, "schematics");
      await mkdir(schematicsDirectory);
      await copyFile(join(samples.directory, "tree.schem"), join(schematicsDirectory, "tree.schem"));

      const bridge = await startBridgeSocketServer(TOKEN, 0);
      const socket = new WebSocket(`ws://127.0.0.1:${bridge.port}`, {
        headers: { Authorization: `Bearer ${TOKEN}` },
      });
      const server = createMcpServer(bridge.state, undefined);
      const client = new Client({ name: "schematic-auto-directory-test", version: "1.0.0" });
      const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
      try {
        await new Promise<void>((resolve, reject) => {
          socket.once("open", resolve);
          socket.once("error", reject);
        });
        socket.send(JSON.stringify({
          protocolVersion: 2,
          type: "server_hello",
          modId: "minecraftaibridge",
          gameVersion: "1.21.1",
          neoForgeVersion: "21.1.215",
          modVersion: "0.1.0",
          schematicsDirectory,
        }));
        const connectedDeadline = Date.now() + 2_000;
        while (!bridge.state.isConnected && Date.now() < connectedDeadline) {
          await new Promise((resolve) => setTimeout(resolve, 5));
        }
        assert.equal(bridge.state.schematicsDirectory, schematicsDirectory);

        await server.connect(serverTransport);
        await client.connect(clientTransport);
        const result = await client.callTool({
          name: "inspect_schematic",
          arguments: { fileName: "tree.schem", page: 0, pageSize: 10 },
        });
        assert.equal(result.isError, undefined);
        assert.deepEqual(result.structuredContent, {
          snapshot: await inspectSchematic(schematicsDirectory, "tree.schem", 0, 10),
          error: null,
        });
      } finally {
        await client.close();
        await server.close();
        socket.close();
        await bridge.close();
        await samples.cleanup();
        await rm(instanceDirectory, { recursive: true, force: true });
      }
    });
    assert.equal(result.isError, undefined);
    assert.deepEqual(result.structuredContent, {
      snapshot: await inspectSchematic(samples.directory, "tree.schem", 0, 10),
      error: null,
    });
  } finally {
    await client.close();
    await server.close();
    await bridge.close();
    await samples.cleanup();
  }
});
