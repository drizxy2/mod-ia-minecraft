import { open, realpath, stat } from "node:fs/promises";
import { basename, isAbsolute, relative, resolve, sep } from "node:path";
import { gunzipSync } from "node:zlib";

const MAX_FILE_BYTES = 16 * 1024 * 1024;
const MAX_NBT_BYTES = 64 * 1024 * 1024;
const MAX_NBT_NODES = 1_000_000;
const MAX_NBT_DEPTH = 64;
const MAX_VOLUME = 1_000_000;
const MAX_PALETTE_SIZE = 65_536;
const MAX_PALETTE_PAGE_SIZE = 50;

const SUPPORTED_EXTENSIONS = new Set([".litematic", ".schematic", ".schem", ".nbt"]);
const AIR_BLOCKS = new Set(["minecraft:air", "minecraft:cave_air", "minecraft:void_air"]);
const OMITTED_NBT_FIELDS = new Set(["nbt", "entities", "blockentities", "tileentities"]);

export type SchematicErrorCode =
  | "schematics_directory_unavailable"
  | "invalid_file_name"
  | "file_not_found"
  | "file_not_regular"
  | "path_outside_directory"
  | "unsupported_format"
  | "file_too_large"
  | "invalid_schematic"
  | "limits_exceeded"
  | "page_out_of_range";

export class SchematicInspectionError extends Error {
  constructor(readonly code: SchematicErrorCode) {
    super(code);
    this.name = "SchematicInspectionError";
  }
}

export interface SchematicPaletteEntry {
  blockId: string;
  count: number;
}

export interface SchematicSnapshot {
  fileName: string;
  format: "litematic" | "schematic" | "sponge_schematic" | "vanilla_structure";
  dimensions: { x: number; y: number; z: number };
  totalBlocks: number;
  nonAirBlocks: number;
  uniqueBlockTypes: number;
  page: number;
  pageSize: number;
  palette: SchematicPaletteEntry[];
  hasMore: boolean;
}

interface NbtNode {
  type: number;
  value: unknown;
}

interface NbtList {
  elementType: number;
  values: NbtNode[];
  primitiveValues?: Array<number | bigint>;
}

type Counts = Map<string, number>;

function fail(code: SchematicErrorCode): never {
  throw new SchematicInspectionError(code);
}

function isRecord(value: unknown): value is Map<string, NbtNode> {
  return value instanceof Map;
}

function child(node: NbtNode | undefined, key: string): NbtNode | undefined {
  return node && isRecord(node.value) ? node.value.get(key) : undefined;
}

function isNbtList(value: unknown): value is NbtList {
  if (typeof value !== "object" || value === null || !("elementType" in value) || !("values" in value)) {
    return false;
  }
  return (
    typeof value.elementType === "number" &&
    Array.isArray(value.values) &&
    (!("primitiveValues" in value) || Array.isArray(value.primitiveValues))
  );
}

function numberValue(node: NbtNode | undefined): number | undefined {
  if (!node) return undefined;
  if (typeof node.value === "number") return node.value;
  if (typeof node.value === "bigint") {
    const value = Number(node.value);
    return Number.isSafeInteger(value) ? value : undefined;
  }
  return undefined;
}

function requiredNumber(node: NbtNode | undefined): number {
  const value = numberValue(node);
  if (value === undefined || !Number.isSafeInteger(value)) fail("invalid_schematic");
  return value;
}

function requiredCompound(node: NbtNode | undefined): Map<string, NbtNode> {
  if (!node || !isRecord(node.value)) fail("invalid_schematic");
  return node.value;
}

function requiredList(node: NbtNode | undefined): NbtList {
  if (!node || node.type !== 9 || !isNbtList(node.value)) fail("invalid_schematic");
  return node.value;
}

function requiredBuffer(node: NbtNode | undefined, type: number): Buffer {
  if (!node || node.type !== type || !Buffer.isBuffer(node.value)) fail("invalid_schematic");
  return node.value;
}

class NbtReader {
  private offset = 0;
  private nodes = 0;

  constructor(private readonly data: Buffer) {}

  get remaining(): number {
    return this.data.length - this.offset;
  }

  private ensure(length: number): void {
    if (!Number.isSafeInteger(length) || length < 0 || length > this.remaining) {
      fail("invalid_schematic");
    }
  }

  private consumeNode(depth: number): void {
    if (depth > MAX_NBT_DEPTH || ++this.nodes > MAX_NBT_NODES) fail("limits_exceeded");
  }

  private readUnsignedByte(): number {
    this.ensure(1);
    return this.data[this.offset++]!;
  }

  private readInt32(): number {
    this.ensure(4);
    const value = this.data.readInt32BE(this.offset);
    this.offset += 4;
    return value;
  }

  private readString(): string {
    this.ensure(2);
    const length = this.data.readUInt16BE(this.offset);
    this.offset += 2;
    this.ensure(length);
    const value = this.data.toString("utf8", this.offset, this.offset + length);
    this.offset += length;
    return value;
  }

  private readArray(length: number, elementSize: number): Buffer {
    if (length < 0 || length > MAX_NBT_BYTES / elementSize) fail("limits_exceeded");
    const byteLength = length * elementSize;
    this.ensure(byteLength);
    const value = this.data.subarray(this.offset, this.offset + byteLength);
    this.offset += byteLength;
    return value;
  }

  private skipBytes(length: number): void {
    this.ensure(length);
    this.offset += length;
  }

  readRoot(): NbtNode {
    const type = this.readUnsignedByte();
    if (type !== 10) fail("invalid_schematic");
    this.readString();
    const root = this.readPayload(type, 0);
    if (this.remaining !== 0) fail("invalid_schematic");
    return root;
  }

  private readPayload(type: number, depth: number): NbtNode {
    this.consumeNode(depth);
    switch (type) {
      case 1:
        this.ensure(1);
        return { type, value: this.data.readInt8(this.offset++) };
      case 2: {
        this.ensure(2);
        const value = this.data.readInt16BE(this.offset);
        this.offset += 2;
        return { type, value };
      }
      case 3:
      case 5: {
        this.ensure(4);
        const value = type === 3 ? this.data.readInt32BE(this.offset) : this.data.readFloatBE(this.offset);
        this.offset += 4;
        return { type, value };
      }
      case 4:
      case 6: {
        this.ensure(8);
        const value = type === 4 ? this.data.readBigInt64BE(this.offset) : this.data.readDoubleBE(this.offset);
        this.offset += 8;
        return { type, value };
      }
      case 7: {
        const length = this.readInt32();
        return { type, value: this.readArray(length, 1) };
      }
      case 8:
        return { type, value: this.readString() };
      case 9: {
        const elementType = this.readUnsignedByte();
        const length = this.readInt32();
        if (length < 0 || length > MAX_NBT_NODES || (elementType === 0 && length > 0)) {
          fail("limits_exceeded");
        }
        if (elementType > 12) fail("invalid_schematic");
        if (elementType >= 1 && elementType <= 6) {
          const primitiveValues = Array.from({ length }, () => this.readPrimitive(elementType));
          return { type, value: { elementType, values: [], primitiveValues } satisfies NbtList };
        }
        const values = Array.from({ length }, () => this.readPayload(elementType, depth + 1));
        return { type, value: { elementType, values } satisfies NbtList };
      }
      case 10: {
        const values = new Map<string, NbtNode>();
        while (true) {
          const childType = this.readUnsignedByte();
          if (childType === 0) break;
          if (childType > 12) fail("invalid_schematic");
          const name = this.readString();
          if (values.has(name)) fail("invalid_schematic");
          if (OMITTED_NBT_FIELDS.has(name.toLowerCase())) {
            this.skipPayload(childType, depth + 1);
          } else {
            values.set(name, this.readPayload(childType, depth + 1));
          }
        }
        return { type, value: values };
      }
      case 11:
      case 12: {
        const length = this.readInt32();
        return { type, value: this.readArray(length, type === 11 ? 4 : 8) };
      }
      default:
        fail("invalid_schematic");
    }
  }

  private skipPayload(type: number, depth: number): void {
    this.consumeNode(depth);
    switch (type) {
      case 1:
        this.skipBytes(1);
        return;
      case 2:
        this.skipBytes(2);
        return;
      case 3:
      case 5:
        this.skipBytes(4);
        return;
      case 4:
      case 6:
        this.skipBytes(8);
        return;
      case 7:
      case 11:
      case 12: {
        const length = this.readInt32();
        this.skipBytes(length * (type === 11 ? 4 : type === 12 ? 8 : 1));
        return;
      }
      case 8:
        this.readString();
        return;
      case 9: {
        const elementType = this.readUnsignedByte();
        const length = this.readInt32();
        if (
          elementType > 12 ||
          length < 0 ||
          length > MAX_NBT_NODES ||
          (elementType === 0 && length > 0)
        ) {
          fail("limits_exceeded");
        }
        for (let index = 0; index < length; index += 1) {
          this.skipPayload(elementType, depth + 1);
        }
        return;
      }
      case 10:
        while (true) {
          const childType = this.readUnsignedByte();
          if (childType === 0) return;
          if (childType > 12) fail("invalid_schematic");
          this.readString();
          this.skipPayload(childType, depth + 1);
        }
      default:
        fail("invalid_schematic");
    }
  }

  private readPrimitive(type: number): number | bigint {
    switch (type) {
      case 1:
        this.ensure(1);
        return this.data.readInt8(this.offset++);
      case 2: {
        this.ensure(2);
        const value = this.data.readInt16BE(this.offset);
        this.offset += 2;
        return value;
      }
      case 3: {
        this.ensure(4);
        const value = this.data.readInt32BE(this.offset);
        this.offset += 4;
        return value;
      }
      case 4: {
        this.ensure(8);
        const value = this.data.readBigInt64BE(this.offset);
        this.offset += 8;
        return value;
      }
      case 5: {
        this.ensure(4);
        const value = this.data.readFloatBE(this.offset);
        this.offset += 4;
        return value;
      }
      case 6: {
        this.ensure(8);
        const value = this.data.readDoubleBE(this.offset);
        this.offset += 8;
        return value;
      }
      default:
        fail("invalid_schematic");
    }
  }
}

function parseNbt(file: Buffer): NbtNode {
  let data = file;
  if (file.length >= 2 && file[0] === 0x1f && file[1] === 0x8b) {
    try {
      data = gunzipSync(file, { maxOutputLength: MAX_NBT_BYTES });
    } catch (error) {
      if (error instanceof Error && "code" in error && error.code === "ERR_BUFFER_TOO_LARGE") {
        fail("limits_exceeded");
      }
      fail("invalid_schematic");
    }
  }
  if (data.length > MAX_NBT_BYTES) fail("limits_exceeded");
  return new NbtReader(data).readRoot();
}

function unwrapRoot(root: NbtNode): NbtNode {
  return child(root, "Schematic") ?? root;
}

function dimensionsFromFields(root: NbtNode): { x: number; y: number; z: number } {
  const dimensions = {
    x: requiredNumber(child(root, "Width") ?? child(root, "width")),
    y: requiredNumber(child(root, "Height") ?? child(root, "height")),
    z: requiredNumber(child(root, "Length") ?? child(root, "length")),
  };
  validateDimensions(dimensions);
  return dimensions;
}

function dimensionsFromVector(node: NbtNode | undefined): { x: number; y: number; z: number } {
  if (!node) fail("invalid_schematic");
  let values: number[];
  if (node.type === 10 && isRecord(node.value)) {
    values = [
      requiredNumber(child(node, "x") ?? child(node, "X")),
      requiredNumber(child(node, "y") ?? child(node, "Y")),
      requiredNumber(child(node, "z") ?? child(node, "Z")),
    ];
  } else {
    const list = requiredList(node);
    if (list.primitiveValues) {
      if (list.primitiveValues.length !== 3) fail("invalid_schematic");
      values = list.primitiveValues.map((value) => {
        const converted = typeof value === "bigint" ? Number(value) : value;
        if (!Number.isSafeInteger(converted)) fail("invalid_schematic");
        return converted;
      });
    } else {
      if (list.values.length !== 3) fail("invalid_schematic");
      values = list.values.map(requiredNumber);
    }
  }
  const dimensions = { x: Math.abs(values[0]!), y: Math.abs(values[1]!), z: Math.abs(values[2]!) };
  validateDimensions(dimensions);
  return dimensions;
}

function validateDimensions(dimensions: { x: number; y: number; z: number }): void {
  if (
    dimensions.x <= 0 ||
    dimensions.y <= 0 ||
    dimensions.z <= 0 ||
    dimensions.x > MAX_VOLUME ||
    dimensions.y > MAX_VOLUME ||
    dimensions.z > MAX_VOLUME ||
    dimensions.x * dimensions.y * dimensions.z > MAX_VOLUME
  ) {
    fail("limits_exceeded");
  }
}

function totalBlocks(dimensions: { x: number; y: number; z: number }): number {
  return dimensions.x * dimensions.y * dimensions.z;
}

function addCount(counts: Counts, id: string, count = 1): void {
  if (!Number.isSafeInteger(count) || count < 0) fail("invalid_schematic");
  if (count === 0 || AIR_BLOCKS.has(id) || id === "legacy_block_id:0") return;
  counts.set(id, (counts.get(id) ?? 0) + count);
  if (counts.size > MAX_PALETTE_SIZE) fail("limits_exceeded");
}

function blockName(node: NbtNode): string {
  const name = child(node, "Name");
  if (!name || typeof name.value !== "string" || name.value.length === 0 || name.value.length > 255) {
    fail("invalid_schematic");
  }
  const rawId = name.value.split("[", 1)[0]!;
  const id = rawId.includes(":") ? rawId : `minecraft:${rawId}`;
  if (id.length > 255 || !/^[a-z0-9_.-]+:[a-z0-9_./-]+$/.test(id)) fail("invalid_schematic");
  return id;
}

function paletteFromList(node: NbtNode | undefined): string[] {
  const list = requiredList(node);
  if (list.elementType !== 10 || list.values.length === 0 || list.values.length > MAX_PALETTE_SIZE) {
    fail("limits_exceeded");
  }
  return list.values.map(blockName);
}

function paletteFromCompound(node: NbtNode | undefined): string[] {
  const values = requiredCompound(node);
  if (values.size === 0 || values.size > MAX_PALETTE_SIZE) fail("limits_exceeded");
  const palette = new Array<string>(values.size);
  for (const [id, value] of values) {
    const index = numberValue(value);
    if (index === undefined || !Number.isInteger(index) || index < 0 || index >= values.size || palette[index]) {
      fail("invalid_schematic");
    }
    const rawId = id.split("[", 1)[0]!;
    const qualifiedId = rawId.includes(":") ? rawId : `minecraft:${rawId}`;
    if (
      qualifiedId.length > 255 ||
      !/^[a-z0-9_.-]+:[a-z0-9_./-]+$/.test(qualifiedId)
    ) {
      fail("invalid_schematic");
    }
    palette[index] = qualifiedId;
  }
  if (palette.some((id) => !id)) fail("invalid_schematic");
  return palette;
}

function parseLitematic(root: NbtNode): { dimensions: { x: number; y: number; z: number }; counts: Counts } {
  const regions = requiredCompound(child(root, "Regions"));
  const counts: Counts = new Map();
  let volume = 0;
  const bounds = {
    minX: Number.POSITIVE_INFINITY,
    minY: Number.POSITIVE_INFINITY,
    minZ: Number.POSITIVE_INFINITY,
    maxX: Number.NEGATIVE_INFINITY,
    maxY: Number.NEGATIVE_INFINITY,
    maxZ: Number.NEGATIVE_INFINITY,
  };

  for (const [, region] of regions) {
    const size = requiredCompound(child(region, "Size"));
    const sizeX = requiredNumber(size.get("x") ?? size.get("X"));
    const sizeY = requiredNumber(size.get("y") ?? size.get("Y"));
    const sizeZ = requiredNumber(size.get("z") ?? size.get("Z"));
    const dimensions = { x: Math.abs(sizeX), y: Math.abs(sizeY), z: Math.abs(sizeZ) };
    validateDimensions(dimensions);
    const blocks = totalBlocks(dimensions);
    volume += blocks;
    if (volume > MAX_VOLUME) fail("limits_exceeded");
    const position = requiredCompound(child(region, "Position"));
    const coordinates = {
      x: requiredNumber(position.get("x") ?? position.get("X")),
      y: requiredNumber(position.get("y") ?? position.get("Y")),
      z: requiredNumber(position.get("z") ?? position.get("Z")),
    };
    bounds.minX = Math.min(bounds.minX, coordinates.x, coordinates.x + sizeX);
    bounds.minY = Math.min(bounds.minY, coordinates.y, coordinates.y + sizeY);
    bounds.minZ = Math.min(bounds.minZ, coordinates.z, coordinates.z + sizeZ);
    bounds.maxX = Math.max(bounds.maxX, coordinates.x, coordinates.x + sizeX);
    bounds.maxY = Math.max(bounds.maxY, coordinates.y, coordinates.y + sizeY);
    bounds.maxZ = Math.max(bounds.maxZ, coordinates.z, coordinates.z + sizeZ);

    const palette = paletteFromList(child(region, "BlockStatePalette"));
    const packed = requiredBuffer(child(region, "BlockStates"), 12);
    const bits = Math.max(2, Math.ceil(Math.log2(palette.length)));
    const mask = (1n << BigInt(bits)) - 1n;
    if (packed.length % 8 !== 0 || packed.length / 8 < Math.ceil((blocks * bits) / 64)) {
      fail("invalid_schematic");
    }

    for (let index = 0; index < blocks; index += 1) {
      const bitIndex = index * bits;
      const longIndex = Math.floor(bitIndex / 64);
      const bitOffset = bitIndex % 64;
      let packedValue = BigInt.asUintN(64, packed.readBigInt64BE(longIndex * 8)) >> BigInt(bitOffset);
      if (bitOffset + bits > 64) {
        const nextValue = BigInt.asUintN(64, packed.readBigInt64BE((longIndex + 1) * 8));
        packedValue |= nextValue << BigInt(64 - bitOffset);
      }
      const paletteIndex = Number(packedValue & mask);
      const blockId = palette[paletteIndex];
      if (!blockId) fail("invalid_schematic");
      addCount(counts, blockId);
    }
  }

  if (volume === 0) fail("invalid_schematic");
  const dimensions = {
    x: bounds.maxX - bounds.minX,
    y: bounds.maxY - bounds.minY,
    z: bounds.maxZ - bounds.minZ,
  };
  validateDimensions(dimensions);
  return { dimensions, counts };
}

function parseSponge(root: NbtNode): { dimensions: { x: number; y: number; z: number }; counts: Counts } {
  const schematic = unwrapRoot(root);
  const dimensions = dimensionsFromFields(schematic);
  const blocks = totalBlocks(dimensions);
  const blockRoot = child(schematic, "Blocks");
  const paletteNode = child(blockRoot, "Palette") ?? child(schematic, "Palette");
  const dataNode = child(blockRoot, "Data") ?? child(schematic, "BlockData");
  const counts: Counts = new Map();

  if (paletteNode) {
    const palette = paletteFromCompound(paletteNode);
    const data = requiredBuffer(dataNode, 7);
    let offset = 0;
    for (let index = 0; index < blocks; index += 1) {
      let value = 0;
      let shift = 0;
      while (true) {
        if (offset >= data.length || shift > 28) fail("invalid_schematic");
        const byte = data[offset++]!;
        value |= (byte & 0x7f) << shift;
        if ((byte & 0x80) === 0) break;
        shift += 7;
      }
      const blockId = palette[value];
      if (!blockId) fail("invalid_schematic");
      addCount(counts, blockId);
    }
    if (offset !== data.length) fail("invalid_schematic");
  } else {
    const numericBlocks = requiredBuffer(child(schematic, "Blocks"), 7);
    if (numericBlocks.length !== blocks) fail("invalid_schematic");
    for (const blockId of numericBlocks) addCount(counts, `legacy_block_id:${blockId}`);
  }

  return { dimensions, counts };
}

function parseLegacySchematic(root: NbtNode): { dimensions: { x: number; y: number; z: number }; counts: Counts } {
  const dimensions = dimensionsFromFields(root);
  const blocks = totalBlocks(dimensions);
  const blockIds = requiredBuffer(child(root, "Blocks"), 7);
  if (blockIds.length !== blocks) fail("invalid_schematic");

  const addBlocks = child(root, "AddBlocks");
  const highBits = addBlocks ? requiredBuffer(addBlocks, 7) : undefined;
  if (highBits && highBits.length < Math.ceil(blocks / 2)) fail("invalid_schematic");

  const counts: Counts = new Map();
  for (let index = 0; index < blocks; index += 1) {
    let blockId = blockIds[index]!;
    if (highBits) {
      const nibble = highBits[Math.floor(index / 2)]!;
      blockId |= ((index & 1) === 0 ? nibble & 0x0f : nibble >> 4) << 8;
    }
    addCount(counts, `legacy_block_id:${blockId}`);
  }
  return { dimensions, counts };
}

function parseVanillaStructure(root: NbtNode): { dimensions: { x: number; y: number; z: number }; counts: Counts } {
  const dimensions = dimensionsFromVector(child(root, "size"));
  const blocks = requiredList(child(root, "blocks"));
  const palette = paletteFromList(child(root, "palette"));
  if (blocks.elementType !== 10 || blocks.values.length > totalBlocks(dimensions)) fail("invalid_schematic");

  const counts: Counts = new Map();
  for (const block of blocks.values) {
    const state = requiredNumber(child(block, "state"));
    const blockId = palette[state];
    if (!blockId) fail("invalid_schematic");
    addCount(counts, blockId);
  }
  return { dimensions, counts };
}

async function readFileFromDirectory(directory: string, fileName: string): Promise<Buffer> {
  if (!directory) fail("schematics_directory_unavailable");
  if (
    fileName.length === 0 ||
    fileName.length > 255 ||
    fileName !== basename(fileName) ||
    fileName === "." ||
    fileName === ".." ||
    fileName.includes("/") ||
    fileName.includes("\\") ||
    /[<>:"|?*]/.test(fileName) ||
    /[ .]$/.test(fileName) ||
    /[\u0000-\u001f\u007f]/.test(fileName)
  ) {
    fail("invalid_file_name");
  }
  const fileStem = fileName.split(".", 1)[0]!;
  if (/^(con|prn|aux|nul|com[1-9]|lpt[1-9])$/i.test(fileStem)) fail("invalid_file_name");

  const extension = fileName.slice(fileName.lastIndexOf(".")).toLowerCase();
  if (!SUPPORTED_EXTENSIONS.has(extension)) fail("unsupported_format");

  let root: string;
  try {
    root = await realpath(resolve(directory));
    const rootStat = await stat(root);
    if (!rootStat.isDirectory()) fail("schematics_directory_unavailable");
  } catch (error) {
    if (error instanceof SchematicInspectionError) throw error;
    if (error instanceof Error && "code" in error && error.code === "ENOENT") {
      fail("schematics_directory_unavailable");
    }
    throw error;
  }

  let path: string;
  try {
    path = await realpath(resolve(root, fileName));
  } catch (error) {
    if (error instanceof Error && "code" in error && error.code === "ENOENT") fail("file_not_found");
    throw error;
  }
  const relativePath = relative(root, path);
  if (
    relativePath === "" ||
    relativePath === ".." ||
    relativePath.startsWith(`..${sep}`) ||
    isAbsolute(relativePath)
  ) {
    fail("path_outside_directory");
  }

  const fileStat = await stat(path);
  if (!fileStat.isFile()) fail("file_not_regular");
  if (fileStat.size > MAX_FILE_BYTES) fail("file_too_large");

  const handle = await open(path, "r");
  try {
    const openedStat = await handle.stat();
    if (!openedStat.isFile()) fail("file_not_regular");
    if (openedStat.size > MAX_FILE_BYTES) fail("file_too_large");
    const data = Buffer.alloc(openedStat.size);
    let bytesRead = 0;
    while (bytesRead < data.length) {
      const result = await handle.read(data, bytesRead, data.length - bytesRead, bytesRead);
      if (result.bytesRead === 0) fail("invalid_schematic");
      bytesRead += result.bytesRead;
    }
    return data;
  } finally {
    await handle.close();
  }
}

export async function inspectSchematic(
  directory: string | undefined,
  fileName: string,
  page: number,
  pageSize: number,
): Promise<SchematicSnapshot> {
  if (!directory) fail("schematics_directory_unavailable");
  if (  !Number.isInteger(page) ||
  page < 0 ||
  !Number.isInteger(pageSize) ||
  pageSize < 1 ||
  pageSize > MAX_PALETTE_PAGE_SIZE) {
    fail("invalid_schematic");
  }

  const file = await readFileFromDirectory(directory, fileName);
  const extension = fileName.slice(fileName.lastIndexOf(".")).toLowerCase();
  const root = parseNbt(file);

  let parsed: { dimensions: { x: number; y: number; z: number }; counts: Counts };
  let format: SchematicSnapshot["format"];
  switch (extension) {
    case ".litematic":
      parsed = parseLitematic(root);
      format = "litematic";
      break;
    case ".schem":
      parsed = parseSponge(root);
      format = "sponge_schematic";
      break;
    case ".schematic":
      parsed = parseLegacySchematic(root);
      format = "schematic";
      break;
    case ".nbt":
      parsed = parseVanillaStructure(root);
      format = "vanilla_structure";
      break;
    default:
      fail("unsupported_format");
  }

  const sorted = [...parsed.counts.entries()]
    .map(([blockId, count]) => ({ blockId, count }))
    .sort((left, right) => right.count - left.count || left.blockId.localeCompare(right.blockId));
  const start = page * pageSize;
  if (!Number.isSafeInteger(start) || (page > 0 && start >= sorted.length)) {
    fail("page_out_of_range");
  }

  return {
    fileName,
    format,
    dimensions: parsed.dimensions,
    totalBlocks: totalBlocks(parsed.dimensions),
    nonAirBlocks: [...parsed.counts.values()].reduce((sum, count) => sum + count, 0),
    uniqueBlockTypes: sorted.length,
    page,
    pageSize,
    palette: sorted.slice(start, start + pageSize),
    hasMore: start + pageSize < sorted.length,
  };
}
