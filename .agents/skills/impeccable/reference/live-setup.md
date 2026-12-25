# Live preview setup (autonomous markdown workflow)

Local setup guidance for previewing web UI variants via the project's existing dev server or static HTML preview (see [live.md](live.md)).

## Locate the preview entry

Identify the real entry point served by the project's dev server without adding third-party script injectors:

| Framework | Typical entry / layout file |
|---|---|
| Vite / React / Plain HTML | `index.html` |
| Next.js (App Router) | `app/layout.tsx` |
| Next.js (Pages) | `pages/_document.tsx` |
| Nuxt | `app.vue` |
| Svelte / SvelteKit | `src/app.html` |
| Astro | Root `.astro` layout |
| Multi-page static site | Served HTML pages under `public/` or `dist/` |

## Security & CSP discipline

- Never weaken a production Content Security Policy (CSP) or disable browser security headers for local previews.
- Keep any temporary variant preview route or switcher strictly local to development and remove it completely once the user accepts a variant.
