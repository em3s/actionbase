import { PGlite } from '@electric-sql/pglite';

const db = new PGlite();
const ready = db.exec(`
  CREATE TABLE likes (
    user_id text NOT NULL,
    product_id text NOT NULL,
    version bigint NOT NULL,
    PRIMARY KEY (user_id, product_id)
  );
  CREATE INDEX likes_recent ON likes (user_id, version DESC);
  INSERT INTO likes VALUES ('alice', 'phone', 1), ('bob', 'phone', 2), ('alice', 'book', 3);
`);

self.onmessage = async ({ data: sql }) => {
  try {
    await ready;
    const results = await db.exec(sql);
    self.postMessage({ rows: results.at(-1)?.rows ?? [] });
  } catch (error) {
    self.postMessage({ error: error instanceof Error ? error.message : String(error) });
  }
};
