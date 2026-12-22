import { type ReactNode, StrictMode, useEffect, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { people } from './people';
import './style.css';

export const mount = (node: ReactNode) =>
  createRoot(document.getElementById('root')!).render(<StrictMode>{node}</StrictMode>);

export type Act = (action: () => Promise<unknown>) => Promise<void>;
export type View = { act: Act; turn: number };

export function useRead<T>(read: () => Promise<T>, inputs: unknown[]): T | undefined {
  const [value, setValue] = useState<T>();
  useEffect(() => {
    let current = true;
    read().then((it) => current && setValue(it), console.error);
    return () => {
      current = false;
    };
  }, inputs);
  return value;
}

export function Tabs<T extends string>(props: { names: readonly T[]; selected: T; onSelect: (name: T) => void }) {
  return (
    <div className="row" role="tablist">
      {props.names.map((it) => (
        <button key={it} role="tab" aria-selected={it === props.selected} onClick={() => props.onSelect(it)}>
          {it}
        </button>
      ))}
    </div>
  );
}

export const Avatar = ({ person }: { person: string }) => (
  <span className="avatar" style={{ background: `hsl(${people.indexOf(person) * 72} 60% 45%)` }}>
    {person[0].toUpperCase()}
  </span>
);

export const plural = (count: number, one: string, many = `${one}s`) => `${count} ${count === 1 ? one : many}`;
