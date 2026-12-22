import { useEffect, useState } from 'react';
import { collection, insert, remove } from './shared/api';
import { mountGuide } from './shared/Guide';
import { me, others, people } from './shared/people';
import { type Product, productOf, products } from './shared/products';
import { plural, Tabs, useRead, type View } from './shared/ui';

const string = { type: 'string' };

const definition = {
  database: 'commerce',
  collections: [
    {
      collection: 'wishes',
      schema: {
        type: 'edge',
        source: string,
        target: string,
        indexes: [{ name: 'recent', fields: [{ name: 'version', order: 'desc' }] }],
      },
    },
    { collection: 'wishes_by_hour', schema: { type: 'edge', source: string, target: string, direction: 'in' } },
    { collection: 'views_by_minute', schema: { type: 'edge', source: string, target: string, direction: 'in' } },
  ],
};

const wishes = collection('commerce', 'wishes');
const wishesByHour = collection('commerce', 'wishes_by_hour');
const viewsByMinute = collection('commerce', 'views_by_minute');

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;

const minuteSlot = (product: string, time: number) => `${product}@${new Date(time).toISOString().slice(0, 16)}`;
const hourSlot = (product: string, time: number) => `${product}@${new Date(time).toISOString().slice(0, 13)}`;

const view = (product: string, viewers: string[]) => {
  const now = Date.now();
  return viewsByMinute.write(
    ...viewers.map((source) => insert({ version: now, source, target: minuteSlot(product, now) })),
  );
};

const readViewing = async (product: string) => {
  const now = Date.now();
  const counts = await viewsByMinute.count('target', [minuteSlot(product, now), minuteSlot(product, now - MINUTE)]);
  return Math.max(...counts.values());
};

const readRecentWishes = async (product: string) => {
  const now = Date.now();
  const slots = [now, now - HOUR, now - 2 * HOUR].map((it) => hourSlot(product, it));
  const counts = await wishesByHour.count('target', slots);
  return [...counts.values()].reduce((sum, count) => sum + count, 0);
};

const wish = async (product: string) => {
  const now = Date.now();
  await wishes.write(insert({ version: now, source: me, target: product }));
  await wishesByHour.write(insert({ version: now, source: me, target: hourSlot(product, now) }));
};

const unwish = (product: string) => wishes.write(remove({ version: Date.now(), source: me, target: product }));

const sampleWishes = [
  ['bob', 'phone'],
  ['carol', 'phone'],
  ['dave', 'phone'],
  ['bob', 'cup'],
  ['erin', 'camera'],
  ['carol', 'plant'],
];

const addSampleData = async () => {
  const now = Date.now();
  const add = (edges: typeof wishes, targetOf: (product: string) => string) =>
    edges.write(
      ...sampleWishes.map(([source, product], order) =>
        insert({ version: order + 1, source, target: targetOf(product) }),
      ),
    );
  await add(wishes, (product) => product);
  await add(wishesByHour, (product) => hourSlot(product, now));
};

type Open = { onOpen: (product: Product) => void };

function Shelf({ turn, items, onOpen }: View & Open & { items: Product[] }) {
  const counts = useRead(() => wishes.count('target', products.map((it) => it.id)), [turn]);
  return (
    <div className="grid">
      {items.map((it) => (
        <button key={it.id} className="card product" onClick={() => onOpen(it)}>
          <span className="icon">{it.icon}</span>
          <b>{it.name}</b>
          <span>${it.price}</span>
          <span className="hint">{plural(counts?.get(it.id) ?? 0, 'wish', 'wishes')}</span>
        </button>
      ))}
    </div>
  );
}

function MyWishes(props: View & Open) {
  const mine = useRead(() => wishes.scan('recent', { source: me }), [props.turn]);
  if (mine?.length === 0) return <p className="hint">Nothing here yet. Wish for something in Shop.</p>;
  return mine && <Shelf {...props} items={mine.map((it) => productOf(it.target))} />;
}

function useClock(every: number) {
  const [now, setNow] = useState(Date.now);
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), every);
    return () => clearInterval(timer);
  }, [every]);
  return now;
}

function Detail({ act, turn, product }: View & { product: Product }) {
  const { id, name, price, icon } = product;
  const now = useClock(5000);
  const minute = minuteSlot(id, now);
  const viewed = useRead(() => view(id, [me]).then(() => minute), [minute]);
  const live = useRead(
    async () => (viewed ? Promise.all([readViewing(id), readRecentWishes(id)]) : undefined),
    [viewed, now, turn],
  );
  const saved = useRead(() => Promise.all([wishes.count('target', [id]), wishes.get(me, [id])]), [turn]);
  if (!live || !saved) return null;

  const [viewing, wished] = live;
  const [counts, mine] = saved;
  const isMine = mine.length > 0;
  return (
    <section className="card product detail">
      <span className="icon">{icon}</span>
      <h2>{name}</h2>
      <p>${price}</p>
      <p className="live">👀 {viewing} viewing now</p>
      <p className="live">🔥 {wished} wished recently</p>
      <div className="row">
        <button aria-pressed={isMine} onClick={() => act(() => (isMine ? unwish(id) : wish(id)))}>
          {isMine ? '♥ Wished' : '♡ Wish'}
        </button>
        <span className="hint">{plural(counts.get(id)!, 'wish', 'wishes')} in total</span>
      </div>
      <button onClick={() => act(() => view(id, people))}>Let {others.length} friends look too</button>
    </section>
  );
}

function Commerce(props: View) {
  const [tab, setTab] = useState<'Shop' | 'My wishes'>('Shop');
  const [product, setProduct] = useState<Product>();
  const select = (next: typeof tab) => {
    setTab(next);
    setProduct(undefined);
  };
  return (
    <>
      <Tabs names={['Shop', 'My wishes']} selected={tab} onSelect={select} />
      {product && <Detail {...props} product={product} />}
      {!product && tab === 'Shop' && <Shelf {...props} items={products} onOpen={setProduct} />}
      {!product && tab === 'My wishes' && <MyWishes {...props} onOpen={setProduct} />}
    </>
  );
}

mountGuide({ definition, addSampleData, App: Commerce });
