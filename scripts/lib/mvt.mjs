import { gunzipSync } from 'node:zlib';

export function fields(input) {
  const bytes = Buffer.from(input);
  let offset = 0;
  function varint() {
    let value = 0n;
    for (let i = 0; i < 10; i++) {
      if (offset >= bytes.length) throw new Error('Truncated protobuf varint');
      const b = bytes[offset++];
      if (i === 9 && b > 1) throw new Error('Protobuf varint exceeds 64 bits');
      value |= BigInt(b & 127) << BigInt(i * 7);
      if (!(b & 128)) return value;
    }
    throw new Error('Invalid protobuf varint');
  }
  const result = [];
  while (offset < bytes.length) {
    const key = Number(varint());
    const id = key >>> 3;
    const wire = key & 7;
    if (!id) throw new Error('Invalid protobuf field zero');
    let value;
    if (wire === 0) value = varint();
    else if (wire === 1 || wire === 5 || wire === 2) {
      const length = wire === 2 ? Number(varint()) : wire === 1 ? 8 : 4;
      if (!Number.isSafeInteger(length) || length < 0 || offset + length > bytes.length) throw new Error('Truncated protobuf payload');
      value = bytes.subarray(offset, offset + length);
      offset += length;
    } else throw new Error(`Unsupported protobuf wire type ${wire}`);
    result.push({ id, wire, value });
  }
  return result;
}

export function packed(input) {
  const bytes = Buffer.from(input);
  const result = [];
  let value = 0, shift = 0;
  for (const b of bytes) {
    value += (b & 127) * 2 ** shift;
    shift += 7;
    if (!Number.isSafeInteger(value) || shift > 35) throw new Error('Invalid packed uint32');
    if (!(b & 128)) { result.push(value); value = 0; shift = 0; }
  }
  if (shift) throw new Error('Truncated packed uint32');
  return result;
}

function jsonInteger(n) {
  return n <= BigInt(Number.MAX_SAFE_INTEGER) && n >= BigInt(Number.MIN_SAFE_INTEGER) ? Number(n) : n.toString();
}

export function decodeValue(input) {
  const value = fields(input)[0];
  if (!value) return { type: 'null', value: null };
  switch (value.id) {
    case 1: return { type: 'string', value: value.value.toString('utf8') };
    case 2: return { type: 'float', value: value.value.readFloatLE() };
    case 3: return { type: 'double', value: value.value.readDoubleLE() };
    case 4: return { type: 'int', value: jsonInteger(BigInt.asIntN(64, value.value)) };
    case 5: return { type: 'uint', value: jsonInteger(value.value) };
    case 6: return { type: 'sint', value: jsonInteger((value.value >> 1n) ^ -(value.value & 1n)) };
    case 7: return { type: 'bool', value: value.value !== 0n };
    default: throw new Error(`Invalid MVT value field ${value.id}`);
  }
}

const unzigzag = n => n % 2 ? -(n + 1) / 2 : n / 2;
export function decodeGeometry(commands, type) {
  const paths = [];
  let current, x = 0, y = 0, i = 0;
  while (i < commands.length) {
    const cmd = commands[i++], operation = cmd & 7, count = cmd >>> 3;
    if (!count) throw new Error('Empty MVT geometry command');
    if (operation === 7) {
      if (type !== 3 || !current?.length || count !== 1) throw new Error('Invalid ClosePath command');
      current.push([...current[0]]);
    } else if (operation === 1 || operation === 2) {
      for (let n = 0; n < count; n++) {
        if (i + 1 >= commands.length) throw new Error('Truncated MVT coordinates');
        x += unzigzag(commands[i++]); y += unzigzag(commands[i++]);
        if (operation === 1) { current = []; paths.push(current); }
        if (!current) throw new Error('LineTo before MoveTo');
        current.push([x, y]);
      }
    } else throw new Error(`Invalid MVT geometry operation ${operation}`);
  }
  return paths;
}

export function decodeTile(input, { geometry = false, layerNames } = {}) {
  let bytes = Buffer.from(input);
  if (bytes[0] === 0x1f && bytes[1] === 0x8b) bytes = gunzipSync(bytes);
  return fields(bytes).filter(f => f.id === 3).flatMap(layerField => {
    const data = fields(layerField.value);
    const name = data.find(f => f.id === 1)?.value.toString('utf8');
    if (!name) throw new Error('MVT layer has no name');
    if (layerNames && !layerNames.has(name)) return [];
    const extent = Number(data.find(f => f.id === 5)?.value ?? 4096n);
    if (extent <= 0 || !Number.isSafeInteger(extent)) throw new Error('Invalid MVT extent');
    const keys = data.filter(f => f.id === 3).map(f => f.value.toString('utf8'));
    const values = data.filter(f => f.id === 4).map(f => decodeValue(f.value));
    const features = data.filter(f => f.id === 2).map(featureField => {
      const feature = fields(featureField.value);
      const tags = feature.filter(f => f.id === 2).flatMap(f => packed(f.value));
      if (tags.length % 2) throw new Error('Odd MVT tag index count');
      const properties = {}, propertyTypes = {};
      for (let i = 0; i < tags.length; i += 2) {
        const key = keys[tags[i]], value = values[tags[i + 1]];
        if (key === undefined || !value) throw new Error('Invalid MVT tag index');
        properties[key] = value.value; propertyTypes[key] = value.type;
      }
      const type = Number(feature.find(f => f.id === 3)?.value ?? 0n);
      if (![1, 2, 3].includes(type)) throw new Error(`Invalid MVT feature type ${type}`);
      const encodedGeometry = feature.filter(f => f.id === 4).flatMap(f => packed(f.value));
      return {
        id: jsonInteger(feature.find(f => f.id === 1)?.value ?? 0n), type, properties, propertyTypes,
        ...(geometry ? { geometry: decodeGeometry(encodedGeometry, type) } : {}),
      };
    });
    return [{ name, extent, version: Number(data.find(f => f.id === 15)?.value ?? 1n), features }];
  });
}
