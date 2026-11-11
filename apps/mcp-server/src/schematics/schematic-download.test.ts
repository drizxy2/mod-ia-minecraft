import assert from "node:assert/strict";
import { createServer, type Server } from "node:http";
import { readFile, mkdtemp, rm, stat } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { createHash } from "node:crypto";
import { gzipSync } from "node:zlib";
import test from "node:test";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { InMemoryTransport } from "@modelcontextprotocol/sdk/inMemory.js";
import { ElicitRequestSchema } from "@modelcontextprotocol/sdk/types.js";
import { BridgeState } from "../bridge/bridge-state.js";
import { createMcpServer } from "../mcp-server.js";
import { schematicDownloadSettingsFromEnvironment } from "./schematic-download.js";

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

function string(value: string): Buffer {
  const contents = Buffer.from(value, "utf8");
  return Buffer.concat([short(contents.length), contents]);
}

function named(type: number, name: string, value: Buffer): Buffer {
  return Buffer.concat([byte(type), string(name), value]);
}

function compound(name: string, children: Buffer[]): Buffer {
  return named(10, name, Buffer.concat([...children, byte(0)]));
}

function schematicFixture(): Buffer {
  return Buffer.concat([
    byte(10),
    string(""),
    named(2, "Width", short(1)),
    named(2, "Height", short(1)),
    named(2, "Length", short(1)),
    compound("Palette", [named(3, "minecraft:stone", int(0))]),
    named(7, "BlockData", Buffer.concat([int(1), byte(0)])),
    byte(0),
  ]);
}

function deepSchematicFixture(): Buffer {
  let nested = byte(0);
  for (let depth = 0; depth < 66; depth += 1) nested = compound("nested", [nested]);
  return Buffer.concat([
    byte(10),
    string(""),
    named(2, "Width", short(1)),
    named(2, "Height", short(1)),
    named(2, "Length", short(1)),
    compound("Palette", [named(3, "minecraft:stone", int(0))]),
    named(7, "BlockData", Buffer.concat([int(1), byte(0)])),
    nested,
    byte(0),
  ]);
}

interface DownloadHarness {
  client: Client;
  server: ReturnType<typeof createMcpServer>;
  httpServer: Server;
  root: string;
  baseUrl: string;
  prompts: string[];
  requestCount: () => number;
  setConfirmation: (accepted: boolean) => void;
  close: () => Promise<void>;
}

async function createHarness(enabled = true, maxBytes = 1024): Promise<DownloadHarness> {
  const root = await mkdtemp(join(tmpdir(), "minecraft-ai-schematic-download-test-"));
  const fixture = schematicFixture();
  const largeBody = Buffer.alloc(1025, 0x41);
  let bombBody: Buffer | undefined;
  let requests = 0;
  const httpServer = createServer((request, response) => {
    requests += 1;
    if (request.url === "/redirect/tower.schem") {
      response.writeHead(302, { location: "https://outside.example/tower.schem" }).end();
      return;
    }
    if (request.url?.startsWith("/redirect-same/tower.schem")) {
      response.writeHead(302, {
        location: "/valid/tower.schem?download=1&token=redirect-secret",
      }).end();
      return;
    }
    if (request.url === "/large/large.schem") {
      response.writeHead(200, {
        "content-length": String(largeBody.length),
        "content-type": "application/octet-stream",
      }).end(largeBody);
      return;
    }
    if (request.url === "/chunked/large.schem") {
      response.writeHead(200, { "transfer-encoding": "chunked" });
      response.write(largeBody.subarray(0, 512));
      response.end(largeBody.subarray(512));
      return;
    }
    if (request.url === "/deep/deep.schem") {
      response.writeHead(200).end(deepSchematicFixture());
      return;
    }
    if (request.url === "/bomb/bomb.schem") {
      bombBody ??= gzipSync(Buffer.alloc(64 * 1024 * 1024 + 1));
      response.writeHead(200, { "content-length": String(bombBody.length) }).end(bombBody);
      return;
    }
    if (request.url?.startsWith("/valid/tower.schem")) {
      response.writeHead(200, {
        "content-length": String(fixture.length),
        "content-type": "application/octet-stream",
      }).end(fixture);
      return;
    }
    response.writeHead(404).end();
  });
  await new Promise<void>((resolve, reject) => {
    httpServer.once("error", reject);
    httpServer.listen(0, "127.0.0.1", resolve);
  });
  const address = httpServer.address();
  assert(address && typeof address !== "string");
  const port = address.port;
  const server = createMcpServer(new BridgeState(), root, {
    enabled,
    allowedDomains: enabled ? ["127.0.0.1"] : [],
    maxBytes,
    allowInsecureLoopbackForTests: true,
  });
  const client = new Client(
    { name: "schematic-download-test", version: "1.0.0" },
    { capabilities: { elicitation: { form: {} } } },
  );
  const [clientTransport, serverTransport] = InMemoryTransport.createLinkedPair();
  const prompts: string[] = [];
  let acceptConfirmation = true;
  client.setRequestHandler(ElicitRequestSchema, async (request) => {
    prompts.push(request.params.message);
    return {
      action: "accept",
      content: {
        confirm: acceptConfirmation,
        licenseNote: "Licença não verificada; conferir com o autor.",
      },
    };
  });

  await server.connect(serverTransport);
  await client.connect(clientTransport);
  return {
    client,
    server,
    httpServer,
    root,
    baseUrl: `http://127.0.0.1:${port}`,
    prompts,
    requestCount: () => requests,
    setConfirmation: (accepted) => {
      acceptConfirmation = accepted;
    },
    close: async () => {
      await client.close();
      await server.close();
      await new Promise<void>((resolve, reject) => {
        httpServer.close((error) => error ? reject(error) : resolve());
      });
      await rm(root, { recursive: true, force: true });
    },
  };
}

function resultError(result: unknown): string | null {
  assert(result && typeof result === "object" && "structuredContent" in result);
  return (result.structuredContent as { error: string | null }).error;
}

test("download configuration is disabled with an empty domain allowlist by default", () => {
  const keys = [
    "MINECRAFT_SCHEMATIC_DOWNLOAD_ENABLED",
    "MINECRAFT_SCHEMATIC_DOWNLOAD_ALLOWED_DOMAINS",
    "MINECRAFT_SCHEMATIC_DOWNLOAD_MAX_BYTES",
  ] as const;
  const previous = keys.map((key) => process.env[key]);
  try {
    for (const key of keys) delete process.env[key];
    assert.deepEqual(schematicDownloadSettingsFromEnvironment(), {
      enabled: false,
      allowedDomains: [],
      maxBytes: 16 * 1024 * 1024,
    });
  } finally {
    keys.forEach((key, index) => {
      const value = previous[index];
      if (value === undefined) delete process.env[key];
      else process.env[key] = value;
    });
  }
});

test("publishes the MCP JSON Schema and saves a confirmed, bounded local download with sidecar", async () => {
  const harness = await createHarness();
  try {
    const tools = await harness.client.listTools();
    const tool = tools.tools.find((entry) => entry.name === "download_schematic");
    assert(tool);
    assert.deepEqual(tool.inputSchema.properties, {
      url: { type: "string", format: "uri", minLength: 1, maxLength: 2048 },
    });

    const result = await harness.client.callTool({
      name: "download_schematic",
      arguments: { url: `${harness.baseUrl}/redirect-same/tower.schem?token=example-secret` },
    });
    const output = result.structuredContent as {
      downloaded: boolean;
      url: string;
      domain: string;
      finalUrl: string;
      finalDomain: string;
      fileName: string;
      sizeBytes: number;
      sha256: string;
      sidecarFileName: string;
      licenseNote: string;
      error: string | null;
    };
    const downloads = join(harness.root, "downloads");
    const bytes = await readFile(join(downloads, "tower.schem"));
    const sidecar = JSON.parse(await readFile(join(downloads, "tower.schem.json"), "utf8"));

    assert.equal(result.isError, undefined);
    assert.equal(output.downloaded, true);
    assert.equal(output.error, null);
    assert.equal(output.url, `${harness.baseUrl}/redirect-same/tower.schem?token=%5BREDACTED%5D`);
    assert.equal(output.domain, "127.0.0.1");
    assert.equal(output.finalUrl, `${harness.baseUrl}/valid/tower.schem?download=1&token=%5BREDACTED%5D`);
    assert.equal(output.finalDomain, output.domain);
    assert.equal(output.fileName, "tower.schem");
    assert.equal(output.sizeBytes, bytes.length);
    assert.equal(output.sha256, createHash("sha256").update(bytes).digest("hex"));
    assert.equal(output.sidecarFileName, "tower.schem.json");
    assert.equal(sidecar.sourceUrl, output.url);
    assert.equal(sidecar.finalUrl, output.finalUrl);
    assert.equal(sidecar.sha256, output.sha256);
    assert.equal(sidecar.sizeBytes, output.sizeBytes);
    assert.equal(sidecar.licenseNote, output.licenseNote);
    assert.equal(typeof sidecar.downloadedAt, "string");
    assert.match(harness.prompts[0]!, /URL solicitada: .*\/redirect-same\/tower\.schem/);
    assert.match(harness.prompts[0]!, /URL final: .*\/valid\/tower\.schem/);
    assert.match(harness.prompts[0]!, /Domínio final: 127\.0\.0\.1/);
    assert.match(harness.prompts[0]!, new RegExp(`Tamanho: ${fixtureSize()} bytes`));
    assert.match(harness.prompts[0]!, new RegExp(`SHA-256: ${output.sha256}`));
    assert.doesNotMatch(harness.prompts[0]!, /example-secret/);
    assert.doesNotMatch(JSON.stringify(sidecar), /example-secret/);
    assert.equal(harness.requestCount(), 2);

    const secondResult = await harness.client.callTool({
      name: "download_schematic",
      arguments: { url: `${harness.baseUrl}/redirect-same/tower.schem?token=example-secret` },
    });
    assert.equal(resultError(secondResult), "file_already_exists");
    assert.deepEqual(await readFile(join(downloads, "tower.schem")), bytes);
    assert.deepEqual(JSON.parse(await readFile(join(downloads, "tower.schem.json"), "utf8")), sidecar);
  } finally {
    await harness.close();
  }
});

function fixtureSize(): number {
  return schematicFixture().length;
}

test("rejects unapproved domains, external redirects, oversized files, forbidden extensions, and traversal names", async () => {
  const harness = await createHarness();
  try {
    const cases = [
      [`https://outside.example/tower.schem`, "domain_not_allowed"],
      [`${harness.baseUrl}/redirect/tower.schem`, "redirect_not_allowed"],
      [`${harness.baseUrl}/large/large.schem`, "file_too_large"],
      [`${harness.baseUrl}/valid/tower.zip`, "unsupported_extension"],
      [`${harness.baseUrl}/%2e%2e/tower.schem`, "invalid_file_name"],
      [`${harness.baseUrl}/deep/deep.schem`, "limits_exceeded"],
      [`http://outside.example/tower.schem`, "insecure_url"],
    ] as const;

    for (const [url, expectedError] of cases) {
      const result = await harness.client.callTool({
        name: "download_schematic",
        arguments: { url },
      });
      assert.equal(resultError(result), expectedError, url);
    }
    assert.equal(harness.prompts.length, 0);
    assert.equal(harness.requestCount(), 3);
    await assert.rejects(stat(join(harness.root, "downloads")));
  } finally {
    await harness.close();
  }
});

test("rejects a compressed payload whose expanded NBT exceeds the decompression limit", async () => {
  const harness = await createHarness(true, 1024 * 1024);
  try {
    const result = await harness.client.callTool({
      name: "download_schematic",
      arguments: { url: `${harness.baseUrl}/bomb/bomb.schem` },
    });
    assert.equal(resultError(result), "limits_exceeded");
    assert.equal(harness.prompts.length, 0);
    await assert.rejects(stat(join(harness.root, "downloads")));
  } finally {
    await harness.close();
  }
});

test("enforces the byte limit when the HTTP response has no Content-Length", async () => {
  const harness = await createHarness();
  try {
    const result = await harness.client.callTool({
      name: "download_schematic",
      arguments: { url: `${harness.baseUrl}/chunked/large.schem` },
    });
    assert.equal(resultError(result), "file_too_large");
    assert.equal(harness.prompts.length, 0);
    await assert.rejects(stat(join(harness.root, "downloads")));
  } finally {
    await harness.close();
  }
});

test("does not fetch when disabled and does not write when confirmation is declined", async () => {
  const disabledHarness = await createHarness(false);
  try {
    const result = await disabledHarness.client.callTool({
      name: "download_schematic",
      arguments: { url: `${disabledHarness.baseUrl}/valid/tower.schem` },
    });
    assert.equal(resultError(result), "download_disabled");
    assert.equal(disabledHarness.requestCount(), 0);
    assert.equal(disabledHarness.prompts.length, 0);
  } finally {
    await disabledHarness.close();
  }

  const declinedHarness = await createHarness();
  try {
    declinedHarness.setConfirmation(false);
    const result = await declinedHarness.client.callTool({
      name: "download_schematic",
      arguments: { url: `${declinedHarness.baseUrl}/valid/tower.schem` },
    });
    assert.equal(resultError(result), "confirmation_declined");
    assert.equal(declinedHarness.prompts.length, 1);
    await assert.rejects(stat(join(declinedHarness.root, "downloads")));
  } finally {
    await declinedHarness.close();
  }
});
