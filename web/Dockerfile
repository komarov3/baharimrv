# syntax=docker/dockerfile:1
# BahariMRV web console (React + Vite) — Fly.io production image
#
# Two stages, mirroring the style of backend/Dockerfile and executor/Dockerfile:
# a Node stage builds the hashed Vite bundle, and the run stage is plain nginx
# holding only static files — no node_modules, no Node runtime, nothing that
# can reach the database.
#
# The build context is this directory (web/), the same convention the API and
# the executor use. Note the trade-off that follows from it: the repository
# commits ONE lockfile at its root for all three npm workspaces, so a
# directory-local context cannot run `npm ci`. This stage therefore runs
# `npm install` from the app's own package.json, exactly as executor/Dockerfile
# does. To pin the install, deploy from the repository root with the root
# package-lock.json in the context and swap in
# `npm ci --workspace baharimrv-web`.

# ── Build stage ───────────────────────────────────────────────────────────────
FROM node:22-alpine AS builder

WORKDIR /app

# Node 22 is the floor the root package.json declares ("node": ">=22") and the
# version executor/Dockerfile already builds on.
COPY package.json ./
RUN npm install --no-audit --no-fund

# Vite inlines VITE_* into the bundle at build time, so the API origin is a build
# argument, not a runtime secret — it ships to the browser either way. An empty
# value means "same origin as this console", which is what web/src/lib/api.ts
# already defaults to. See web/.env.example.
ARG VITE_API_URL=""
ARG VITE_JAHAZI_ISSUER=""
ARG VITE_JAHAZI_CLIENT_ID=""
ARG VITE_JAHAZI_REDIRECT_URI=""
ENV VITE_API_URL=$VITE_API_URL \
    VITE_JAHAZI_ISSUER=$VITE_JAHAZI_ISSUER \
    VITE_JAHAZI_CLIENT_ID=$VITE_JAHAZI_CLIENT_ID \
    VITE_JAHAZI_REDIRECT_URI=$VITE_JAHAZI_REDIRECT_URI

COPY tsconfig.json vite.config.ts index.html ./
COPY src ./src
# "build" is `tsc --noEmit && vite build`; a type error fails the image, which is
# the intent. Output lands in dist/ (Vite's default outDir).
RUN npm run build

# ── Run stage ─────────────────────────────────────────────────────────────────
FROM nginx:1.27-alpine

# SPA fallback and cache policy live in nginx.conf; listening on 8080 keeps the
# image aligned with `internal_port` in fly.toml.
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=builder /app/dist /usr/share/nginx/html

EXPOSE 8080

HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
  CMD wget -qO- http://localhost:8080/healthz || exit 1

CMD ["nginx", "-g", "daemon off;"]
