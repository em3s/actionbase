import { useState } from 'react';
import { collection, type Edge, insert, update } from './shared/api';
import { mountGuide } from './shared/Guide';
import { me, others } from './shared/people';
import { type Product, productOf, products } from './shared/products';
import { Avatar, plural, Tabs, useRead, type View } from './shared/ui';

const string = { type: 'string' };

const definition = {
  database: 'gifting',
  collections: [
    {
      collection: 'gifts',
      schema: {
        type: 'multiEdge',
        id: string,
        source: string,
        target: string,
        properties: [
          { name: 'product', type: 'string', nullable: false },
          { name: 'message', type: 'string' },
          { name: 'status', type: 'string', nullable: false },
          { name: 'sentAt', type: 'long', nullable: false },
        ],
        indexes: [{ name: 'recent', fields: [{ name: 'sentAt', order: 'desc' }] }],
      },
    },
    {
      collection: 'wishes',
      schema: {
        type: 'edge',
        source: string,
        target: string,
        indexes: [{ name: 'recent', fields: [{ name: 'version', order: 'desc' }] }],
      },
    },
  ],
};

const gifts = collection('gifting', 'gifts');
const wishes = collection('gifting', 'wishes');

const gift = (source: string, target: string, product: string, message: string, sentAt: number) =>
  insert({
    version: sentAt,
    id: `${source}-${sentAt}`,
    source,
    target,
    properties: { product, message, status: 'sent', sentAt },
  });

const setStatus = ({ id }: Edge, status: string) =>
  gifts.write(update({ version: Date.now(), id, properties: { status } }));

const sampleWishes = [
  ['bob', 'headphones'],
  ['bob', 'camera'],
  ['carol', 'phone'],
  ['dave', 'cup'],
  ['erin', 'book'],
  ['alice', 'plant'],
];

const addSampleData = async () => {
  await gifts.write(
    gift('bob', 'alice', 'cup', 'Good morning!', 1),
    gift('bob', 'alice', 'book', 'You will like this one.', 2),
    gift('carol', 'bob', 'plant', 'For your new desk.', 3),
  );
  await wishes.write(
    ...sampleWishes.map(([source, target], order) => insert({ version: order + 1, source, target })),
  );
};

function Send({ act, onSent }: View & { onSent: () => void }) {
  const [friend, setFriend] = useState(others[0]);
  const [product, setProduct] = useState<Product>();
  const [message, setMessage] = useState('');
  const wished = useRead(() => wishes.scan('recent', { source: friend }), [friend]) ?? [];
  const isWished = (it: Product) => wished.some((wish) => wish.source === friend && wish.target === it.id);

  const send = (picked: Product) =>
    act(async () => {
      await gifts.write(gift(me, friend, picked.id, message, Date.now()));
      onSent();
    });

  return (
    <section className="card">
      <h3>To</h3>
      <div className="row">
        {others.map((it) => (
          <button key={it} aria-pressed={it === friend} onClick={() => setFriend(it)}>
            {it}
          </button>
        ))}
      </div>
      <h3>Gift</h3>
      <div className="grid">
        {[...products.filter(isWished), ...products.filter((it) => !isWished(it))].map((it) => (
          <button key={it.id} className="card product" aria-pressed={it === product} onClick={() => setProduct(it)}>
            <span className="icon">{it.icon}</span>
            <b>{it.name}</b>
            <span className="hint">{isWished(it) ? `${friend} wished for this` : `$${it.price}`}</span>
          </button>
        ))}
      </div>
      <h3>Message</h3>
      <input value={message} onChange={(event) => setMessage(event.target.value)} placeholder="Say something nice" />
      <button className="primary" disabled={!product} onClick={() => product && send(product)}>
        {product ? `Send ${product.name} to ${friend}` : 'Pick a gift'}
      </button>
    </section>
  );
}

function Gifts({ act, turn, start, empty }: View & { start: { source: string } | { target: string }; empty: string }) {
  const found = useRead(() => gifts.scan('recent', start), [turn]);
  if (found?.length === 0) return <p className="hint">{empty}</p>;
  return found?.map((it) => {
    const received = it.target === me;
    const friend = received ? it.source : it.target;
    const { product, message, status } = it.properties;
    const { icon, name } = productOf(String(product));
    return (
      <article key={it.id} className="card">
        <h3>
          <span className="icon">{icon}</span>
          <span className="grow">
            {name} {received ? 'from' : 'to'} {friend}
          </span>
          <Avatar person={friend} />
        </h3>
        {message && <p>{message}</p>}
        <div className="row">
          <b className={String(status)}>{status}</b>
          <code className="grow hint">{it.id}</code>
          {received && status === 'sent' && (
            <>
              <button onClick={() => act(() => setStatus(it, 'accepted'))}>Accept</button>
              <button onClick={() => act(() => setStatus(it, 'declined'))}>Decline</button>
            </>
          )}
        </div>
      </article>
    );
  });
}

function Gifting(props: View) {
  const [tab, setTab] = useState<'Send' | 'Sent' | 'Received'>('Send');
  const counts = useRead(() => Promise.all([gifts.count('source', [me]), gifts.count('target', [me])]), [props.turn]);
  if (!counts) return null;
  const [sent, received] = counts.map((it) => it.get(me)!);
  return (
    <>
      <p>
        <b>{me}</b> sent {plural(sent, 'gift')} and received {plural(received, 'gift')}
      </p>
      <Tabs names={['Send', 'Sent', 'Received']} selected={tab} onSelect={setTab} />
      {tab === 'Send' && <Send {...props} onSent={() => setTab('Sent')} />}
      {tab === 'Sent' && <Gifts key={tab} {...props} start={{ source: me }} empty="You have not sent a gift yet." />}
      {tab === 'Received' && <Gifts key={tab} {...props} start={{ target: me }} empty="No gifts yet." />}
    </>
  );
}

mountGuide({ definition, addSampleData, App: Gifting });
