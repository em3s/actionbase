// From guides, run node --test test/feed.test.mjs after npm ci.
import assert from 'node:assert/strict';
import test from 'node:test';
import { createServer } from 'vite';

test('all feed strategies deliver the same posts and count each HTTP request', async (t) => {
  const server = await createServer({ configFile: false, server: { middlewareMode: true, hmr: false, watch: null } });
  t.after(() => server.close());
  const { setupFeed, runFeed, previewFeed } = await server.ssrLoadModule('/src/feed.ts');

  // Keep the real request path and batching, replacing just the HTTP endpoint.
  const rows = new Map();
  const methods = [];
  t.mock.method(globalThis, 'fetch', async (path, { method, body }) => {
    methods.push(method);
    const { pathname, searchParams } = new URL(path, 'http://localhost');
    const root = '/v4/databases/social/collections/feed_lab';
    if (method === 'POST') {
      assert.equal(pathname, root + '/edges');
      const { operations } = JSON.parse(body);
      for (const { edge } of operations) rows.set(JSON.stringify([edge.source, edge.target]), edge);
      return Response.json({ results: operations.map(() => ({ status: 'created' })) });
    }
    assert.equal(pathname, root + '/indexes/recent/edges');
    const [[end, node]] = searchParams;
    return Response.json({ edges: [...rows.values()].filter((row) => row[end] === node) });
  });

  await setupFeed();
  for (const [strategy, writerReads, writerWrites, scans] of [
    ['Fan-in', 0, 0, 4],
    ['Fan-out', 3, 5, 1],
    ['Hybrid', 2, 2, 3],
  ]) {
    for (const refreshes of [1, 5]) {
      methods.length = 0;
      const result = await runFeed(strategy, refreshes);
      assert.deepEqual(result, await previewFeed(strategy, refreshes));
      assert.deepEqual(result.posts, ['tower', 'night', 'stream']);
      assert.equal(result.publishWrites, 3);
      assert.equal(result.writerReads, writerReads);
      assert.equal(result.writerWrites, writerWrites);
      assert.equal(result.refreshReads, scans * refreshes);
      assert.equal(result.reads, methods.filter((method) => method === 'GET').length);
      assert.equal(result.writes, methods.filter((method) => method === 'POST').length);
    }
  }
  // Replaying the posts with more refreshes must reuse the same 5 follows, 3 posts and 7 inbox entries.
  assert.equal(rows.size, 5 + 3 + 5 + 2);
});
