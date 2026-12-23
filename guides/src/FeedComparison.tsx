import { useState } from 'react';
import { type FeedResult, runFeed, setupFeed, strategies, type Strategy } from './feed';
import { define } from './shared/api';
import './feed-comparison.css';

const explanation: Record<Strategy, string> = {
  'Fan-in': 'Read who Alice follows, then fetch posts from each author.',
  'Fan-out': 'The writer copies posts to each follower’s inbox. Alice reads just her inbox.',
  Hybrid: 'The writer copies posts by Carol and Dave to inboxes. Alice reads her inbox and fetches Bob’s posts separately.',
};

const authors: Record<string, string> = { tower: 'Dave', night: 'Carol', stream: 'Bob' };

type Props = {
  schema: object;
  contents: Record<string, { image: string; text: string }>;
};

export function FeedComparison({ schema, contents }: Props) {
  const [strategy, select] = useState<Strategy>('Fan-in');
  const [refreshes, setRefreshes] = useState(5);
  const [results, setResults] = useState<Partial<Record<Strategy, FeedResult>>>({});
  const [ready, setReady] = useState(false);
  const [progress, setProgress] = useState('');
  const [error, setError] = useState('');
  const result = results[strategy];
  const busy = !!progress;

  async function run(modes: readonly Strategy[]) {
    setError('');
    setResults((old) => {
      const next = { ...old };
      for (const mode of modes) delete next[mode];
      return next;
    });
    try {
      if (!ready) {
        setProgress('Setting up feed_lab…');
        await define({ database: 'social', collections: [{ collection: 'feed_lab', schema }] });
        await setupFeed();
        setReady(true);
      }
      for (const mode of modes) {
        setProgress(`Running ${mode}…`);
        const measured = await runFeed(mode, refreshes);
        setResults((old) => ({ ...old, [mode]: measured }));
      }
    } catch (err) {
      setReady(false);
      setError(err instanceof Error ? err.message : String(err));
    } finally {
      setProgress('');
    }
  }

  return (
    <section className="card feed-comparison" aria-busy={busy}>
      <h2>Three ways to build Alice’s feed</h2>
      <p>Bob, Carol and Dave each publish once. Alice follows all three. Bob has three followers, Carol and Dave one each.</p>
      <div className="row">
        <label className="grow">
          Refreshes{' '}
          <select
            disabled={busy}
            value={refreshes}
            onChange={(event) => {
              setRefreshes(Number(event.target.value));
              setResults({});
              setError('');
            }}
          >
            {[1, 3, 5, 10].map((n) => <option key={n}>{n}</option>)}
          </select>
        </label>
        <button disabled={busy} onClick={() => run([strategy])}>Run {strategy}</button>
        <button disabled={busy} className="primary" onClick={() => run(strategies)}>Run all</button>
      </div>
      <table aria-label="Measured API requests">
        <thead>
          <tr><th>Strategy</th><th>Reads</th><th>Writes</th><th>Total</th></tr>
        </thead>
        <tbody>
          {strategies.map((mode) => {
            const row = results[mode];
            return (
              <tr key={mode} className={mode === strategy ? 'selected' : undefined}>
                <th scope="row">
                  <button disabled={busy} aria-pressed={mode === strategy} onClick={() => select(mode)}>{mode}</button>
                </th>
                <td>{row?.reads ?? '—'}</td>
                <td>{row?.writes ?? '—'}</td>
                <td>{row ? row.reads + row.writes : '—'}</td>
              </tr>
            );
          })}
        </tbody>
      </table>
      <p role="status" className="hint">
        {progress || (result
          ? 'Totals include repeated requests grouped together in the API calls panel.'
          : 'Select a strategy to see how it works. Run all to measure all three.')}
      </p>
      {error && <p role="alert" className="error">{error}</p>}
      <h3>{strategy}</h3>
      <p>{explanation[strategy]}</p>
      {result && (
        <>
          <dl>
            <dt>Publish</dt><dd>{result.publishWrites} POST</dd>
            <dt>Fan-out writer</dt><dd>{result.writerReads} GET · {result.writerWrites} POST</dd>
            <dt>Refresh × {refreshes}</dt><dd>{result.refreshReads} GET</dd>
          </dl>
          <h3>Alice’s feed · newest first</h3>
          <div className="feed-strip">
            {result.posts.map((id) => (
              <div key={id}>
                <img src={contents[id].image} alt={contents[id].text} />
                {authors[id]}
              </div>
            ))}
          </div>
        </>
      )}
      <p className="hint">
        Each run replays the same posts. The browser runs the writer with one write per recipient.
        In production a worker can consume CDC events. Totals exclude setup for <code>feed_lab</code> and likes.
      </p>
    </section>
  );
}
