const likes = '/v4/databases/demo/collections/likes';

// Match entire statements from the examples. Tokenize quoted ids first so their
// spaces, case and SQL keywords survive normalization.
export function translate(sql: string, version: number): string {
  const ids: string[] = [];
  const tokens = sql
    .trim()
    .replace(/;$/, '')
    .match(/'(?:[^']|'')*'|[a-z_][a-z_0-9$]*|\d+|<=|\S/gi);
  const query = tokens
    ?.map((token) => {
      if (token === '?') throw new Error('Use quoted ids instead of placeholders.');
      if (token[0] !== "'") return token.toLowerCase();
      const id = token.slice(1, -1).replaceAll("''", "'");
      if (!id || /[,\0]/.test(id)) throw new Error('Use a nonempty id without commas or NUL.');
      ids.push(id);
      return '?';
    })
    .join(' ');
  if (!query) throw new Error('Type SQL or choose an example.');

  const count = query.match(/^select count \( \* \) from likes where (user_id|product_id) = \?$/);
  if (count) {
    const side = count[1] === 'user_id' ? 'source' : 'target';
    return `GET ${likes}/edges/count?${new URLSearchParams({ [side]: ids[0]! })}`;
  }

  const recent = query.match(
    /^select product_id , version from likes where user_id = \? order by version desc limit (\d+)$/
  );
  if (recent) {
    const limit = Number(recent[1]);
    if (limit < 1 || limit > 1000) throw new Error('Use a LIMIT from 1 to 1000.');
    const params = new URLSearchParams({ source: ids[0]!, limit: String(limit) });
    return `GET ${likes}/indexes/recent/edges?${params}`;
  }

  const ordered = query.replace('product_id = ? and user_id = ?', () => {
    ids.reverse();
    return 'user_id = ? and product_id = ?';
  });
  const [source, target] = ids;
  if (!source || !target) throw new Error('Try the Count, Has, Recent, Like or Unlike example.');
  if (ordered === 'select * from likes where user_id = ? and product_id = ?') {
    return `GET ${likes}/edges?${new URLSearchParams({ source, target })}`;
  }

  const write = ordered.replace(/ returning \*$/, '');
  const insert = write.match(
    /^insert into likes (?:\( user_id , product_id , version \) )?values \( \? , \? , (\d+) \)(.*)$/
  );
  const conflict =
    ' on conflict ( user_id , product_id ) do update set version = excluded . version where likes . version < excluded . version';
  const remove = write.match(
    /^delete from likes where user_id = \? and product_id = \?(?: and version <= (\d+))?$/
  );
  if ((!insert && !remove) || (insert?.[2] && insert[2] !== conflict)) {
    throw new Error('Use one likes statement matching an example.');
  }

  const value = Number(insert?.[1] ?? remove?.[1] ?? version);
  if (!Number.isSafeInteger(value)) throw new Error('Use a safe integer for version.');
  const edge = { source, target, version: value };
  const operations = [{ op: insert ? 'insert' : 'delete', edge }];
  return `POST ${likes}/edges\n${JSON.stringify({ operations }, null, 2)}`;
}
