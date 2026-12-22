import { apps } from './shared/Guide';
import { mount } from './shared/ui';

mount(
  <main className="home">
    <h1>Build with Actionbase</h1>
    <p>Three small apps on one Actionbase server. Each one shows the API call behind every click.</p>
    {apps.map(({ path, name, about }) => (
      <a key={path} className="card" href={path}>
        <h2>{name}</h2>
        <p>{about}</p>
      </a>
    ))}
  </main>,
);
