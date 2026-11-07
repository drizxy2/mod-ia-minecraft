import { AddressInfo } from "node:net";
import { timingSafeEqual } from "node:crypto";
import { WebSocket, WebSocketServer } from "ws";
import { BridgeState } from "./bridge-state.js";

const MIN_TOKEN_LENGTH = 32;
const MAX_MESSAGE_BYTES = 8_192;

function isAuthorized(value: string | undefined, expectedToken: string): boolean {
  if (!value?.startsWith("Bearer ")) {
    return false;
  }
  const actual = Buffer.from(value.slice("Bearer ".length), "utf8");
  const expected = Buffer.from(expectedToken, "utf8");
  return actual.length === expected.length && timingSafeEqual(actual, expected);
}

export async function startBridgeSocketServer(
  token = process.env.MINECRAFT_BRIDGE_TOKEN,
  port = Number(process.env.MINECRAFT_BRIDGE_PORT ?? "8765"),
): Promise<{ state: BridgeState; port: number; close: () => Promise<void> }> {
  if (!token || token.length < MIN_TOKEN_LENGTH) {
    throw new Error(`MINECRAFT_BRIDGE_TOKEN must contain at least ${MIN_TOKEN_LENGTH} characters`);
  }
  if (!Number.isInteger(port) || port < 0 || port > 65_535) {
    throw new Error("MINECRAFT_BRIDGE_PORT must be a valid TCP port");
  }

  const state = new BridgeState();
  const server = new WebSocketServer({
    host: "127.0.0.1",
    port,
    maxPayload: MAX_MESSAGE_BYTES,
    perMessageDeflate: false,
    verifyClient: (info, done) => {
      if (!isAuthorized(info.req.headers.authorization, token)) {
        done(false, 401, "Unauthorized");
        return;
      }
      done(true);
    },
  });

  await new Promise<void>((resolve, reject) => {
    const onListening = () => {
      server.off("error", onError);
      resolve();
    };
    const onError = (error: Error) => {
      server.off("listening", onListening);
      reject(error);
    };
    server.once("listening", onListening);
    server.once("error", onError);
  });

  server.on("connection", (socket) => {
    state.attach(socket);
    console.error("Authenticated Minecraft mod connected over loopback");
  });
  const address = server.address() as AddressInfo;
  console.error(`Minecraft bridge WebSocket listening on 127.0.0.1:${address.port}`);
  server.on("error", () => {
    console.error("Minecraft bridge WebSocket server error");
  });

  return {
    state,
    port: (server.address() as AddressInfo).port,
    close: () =>
      new Promise<void>((resolve, reject) => {
        state.close();
        server.close((error) => (error ? reject(error) : resolve()));
        for (const client of server.clients) {
          if (client.readyState === WebSocket.OPEN) {
            client.close(1001, "MCP server stopping");
          }
        }
      }),
  };
}
