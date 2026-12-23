# Actionbase Documentation Website

Deployed to **[https://kakao.github.io/actionbase/](https://kakao.github.io/actionbase/)** via **GitHub Actions**.

## Commands (run in `/website`)

| Command           | Description                         |
| ----------------- | ----------------------------------- |
| `npm install`     | Install dependencies                |
| `npm run dev`     | Start dev server (`localhost:4321`) |
| `npm run build`   | Build site to `./dist/`             |
| `npm run preview` | Preview production build            |
| `npm run astro`   | Run Astro CLI commands              |

## Update the API Scenarios page

`src/content/docs/api-references/scenarios.md` is a committed, formatted copy of `server/build/scenarios.md`, which the server tests write when every scenario passes. After running them, copy the new scenarios in:

```bash
npm run sync:scenarios
```

- The frontmatter and introduction, everything above the marker line, are kept. Edit them by hand.
- If `server/build/scenarios.md` does not exist, the page stays as it is.
- To use a file from somewhere else, pass its path: `npm run sync:scenarios -- path/to/scenarios.md`.

The site is public, so read the diff before you commit it. The build uses only the committed copy, so CI does not need a JVM.
