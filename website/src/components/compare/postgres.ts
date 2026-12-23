// Start the WASM download only on the first SQL run. Terminating the worker
// drops the in-memory database, even if PostgreSQL is busy in a long query.
let worker: Worker | undefined;
let fail: ((error: Error) => void) | undefined;

export function resetSQL(message = 'PostgreSQL was reset.') {
  worker?.terminate();
  worker = undefined;
  fail?.(new Error(message));
}

export async function runSQL(sql: string): Promise<Record<string, unknown>[]> {
  if (fail) throw new Error('Another query is still running.');
  worker ??= new Worker(new URL('./postgres.worker.ts', import.meta.url), { type: 'module' });
  const db = worker;
  const timer = setTimeout(() => resetSQL('Query timed out. PostgreSQL was reset.'), 30_000);
  try {
    return await new Promise<Record<string, unknown>[]>((resolve, reject) => {
      fail = reject;
      db.onerror = () => resetSQL('Could not load PostgreSQL. Please retry.');
      db.onmessage = ({ data }) => {
        if (data.error) reject(new Error(data.error));
        else resolve(data.rows);
      };
      db.postMessage(sql);
    });
  } finally {
    clearTimeout(timer);
    fail = undefined;
  }
}
