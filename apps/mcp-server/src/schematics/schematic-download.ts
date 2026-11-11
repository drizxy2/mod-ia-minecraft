import { createHash } from "node:crypto";
import { lstat, mkdir, mkdtemp, open, realpath, rm, stat, unlink } from "node:fs/promises";
import { isIP } from "node:net";
import { basename, isAbsolute, relative, resolve, sep } from "node:path";
import { tmpdir } from "node:os";
import { inspectSchematic, SchematicInspectionError } from "./schematic-reader.js";

const MAX_FILE_BYTES = 16 * 1024 * 1024;
const MAX_REDIRECTS = 3;
const REQUEST_TIMEOUT_MS = 15_000;
const ALLOWED_EXTENSIONS = new Set([".schem", ".litematic", ".nbt"]);

export type SchematicDownloadErrorCode =
  | "download_disabled"
  | "download_not_configured"
  | "invalid_url"
  | "insecure_url"
  | "domain_not_allowed"
  | "redirect_not_allowed"
  | "too_many_redirects"
  | "http_error"
  | "file_too_large"
  | "unsupported_extension"
  | "invalid_file_name"
  | "invalid_schematic"
  | "limits_exceeded"
  | "schematics_directory_unavailable"
  | "unsafe_download_directory"
  | "file_already_exists"
  | "confirmation_declined"
  | "confirmation_unavailable";

export class SchematicDownloadError extends Error {
  constructor(readonly code: SchematicDownloadErrorCode) {
    super(code);
    this.name = "SchematicDownloadError";
  }
}

export interface SchematicDownloadSettings {
  enabled: boolean;
  allowedDomains: readonly string[];
  maxBytes: number;
  allowInsecureLoopbackForTests?: boolean;
  fetchImpl?: typeof fetch;
}

export interface SchematicDownloadPreview {
  url: string;
  domain: string;
  finalUrl: string;
  finalDomain: string;
  fileName: string;
  sizeBytes: number;
  sha256: string;
}

export interface SchematicDownloadResult extends SchematicDownloadPreview {
  sidecarFileName: string;
  licenseNote: string;
}

function fail(code: SchematicDownloadErrorCode): never {
  throw new SchematicDownloadError(code);
}

function isWithinDirectory(directory: string, candidate: string): boolean {
  const path = relative(directory, candidate);
  return path === "" || (path !== ".." && !path.startsWith(`..${sep}`) && !isAbsolute(path));
}

function isLoopbackHost(hostname: string): boolean {
  return hostname === "127.0.0.1" || hostname === "[::1]" || hostname === "localhost";
}

function validateUrl(url: URL, settings: SchematicDownloadSettings): void {
  const localTestHttp =
    settings.allowInsecureLoopbackForTests === true &&
    url.protocol === "http:" &&
    isLoopbackHost(url.hostname);

  if (url.protocol !== "https:" && !localTestHttp) fail("insecure_url");
  if (url.username || url.password || (url.port && url.port !== "443" && !localTestHttp)) {
    fail("invalid_url");
  }
  if (!localTestHttp && isIP(url.hostname.replace(/^\[|\]$/g, "")) !== 0) fail("invalid_url");

  const domain = url.hostname.toLowerCase();
  if (!settings.allowedDomains.some((allowed) => allowed.toLowerCase() === domain)) {
    fail("domain_not_allowed");
  }
}

function recordedUrl(url: URL): string {
  const sanitized = new URL(url);
  for (const key of sanitized.searchParams.keys()) {
    if (
      /(token|key|secret|password|auth|signature|credential|session)/i.test(key) ||
      /(^|[-_])(sig|code)([-_]|$)/i.test(key)
    ) {
      sanitized.searchParams.set(key, "[REDACTED]");
    }
  }
  sanitized.hash = "";
  return sanitized.toString();
}

function getRawPath(input: string): string {
  const schemeEnd = input.indexOf("://");
  if (schemeEnd < 0) fail("invalid_url");
  const authorityStart = schemeEnd + 3;
  const pathStart = input.indexOf("/", authorityStart);
  if (pathStart < 0) return "";
  const suffixStart = input.slice(pathStart).search(/[?#]/);
  return suffixStart < 0
    ? input.slice(pathStart)
    : input.slice(pathStart, pathStart + suffixStart);
}

function getSafeFileName(input: string): string {
  const rawPath = getRawPath(input);
  const rawSegments = rawPath.split("/").filter((segment) => segment.length > 0);
  let decodedSegments: string[];
  try {
    decodedSegments = rawSegments.map((segment) => decodeURIComponent(segment));
  } catch {
    fail("invalid_file_name");
  }
  if (
    decodedSegments.some(
      (segment) =>
        segment === "." ||
        segment === ".." ||
        segment.includes("/") ||
        segment.includes("\\") ||
        /[\u0000-\u001f\u007f]/.test(segment),
    )
  ) {
    fail("invalid_file_name");
  }

  const requestedName = decodedSegments.at(-1);
  if (!requestedName) fail("invalid_file_name");
  const requestedExtension = requestedName.slice(requestedName.lastIndexOf(".")).toLowerCase();
  if (!ALLOWED_EXTENSIONS.has(requestedExtension)) fail("unsupported_extension");

  let stem = requestedName.slice(0, -requestedExtension.length);
  stem = stem.replace(/[^A-Za-z0-9._-]/g, "_").replace(/^[. ]+|[. ]+$/g, "");
  if (!stem) stem = "schematic";
  if (/^(con|prn|aux|nul|com[1-9]|lpt[1-9])$/i.test(stem.split(".", 1)[0]!)) {
    stem = `_${stem}`;
  }
  stem = stem.slice(0, 120);
  const fileName = `${stem}${requestedExtension}`;

  if (
    fileName !== basename(fileName) ||
    fileName === "." ||
    fileName === ".." ||
    /[<>:"|?*]/.test(fileName) ||
    /[ .]$/.test(fileName)
  ) {
    fail("invalid_file_name");
  }
  return fileName;
}

async function fetchBoundedFile(
  initialUrl: URL,
  settings: SchematicDownloadSettings,
): Promise<{ finalUrl: URL; bytes: Buffer }> {
  const fetchImpl = settings.fetchImpl ?? globalThis.fetch;
  let url = initialUrl;

  for (let redirectCount = 0; ; redirectCount += 1) {
    validateUrl(url, settings);
    const response = await fetchImpl(url, {
      redirect: "manual",
      signal: AbortSignal.timeout(REQUEST_TIMEOUT_MS),
    });

    if ([301, 302, 303, 307, 308].includes(response.status)) {
      const location = response.headers.get("location");
      await response.body?.cancel();
      if (!location) fail("http_error");
      if (redirectCount >= MAX_REDIRECTS) fail("too_many_redirects");
      let nextUrl: URL;
      try {
        nextUrl = new URL(location, url);
      } catch {
        fail("redirect_not_allowed");
      }
      try {
        validateUrl(nextUrl, settings);
      } catch {
        fail("redirect_not_allowed");
      }
      url = nextUrl;
      continue;
    }

    if (!response.ok || !response.body) {
      await response.body?.cancel();
      fail("http_error");
    }

    const contentLength = response.headers.get("content-length");
    if (contentLength !== null && /^\d+$/.test(contentLength) && Number(contentLength) > settings.maxBytes) {
      await response.body.cancel();
      fail("file_too_large");
    }

    const chunks: Buffer[] = [];
    let totalBytes = 0;
    const reader = response.body.getReader();
    try {
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        totalBytes += value.byteLength;
        if (totalBytes > settings.maxBytes) {
          await reader.cancel();
          fail("file_too_large");
        }
        chunks.push(Buffer.from(value));
      }
    } finally {
      reader.releaseLock();
    }

    return { finalUrl: url, bytes: Buffer.concat(chunks, totalBytes) };
  }
}

async function validateSchematic(bytes: Buffer, fileName: string): Promise<void> {
  const directory = await mkdtemp(resolve(tmpdir(), "minecraft-ai-schematic-download-"));
  try {
    await open(resolve(directory, fileName), "wx").then(async (file) => {
      try {
        await file.writeFile(bytes);
      } finally {
        await file.close();
      }
    });
    await inspectSchematic(directory, fileName, 0, 1);
  } catch (error) {
    if (error instanceof SchematicInspectionError) {
      if (error.code === "limits_exceeded" || error.code === "file_too_large") {
        fail("limits_exceeded");
      }
      fail("invalid_schematic");
    }
    throw error;
  } finally {
    await rm(directory, { recursive: true, force: true });
  }
}

async function writeExclusive(path: string, bytes: Buffer | string): Promise<void> {
  const file = await open(path, "wx", 0o600);
  try {
    await file.writeFile(bytes);
  } catch (error) {
    await file.close();
    await unlink(path);
    throw error;
  }
  await file.close();
}

async function resolveDownloadsDirectory(directory: string | undefined): Promise<string> {
  if (!directory) fail("schematics_directory_unavailable");
  let root: string;
  try {
    root = await realpath(resolve(directory));
  } catch (error) {
    if (error instanceof Error && "code" in error && error.code === "ENOENT") {
      fail("schematics_directory_unavailable");
    }
    throw error;
  }
  if (!(await stat(root)).isDirectory()) fail("schematics_directory_unavailable");

  const downloadsPath = resolve(root, "downloads");
  await mkdir(downloadsPath, { recursive: true });
  if (!(await lstat(downloadsPath)).isDirectory()) fail("unsafe_download_directory");
  let downloads: string;
  try {
    downloads = await realpath(downloadsPath);
  } catch (error) {
    if (error instanceof Error && "code" in error && error.code === "ENOENT") {
      fail("unsafe_download_directory");
    }
    throw error;
  }
  if (downloads === root || !isWithinDirectory(root, downloads)) fail("unsafe_download_directory");
  return downloads;
}

export async function downloadSchematic(
  directory: string | undefined,
  inputUrl: string,
  settings: SchematicDownloadSettings,
  confirm: (preview: SchematicDownloadPreview) => Promise<
    { accepted: true; licenseNote: string } | { accepted: false }
  >,
): Promise<SchematicDownloadResult> {
  if (!settings.enabled) fail("download_disabled");
  if (
    settings.allowedDomains.length === 0 ||
    !Number.isInteger(settings.maxBytes) ||
    settings.maxBytes < 1 ||
    settings.maxBytes > MAX_FILE_BYTES
  ) {
    fail("download_not_configured");
  }

  let url: URL;
  try {
    url = new URL(inputUrl);
  } catch {
    fail("invalid_url");
  }
  validateUrl(url, settings);
  const fileName = getSafeFileName(inputUrl);
  const { finalUrl, bytes } = await fetchBoundedFile(url, settings);
  await validateSchematic(bytes, fileName);

  const sha256 = createHash("sha256").update(bytes).digest("hex");
  const preview: SchematicDownloadPreview = {
    url: recordedUrl(url),
    domain: url.hostname,
    finalUrl: recordedUrl(finalUrl),
    finalDomain: finalUrl.hostname,
    fileName,
    sizeBytes: bytes.length,
    sha256,
  };
  const confirmation = await confirm(preview);
  if (!confirmation.accepted) fail("confirmation_declined");
  const licenseNote = confirmation.licenseNote.trim().slice(0, 500);
  if (!licenseNote) fail("confirmation_declined");

  const downloadsDirectory = await resolveDownloadsDirectory(directory);
  const targetPath = resolve(downloadsDirectory, fileName);
  if (!isWithinDirectory(downloadsDirectory, targetPath)) fail("unsafe_download_directory");
  const sidecarFileName = `${fileName}.json`;
  const sidecarPath = resolve(downloadsDirectory, sidecarFileName);

  try {
    await writeExclusive(targetPath, bytes);
  } catch (error) {
    if (error instanceof Error && "code" in error && error.code === "EEXIST") {
      fail("file_already_exists");
    }
    throw error;
  }

  const sidecar = {
    sourceUrl: preview.url,
    finalUrl: preview.finalUrl,
    downloadedAt: new Date().toISOString(),
    sha256,
    sizeBytes: bytes.length,
    licenseNote,
  };
  try {
    await writeExclusive(sidecarPath, `${JSON.stringify(sidecar, null, 2)}\n`);
  } catch (error) {
    await unlink(targetPath);
    if (error instanceof Error && "code" in error && error.code === "EEXIST") {
      fail("file_already_exists");
    }
    throw error;
  }

  return { ...preview, sidecarFileName, licenseNote };
}

export function schematicDownloadSettingsFromEnvironment(): SchematicDownloadSettings {
  const enabled = process.env.MINECRAFT_SCHEMATIC_DOWNLOAD_ENABLED === "true";
  const allowedDomains = (process.env.MINECRAFT_SCHEMATIC_DOWNLOAD_ALLOWED_DOMAINS ?? "")
    .split(",")
    .map((domain) => domain.trim().toLowerCase())
    .filter(Boolean);
  const maxBytesRaw = process.env.MINECRAFT_SCHEMATIC_DOWNLOAD_MAX_BYTES;
  const maxBytes = maxBytesRaw === undefined ? MAX_FILE_BYTES : Number(maxBytesRaw);
  return { enabled, allowedDomains, maxBytes };
}
