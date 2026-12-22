import { type ReactNode, useEffect, useState } from 'react';
import { ApiPanel } from './ApiPanel';
import { type Definition, define, isReady } from './api';
import { me, people, signInAs } from './people';
import { type Act, mount, type View } from './ui';

export const apps = [
  { path: '/social.html', name: 'Social', about: 'Follow people, like posts and read a feed.' },
  { path: '/commerce.html', name: 'Commerce', about: 'Wish for products and see how many others are looking.' },
  { path: '/gifting.html', name: 'Gifting', about: 'Send the same friend as many gifts as you like.' },
];

type Props = {
  definition: Definition;
  addSampleData: () => Promise<unknown>;
  App: (view: View) => ReactNode;
};

export const mountGuide = (props: Props) => mount(<Guide {...props} />);

function Guide({ definition, addSampleData, App }: Props) {
  const [ready, setReady] = useState<boolean>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  const [turn, setTurn] = useState(0);

  const act: Act = async (action) => {
    setBusy(true);
    setError('');
    await action().catch((it: Error) => setError(it.message));
    setTurn((it) => it + 1);
    setBusy(false);
  };

  const check = () => isReady(definition).then(setReady);

  const setUp = () =>
    act(async () => {
      await define(definition);
      await addSampleData();
      await check();
    });

  useEffect(() => {
    check().catch((it: Error) => setError(it.message));
  }, []);

  return (
    <>
      <Header />
      <div className="columns">
        <main aria-busy={busy}>
          {error && <p className="error">{error}</p>}
          {ready === false && <Welcome definition={definition} busy={busy} onSetUp={setUp} />}
          {ready && <App act={act} turn={turn} />}
          {ready && (
            <footer>
              <button className="quiet" disabled={busy} onClick={setUp}>
                Set up again
              </button>
              Adds what is missing and keeps what you did.
            </footer>
          )}
        </main>
        <ApiPanel />
      </div>
    </>
  );
}

const Header = () => (
  <header>
    <a className="brand" href="/">
      <img src="/favicon.svg" alt="" /> Actionbase
    </a>
    <nav>
      {apps.map(({ path, name }) => (
        <a key={path} href={`${path}?as=${me}`} aria-current={path === location.pathname ? 'page' : undefined}>
          {name}
        </a>
      ))}
    </nav>
    <label className="me">
      You are
      <select value={me} onChange={(event) => signInAs(event.target.value)}>
        {people.map((it) => (
          <option key={it}>{it}</option>
        ))}
      </select>
    </label>
  </header>
);

const Welcome = ({ definition, busy, onSetUp }: { definition: Definition; busy: boolean; onSetUp: () => void }) => (
  <section className="card">
    <h1>Set up the {definition.database} app</h1>
    <p>
      This creates the <code>{definition.database}</code> database with these collections, then adds a little sample data.
    </p>
    <ul>
      {definition.collections.map(({ collection }) => (
        <li key={collection}>
          <code>{collection}</code>
        </li>
      ))}
    </ul>
    <button className="primary" disabled={busy} onClick={onSetUp}>
      Set up
    </button>
  </section>
);
