import { useState } from 'react';
import { FeedComparison } from './FeedComparison';
import { collection, type Edge, insert, remove } from './shared/api';
import { mountGuide } from './shared/Guide';
import { me, others } from './shared/people';
import { Avatar, plural, Tabs, useRead, type View } from './shared/ui';

const schema = {
  type: 'edge',
  source: { type: 'string' },
  target: { type: 'string' },
  indexes: [{ name: 'recent', fields: [{ name: 'version', order: 'desc' }] }],
};

const definition = {
  database: 'social',
  collections: [
    { collection: 'follows', schema },
    { collection: 'posts', schema },
    { collection: 'likes', schema },
  ],
};

const follows = collection('social', 'follows');
const posts = collection('social', 'posts');
const likes = collection('social', 'likes');

const contents: Record<string, { image: string; text: string }> = {
  stream: { image: '/images/stream.jpg', text: 'Took the long way home.' },
  night: { image: '/images/night.jpg', text: 'The city never really sleeps.' },
  tower: { image: '/images/tower.jpg', text: 'Head in the clouds.' },
  dog: { image: '/images/dog.jpg', text: 'He heard the word walk.' },
  river: { image: '/images/river.jpg', text: 'Someone is waiting for lunch.' },
  drones: { image: '/images/drones.jpg', text: 'They drew this with drones.' },
};

const samplePosts = [
  ['bob', 'stream'],
  ['carol', 'night'],
  ['dave', 'tower'],
  ['bob', 'dog'],
  ['erin', 'river'],
  ['carol', 'drones'],
];

const sampleFollows = [
  ['bob', 'carol'],
  ['carol', 'bob'],
  ['dave', 'bob'],
  ['erin', 'carol'],
  ['bob', 'alice'],
];

const sampleLikes = [
  ['carol', 'dog'],
  ['dave', 'dog'],
  ['erin', 'drones'],
  ['bob', 'tower'],
];

const sample = ([source, target]: string[], order: number) => insert({ version: order + 1, source, target });

const addSampleData = async () => {
  await posts.write(...samplePosts.map(sample));
  await follows.write(...sampleFollows.map(sample));
  await likes.write(...sampleLikes.map(sample));
};

const toggle = (edges: typeof follows, target: string, on: boolean) =>
  edges.write((on ? insert : remove)({ version: Date.now(), source: me, target }));

type Post = { id: string; author: string; likes: number; liked: boolean };

async function readPosts(authors: string[]): Promise<Post[]> {
  const pages = await Promise.all(authors.map((source) => posts.scan('recent', { source })));
  const found = pages.flat().sort((a, b) => b.version - a.version);
  if (found.length === 0) return [];
  const ids = found.map((it) => it.target);
  const [counts, mine] = await Promise.all([likes.count('target', ids), likes.get(me, ids)]);
  return found.map(({ source, target }) => ({
    id: target,
    author: source,
    likes: counts.get(target)!,
    liked: mine.some((it) => it.target === target),
  }));
}

async function readFeed() {
  const following = await follows.scan('recent', { source: me });
  return readPosts(following.map((it) => it.target));
}

function Posts({ act, turn, read, empty }: View & { read: () => Promise<Post[]>; empty: string }) {
  const found = useRead(read, [turn]);
  if (found?.length === 0) return <p className="hint">{empty}</p>;
  return found?.map(({ id, author, likes: count, liked }) => (
    <article key={id} className="card photo">
      <h3>
        <Avatar person={author} /> {author}
      </h3>
      <img src={contents[id].image} alt="" />
      <p>{contents[id].text}</p>
      <div className="row">
        <button aria-pressed={liked} onClick={() => act(() => toggle(likes, id, !liked))}>
          {liked ? '♥ Liked' : '♡ Like'}
        </button>
        <Names key={count} label={plural(count, 'like')} read={() => likes.scan('recent', { target: id })} end="source" />
      </div>
    </article>
  ));
}

function Names({ label, read, end }: { label: string; read: () => Promise<Edge[]>; end: 'source' | 'target' }) {
  const [names, setNames] = useState<string[]>();
  const toggleNames = async () => setNames(names ? undefined : (await read()).map((it) => it[end]));
  return (
    <>
      <button className="quiet" onClick={toggleNames}>
        {label}
      </button>
      {names && <span className="hint">{names.join(', ') || 'nobody yet'}</span>}
    </>
  );
}

function People({ act, turn, onOpen }: View & { onOpen: (person: string) => void }) {
  const found = useRead(() => Promise.all([follows.count('target', others), follows.get(me, others)]), [turn]);
  if (!found) return null;
  const [followers, mine] = found;
  return others.map((person) => {
    const following = mine.some((it) => it.target === person);
    return (
      <article key={person} className="card row">
        <Avatar person={person} />
        <button className="quiet" onClick={() => onOpen(person)}>
          {person}
        </button>
        <span className="grow">{plural(followers.get(person)!, 'follower')}</span>
        <button aria-pressed={following} onClick={() => act(() => toggle(follows, person, !following))}>
          {following ? 'Following' : 'Follow'}
        </button>
      </article>
    );
  });
}

function Profile({ person, ...view }: View & { person: string }) {
  const counts = useRead(
    () => Promise.all([follows.count('target', [person]), follows.count('source', [person])]),
    [view.turn],
  );
  if (!counts) return null;
  const [followers, following] = counts.map((it) => it.get(person)!);
  return (
    <>
      <section className="card">
        <h3>
          <Avatar person={person} /> {person}
        </h3>
        <div className="row">
          <Names label={plural(followers, 'follower')} read={() => follows.scan('recent', { target: person })} end="source" />
        </div>
        <div className="row">
          <Names label={`${following} following`} read={() => follows.scan('recent', { source: person })} end="target" />
        </div>
      </section>
      <Posts {...view} read={() => readPosts([person])} empty="No posts yet." />
    </>
  );
}

function Social(view: View) {
  const [tab, setTab] = useState<'Feed' | 'People' | 'Profile' | 'Compare feeds'>('Feed');
  const [person, setPerson] = useState(me);
  const open = (next: typeof tab, whose = me) => {
    setTab(next);
    setPerson(whose);
  };
  return (
    <>
      <Tabs names={['Feed', 'People', 'Profile', 'Compare feeds']} selected={tab} onSelect={open} />
      {tab === 'Feed' && <Posts {...view} read={readFeed} empty="Your feed is empty. Follow someone in People." />}
      {tab === 'People' && <People {...view} onOpen={(it) => open('Profile', it)} />}
      {tab === 'Profile' && <Profile key={person} {...view} person={person} />}
      <div hidden={tab !== 'Compare feeds'}>
        <FeedComparison schema={schema} contents={contents} />
      </div>
    </>
  );
}

mountGuide({ definition, addSampleData, App: Social });
