# React Platform Console

This is the React + Ant Design + React Flow console for the semantic object platform.

Development:

```bash
cd console
npm install
npm run dev
```

The Vite dev server proxies `/api` requests to `http://localhost:8080`.

Production build:

```bash
npm run build
```

The build output is written to:

```text
service/src/main/resources/static/console
```

After building, the Spring Boot service can serve the React console at `/console/`.
