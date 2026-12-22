import { useSyncExternalStore } from 'react';
import { type Call, callLog } from './api';

const pretty = (value: unknown) => JSON.stringify(value, null, 2);

const quoted = (body: unknown) => `'${pretty(body).replaceAll("'", `'\\''`)}'`;

const curl = ({ method, path, body }: Call) =>
  body
    ? `curl -X ${method} "${location.origin}${path}" \\\n  -H "Content-Type: application/json" \\\n  -d ${quoted(body)}`
    : `curl "${location.origin}${path}"`;

const shortPath = (path: string) => path.replace(/^\/v4\/databases\/\w+\//, '');

export function ApiPanel() {
  const calls = useSyncExternalStore(callLog.subscribe, callLog.read);
  return (
    <aside>
      <div className="row">
        <h2 className="grow">API calls</h2>
        <button className="quiet" onClick={callLog.clear}>
          Clear
        </button>
      </div>
      <p className="hint">Newest first. Open one to see it as curl, with its response.</p>
      {calls.map((call) => (
        <details key={call.id} className="call">
          <summary title={call.path}>
            <b className={call.method}>{call.method}</b>
            <span className="path">{shortPath(call.path)}</span>
            {call.times > 1 && <span className="hint">x{call.times}</span>}
            <span className={call.status < 400 ? 'ok' : 'error'}>{call.status}</span>
            <span className="hint">{call.ms} ms</span>
          </summary>
          <pre>{curl(call)}</pre>
          <pre>{pretty(call.reply)}</pre>
        </details>
      ))}
    </aside>
  );
}
