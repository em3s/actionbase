# Actionbase Guides

Three small apps for the guides on the website: social, commerce and gifting. They call `/v4` on the same origin and show every call beside the app.

```bash
npm install
npm run dev
```

`npm run dev` sends `/v4` to a server on `http://localhost:8080`. Set `ACTIONBASE_URL` to use another one.

`npm run build` writes static files to `dist`. The [standalone image](../docker/standalone) serves them from the Actionbase server.
