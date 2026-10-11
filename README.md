# Hisab — Project Showcase Website

A standalone, static showcase of the **Hisab** project (GST-compliant double-entry
bookkeeping + hybrid POS). Built with plain HTML, CSS, and JavaScript — no build
step, no framework, no CDN. It uses the project's custom **Navi** brand fonts and
the deep-blue Hisab theme.

This folder is self-contained and does **not** touch any existing project files.

## Files

```
showcase/
├── index.html              # the whole site (one page)
├── styles.css              # Navi @font-face + blue brand theme
├── script.js               # nav, scroll reveals, counters, tabs
└── assets/
    ├── fonts/              # custom Navi fonts (headline, body, demibold)
    └── img/                # brand logo (png + svg)
```

## Preview locally

Just open `index.html` in a browser. Everything is relative, so it works from a
`file://` path. (Custom fonts load most reliably over `http`, so if a font looks
off locally, use the quick server below.)

Optional local server:

```bash
# from inside the showcase/ folder
python -m http.server 8080
# then open http://localhost:8080
```

## Deploy to your domain

Upload the **entire `showcase/` folder contents** to your web host's public root
(or a subfolder). Keep the `assets/` directory next to `index.html` so the font
and image paths resolve.

- **Static host / shared hosting:** copy `index.html`, `styles.css`, `script.js`,
  and the `assets/` folder into your `public_html` (or equivalent).
- **GitHub Pages / Netlify / Cloudflare Pages:** point the site root at this
  `showcase/` folder; no build command needed.

Make sure your host serves `.ttf` files (almost all do by default).

## Notes

- Fully responsive (desktop, tablet, phone) with a mobile menu.
- Respects `prefers-reduced-motion`.
- Content is drawn from the project's spec and README: ledger-first double-entry
  core, per-line GST, FIFO inventory, GSTR exports, credit/debit notes, split
  payments, Cloudflare Workers + D1 backend, and offline-first Android.
