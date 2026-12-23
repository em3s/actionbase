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

`src/content/docs/api-references/scenarios.md` is made from the real requests and replies of the server tests. After `npm install` here, one command from the repository root runs the tests and updates the page:

```bash
./gradlew :server:syncScenarios
```

- Every deployment runs it too, so the site shows the scenarios of the deployed commit. If a test fails or a scenario is missing, nothing is deployed.
- The committed page is for local previews and may be older than the site. The site is public, so read the diff before you commit it.
- The frontmatter and introduction, everything above the marker line, are kept. Edit them by hand.
- To use a file from somewhere else, run `npm run sync:scenarios -- path/to/scenarios.md` here.
