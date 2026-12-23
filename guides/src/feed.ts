import { collection, insert, type Edge } from './shared/api';

export const strategies = ['Fan-in', 'Fan-out', 'Hybrid'] as const;
export type Strategy = (typeof strategies)[number];
export type FeedResult = {
  strategy: Strategy;
  refreshes: number;
  publishWrites: number;
  writerReads: number;
  writerWrites: number;
  refreshReads: number;
  reads: number;
  writes: number;
  posts: string[];
};

type Row = Pick<Edge, 'source' | 'target' | 'version'>;
type Start = { source: string } | { target: string };
type Store = {
  scan: (start: Start) => Promise<Row[]>;
  write: (row: Row) => Promise<void>;
};

// Use fixed keys and versions so replaying the same three events never grows the lab.
const follows: Row[] = [
  { source: 'alice', target: 'bob', version: 1 },
  { source: 'alice', target: 'carol', version: 2 },
  { source: 'alice', target: 'dave', version: 3 },
  { source: 'carol', target: 'bob', version: 4 },
  { source: 'dave', target: 'bob', version: 5 },
];

const posts = [
  { author: 'bob', id: 'stream', version: 1 },
  { author: 'carol', id: 'night', version: 2 },
  { author: 'dave', id: 'tower', version: 3 },
];

const push = (strategy: Strategy, author: string) =>
  strategy === 'Fan-out' || (strategy === 'Hybrid' && author !== 'bob');

const inbox = (strategy: Strategy, reader: string) => `inbox:${strategy}:${reader}`;

// The demo calls this writer after storing a post. A worker could consume the same
// change from CDC. One POST per follower makes the cost of each delivery visible.
export async function fanOutWriter(store: Store, strategy: Strategy, post: (typeof posts)[number]) {
  if (!push(strategy, post.author)) return;
  const followers = await store.scan({ target: post.author });
  for (const follower of followers) {
    await store.write({ source: inbox(strategy, follower.source), target: post.id, version: post.version });
  }
}

async function refresh(store: Store, strategy: Strategy) {
  const rows = strategy === 'Fan-in' ? [] : await store.scan({ source: inbox(strategy, 'alice') });
  if (strategy !== 'Fan-out') {
    const following = await store.scan({ source: 'alice' });
    for (const { target } of following) {
      if (!push(strategy, target)) rows.push(...(await store.scan({ source: `posts:${target}` })));
    }
  }
  return rows.sort((a, b) => b.version - a.version).map((row) => row.target);
}

async function compare(store: Store, strategy: Strategy, refreshes: number): Promise<FeedResult> {
  if (!Number.isInteger(refreshes) || refreshes < 1 || refreshes > 10) {
    throw new Error('Choose 1 to 10 feed refreshes.');
  }
  let reads = 0;
  let writes = 0;
  // Count each call at the store boundary, even when the API panel groups repeated GETs.
  const measured: Store = {
    scan: (start) => {
      reads++;
      return store.scan(start);
    },
    write: (row) => {
      writes++;
      return store.write(row);
    },
  };

  for (const post of posts) {
    await measured.write({ source: `posts:${post.author}`, target: post.id, version: post.version });
    await fanOutWriter(measured, strategy, post);
  }
  const writerReads = reads;
  let feed: string[] = [];
  for (let i = 0; i < refreshes; i++) feed = await refresh(measured, strategy);
  return {
    strategy,
    refreshes,
    publishWrites: posts.length,
    writerReads,
    writerWrites: writes - posts.length,
    refreshReads: reads - writerReads,
    reads,
    writes,
    posts: feed,
  };
}

const lab = collection('social', 'feed_lab');

export const setupFeed = () => lab.write(...follows.map(insert));

export const runFeed = (strategy: Strategy, refreshes: number) =>
  compare(
    {
      scan: (start) => lab.scan('recent', start),
      write: (row) => lab.write(insert(row)),
    },
    strategy,
    refreshes,
  );

// The website runs the identical workload in memory without a server.
export function previewFeed(strategy: Strategy, refreshes: number) {
  const rows = [...follows];
  return compare(
    {
      scan: async (start) =>
        rows.filter((row) => ('source' in start ? row.source === start.source : row.target === start.target)),
      write: async (row) => {
        rows.push(row);
      },
    },
    strategy,
    refreshes,
  );
}
