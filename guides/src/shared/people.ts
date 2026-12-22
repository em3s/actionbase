export const people = ['alice', 'bob', 'carol', 'dave', 'erin'];

const asked = new URLSearchParams(location.search).get('as');

export const me = people.find((it) => it === asked) ?? people[0];

export const others = people.filter((it) => it !== me);

export function signInAs(person: string) {
  location.search = `?as=${person}`;
}
