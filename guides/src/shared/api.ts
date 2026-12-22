export type Call = {
  id: number;
  method: string;
  path: string;
  body?: unknown;
  status: number;
  reply: unknown;
  ms: number;
  times: number;
};

let calls: Call[] = [];
let nextId = 1;
const listeners = new Set<() => void>();

export const callLog = {
  read: () => calls,
  clear: () => publish([]),
  subscribe(listener: () => void) {
    listeners.add(listener);
    return () => {
      listeners.delete(listener);
    };
  },
};

function publish(next: Call[]) {
  calls = next;
  listeners.forEach((listener) => listener());
}

function record(call: Omit<Call, 'id' | 'times'>) {
  const lastWrite = calls.findIndex((it) => it.method !== 'GET');
  const readsSinceWrite = lastWrite < 0 ? calls : calls.slice(0, lastWrite);
  const repeated = call.method === 'GET' && readsSinceWrite.find((it) => it.path === call.path);
  publish(
    repeated
      ? calls.map((it) => (it === repeated ? { ...it, ...call, times: it.times + 1 } : it))
      : [{ ...call, id: nextId++, times: 1 }, ...calls].slice(0, 100),
  );
}

async function call<T>(method: string, path: string, body?: unknown): Promise<T> {
  const started = performance.now();
  const response = await fetch(path, {
    method,
    headers: body ? { 'Content-Type': 'application/json' } : undefined,
    body: body ? JSON.stringify(body) : undefined,
  });
  const reply = await response.json().catch(() => null);
  record({ method, path, body, status: response.status, reply, ms: Math.round(performance.now() - started) });
  if (!response.ok) throw new Error(reply?.error?.message ?? `The server answered ${response.status}`);
  return reply;
}

export type Edge = {
  version: number;
  id?: string;
  source: string;
  target: string;
  properties: Record<string, string | number | null>;
};

type EdgeInput = Partial<Edge> & { version: number };
type Operation = { op: 'insert' | 'update' | 'delete'; edge: EdgeInput };

export const insert = (edge: EdgeInput): Operation => ({ op: 'insert', edge });
export const update = (edge: EdgeInput): Operation => ({ op: 'update', edge });
export const remove = (edge: EdgeInput): Operation => ({ op: 'delete', edge });

const query = (params: object) =>
  Object.entries(params)
    .map(([name, value]) => `${name}=${encodeURI(String(value))}`)
    .join('&');

export function collection(database: string, name: string) {
  const root = `/v4/databases/${database}/collections/${name}`;
  const edges = (path: string) => call<{ edges: Edge[] }>('GET', path).then((it) => it.edges);
  return {
    async write(...operations: Operation[]) {
      const { results } = await call<{ results: { error?: string }[] }>('POST', `${root}/edges`, { operations });
      const failed = results.find((it) => it.error);
      if (failed) throw new Error(failed.error);
    },

    get: (source: string, targets: string[]) => edges(`${root}/edges?${query({ source, target: targets })}`),

    scan: (index: string, start: { source: string } | { target: string }) =>
      edges(`${root}/indexes/${index}/edges?${query(start)}`),

    async count(end: 'source' | 'target', nodes: string[]) {
      const path = `${root}/edges/count?${query({ [end]: nodes })}`;
      const { counts } = await call<{ counts: { node: string; count: number }[] }>('GET', path);
      return new Map(counts.map(({ node, count }) => [node, count]));
    },
  };
}

export type Definition = { database: string; collections: { collection: string; schema: object }[] };

async function missing({ database, collections }: Definition) {
  const { databases } = await call<{ databases: { database: string }[] }>('GET', '/v4/databases');
  if (!databases.some((it) => it.database === database)) return { database: true, collections };
  const found = await call<{ collections: { collection: string }[] }>('GET', `/v4/databases/${database}/collections`);
  const names = found.collections.map((it) => it.collection);
  return { database: false, collections: collections.filter((it) => !names.includes(it.collection)) };
}

export const isReady = (definition: Definition) => missing(definition).then((it) => it.collections.length === 0);

export async function define(definition: Definition) {
  const todo = await missing(definition);
  if (todo.database) await call('POST', '/v4/databases', { database: definition.database });
  for (const body of todo.collections) await call('POST', `/v4/databases/${definition.database}/collections`, body);
}
