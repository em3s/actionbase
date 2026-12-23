// Browser-only example of one v4 collection. Keep deleted pairs to ignore late writes.
type Like = { version: number; source: string; target: string; active: boolean };
const path = '/v4/databases/demo/collections/likes';
const likes = new Map<string, Like>();
const key = (source: string, target: string) => JSON.stringify([source, target]);

export function resetAPI() {
  likes.clear();
  for (const edge of [
    { version: 1, source: 'alice', target: 'phone' },
    { version: 2, source: 'bob', target: 'phone' },
    { version: 3, source: 'alice', target: 'book' },
  ]) {
    likes.set(key(edge.source, edge.target), { ...edge, active: true });
  }
}
resetAPI();

function node(value: unknown): string {
  if (typeof value !== 'string' || !value || value.includes('\0') || value.includes(',')) {
    throw new Error('Use one nonempty string without commas per source and target.');
  }
  return value;
}

function write(body: string) {
  const data = JSON.parse(body);
  if (!Array.isArray(data?.operations) || Object.keys(data).length !== 1) {
    throw new Error('Send an object with an operations array.');
  }
  // Validate the entire request before applying the first mutation.
  const changes: Like[] = data.operations.map((operation: { op: string; edge: Like }) => {
    if (Object.keys(operation ?? {}).length !== 2) throw new Error('Provide op and edge only.');
    const { op, edge } = operation;
    if (op !== 'insert' && op !== 'delete') throw new Error('Try insert or delete.');
    if (!Number.isSafeInteger(edge?.version)) throw new Error('Use a safe integer for version.');
    if (Object.keys(edge).some((field) => !['source', 'target', 'version'].includes(field))) {
      throw new Error('This example supports source, target and version only.');
    }
    return {
      source: node(edge.source),
      target: node(edge.target),
      version: edge.version,
      active: op === 'insert',
    };
  });
  const results = changes.map((change) => {
    const { source, target, active, version } = change;
    const id = key(source, target);
    const old = likes.get(id);
    let status = 'idle';
    if (!old || version >= old.version) {
      likes.set(id, change);
      if (active && !old?.active) status = 'created';
      else if (!active && old?.active) status = 'deleted';
      else if (active && old && version > old.version) status = 'updated';
    }
    return { status, source, target };
  });
  return { results };
}

// v4 recent index key suffix: descending long followed by the other node as a string.
function cursor(version: number, other: string) {
  const bytes = new TextEncoder().encode(other);
  const row = new Uint8Array(11 + bytes.length);
  row[0] = 0xd3;
  new DataView(row.buffer).setBigUint64(1, (1n << 63n) - 1n - BigInt(version));
  row[9] = 0x34;
  row.set(bytes, 10);
  return btoa(String.fromCharCode(...row))
    .replaceAll('+', '-')
    .replaceAll('/', '_')
    .replace(/=+$/, '');
}

export function runAPI(request: string): unknown {
  const [line, ...body] = request.trim().split(/\r?\n/);
  if (line === `POST ${path}/edges`) return write(body.join('\n'));
  const [route, query] = (line ?? '').split('?');
  const pair = route === `GET ${path}/edges`;
  const count = route === `GET ${path}/edges/count`;
  const scan = route === `GET ${path}/indexes/recent/edges`;
  if ((!pair && !count && !scan) || body.length) throw new Error('Use one of the example routes.');
  const params = new URLSearchParams(query);
  const source = params.get('source');
  const target = params.get('target');
  const side = source ? 'source' : 'target';
  const other = source ? 'target' : 'source';
  const id = node(params.get(side));
  if (pair) {
    const like = likes.get(key(node(source), node(target)));
    if (params.size !== 2) throw new Error('Use source and target only.');
    return { edges: like?.active ? [edge(like)] : [], nextCursor: null };
  }
  if (params.size !== 1 + Number(scan && params.has('limit'))) {
    throw new Error('Choose source or target. Only recent accepts a limit.');
  }
  const matches = [...likes.values()].filter((like) => like.active && like[side] === id);
  if (count) return { counts: [{ node: id, count: matches.length }] };
  const raw = params.get('limit') ?? '25';
  const limit = Number(raw);
  if (!/^\d+$/.test(raw) || limit < 1 || limit > 1000) throw new Error('Limit must be 1 to 1000.');
  matches.sort((a, b) => b.version - a.version || (a[other] < b[other] ? -1 : 1));
  const last = matches[limit - 1];
  const nextCursor = last && matches.length > limit ? cursor(last.version, last[other]) : null;
  return { edges: matches.slice(0, limit).map(edge), nextCursor };
}

function edge({ version, source, target }: Like) {
  return { version, source, target, properties: {} };
}
