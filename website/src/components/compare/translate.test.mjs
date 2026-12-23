// node --experimental-strip-types --test src/components/compare/translate.test.mjs
import assert from 'node:assert/strict';
import test from 'node:test';
import { runAPI, resetAPI } from './actionbase.ts';
import { translate } from './translate.ts';

const run = (sql) => runAPI(translate(sql, 4));

test('map SQL literals to the correct ends, even in reverse order', () => {
  const sql = "SELECT * FROM likes WHERE product_id='Fish & Chips?' AND user_id='O''Brien+1';";
  const url = translate(sql, 4);
  assert.equal(
    url,
    'GET /v4/databases/demo/collections/likes/edges?source=O%27Brien%2B1&target=Fish+%26+Chips%3F'
  );
});

test('check both counts, ordering, retries and late writes', () => {
  resetAPI();
  const count = "SELECT count(*) FROM likes WHERE product_id='phone'";
  const like = `INSERT INTO likes (user_id, product_id, version)
    VALUES ('alice', 'phone', 5) ON CONFLICT (user_id, product_id)
    DO UPDATE SET version = EXCLUDED.version WHERE likes.version < EXCLUDED.version RETURNING *;`;
  assert.equal(run(count).counts[0].count, 2);
  run(
    "DELETE FROM likes WHERE user_id='alice' AND product_id='phone' AND version <= 6 RETURNING *"
  );
  assert.equal(run(like).results[0].status, 'idle');
  assert.equal(run(count).counts[0].count, 1);
  const newer = like.replace('5', '7');
  assert.equal(run(newer).results[0].status, 'created');
  assert.equal(run(newer).results[0].status, 'idle');
  assert.equal(run("SELECT count(*) FROM likes WHERE user_id='alice'").counts[0].count, 2);
  const recent = run(
    "SELECT product_id, version FROM likes WHERE user_id='alice' ORDER BY version DESC LIMIT 1"
  );
  assert.equal(recent.edges.length, 1);
  assert.equal(recent.edges[0].target, 'phone');
});

test('never translate just part of a statement', () => {
  const get = "SELECT * FROM likes WHERE user_id='alice' AND product_id='phone'";
  for (const sql of [
    get + '; DELETE FROM likes',
    get + ' OR true',
    get.replace('*', 'version'),
    get.replace('likes', 'likes JOIN products USING (product_id)'),
    get.replace('phone', 'phone,book'),
    "DELETE FROM likes WHERE user_id='alice'",
    "INSERT INTO likes VALUES ('alice', 'phone', 9007199254740993)",
  ])
    assert.throws(() => translate(sql, 4), Error, sql);
});
